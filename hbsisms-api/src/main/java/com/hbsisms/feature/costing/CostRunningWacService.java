package com.hbsisms.feature.costing;

import com.hbsisms.feature.inventory.RawMaterialLot;
import com.hbsisms.feature.inventory.RawMaterialLotRepository;
import com.hbsisms.feature.inventory.Stock;
import com.hbsisms.feature.inventory.StockRepository;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * WAC liên hoàn (NVL + TP) lưu trên {@link CostRunningBalance} — không phụ thuộc kỳ OPEN.
 */
@Service
public class CostRunningWacService {

    private static final Logger log = LoggerFactory.getLogger(CostRunningWacService.class);
    private static final int MONEY_SCALE = 2;

    private final CostRunningBalanceRepository runningRepository;
    private final CostPeriodRepository periodRepository;
    private final CostItemBalanceRepository balanceRepository;
    private final RawMaterialLotRepository rawMaterialLotRepository;
    private final StockRepository stockRepository;
    private final CostMovementRepository movementRepository;

    public CostRunningWacService(
            CostRunningBalanceRepository runningRepository,
            CostPeriodRepository periodRepository,
            CostItemBalanceRepository balanceRepository,
            RawMaterialLotRepository rawMaterialLotRepository,
            StockRepository stockRepository,
            CostMovementRepository movementRepository) {
        this.runningRepository = runningRepository;
        this.periodRepository = periodRepository;
        this.balanceRepository = balanceRepository;
        this.rawMaterialLotRepository = rawMaterialLotRepository;
        this.stockRepository = stockRepository;
        this.movementRepository = movementRepository;
    }

    public Optional<BigDecimal> currentAvgUnitCost(CostItemType itemType, Long itemId) {
        if (itemId == null) {
            return Optional.empty();
        }
        return runningRepository
                .findByItemTypeAndItemId(itemType, itemId)
                .map(CostRunningBalance::getAvgUnitCost)
                .filter(c -> c != null && c.signum() > 0);
    }

    /** Số dư chạy hiện tại (sau apply trong cùng transaction). */
    public Optional<CostRunningBalance> findBalance(CostItemType itemType, Long itemId) {
        if (itemId == null) {
            return Optional.empty();
        }
        return runningRepository.findByItemTypeAndItemId(itemType, itemId);
    }

    /** Đồng bộ WAC chạy = số đóng kỳ (sau khóa sổ). */
    @Transactional
    public void replaceSnapshot(
            CostItemType itemType, Long itemId, BigDecimal qty, BigDecimal value, BigDecimal avgUnitCost) {
        if (itemId == null) {
            return;
        }
        CostRunningBalance row = getOrCreateForUpdate(itemType, itemId);
        BigDecimal q = qty == null ? BigDecimal.ZERO : qty;
        BigDecimal v = value == null ? BigDecimal.ZERO : value;
        if (q.signum() < 0) {
            q = BigDecimal.ZERO;
        }
        if (v.signum() < 0) {
            v = BigDecimal.ZERO;
        }
        row.setQtyOnHand(q.setScale(3, RoundingMode.HALF_UP));
        row.setInventoryValue(v.setScale(MONEY_SCALE, RoundingMode.HALF_UP));
        if (q.signum() <= 0) {
            row.setAvgUnitCost(null);
        } else if (avgUnitCost != null) {
            row.setAvgUnitCost(avgUnitCost.setScale(MONEY_SCALE, RoundingMode.HALF_UP));
        } else {
            row.setAvgUnitCost(v.divide(q, MONEY_SCALE, RoundingMode.HALF_UP));
        }
        row.setUpdatedAt(java.time.Instant.now());
        runningRepository.save(row);
        alignLatestMovement(row);
    }

