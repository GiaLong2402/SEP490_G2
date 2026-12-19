package com.hbsisms.feature.sales;

import com.hbsisms.common.exception.ApiException;
import com.hbsisms.feature.costing.CostingService;
import com.hbsisms.feature.inventory.LedgerEntryType;
import com.hbsisms.feature.inventory.Lot;
import com.hbsisms.feature.inventory.LotRepository;
import com.hbsisms.feature.inventory.Stock;
import com.hbsisms.feature.inventory.StockLedger;
import com.hbsisms.feature.inventory.StockLedgerRepository;
import com.hbsisms.feature.inventory.StockMutation;
import com.hbsisms.feature.inventory.StockRepository;
import com.hbsisms.feature.inventory.StockService;
import com.hbsisms.feature.payment.PaymentMethod;
import com.hbsisms.feature.payment.PaymentStatus;
import com.hbsisms.feature.system.AppConfigService;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * FEFO hold / release / OUT cho đơn bán. Ledger {@code refType=sales_order}, {@code refId=orderId}.
 */
@Service
public class OrderAllocationService {

    public static final String REF_TYPE = "sales_order";

    private final StockRepository stockRepository;
    private final StockLedgerRepository stockLedgerRepository;
    private final StockService stockService;
    private final LotRepository lotRepository;
    private final SalesOrderRepository salesOrderRepository;
    private final SalesOrderLineRepository salesOrderLineRepository;
    private final AppConfigService appConfigService;
    private final CostingService costingService;
    private final Clock clock;

    public OrderAllocationService(
            StockRepository stockRepository,
            StockLedgerRepository stockLedgerRepository,
            StockService stockService,
            LotRepository lotRepository,
            SalesOrderRepository salesOrderRepository,
            SalesOrderLineRepository salesOrderLineRepository,
            AppConfigService appConfigService,
            CostingService costingService,
            Clock clock) {
        this.stockRepository = stockRepository;
        this.stockLedgerRepository = stockLedgerRepository;
        this.stockService = stockService;
        this.lotRepository = lotRepository;
        this.salesOrderRepository = salesOrderRepository;
        this.salesOrderLineRepository = salesOrderLineRepository;
        this.appConfigService = appConfigService;
        this.costingService = costingService;
        this.clock = clock;
    }

    /**
     * Giữ hàng FEFO theo từng dòng đơn. Mặc định không cho thiếu
     * ({@code allowOutstanding=false}).
     */
    @Transactional
    public int holdForOrder(SalesOrder order, Long actorId) {
        return holdForOrder(order, actorId, false);
    }

