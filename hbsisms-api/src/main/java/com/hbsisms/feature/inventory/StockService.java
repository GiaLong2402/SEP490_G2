package com.hbsisms.feature.inventory;

import com.hbsisms.common.exception.ApiException;
import com.hbsisms.common.text.Strings;
import com.hbsisms.feature.catalog.ProductVariant;
import com.hbsisms.feature.catalog.ProductVariantRepository;
import com.hbsisms.feature.costing.CostItemType;
import com.hbsisms.feature.costing.CostRunningWacService;
import com.hbsisms.feature.costing.CostingMovementService;
import com.hbsisms.feature.user.AppUser;
import com.hbsisms.feature.user.UserRepository;
import java.math.BigDecimal;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Single entry point for stock mutations. Every qty change updates {@link Stock} atomically and
 * appends an immutable {@link StockLedger} row in the same transaction.
 */
@Service
public class StockService {

    private final StockRepository stockRepository;
    private final StockLedgerRepository stockLedgerRepository;
    private final ProductVariantRepository productVariantRepository;
    private final LotRepository lotRepository;
    private final LocationRepository locationRepository;
    private final WarehouseRepository warehouseRepository;
    private final UserRepository userRepository;
    private final CostingMovementService costingMovementService;
    private final CostRunningWacService runningWacService;

    public StockService(
            StockRepository stockRepository,
            StockLedgerRepository stockLedgerRepository,
            ProductVariantRepository productVariantRepository,
            LotRepository lotRepository,
            LocationRepository locationRepository,
            WarehouseRepository warehouseRepository,
            UserRepository userRepository,
            CostingMovementService costingMovementService,
            CostRunningWacService runningWacService) {
        this.stockRepository = stockRepository;
        this.stockLedgerRepository = stockLedgerRepository;
        this.productVariantRepository = productVariantRepository;
        this.lotRepository = lotRepository;
        this.locationRepository = locationRepository;
        this.warehouseRepository = warehouseRepository;
        this.userRepository = userRepository;
        this.costingMovementService = costingMovementService;
        this.runningWacService = runningWacService;
    }

    @Transactional
    public Stock receiveIn(StockMutation cmd) {
        requirePositiveQty(cmd.qty());
        assertCapacityAllows(cmd.locationId(), cmd.qty());
        Stock stock = getOrCreateStock(cmd.variantId(), cmd.lotId(), cmd.locationId());
        int balance = applyAvailableDelta(stock.getId(), cmd.qty());
        appendLedger(
                stock,
                null,
                LedgerEntryType.IN,
                cmd.qty(),
                balance,
                cmd.refType(),
                cmd.refId(),
                cmd.note(),
                cmd.actorId());
        postFinishedInbound(cmd);
        return requireStock(stock.getId());
    }

    @Transactional
    public Stock issueOut(StockMutation cmd) {
        requirePositiveQty(cmd.qty());
        Stock stock = requireExistingStock(cmd.variantId(), cmd.lotId(), cmd.locationId());
        int balance = applyAvailableDelta(stock.getId(), -cmd.qty());
        appendLedger(
                stock,
                null,
                LedgerEntryType.OUT,
                -cmd.qty(),
                balance,
                cmd.refType(),
                cmd.refId(),
                cmd.note(),
                cmd.actorId());
        postFinishedOutbound(cmd);
        return requireStock(stock.getId());
    }

    @Transactional
    public Stock hold(StockMutation cmd) {
        requirePositiveQty(cmd.qty());
        Stock stock = requireExistingStock(cmd.variantId(), cmd.lotId(), cmd.locationId());
        int balance = applyAvailableDelta(stock.getId(), -cmd.qty());
        applyHeldDelta(stock.getId(), cmd.qty());
        appendLedger(
                stock,
                null,
                LedgerEntryType.HOLD,
                -cmd.qty(),
                balance,
                cmd.refType(),
                cmd.refId(),
                cmd.note(),
                cmd.actorId());
        return requireStock(stock.getId());
    }

    @Transactional
    public Stock release(StockMutation cmd) {
        requirePositiveQty(cmd.qty());
        Stock stock = requireExistingStock(cmd.variantId(), cmd.lotId(), cmd.locationId());
        applyHeldDelta(stock.getId(), -cmd.qty());
        int balance = applyAvailableDelta(stock.getId(), cmd.qty());
        appendLedger(
                stock,
                null,
                LedgerEntryType.RELEASE,
                cmd.qty(),
                balance,
                cmd.refType(),
                cmd.refId(),
                cmd.note(),
                cmd.actorId());
        return requireStock(stock.getId());
    }