    /** Dòng sổ mới nhất phải khớp ĐG hiện hành sau khi căn theo tồn lô. */
    private void alignLatestMovement(CostRunningBalance row) {
        movementRepository
                .findFirstByItemTypeAndItemIdOrderByMovedAtDescIdDesc(row.getItemType(), row.getItemId())
                .ifPresent(mov -> {
                    mov.setAvgAfter(row.getAvgUnitCost());
                    mov.setQtyAfter(row.getQtyOnHand());
                    mov.setValueAfter(row.getInventoryValue());
                    movementRepository.save(mov);
                });
    }

    public List<CostRunningBalance> listWithStock() {
        return runningRepository.findAllByOrderByItemTypeAscItemIdAsc().stream()
                .filter(r -> r.getQtyOnHand().signum() > 0 || r.getInventoryValue().signum() > 0)
                .toList();
    }

    @Transactional
    public void applyInbound(CostItemType itemType, Long itemId, BigDecimal qty, BigDecimal unitPrice) {
        if (itemId == null || qty == null || qty.signum() <= 0) {
            return;
        }
        CostRunningBalance row = getOrCreateForUpdate(itemType, itemId);
        row.applyInbound(qty, unitPrice);
        runningRepository.save(row);
    }

    /**
     * Trừ tồn theo ĐG WAC hiện hành. Trả về đơn giá dùng (để mirror sổ kỳ).
     */
    @Transactional
    public BigDecimal applyOutbound(CostItemType itemType, Long itemId, BigDecimal qty) {
        if (itemId == null || qty == null || qty.signum() <= 0) {
            return BigDecimal.ZERO.setScale(MONEY_SCALE, RoundingMode.HALF_UP);
        }
        CostRunningBalance row = getOrCreateForUpdate(itemType, itemId);
        BigDecimal unit = row.applyOutbound(qty);
        runningRepository.save(row);
        return unit;
    }

    /** Chỉ tạo nếu chưa có — dùng bootstrap / seed kỳ / migrate lúc đọc. */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void ensurePresent(CostItemType itemType, Long itemId, BigDecimal qty, BigDecimal value) {
        if (itemId == null) {
            return;
        }
        if (runningRepository.findByItemTypeAndItemId(itemType, itemId).isPresent()) {
            return;
        }
        CostRunningBalance row = CostRunningBalance.of(itemType, itemId, qty, value);
        runningRepository.save(row);
    }

    /** ĐG vốn TP chạy = Σ (khả dụng+giữ) × giá lô (chốt ưu tiên) của đúng variant. */
    @Transactional
    public void resyncFinishedVariantFromLots(Long variantId) {
        if (variantId == null) {
            return;
        }
        QtyValue qv = finishedQtyValueForVariant(variantId);
        replaceSnapshot(CostItemType.FINISHED, variantId, qv.qty(), qv.value(), null);
    }

    /** ĐG vốn NVL chạy = Σ lô còn hạn × giá nhập (bỏ lô hết hạn còn kg). */
    @Transactional
    public void resyncRawMaterialFromLots(Long rawMaterialId) {
        if (rawMaterialId == null) {
            return;
        }
        QtyValue qv = aggregateRawFromLots().getOrDefault(rawMaterialId, new QtyValue(BigDecimal.ZERO, BigDecimal.ZERO));
        replaceSnapshot(CostItemType.RAW_MATERIAL, rawMaterialId, qv.qty(), qv.value(), null);
    }