    /**
     * Giữ hàng FEFO theo từng dòng đơn.
     *
     * @param allowOutstanding {@code true} chỉ khi tạo từ yêu cầu đã khả thi — ghi
     *     {@code outstandingQty} cho phần thiếu; {@code false} thì thiếu hàng → nhả hold + 409
     */
    @Transactional
    public int holdForOrder(SalesOrder order, Long actorId, boolean allowOutstanding) {
        Objects.requireNonNull(order.getId(), "order id");
        // Idempotent: đã có HOLD ròng thì không giữ thêm lần nữa.
        Map<HoldKey, Integer> existing = netHeldByLot(order.getId());
        if (!existing.isEmpty()) {
            return existing.values().stream().mapToInt(Integer::intValue).sum();
        }

        LocalDate minExpDate = minExpDate(order, LocalDate.now(clock));
        int totalHeld = 0;
        int totalNeeded = 0;

        for (SalesOrderLine line : order.getLines()) {
            int need = line.getQtyKhay();
            totalNeeded += need;
            int remaining = need;
            List<Stock> candidates =
                    stockRepository.findFefoCandidates(line.getVariant().getId(), minExpDate);
            for (Stock stock : candidates) {
                if (remaining <= 0) {
                    break;
                }
                // Re-read available after prior holds in this tx (clearAutomatically on adjust).
                Stock fresh = stockRepository
                        .findById(stock.getId())
                        .orElse(stock);
                int take = Math.min(remaining, fresh.getQtyAvailable());
                if (take <= 0) {
                    continue;
                }
                try {
                    stockService.hold(StockMutation.of(
                            fresh.getVariant().getId(),
                            fresh.getLot().getId(),
                            fresh.getLocation().getId(),
                            take,
                            REF_TYPE,
                            order.getId(),
                            "Giữ hàng FEFO đơn " + order.getCode(),
                            actorId));
                } catch (ApiException ex) {
                    // Tranh chấp lô cuối — bỏ qua dòng này, thử candidate tiếp.
                    if (ex.getStatus().value() == 409) {
                        continue;
                    }
                    throw ex;
                }
                remaining -= take;
                totalHeld += take;
            }
            line.setOutstandingQty(allowOutstanding ? remaining : 0);
        }

        applyAllocationStatus(order, totalHeld, totalNeeded);

        if (!allowOutstanding && totalHeld < totalNeeded) {
            releaseForOrder(order, actorId, "Không đủ hàng — hủy hold");
            for (SalesOrderLine line : order.getLines()) {
                line.setOutstandingQty(0);
            }
            throw ApiException.conflict(
                    "Không đủ hàng khả dụng để giữ đủ số lượng — không thể xác nhận đơn");
        }

        applyHoldExpiry(order);
        // clearAutomatically trên StockRepository.adjust* làm detach order/lines — bắt buộc save.
        salesOrderRepository.save(order);
        return totalHeld;
    }

    /**
     * Nhả HOLD còn lại theo từng variant (tối đa {@code qtyByVariant}), dùng khi nhận hàng về từ đợt
     * giao thất bại — chưa OUT thì không nhập kho lại.
     *
     * @return số khay đã RELEASE
     */
    @Transactional
    public int releaseHeldForVariants(SalesOrder order, Map<Long, Integer> qtyByVariant, Long actorId, String note) {
        Objects.requireNonNull(order.getId(), "order id");
        if (qtyByVariant == null || qtyByVariant.isEmpty()) {
            return 0;
        }
        Map<Long, Integer> remaining = new LinkedHashMap<>(qtyByVariant);
        Map<HoldKey, Integer> net = netHeldByLot(order.getId());
        int released = 0;
        for (Map.Entry<HoldKey, Integer> entry : net.entrySet()) {
            HoldKey key = entry.getKey();
            Integer want = remaining.get(key.variantId());
            if (want == null || want <= 0) {
                continue;
            }
            int take = Math.min(want, entry.getValue());
            if (take <= 0) {
                continue;
            }
            stockService.release(StockMutation.of(
                    key.variantId(),
                    key.lotId(),
                    key.locationId(),
                    take,
                    REF_TYPE,
                    order.getId(),
                    note != null ? note : "Nhả hold — nhận hàng về đơn " + order.getCode(),
                    actorId));
            remaining.merge(key.variantId(), -take, Integer::sum);
            released += take;
        }
        // adjustQtyHeld clearAutomatically → order/lines detach; phải load lại trước khi đụng lines.
        SalesOrder current = salesOrderRepository
                .findWithDetailsById(order.getId())
                .orElse(order);
        refreshAllocationStatus(current);
        salesOrderRepository.save(current);
        return released;
    }