    /**
     * Xuất kho từ hàng đang HOLD (không đụng {@code qty_available} — đã trừ lúc hold).
     * Dùng khi hoàn tất đơn tại quầy theo đúng lô đã giữ.
     */
    @Transactional
    public Stock issueHeldOut(StockMutation cmd) {
        requirePositiveQty(cmd.qty());
        Stock stock = requireExistingStock(cmd.variantId(), cmd.lotId(), cmd.locationId());
        applyHeldDelta(stock.getId(), -cmd.qty());
        int balance = requireStock(stock.getId()).getQtyAvailable();
        appendLedger(
                stock,
                null,
                LedgerEntryType.OUT,
                -cmd.qty(),
                balance,
                cmd.refType(),
                cmd.refId(),
                cmd.note(),
                cmd.actorId());
        postFinishedOutbound(cmd);
        return requireStock(stock.getId());
    }

    /**
     * Bỏ hàng đang HOLD — trừ {@code qty_held}, không cộng khả dụng. Ledger {@code DAMAGE}
     * (dùng cho phiếu trả «Bỏ hàng» khi giao thất bại còn giữ).
     */
    @Transactional
    public Stock writeOffHeld(StockMutation cmd) {
        requirePositiveQty(cmd.qty());
        Stock stock = requireExistingStock(cmd.variantId(), cmd.lotId(), cmd.locationId());
        applyHeldDelta(stock.getId(), -cmd.qty());
        int balance = requireStock(stock.getId()).getQtyAvailable();
        appendLedger(
                stock,
                null,
                LedgerEntryType.DAMAGE,
                -cmd.qty(),
                balance,
                cmd.refType(),
                cmd.refId(),
                cmd.note() != null ? cmd.note() : "Bỏ hàng đang giữ",
                cmd.actorId());
        postFinishedOutbound(cmd);
        return requireStock(stock.getId());
    }

    @Transactional
    public Stock move(StockMutation cmd) {
        requirePositiveQty(cmd.qty());
        if (cmd.toLocationId() == null) {
            throw ApiException.badRequest("Vị trí đích là bắt buộc");
        }
        if (cmd.locationId() == cmd.toLocationId()) {
            throw ApiException.badRequest("Vị trí đích trùng vị trí hiện tại");
        }
        Stock source = requireExistingStock(cmd.variantId(), cmd.lotId(), cmd.locationId());
        Location toLocation = locationRepository
                .findByIdForUpdate(cmd.toLocationId())
                .orElseThrow(() -> ApiException.notFound("Không tìm thấy vị trí đích"));
        assertLocationCapacityAllows(toLocation, cmd.qty());
        Long fromWarehouseId = source.getLocation().getWarehouse().getId();
        Long toWarehouseId = toLocation.getWarehouse().getId();
        // Same-warehouse move does not increase warehouse occupancy.
        if (!fromWarehouseId.equals(toWarehouseId)) {
            assertWarehouseCapacityAllows(toLocation.getWarehouse(), cmd.qty());
        }
        applyAvailableDelta(source.getId(), -cmd.qty());
        Stock target = getOrCreateStock(cmd.variantId(), cmd.lotId(), cmd.toLocationId());
        int balance = applyAvailableDelta(target.getId(), cmd.qty());
        appendLedger(
                source,
                toLocation,
                LedgerEntryType.MOVE,
                cmd.qty(),
                balance,
                cmd.refType(),
                cmd.refId(),
                cmd.note() != null ? cmd.note() : "Chuyển vị trí",
                cmd.actorId());
        return requireStock(target.getId());
    }