    /**
     * Đồng bộ toàn bộ WAC chạy với tồn lô (NVL + TP). Nguồn sự thật cho ĐG hiện hành trên UI / kỳ.
     *
     * @return số dòng running đã replace
     */
    @Transactional
    public int resyncFromPhysicalLots() {
        Map<Long, QtyValue> raw = aggregateRawFromLots();
        Map<Long, QtyValue> finished = aggregateFinishedFromLots();

        int updated = 0;
        for (Map.Entry<Long, QtyValue> e : raw.entrySet()) {
            replaceSnapshot(
                    CostItemType.RAW_MATERIAL,
                    e.getKey(),
                    e.getValue().qty(),
                    e.getValue().value(),
                    null);
            updated++;
        }
        for (Map.Entry<Long, QtyValue> e : finished.entrySet()) {
            replaceSnapshot(
                    CostItemType.FINISHED,
                    e.getKey(),
                    e.getValue().qty(),
                    e.getValue().value(),
                    null);
            updated++;
        }

        for (CostRunningBalance row : runningRepository.findAllByOrderByItemTypeAscItemIdAsc()) {
            boolean hasPhysical = row.getItemType() == CostItemType.RAW_MATERIAL
                    ? raw.containsKey(row.getItemId())
                    : finished.containsKey(row.getItemId());
            if (hasPhysical) {
                continue;
            }
            if (row.getQtyOnHand().signum() == 0 && row.getInventoryValue().signum() == 0) {
                continue;
            }
            replaceSnapshot(row.getItemType(), row.getItemId(), BigDecimal.ZERO, BigDecimal.ZERO, null);
            updated++;
        }
        return updated;
    }

    private Map<Long, QtyValue> aggregateRawFromLots() {
        Map<Long, QtyValue> raw = new HashMap<>();
        LocalDate today = LocalDate.now(ZoneId.of("Asia/Ho_Chi_Minh"));
        for (RawMaterialLot lot : rawMaterialLotRepository.findAllUsableRemaining(today)) {
            if (lot.getQtyRemaining() == null || lot.getQtyRemaining().signum() <= 0) {
                continue;
            }
            BigDecimal price = lot.getUnitPrice() == null ? BigDecimal.ZERO : lot.getUnitPrice();
            BigDecimal value = lot.getQtyRemaining().multiply(price).setScale(2, RoundingMode.HALF_UP);
            raw.merge(
                    lot.getRawMaterial().getId(),
                    new QtyValue(lot.getQtyRemaining(), value),
                    QtyValue::add);
        }
        return raw;
    }

    private Map<Long, QtyValue> aggregateFinishedFromLots() {
        Map<Long, QtyValue> finished = new HashMap<>();
        for (Stock stock : stockRepository.findAllWithDetails()) {
            int qty = stock.getQtyAvailable() + stock.getQtyHeld();
            if (qty <= 0 || stock.getLot() == null || stock.getVariant() == null) {
                continue;
            }
            BigDecimal unitCost = finishedLotUnitCost(stock.getLot());
            BigDecimal q = BigDecimal.valueOf(qty);
            BigDecimal value = q.multiply(unitCost).setScale(2, RoundingMode.HALF_UP);
            finished.merge(stock.getVariant().getId(), new QtyValue(q, value), QtyValue::add);
        }
        return finished;
    }

    private QtyValue finishedQtyValueForVariant(Long variantId) {
        BigDecimal qty = BigDecimal.ZERO;
        BigDecimal value = BigDecimal.ZERO;
        for (Stock stock : stockRepository.findAllWithDetails()) {
            if (stock.getVariant() == null || !variantId.equals(stock.getVariant().getId())) {
                continue;
            }
            int q = stock.getQtyAvailable() + stock.getQtyHeld();
            if (q <= 0 || stock.getLot() == null) {
                continue;
            }
            BigDecimal unit = finishedLotUnitCost(stock.getLot());
            BigDecimal bq = BigDecimal.valueOf(q);
            qty = qty.add(bq);
            value = value.add(bq.multiply(unit).setScale(2, RoundingMode.HALF_UP));
        }
        return new QtyValue(qty, value);
    }

    private static BigDecimal finishedLotUnitCost(com.hbsisms.feature.inventory.Lot lot) {
        if (lot.getUnitCostFinal() != null) {
            return lot.getUnitCostFinal();
        }
        return lot.getUnitCost() == null ? BigDecimal.ZERO : lot.getUnitCost();
    }