    /**
     * Bỏ hàng đang HOLD theo variant — trừ giữ, không cộng khả dụng (phiếu trả «Bỏ hàng»).
     *
     * @return số khay đã ghi bỏ
     */
    @Transactional
    public int discardHeldForVariants(SalesOrder order, Map<Long, Integer> qtyByVariant, Long actorId, String note) {
        Objects.requireNonNull(order.getId(), "order id");
        if (qtyByVariant == null || qtyByVariant.isEmpty()) {
            return 0;
        }
        Map<Long, Integer> remaining = new LinkedHashMap<>(qtyByVariant);
        Map<HoldKey, Integer> net = netHeldByLot(order.getId());
        int discarded = 0;
        for (Map.Entry<HoldKey, Integer> entry : net.entrySet()) {
            HoldKey key = entry.getKey();
            Integer want = remaining.get(key.variantId());
            if (want == null || want <= 0) {
                continue;
            }
            int take = Math.min(want, entry.getValue());
            if (take <= 0) {
                continue;
            }
            stockService.writeOffHeld(StockMutation.of(
                    key.variantId(),
                    key.lotId(),
                    key.locationId(),
                    take,
                    REF_TYPE,
                    order.getId(),
                    note != null ? note : "Bỏ hàng đang giữ — đơn " + order.getCode(),
                    actorId));
            remaining.merge(key.variantId(), -take, Integer::sum);
            discarded += take;
        }
        SalesOrder current = salesOrderRepository
                .findWithDetailsById(order.getId())
                .orElse(order);
        refreshAllocationStatus(current);
        salesOrderRepository.save(current);
        return discarded;
    }

    /** Giải phóng toàn bộ HOLD còn lại của đơn (hủy / hết hạn). */
    @Transactional
    public int releaseForOrder(SalesOrder order, Long actorId, String note) {
        Objects.requireNonNull(order.getId(), "order id");
        Map<HoldKey, Integer> net = netHeldByLot(order.getId());
        int released = 0;
        for (Map.Entry<HoldKey, Integer> entry : net.entrySet()) {
            int qty = entry.getValue();
            if (qty <= 0) {
                continue;
            }
            HoldKey key = entry.getKey();
            stockService.release(StockMutation.of(
                    key.variantId(),
                    key.lotId(),
                    key.locationId(),
                    qty,
                    REF_TYPE,
                    order.getId(),
                    note != null ? note : "Giải phóng hold đơn " + order.getCode(),
                    actorId));
            released += qty;
        }
        SalesOrder current = salesOrderRepository
                .findWithDetailsById(order.getId())
                .orElse(order);
        for (SalesOrderLine line : current.getLines()) {
            line.setOutstandingQty(line.getQtyKhay());
        }
        current.setAllocationStatus(AllocationStatus.NONE);
        current.setHoldExpiresAt(null);
        salesOrderRepository.save(current);
        return released;
    }

    /**
     * Lô đang giữ có HSD dưới {@code baseDate + online_min_shelf_life_days} thì nhả và giữ lại theo FEFO
     * trên lô đạt chuẩn (mọi kênh bán).
     *
     * <p>Khi có đổi lô, các entity đơn đã load bị detach (clearAutomatically) — caller cần load lại.
     *
     * @return số khay còn thiếu sau khi đổi (0 = mọi khay đang giữ đều đạt chuẩn)
     */
    @Transactional
    public int ensureHeldLotsMeetShelfLife(SalesOrder order, LocalDate baseDate, Long actorId) {
        Objects.requireNonNull(order.getId(), "order id");
        int minDays = appConfigService.onlineMinShelfLifeDays();
        LocalDate minExpDate = SalesShelfLifePolicy.minExpDate(baseDate, minDays);
        Map<Long, Integer> releasedByVariant = new LinkedHashMap<>();
        for (Map.Entry<HoldKey, Integer> entry : netHeldByLot(order.getId()).entrySet()) {
            HoldKey key = entry.getKey();
            LocalDate expDate = lotRepository.findById(key.lotId()).map(Lot::getExpDate).orElse(null);
            if (expDate == null || !expDate.isBefore(minExpDate)) {
                continue;
            }
            stockService.release(StockMutation.of(
                    key.variantId(),
                    key.lotId(),
                    key.locationId(),
                    entry.getValue(),
                    REF_TYPE,
                    order.getId(),
                    "Lô không đủ " + minDays + " ngày HSD — đổi lô đơn " + order.getCode(),
                    actorId));
            releasedByVariant.merge(key.variantId(), entry.getValue(), Integer::sum);
        }
        if (releasedByVariant.isEmpty()) {
            return 0;
        }
        int shortage = 0;
        for (Map.Entry<Long, Integer> e : releasedByVariant.entrySet()) {
            int held = holdFefo(
                    order,
                    e.getKey(),
                    e.getValue(),
                    minExpDate,
                    "Đổi lô đủ " + minDays + " ngày HSD đơn " + order.getCode(),
                    actorId);
            shortage += e.getValue() - held;
        }
        SalesOrder current = salesOrderRepository
                .findWithDetailsById(order.getId())
                .orElse(order);
        syncOutstandingFromHolds(current);
        salesOrderRepository.save(current);
        return shortage;
    }