    /** {@code delta} may be positive or negative; zero is rejected. */
    @Transactional
    public Stock adjust(StockMutation cmd, int signedDelta) {
        if (signedDelta == 0) {
            throw ApiException.badRequest("Số lượng điều chỉnh phải khác 0");
        }
        if (Strings.trimToNull(cmd.note()) == null) {
            throw ApiException.badRequest("Vui lòng nhập lý do điều chỉnh");
        }
        if (signedDelta > 0) {
            assertCapacityAllows(cmd.locationId(), signedDelta);
        }
        Stock stock = signedDelta > 0
                ? getOrCreateStock(cmd.variantId(), cmd.lotId(), cmd.locationId())
                : requireExistingStock(cmd.variantId(), cmd.lotId(), cmd.locationId());
        int balance = applyAvailableDelta(stock.getId(), signedDelta);
        appendLedger(
                stock,
                null,
                LedgerEntryType.ADJUST,
                signedDelta,
                balance,
                cmd.refType(),
                cmd.refId(),
                cmd.note(),
                cmd.actorId());
        if (signedDelta > 0) {
            postFinishedInbound(cmd);
        } else {
            postFinishedOutbound(new StockMutation(
                    cmd.variantId(),
                    cmd.lotId(),
                    cmd.locationId(),
                    Math.abs(signedDelta),
                    cmd.toLocationId(),
                    cmd.refType(),
                    cmd.refId(),
                    cmd.note(),
                    cmd.actorId()));
        }
        return requireStock(stock.getId());
    }

    /**
     * Trừ hàng hỏng từ khả dụng rồi hết hạn. Vẫn xả nốt {@code qty_quarantine} cũ nếu còn (sau khi
     * ngừng khu hàng trả).
     */
    @Transactional
    public Stock damage(StockMutation cmd) {
        requirePositiveQty(cmd.qty());
        Stock stock = requireExistingStock(cmd.variantId(), cmd.lotId(), cmd.locationId());
        int onHand = stock.getQtyQuarantine() + stock.getQtyAvailable() + stock.getQtyExpired();
        if (cmd.qty() > onHand) {
            throw ApiException.conflict("Không đủ tồn kho để trừ hỏng");
        }
        int left = cmd.qty();
        int takeQ = Math.min(left, stock.getQtyQuarantine());
        if (takeQ > 0) {
            applyQuarantineDelta(stock.getId(), -takeQ);
            left -= takeQ;
        }
        int takeA = Math.min(left, stock.getQtyAvailable());
        if (takeA > 0) {
            applyAvailableDelta(stock.getId(), -takeA);
            left -= takeA;
        }
        if (left > 0) {
            applyExpiredDelta(stock.getId(), -left);
        }
        int balance = requireStock(stock.getId()).getQtyAvailable();
        appendLedger(
                stock,
                null,
                LedgerEntryType.DAMAGE,
                -cmd.qty(),
                balance,
                cmd.refType(),
                cmd.refId(),
                cmd.note(),
                cmd.actorId());
        postFinishedOutbound(cmd);
        return requireStock(stock.getId());
    }

    @Transactional
    public Stock expire(StockMutation cmd) {
        requirePositiveQty(cmd.qty());
        Stock stock = requireExistingStock(cmd.variantId(), cmd.lotId(), cmd.locationId());
        int balance = applyAvailableDelta(stock.getId(), -cmd.qty());
        applyExpiredDelta(stock.getId(), cmd.qty());
        appendLedger(
                stock,
                null,
                LedgerEntryType.EXPIRE,
                -cmd.qty(),
                balance,
                cmd.refType(),
                cmd.refId(),
                cmd.note(),
                cmd.actorId());
        // Hết hạn: không còn khả dụng — căn BQ theo lô còn lại (không gọi OUT sổ kỳ).
        runningWacService.resyncFinishedVariantFromLots(cmd.variantId());
        return requireStock(stock.getId());
    }

    /** Trả hàng đạt QC → cộng lại {@code qty_available}, ledger {@code RETURN}. */
    @Transactional
    public Stock receiveReturn(StockMutation cmd) {
        requirePositiveQty(cmd.qty());
        assertCapacityAllows(cmd.locationId(), cmd.qty());
        Stock stock = getOrCreateStock(cmd.variantId(), cmd.lotId(), cmd.locationId());
        int balance = applyAvailableDelta(stock.getId(), cmd.qty());
        appendLedger(
                stock,
                null,
                LedgerEntryType.RETURN,
                cmd.qty(),
                balance,
                cmd.refType(),
                cmd.refId(),
                cmd.note() != null ? cmd.note() : "Nhập lại hàng trả",
                cmd.actorId());
        postFinishedInbound(cmd);
        return requireStock(stock.getId());
    }