    /**
     * Bootstrap lần đầu: OPEN → CLOSED mới nhất → snapshot lô vật lý.
     * Chỉ insert item chưa có dòng running.
     */
    @Transactional
    public int bootstrapMissing() {
        int created = 0;
        Optional<CostPeriod> open = periodRepository.findByStatus(CostPeriodStatus.OPEN);
        if (open.isPresent()) {
            created += seedFromPeriodBalances(open.get().getId());
        }
        if (created == 0) {
            Optional<CostPeriod> closed =
                    periodRepository.findFirstByStatusOrderByPeriodStartDesc(CostPeriodStatus.CLOSED);
            if (closed.isPresent()) {
                created += seedFromPeriodBalances(closed.get().getId());
            }
        }
        created += seedFromPhysicalSnapshot();
        if (created > 0) {
            log.info("Bootstrapped {} cost_running_balance row(s)", created);
        }
        return created;
    }

    private int seedFromPeriodBalances(Long periodId) {
        int created = 0;
        for (CostItemBalance bal :
                balanceRepository.findByPeriod_IdOrderByItemTypeAscItemIdAsc(periodId)) {
            BigDecimal qty = bal.getClosingQty() != null ? bal.getClosingQty() : BigDecimal.ZERO;
            BigDecimal value = bal.getClosingValue() != null ? bal.getClosingValue() : BigDecimal.ZERO;
            if (qty.signum() == 0 && value.signum() == 0) {
                continue;
            }
            if (runningRepository.findByItemTypeAndItemId(bal.getItemType(), bal.getItemId()).isEmpty()) {
                CostRunningBalance row =
                        CostRunningBalance.of(bal.getItemType(), bal.getItemId(), qty, value);
                if (bal.getAvgUnitCost() != null && row.getAvgUnitCost() == null) {
                    row.setAvgUnitCost(bal.getAvgUnitCost());
                }
                runningRepository.save(row);
                created++;
            }
        }
        return created;
    }

    private int seedFromPhysicalSnapshot() {
        int created = 0;
        Map<Long, QtyValue> raw = aggregateRawFromLots();
        for (Map.Entry<Long, QtyValue> e : raw.entrySet()) {
            if (runningRepository
                    .findByItemTypeAndItemId(CostItemType.RAW_MATERIAL, e.getKey())
                    .isEmpty()) {
                runningRepository.save(CostRunningBalance.of(
                        CostItemType.RAW_MATERIAL, e.getKey(), e.getValue().qty(), e.getValue().value()));
                created++;
            }
        }

        Map<Long, QtyValue> finished = new HashMap<>();
        for (Stock stock : stockRepository.findAllWithDetails()) {
            int qty = stock.getQtyAvailable() + stock.getQtyHeld();
            if (qty <= 0 || stock.getLot() == null || stock.getVariant() == null) {
                continue;
            }
            BigDecimal unitCost = finishedLotUnitCost(stock.getLot());
            BigDecimal q = BigDecimal.valueOf(qty);
            BigDecimal value = q.multiply(unitCost).setScale(2, RoundingMode.HALF_UP);
            finished.merge(stock.getVariant().getId(), new QtyValue(q, value), QtyValue::add);
        }
        for (Map.Entry<Long, QtyValue> e : finished.entrySet()) {
            if (runningRepository
                    .findByItemTypeAndItemId(CostItemType.FINISHED, e.getKey())
                    .isEmpty()) {
                runningRepository.save(CostRunningBalance.of(
                        CostItemType.FINISHED, e.getKey(), e.getValue().qty(), e.getValue().value()));
                created++;
            }
        }
        return created;
    }

    private CostRunningBalance getOrCreateForUpdate(CostItemType type, Long itemId) {
        Optional<CostRunningBalance> existing = runningRepository.findForUpdate(type, itemId);
        if (existing.isPresent()) {
            return existing.get();
        }
        CostRunningBalance created = CostRunningBalance.empty(type, itemId);
        runningRepository.saveAndFlush(created);
        return runningRepository.findForUpdate(type, itemId).orElse(created);
    }

    private record QtyValue(BigDecimal qty, BigDecimal value) {
        QtyValue add(QtyValue other) {
            return new QtyValue(qty.add(other.qty), value.add(other.value));
        }
    }
}