    /**
     * Xuất kho OUT đúng lô đã HOLD. Idempotent: gọi lại khi đã OUT hết thì không trừ thêm.
     * Đổi trước các lô không đủ HSD tối thiểu; không đủ lô thay thế → 409.
     *
     * @return số khay OUT lần này (0 nếu đã hoàn tất trước đó)
     */
    @Transactional
    public int issueOutHeldForOrder(SalesOrder order, Long actorId) {
        Objects.requireNonNull(order.getId(), "order id");
        int shortage = ensureHeldLotsMeetShelfLife(order, LocalDate.now(clock), actorId);
        if (shortage > 0) {
            throw ApiException.conflict(shelfLifeShortageMessage(shortage));
        }
        order = salesOrderRepository.findById(order.getId()).orElse(order);
        Map<HoldKey, Integer> net = netHeldByLot(order.getId());
        int issued = 0;
        // variantId → [costSum, qtySum] for weighted-average unitCost snapshot.
        Map<Long, BigDecimal[]> costByVariant = new HashMap<>();
        // BQ trước mọi OUT: issueHeldOut sẽ resync từ lô → ĐG nhảy; vốn đơn phải khớp giá xuất sổ.
        Map<Long, Optional<BigDecimal>> avgBeforeOut = new HashMap<>();
        for (Map.Entry<HoldKey, Integer> entry : net.entrySet()) {
            if (entry.getValue() <= 0) {
                continue;
            }
            Long variantId = entry.getKey().variantId();
            avgBeforeOut.computeIfAbsent(
                    variantId,
                    id -> costingService.currentFinishedAvgUnitCost(id).filter(c -> c.signum() >= 0));
        }
        for (Map.Entry<HoldKey, Integer> entry : net.entrySet()) {
            int qty = entry.getValue();
            if (qty <= 0) {
                continue;
            }
            HoldKey key = entry.getKey();
            // COGS tạm = ĐG BQ chạy lúc xuất (trước resync); fallback giá lô nếu chưa có BQ.
            BigDecimal unitCost = avgBeforeOut
                    .getOrDefault(key.variantId(), Optional.empty())
                    .orElseGet(() -> lotRepository
                            .findById(key.lotId())
                            .map(OrderAllocationService::lotTrayUnitCost)
                            .orElse(BigDecimal.ZERO));
            stockService.issueHeldOut(StockMutation.of(
                    key.variantId(),
                    key.lotId(),
                    key.locationId(),
                    qty,
                    REF_TYPE,
                    order.getId(),
                    "Xuất kho đơn quầy " + order.getCode(),
                    actorId));
            issued += qty;
            BigDecimal[] agg = costByVariant.computeIfAbsent(
                    key.variantId(), id -> new BigDecimal[] {BigDecimal.ZERO, BigDecimal.ZERO});
            agg[0] = agg[0].add(unitCost.multiply(BigDecimal.valueOf(qty)));
            agg[1] = agg[1].add(BigDecimal.valueOf(qty));
        }
        if (issued > 0) {
            snapshotLineUnitCosts(order, costByVariant);
        }
        if (issued > 0 || net.isEmpty()) {
            // Đã bàn giao: clear outstanding phần đã hold; FULL nếu không còn outstanding.
            int outstanding = salesOrderLineRepository.sumOutstandingByOrderId(order.getId());
            order.setAllocationStatus(
                    outstanding > 0 ? AllocationStatus.HELD : AllocationStatus.FULL);
            order.setHoldExpiresAt(null);
            salesOrderRepository.save(order);
        }
        return issued;
    }