    /** Task 56 — nhập TP vào sổ kỳ (giá từ lô). MOVE không gọi. */
    private void postFinishedInbound(StockMutation cmd) {
        BigDecimal unit = lotRepository
                .findById(cmd.lotId())
                .map(Lot::getUnitCost)
                .orElse(BigDecimal.ZERO);
        costingMovementService.recordInbound(
                CostItemType.FINISHED,
                cmd.variantId(),
                BigDecimal.valueOf(cmd.qty()),
                unit,
                cmd.refType(),
                cmd.refId());
        // ĐG chạy TP = BQ các lô còn khả dụng+giữ (tránh BQ lịch sử lệch lô SX).
        runningWacService.resyncFinishedVariantFromLots(cmd.variantId());
    }

    /** Task 56 — xuất TP: ghi sổ theo WAC rồi căn lại ĐG chạy từ lô còn lại. */
    private void postFinishedOutbound(StockMutation cmd) {
        costingMovementService.recordOutbound(
                CostItemType.FINISHED,
                cmd.variantId(),
                BigDecimal.valueOf(cmd.qty()),
                cmd.refType(),
                cmd.refId());
        runningWacService.resyncFinishedVariantFromLots(cmd.variantId());
    }

    /** Move by stock row id — used by {@code POST /inventory/moves}. */
    @Transactional
    public Stock moveByStockId(long stockId, long toLocationId, int qty, Long actorId) {
        Stock source = stockRepository
                .findWithDetailsById(stockId)
                .orElseThrow(() -> ApiException.notFound("Không tìm thấy dòng tồn"));
        return move(StockMutation.move(
                source.getVariant().getId(),
                source.getLot().getId(),
                source.getLocation().getId(),
                toLocationId,
                qty,
                "Chuyển vị trí",
                actorId));
    }

    /** Adjust by stock row id — used by {@code POST /inventory/adjusts}. */
    @Transactional
    public Stock adjustByStockId(long stockId, int qtyDelta, String note, Long actorId) {
        Stock source = stockRepository
                .findWithDetailsById(stockId)
                .orElseThrow(() -> ApiException.notFound("Không tìm thấy dòng tồn"));
        return adjust(
                StockMutation.of(
                        source.getVariant().getId(),
                        source.getLot().getId(),
                        source.getLocation().getId(),
                        Math.abs(qtyDelta),
                        null,
                        null,
                        note,
                        actorId),
                qtyDelta);
    }

    private Stock getOrCreateStock(long variantId, long lotId, long locationId) {
        return stockRepository
                .findByVariant_IdAndLot_IdAndLocation_Id(variantId, lotId, locationId)
                .orElseGet(() -> {
                    ProductVariant variant = productVariantRepository
                            .findById(variantId)
                            .orElseThrow(() -> ApiException.notFound("Không tìm thấy quy cách sản phẩm"));
                    Lot lot = lotRepository
                            .findById(lotId)
                            .orElseThrow(() -> ApiException.notFound("Không tìm thấy lô"));
                    if (!lot.getVariant().getId().equals(variantId)) {
                        throw ApiException.badRequest("Lô không thuộc quy cách đã chọn");
                    }
                    Location location = locationRepository
                            .findById(locationId)
                            .orElseThrow(() -> ApiException.notFound("Không tìm thấy vị trí"));
                    // Mọi luồng cất thành phẩm (nhập, chuyển vị trí, trả hàng…) đều tạo dòng tồn ở đây.
                    assertFinishedLocation(location);
                    Stock created = new Stock();
                    created.setVariant(variant);
                    created.setLot(lot);
                    created.setLocation(location);
                    created.setQtyAvailable(0);
                    created.setQtyHeld(0);
                    created.setQtyQuarantine(0);
                    created.setQtyExpired(0);
                    return stockRepository.saveAndFlush(created);
                });
    }

    private Stock requireExistingStock(long variantId, long lotId, long locationId) {
        return stockRepository
                .findByVariant_IdAndLot_IdAndLocation_Id(variantId, lotId, locationId)
                .orElseThrow(() -> ApiException.notFound("Không tìm thấy dòng tồn"));
    }

    private Stock requireStock(long id) {
        return stockRepository.findById(id).orElseThrow(() -> ApiException.notFound("Không tìm thấy dòng tồn"));
    }

    private int applyAvailableDelta(long stockId, int delta) {
        int updated = stockRepository.adjustQtyAvailable(stockId, delta);
        if (updated == 0) {
            throw ApiException.conflict("Không đủ tồn kho");
        }
        return stockRepository
                .findById(stockId)
                .map(Stock::getQtyAvailable)
                .orElseThrow(() -> ApiException.notFound("Không tìm thấy dòng tồn"));
    }