    /** Giá / khay lô: vốn chốt nếu có, không thì vốn nhập TP. */
    static BigDecimal lotTrayUnitCost(Lot lot) {
        if (lot.getUnitCostFinal() != null && lot.getUnitCostFinal().signum() >= 0) {
            return lot.getUnitCostFinal();
        }
        if (lot.getUnitCost() != null && lot.getUnitCost().signum() >= 0) {
            return lot.getUnitCost();
        }
        return BigDecimal.ZERO;
    }

    /** Ghi giá vốn / khay tạm (BQ chạy lúc OUT, fallback lô) lên dòng đơn cùng variant. */
    private void snapshotLineUnitCosts(SalesOrder order, Map<Long, BigDecimal[]> costByVariant) {
        SalesOrder detailed = salesOrderRepository.findWithDetailsById(order.getId()).orElse(order);
        for (SalesOrderLine line : detailed.getLines()) {
            BigDecimal[] agg = costByVariant.get(line.getVariant().getId());
            if (agg == null || agg[1].signum() <= 0) {
                continue;
            }
            line.setUnitCost(agg[0].divide(agg[1], 2, RoundingMode.HALF_UP));
        }
        salesOrderRepository.save(detailed);
    }

    /** Job / check: giải phóng hold đơn quá {@code hold_expires_at}. */
    @Transactional
    public int releaseExpiredHolds() {
        Instant now = Instant.now(clock);
        List<SalesOrder> expired = salesOrderRepository.findExpiredHolds(now);
        int count = 0;
        for (SalesOrder order : expired) {
            // Chỉ release khi chưa thu đủ — đơn Paid giữ hold đến lúc xuất.
            if (order.getPaymentStatus() == PaymentStatus.PAID) {
                order.setHoldExpiresAt(null);
                continue;
            }
            SalesOrder detailed = salesOrderRepository
                    .findWithDetailsById(order.getId())
                    .orElse(order);
            releaseForOrder(detailed, null, "Hết hạn giữ hàng (" + appConfigService.paymentHoldMinutes() + " phút)");
            count++;
        }
        return count;
    }

    /**
     * Sau nhập thành phẩm: ưu tiên đơn Paid/Deposited còn outstanding, hold thêm theo FEFO.
     *
     * @return số khay đã hold thêm
     */
    @Transactional
    public int allocateOutstandingAfterReceipt(Long actorId) {
        return allocateOutstandingAfterReceipt(actorId, null);
    }

    /**
     * Như {@link #allocateOutstandingAfterReceipt(Long)}, nhưng ưu tiên {@code preferOrderId}
     * (đơn gắn lệnh SX vừa nhập TP) trước FIFO theo ngày đặt.
     */
    @Transactional
    public int allocateOutstandingAfterReceipt(Long actorId, Long preferOrderId) {
        List<SalesOrderLine> lines = salesOrderLineRepository.findOutstandingPaidLines();
        if (preferOrderId != null && !lines.isEmpty()) {
            lines = lines.stream()
                    .sorted((a, b) -> {
                        boolean ap = preferOrderId.equals(a.getOrder().getId());
                        boolean bp = preferOrderId.equals(b.getOrder().getId());
                        if (ap == bp) {
                            return 0;
                        }
                        return ap ? -1 : 1;
                    })
                    .toList();
        }
        int total = 0;
        Long lastOrderId = null;
        SalesOrder current = null;
        for (SalesOrderLine queried : lines) {
            SalesOrder order = queried.getOrder();
            if (!Objects.equals(lastOrderId, order.getId())) {
                if (current != null) {
                    syncOutstandingFromHolds(current);
                    salesOrderRepository.save(current);
                }
                current = salesOrderRepository
                        .findWithDetailsById(order.getId())
                        .orElse(order);
                lastOrderId = order.getId();
            }
            // Phải sửa dòng trên entity đã load với đơn — không ghi lên bản từ query (sẽ không được save).
            SalesOrderLine managed = findManagedLine(current, queried);
            int need = managed.getOutstandingQty();
            if (need <= 0) {
                continue;
            }
            int held = holdAdditionalForLine(current, managed, need, actorId);
            managed.setOutstandingQty(need - held);
            total += held;
        }
        if (current != null) {
            syncOutstandingFromHolds(current);
            salesOrderRepository.save(current);
        }
        return total;
    }

    /**
     * Lấy lại HOLD trên lô TP nhập từ lệnh SX của đơn này (nếu đơn khác đã giữ nhầm).
     * Đơn bị lấy lại sẽ sync outstanding; nếu đang Chờ tất toán mà thiếu lại → Đang sản xuất.
     *
     * @return số khay đã chuyển về đơn thụ hưởng
     */
    @Transactional
    public int reclaimLotsFromLinkedProduction(SalesOrder beneficiary, Long actorId) {
        Objects.requireNonNull(beneficiary.getId(), "order id");
        syncOutstandingFromHolds(beneficiary);
        int need = beneficiary.getLines().stream().mapToInt(SalesOrderLine::getOutstandingQty).sum();
        if (need <= 0) {
            return 0;
        }
        List<Long> lotIds = stockLedgerRepository.findLotIdsReceivedForSalesOrder(beneficiary.getId());
        if (lotIds == null || lotIds.isEmpty()) {
            return 0;
        }

        Map<String, Integer> donorNet = new LinkedHashMap<>();
        Map<String, HoldKey> keyByToken = new HashMap<>();
        Map<String, Long> orderIdByToken = new HashMap<>();
        for (StockLedger entry : stockLedgerRepository.findSalesOrderEntriesForLots(lotIds)) {
            if (entry.getLot() == null
                    || entry.getLocation() == null
                    || entry.getVariant() == null
                    || entry.getRefId() == null
                    || Objects.equals(entry.getRefId(), beneficiary.getId())) {
                continue;
            }
            HoldKey key = new HoldKey(
                    entry.getVariant().getId(),
                    entry.getLot().getId(),
                    entry.getLocation().getId());
            String token = entry.getRefId() + "|" + key.variantId() + "|" + key.lotId() + "|" + key.locationId();
            keyByToken.put(token, key);
            orderIdByToken.put(token, entry.getRefId());
            int abs = Math.abs(entry.getQtyDelta());
            int delta =
                    switch (entry.getEntryType()) {
                        case HOLD -> abs;
                        case RELEASE, OUT, DAMAGE -> -abs;
                        default -> 0;
                    };
            if (delta != 0) {
                donorNet.merge(token, delta, Integer::sum);
            }
        }

        int reclaimed = 0;
        Map<Long, Integer> releasedByDonor = new HashMap<>();
        for (Map.Entry<String, Integer> e : donorNet.entrySet()) {
            if (need <= 0) {
                break;
            }
            int available = e.getValue() == null ? 0 : e.getValue();
            if (available <= 0) {
                continue;
            }
            int take = Math.min(need, available);
            HoldKey key = keyByToken.get(e.getKey());
            Long donorOrderId = orderIdByToken.get(e.getKey());
            stockService.release(StockMutation.of(
                    key.variantId(),
                    key.lotId(),
                    key.locationId(),
                    take,
                    REF_TYPE,
                    donorOrderId,
                    "Nhả hold — hoàn TP về đơn gắn lệnh SX " + beneficiary.getCode(),
                    actorId));
            stockService.hold(StockMutation.of(
                    key.variantId(),
                    key.lotId(),
                    key.locationId(),
                    take,
                    REF_TYPE,
                    beneficiary.getId(),
                    "Reclaim TP từ lệnh SX gắn đơn " + beneficiary.getCode(),
                    actorId));
            releasedByDonor.merge(donorOrderId, take, Integer::sum);
            need -= take;
            reclaimed += take;
        }

        for (Long donorOrderId : releasedByDonor.keySet()) {
            SalesOrder donor = salesOrderRepository.findWithDetailsById(donorOrderId).orElse(null);
            if (donor == null) {
                continue;
            }
            syncOutstandingFromHolds(donor);
            if (donor.getState() == OrderState.AWAITING_SETTLEMENT
                    && donor.getLines().stream().anyMatch(l -> l.getOutstandingQty() > 0)) {
                donor.setState(OrderState.IN_PRODUCTION);
            }
            salesOrderRepository.save(donor);
        }

        SalesOrder fresh = salesOrderRepository
                .findWithDetailsById(beneficiary.getId())
                .orElse(beneficiary);
        syncOutstandingFromHolds(fresh);
        salesOrderRepository.save(fresh);
        return reclaimed;
    }