    private void applyHeldDelta(long stockId, int delta) {
        int updated = stockRepository.adjustQtyHeld(stockId, delta);
        if (updated == 0) {
            throw ApiException.conflict("Không đủ tồn đang giữ");
        }
    }

    private void applyQuarantineDelta(long stockId, int delta) {
        int updated = stockRepository.adjustQtyQuarantine(stockId, delta);
        if (updated == 0) {
            throw ApiException.conflict("Không đủ tồn khu hàng trả");
        }
    }

    private void applyExpiredDelta(long stockId, int delta) {
        int updated = stockRepository.adjustQtyExpired(stockId, delta);
        if (updated == 0) {
            throw ApiException.conflict("Không thể cập nhật tồn hết hạn");
        }
    }

    private void appendLedger(
            Stock stock,
            Location toLocation,
            LedgerEntryType entryType,
            int qtyDelta,
            int balanceAfter,
            String refType,
            Long refId,
            String note,
            Long actorId) {
        StockLedger ledger = new StockLedger();
        ledger.setVariant(stock.getVariant());
        ledger.setLot(stock.getLot());
        ledger.setLocation(stock.getLocation());
        ledger.setToLocation(toLocation);
        ledger.setEntryType(entryType);
        ledger.setQtyDelta(qtyDelta);
        ledger.setBalanceAfter(balanceAfter);
        ledger.setRefType(Strings.trimToNull(refType));
        ledger.setRefId(refId);
        ledger.setNote(Strings.trimToNull(note));
        if (actorId != null) {
            AppUser actor = userRepository.getReferenceById(actorId);
            ledger.setCreatedBy(actor);
        }
        stockLedgerRepository.save(ledger);
    }

    private static void requirePositiveQty(int qty) {
        if (qty <= 0) {
            throw ApiException.badRequest("Số lượng phải là số nguyên dương");
        }
    }

    /** Vị trí của kho nguyên liệu (Khu lạnh / Khu khô) chỉ để gắn nguyên liệu, không chứa tồn thành phẩm. */
    private static void assertFinishedLocation(Location location) {
        if (location.getWarehouse() != null && location.getWarehouse().isRaw()) {
            throw ApiException.badRequest(
                    "Vị trí " + location.getCode() + " thuộc kho nguyên liệu, không cất thành phẩm được");
        }
    }

    /**
     * Reject inbound qty that would exceed location or warehouse capacity (both required).
     * Locks location (and warehouse) so concurrent receives cannot both pass a stale capacity check.
     */
    private void assertCapacityAllows(long locationId, int qtyToAdd) {
        Location location = locationRepository
                .findByIdForUpdate(locationId)
                .orElseThrow(() -> ApiException.notFound("Không tìm thấy vị trí"));
        assertLocationCapacityAllows(location, qtyToAdd);
        assertWarehouseCapacityAllows(location.getWarehouse(), qtyToAdd);
    }

    private void assertLocationCapacityAllows(Location location, int qtyToAdd) {
        assertFinishedLocation(location);
        int capacity = requireCapacity(location.getCapacity(), "vị trí " + location.getCode());
        long used = stockRepository.sumQtyByLocationId(location.getId());
        long after = used + qtyToAdd;
        if (after > capacity) {
            throw ApiException.conflict(String.format(
                    "Vị trí %s sức chứa %d khay, đang %d, không nhận thêm %d (vượt %d).",
                    location.getCode(),
                    capacity,
                    used,
                    qtyToAdd,
                    after - capacity));
        }
    }

    private void assertWarehouseCapacityAllows(Warehouse warehouse, int qtyToAdd) {
        Warehouse locked = warehouseRepository
                .findByIdForUpdate(warehouse.getId())
                .orElseThrow(() -> ApiException.notFound("Không tìm thấy kho"));
        int capacity = requireCapacity(locked.getCapacity(), "kho " + locked.getCode());
        long used = stockRepository.sumQtyByWarehouseId(locked.getId());
        long after = used + qtyToAdd;
        if (after > capacity) {
            throw ApiException.conflict(String.format(
                    "Kho %s sức chứa %d khay, đang %d, không nhận thêm %d (vượt %d).",
                    locked.getCode(),
                    capacity,
                    used,
                    qtyToAdd,
                    after - capacity));
        }
    }

    private static int requireCapacity(Integer capacity, String label) {
        if (capacity == null || capacity <= 0) {
            throw ApiException.badRequest("Sức chứa " + label + " chưa được cấu hình");
        }
        return capacity;
    }
}