    /**
     * Đồng bộ {@code outstandingQty} theo HOLD thật trên ledger (chữa lệch khi hold thành công
     * nhưng outstanding không được save).
     */
    @Transactional
    public void syncOutstandingFromHolds(SalesOrder order) {
        Objects.requireNonNull(order.getId(), "order id");
        Map<Long, Integer> heldByVariant = new HashMap<>();
        for (Map.Entry<HoldKey, Integer> e : netHeldByLot(order.getId()).entrySet()) {
            heldByVariant.merge(e.getKey().variantId(), e.getValue(), Integer::sum);
        }
        for (SalesOrderLine line : order.getLines()) {
            if (line.getVariant() == null) {
                continue;
            }
            long variantId = line.getVariant().getId();
            int pool = heldByVariant.getOrDefault(variantId, 0);
            int cover = Math.min(line.getQtyKhay(), pool);
            line.setOutstandingQty(Math.max(0, line.getQtyKhay() - cover));
            heldByVariant.put(variantId, pool - cover);
        }
        refreshAllocationStatus(order);
    }

    private static SalesOrderLine findManagedLine(SalesOrder current, SalesOrderLine queried) {
        if (current == null || queried == null) {
            return queried;
        }
        if (queried.getId() != null) {
            for (SalesOrderLine line : current.getLines()) {
                if (Objects.equals(line.getId(), queried.getId())) {
                    return line;
                }
            }
        }
        if (queried.getVariant() != null) {
            for (SalesOrderLine line : current.getLines()) {
                if (line.getVariant() != null
                        && Objects.equals(line.getVariant().getId(), queried.getVariant().getId())
                        && line.getOutstandingQty() > 0) {
                    return line;
                }
            }
        }
        return queried;
    }

    private int holdAdditionalForLine(SalesOrder order, SalesOrderLine line, int need, Long actorId) {
        return holdFefo(
                order,
                line.getVariant().getId(),
                need,
                minExpDate(order, LocalDate.now(clock)),
                "Phân bổ sau nhập TP đơn " + order.getCode(),
                actorId);
    }

    /** Giữ tối đa {@code need} khay theo FEFO trên lô có HSD từ {@code minExpDate}; trả số khay giữ được. */
    private int holdFefo(
            SalesOrder order, long variantId, int need, LocalDate minExpDate, String note, Long actorId) {
        int remaining = need;
        int held = 0;
        for (Stock stock : stockRepository.findFefoCandidates(variantId, minExpDate)) {
            if (remaining <= 0) {
                break;
            }
            Stock fresh = stockRepository.findById(stock.getId()).orElse(stock);
            int take = Math.min(remaining, fresh.getQtyAvailable());
            if (take <= 0) {
                continue;
            }
            try {
                stockService.hold(StockMutation.of(
                        fresh.getVariant().getId(),
                        fresh.getLot().getId(),
                        fresh.getLocation().getId(),
                        take,
                        REF_TYPE,
                        order.getId(),
                        note,
                        actorId));
            } catch (ApiException ex) {
                if (ex.getStatus().value() == 409) {
                    continue;
                }
                throw ex;
            }
            remaining -= take;
            held += take;
        }
        return held;
    }

    private LocalDate minExpDate(SalesOrder order, LocalDate baseDate) {
        return SalesShelfLifePolicy.minExpDate(baseDate, appConfigService.onlineMinShelfLifeDays());
    }

    /** Thông báo 409 khi đơn không đủ hàng còn HSD tối thiểu. */
    public String shelfLifeShortageMessage(int shortage) {
        return "Thiếu " + shortage + " khay còn ≥" + appConfigService.onlineMinShelfLifeDays()
                + " ngày HSD — chưa thể giao";
    }

    private void refreshAllocationStatus(SalesOrder order) {
        int outstanding = salesOrderLineRepository.sumOutstandingByOrderId(order.getId());
        int held = netHeldByLot(order.getId()).values().stream().mapToInt(Integer::intValue).sum();
        int needed = order.getLines().stream().mapToInt(SalesOrderLine::getQtyKhay).sum();
        applyAllocationStatus(order, held, needed);
        if (outstanding == 0 && held >= needed) {
            order.setAllocationStatus(AllocationStatus.FULL);
        }
    }

    /** Net HOLD còn hiệu lực theo lô/vị trí (hold − release/out/damage). */
    public Map<HoldKey, Integer> netHeldByLot(long orderId) {
        List<StockLedger> entries =
                stockLedgerRepository.findByRefTypeAndRefIdForAllocation(REF_TYPE, orderId);
        Map<HoldKey, Integer> net = new LinkedHashMap<>();
        for (StockLedger entry : entries) {
            if (entry.getLot() == null || entry.getLocation() == null || entry.getVariant() == null) {
                continue;
            }
            HoldKey key = new HoldKey(
                    entry.getVariant().getId(),
                    entry.getLot().getId(),
                    entry.getLocation().getId());
            int abs = Math.abs(entry.getQtyDelta());
            int delta =
                    switch (entry.getEntryType()) {
                        case HOLD -> abs;
                        case RELEASE, OUT, DAMAGE -> -abs;
                        default -> 0;
                    };
            if (delta == 0) {
                continue;
            }
            net.merge(key, delta, Integer::sum);
        }
        net.entrySet().removeIf(e -> e.getValue() == null || e.getValue() <= 0);
        return net;
    }

    private void applyAllocationStatus(SalesOrder order, int held, int needed) {
        if (held <= 0) {
            order.setAllocationStatus(needed > 0 ? AllocationStatus.INCOMING : AllocationStatus.NONE);
        } else if (held >= needed) {
            order.setAllocationStatus(AllocationStatus.FULL);
        } else {
            order.setAllocationStatus(AllocationStatus.HELD);
        }
    }

    private void applyHoldExpiry(SalesOrder order) {
        // Chưa Paid + đã hold → hết hạn giữ theo app_config.
        boolean unpaid = order.getPaymentStatus() == PaymentStatus.UNPAID
                || order.getPaymentStatus() == PaymentStatus.WAITING;
        if (!unpaid || order.getAllocationStatus() == AllocationStatus.NONE) {
            order.setHoldExpiresAt(null);
            return;
        }
        // Online hoặc đơn Sales thu QR PayOS → cửa sổ ngắn (mặc định 15 phút).
        boolean shortHold = order.getChannel() == SaleChannel.WEB
                || order.getChannel() == SaleChannel.APP
                || order.getPaymentMethod() == PaymentMethod.PAYOS;
        if (shortHold) {
            int minutes = appConfigService.paymentHoldMinutes();
            order.setHoldExpiresAt(Instant.now(clock).plusSeconds(minutes * 60L));
            return;
        }
        // Sales chưa PayOS (quầy TM/CK tay): giữ theo giờ Chủ chốt.
        int hours = appConfigService.salesUnpaidHoldHours();
        order.setHoldExpiresAt(Instant.now(clock).plusSeconds(hours * 3600L));
    }

    public record HoldKey(long variantId, long lotId, long locationId) {}
}
