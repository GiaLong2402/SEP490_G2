package com.hbsisms.feature.costing;

import com.hbsisms.feature.inventory.GoodsReceipt;
import com.hbsisms.feature.inventory.GoodsReceiptLine;
import com.hbsisms.feature.inventory.GoodsReceiptLineRepository;
import com.hbsisms.feature.inventory.Lot;
import com.hbsisms.feature.inventory.LotRepository;
import com.hbsisms.feature.inventory.StockLedger;
import com.hbsisms.feature.inventory.StockLedgerRepository;
import com.hbsisms.feature.production.MaterialIssue;
import com.hbsisms.feature.production.MaterialIssueLine;
import com.hbsisms.feature.production.MaterialIssueLineRepository;
import com.hbsisms.feature.production.ProductionLeftover;
import com.hbsisms.feature.production.ProductionLeftoverRepository;
import com.hbsisms.feature.catalog.PackSizes;
import com.hbsisms.feature.production.ProductionOrder;
import com.hbsisms.feature.production.ProductionOrderRepository;
import com.hbsisms.feature.sales.SalesOrderLine;
import com.hbsisms.feature.sales.SalesOrderLineRepository;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneOffset;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Mentor close-chain: sau finalize balance kỳ — tính lại lệnh (finishedDate trong chu kỳ OH 25→24)
 * → OH kg → TP/lô → vốn đơn → sync WAC chạy. Sổ ĐG mặt hàng vẫn theo tháng lịch.
 */
@Service
public class CostPeriodCloseChainService {

    private static final Logger log = LoggerFactory.getLogger(CostPeriodCloseChainService.class);
    private static final int MONEY = 2;
    private static final int QTY = 4;

    private final ProductionOrderRepository productionOrderRepository;
    private final MaterialIssueLineRepository materialIssueLineRepository;
    private final ProductionLeftoverRepository leftoverRepository;
    private final ProductionOverheadMonthRepository overheadMonthRepository;
    private final GoodsReceiptLineRepository goodsReceiptLineRepository;
    private final LotRepository lotRepository;
    private final StockLedgerRepository stockLedgerRepository;
    private final SalesOrderLineRepository salesOrderLineRepository;
    private final CostRunningWacService runningWacService;

    public CostPeriodCloseChainService(
            ProductionOrderRepository productionOrderRepository,
            MaterialIssueLineRepository materialIssueLineRepository,
            ProductionLeftoverRepository leftoverRepository,
            ProductionOverheadMonthRepository overheadMonthRepository,
            GoodsReceiptLineRepository goodsReceiptLineRepository,
            LotRepository lotRepository,
            StockLedgerRepository stockLedgerRepository,
            SalesOrderLineRepository salesOrderLineRepository,
            CostRunningWacService runningWacService) {
        this.productionOrderRepository = productionOrderRepository;
        this.materialIssueLineRepository = materialIssueLineRepository;
        this.leftoverRepository = leftoverRepository;
        this.overheadMonthRepository = overheadMonthRepository;
        this.goodsReceiptLineRepository = goodsReceiptLineRepository;
        this.lotRepository = lotRepository;
        this.stockLedgerRepository = stockLedgerRepository;
        this.salesOrderLineRepository = salesOrderLineRepository;
        this.runningWacService = runningWacService;
    }

    public record CloseChainStats(int orders, int lots, int salesLines, BigDecimal overheadTotal) {}

    @Transactional
    public CloseChainStats applyAfterFinalize(CostPeriod period, List<CostItemBalance> finalizedRows) {
        YearMonth ym = YearMonth.from(period.getPeriodStart());
        // Cùng cửa sổ túi chi phí SX (chu kỳ chốt 25→24), không dùng tháng lịch 1→EOM.
        LocalDate from = ProductionOverheadService.cycleStart(ym);
        LocalDate to = ProductionOverheadService.cycleEndInclusive(ym);

        Map<Long, BigDecimal> rawRate = new HashMap<>();
        Map<Long, BigDecimal> finishedRate = new HashMap<>();
        for (CostItemBalance row : finalizedRows) {
            if (row.getAvgUnitCost() == null) {
                continue;
            }
            if (row.getItemType() == CostItemType.RAW_MATERIAL) {
                rawRate.put(row.getItemId(), row.getAvgUnitCost());
            } else if (row.getItemType() == CostItemType.FINISHED) {
                finishedRate.put(row.getItemId(), row.getAvgUnitCost());
            }
        }

        List<ProductionOrder> orders =
                productionOrderRepository.findCompletedWithFinishedDateBetween(from, to);
        Map<Long, BigDecimal> kgByOrder = new HashMap<>();
        Map<Long, BigDecimal> materialFinalByOrder = new HashMap<>();

        for (ProductionOrder order : orders) {
            Map<Long, BigDecimal> netKg = netConsumedKg(order);
            BigDecimal totalKg = BigDecimal.ZERO;
            BigDecimal materialFinal = BigDecimal.ZERO;
            for (Map.Entry<Long, BigDecimal> e : netKg.entrySet()) {
                BigDecimal kg = e.getValue();
                if (kg.signum() <= 0) {
                    continue;
                }
                totalKg = totalKg.add(kg);
                BigDecimal rate = rawRate.getOrDefault(e.getKey(), BigDecimal.ZERO);
                materialFinal = materialFinal.add(kg.multiply(rate).setScale(MONEY, RoundingMode.HALF_UP));
            }
            kgByOrder.put(order.getId(), totalKg);
            materialFinalByOrder.put(order.getId(), materialFinal.setScale(MONEY, RoundingMode.HALF_UP));
        }

        BigDecimal ohTotal = monthOverheadTotal(ym.toString());
        BigDecimal sumKg = kgByOrder.values().stream().reduce(BigDecimal.ZERO, BigDecimal::add);
        Map<Long, BigDecimal> ohByOrder = allocateOverhead(kgByOrder, sumKg, ohTotal);

        int lotCount = 0;
        for (ProductionOrder order : orders) {
            BigDecimal mat = materialFinalByOrder.getOrDefault(order.getId(), BigDecimal.ZERO);
            BigDecimal oh = ohByOrder.getOrDefault(order.getId(), BigDecimal.ZERO);
            order.setMaterialCostFinal(mat);
            order.setOverheadAllocated(oh);
            // unitCostFinal lệnh = (NVL + OH) / kg quy đổi — khớp actualQty; lô = × trayKg.
            BigDecimal qtyKg = order.getActualQty();
            BigDecimal unitFinal = null;
            if (qtyKg != null && qtyKg.signum() > 0) {
                unitFinal = mat.add(oh).divide(qtyKg, MONEY, RoundingMode.HALF_UP);
            }
            order.setUnitCostFinal(unitFinal);
            order.setCostClosedPeriodId(period.getId());
            lotCount += applyLotFinals(order, unitFinal);
        }
        productionOrderRepository.saveAll(orders);

        int salesLines = applySalesFinals(from, to, finishedRate, orders);
        syncRunningFromBalances(finalizedRows);

        log.info(
                "Close chain period {} #{}: orders={}, lots={}, salesLines={}, OH={}",
                ym,
                period.getId(),
                orders.size(),
                lotCount,
                salesLines,
                ohTotal);
        return new CloseChainStats(orders.size(), lotCount, salesLines, ohTotal);
    }

    @Transactional
    public void clearForReopen(Long periodId) {
        List<ProductionOrder> orders = productionOrderRepository.findByCostClosedPeriodId(periodId);
        Set<Long> orderIds = new HashSet<>();
        for (ProductionOrder order : orders) {
            orderIds.add(order.getId());
            clearLotFinals(order);
            order.setMaterialCostFinal(null);
            order.setOverheadAllocated(null);
            order.setUnitCostFinal(null);
            order.setCostClosedPeriodId(null);
        }
        productionOrderRepository.saveAll(orders);

        // Xóa final_unit_cost trên dòng đơn gắn OUT trong cửa sổ kỳ — dùng periodStart từ lệnh không có;
        // clear theo variant của lệnh vừa mở lại + dòng đã có final.
        Set<Long> variantIds = new HashSet<>();
        for (ProductionOrder order : orders) {
            if (order.getFinishedVariant() != null) {
                variantIds.add(order.getFinishedVariant().getId());
            }
        }
        if (!variantIds.isEmpty()) {
            List<SalesOrderLine> lines = salesOrderLineRepository.findByVariant_IdInAndFinalUnitCostIsNotNull(variantIds);
            for (SalesOrderLine line : lines) {
                line.setFinalUnitCost(null);
            }
            salesOrderLineRepository.saveAll(lines);
        }
        log.info("Cleared close-chain finals for period #{} ({} orders)", periodId, orderIds.size());
    }

    /** Kg NVL tiêu hao chốt (xuất − dư) của lệnh — dùng UI phân bổ. */
    public BigDecimal consumedKgOf(ProductionOrder order) {
        return netConsumedKg(order).values().stream()
                .reduce(BigDecimal.ZERO, BigDecimal::add)
                .setScale(QTY, RoundingMode.HALF_UP);
    }

    private Map<Long, BigDecimal> netConsumedKg(ProductionOrder order) {
        Map<Long, BigDecimal> issued = new HashMap<>();
        MaterialIssue issue = order.getMaterialIssue();
        if (issue != null) {
            for (MaterialIssueLine line :
                    materialIssueLineRepository.findByMaterialIssue_IdOrderBySortOrderAscIdAsc(issue.getId())) {
                if (line.getQtyIssued() == null || line.getQtyIssued().signum() <= 0) {
                    continue;
                }
                Long mid = line.getRawMaterial().getId();
                issued.merge(mid, line.getQtyIssued(), BigDecimal::add);
            }
        }
        for (ProductionLeftover left : leftoverRepository.findByProductionOrder_IdOrderByIdAsc(order.getId())) {
            if (left.getQty() == null || left.getQty().signum() <= 0) {
                continue;
            }
            Long mid = left.getRawMaterial().getId();
            issued.merge(mid, left.getQty().negate(), BigDecimal::add);
        }
        Map<Long, BigDecimal> net = new HashMap<>();
        for (Map.Entry<Long, BigDecimal> e : issued.entrySet()) {
            BigDecimal v = e.getValue().setScale(QTY, RoundingMode.HALF_UP);
            if (v.signum() > 0) {
                net.put(e.getKey(), v);
            }
        }
        return net;
    }

    private BigDecimal monthOverheadTotal(String yearMonth) {
        Optional<ProductionOverheadMonth> month = overheadMonthRepository.findWithLinesByYearMonth(yearMonth);
        if (month.isEmpty()) {
            return BigDecimal.ZERO.setScale(MONEY, RoundingMode.HALF_UP);
        }
        BigDecimal sum = BigDecimal.ZERO;
        for (ProductionOverheadLine line : month.get().getLines()) {
            if (line.getAmount() != null) {
                sum = sum.add(line.getAmount());
            }
        }
        return sum.setScale(MONEY, RoundingMode.HALF_UP);
    }

    private static Map<Long, BigDecimal> allocateOverhead(
            Map<Long, BigDecimal> kgByOrder, BigDecimal sumKg, BigDecimal ohTotal) {
        Map<Long, BigDecimal> result = new HashMap<>();
        if (ohTotal.signum() <= 0 || sumKg.signum() <= 0 || kgByOrder.isEmpty()) {
            for (Long id : kgByOrder.keySet()) {
                result.put(id, BigDecimal.ZERO.setScale(MONEY, RoundingMode.HALF_UP));
            }
            return result;
        }
        BigDecimal allocated = BigDecimal.ZERO;
        Long maxKgOrderId = kgByOrder.entrySet().stream()
                .max(Comparator.comparing(Map.Entry::getValue))
                .map(Map.Entry::getKey)
                .orElse(null);
        for (Map.Entry<Long, BigDecimal> e : kgByOrder.entrySet()) {
            if (Objects.equals(e.getKey(), maxKgOrderId)) {
                continue;
            }
            BigDecimal share = ohTotal
                    .multiply(e.getValue())
                    .divide(sumKg, MONEY, RoundingMode.HALF_UP);
            result.put(e.getKey(), share);
            allocated = allocated.add(share);
        }
        if (maxKgOrderId != null) {
            result.put(maxKgOrderId, ohTotal.subtract(allocated).setScale(MONEY, RoundingMode.HALF_UP));
        }
        return result;
    }

    /** {@code unitFinalPerKg} × cân nặng khay của từng dòng phiếu → vốn chốt / khay lô. */
    private int applyLotFinals(ProductionOrder order, BigDecimal unitFinalPerKg) {
        if (unitFinalPerKg == null || order.getFinishedReceipt() == null) {
            return 0;
        }
        Long receiptId = order.getFinishedReceipt().getId();
        if (receiptId == null) {
            return 0;
        }
        int n = 0;
        for (GoodsReceiptLine line : goodsReceiptLineRepository.findByReceipt_IdOrderByLineNoAsc(receiptId)) {
            if (line.getLotCode() == null || line.getLotCode().isBlank()) {
                continue;
            }
            Optional<Lot> lot = lotRepository.findByLotCodeIgnoreCase(line.getLotCode());
            if (lot.isEmpty()) {
                continue;
            }
            BigDecimal trayKg = line.getProductVariant() != null
                    ? PackSizes.trayWeightKg(line.getProductVariant())
                    : BigDecimal.ONE;
            if (trayKg == null || trayKg.signum() <= 0) {
                trayKg = BigDecimal.ONE;
            }
            BigDecimal trayFinal = unitFinalPerKg.multiply(trayKg).setScale(MONEY, RoundingMode.HALF_UP);
            lot.get().setUnitCostFinal(trayFinal);
            lotRepository.save(lot.get());
            n++;
        }
        return n;
    }

    private void clearLotFinals(ProductionOrder order) {
        GoodsReceipt receipt = order.getFinishedReceipt();
        if (receipt == null || receipt.getId() == null) {
            return;
        }
        for (GoodsReceiptLine line : goodsReceiptLineRepository.findByReceipt_IdOrderByLineNoAsc(receipt.getId())) {
            if (line.getLotCode() == null) {
                continue;
            }
            lotRepository.findByLotCodeIgnoreCase(line.getLotCode()).ifPresent(lot -> {
                lot.setUnitCostFinal(null);
                lotRepository.save(lot);
            });
        }
    }

    private int applySalesFinals(
            LocalDate from, LocalDate to, Map<Long, BigDecimal> finishedRate, List<ProductionOrder> orders) {
        Instant fromInst = from.atStartOfDay(ZoneOffset.UTC).toInstant();
        Instant toExclusive = to.plusDays(1).atStartOfDay(ZoneOffset.UTC).toInstant();
        List<StockLedger> outs = stockLedgerRepository.findSalesOutBetween(fromInst, toExclusive);
        Set<Long> orderIds = new HashSet<>();
        for (StockLedger e : outs) {
            if (e.getRefId() != null) {
                orderIds.add(e.getRefId());
            }
        }
        if (orderIds.isEmpty()) {
            return 0;
        }
        // ĐG chốt / khay theo variant: từ lô phiếu TP (đã × trayKg); fallback ĐG sổ kỳ.
        Map<Long, BigDecimal> variantFinal = new HashMap<>(finishedRate);
        for (ProductionOrder order : orders) {
            if (order.getUnitCostFinal() == null || order.getFinishedReceipt() == null) {
                continue;
            }
            BigDecimal perKg = order.getUnitCostFinal();
            Long receiptId = order.getFinishedReceipt().getId();
            if (receiptId == null) {
                continue;
            }
            for (GoodsReceiptLine line : goodsReceiptLineRepository.findByReceipt_IdOrderByLineNoAsc(receiptId)) {
                if (line.getProductVariant() == null) {
                    continue;
                }
                BigDecimal trayKg = PackSizes.trayWeightKg(line.getProductVariant());
                if (trayKg == null || trayKg.signum() <= 0) {
                    trayKg = BigDecimal.ONE;
                }
                variantFinal.put(
                        line.getProductVariant().getId(),
                        perKg.multiply(trayKg).setScale(MONEY, RoundingMode.HALF_UP));
            }
            if (order.getFinishedVariant() != null) {
                BigDecimal trayKg = PackSizes.trayWeightKg(order.getFinishedVariant());
                if (trayKg == null || trayKg.signum() <= 0) {
                    trayKg = BigDecimal.ONE;
                }
                variantFinal.putIfAbsent(
                        order.getFinishedVariant().getId(),
                        perKg.multiply(trayKg).setScale(MONEY, RoundingMode.HALF_UP));
            }
        }
        List<SalesOrderLine> lines = salesOrderLineRepository.findByOrder_IdIn(orderIds);
        int n = 0;
        for (SalesOrderLine line : lines) {
            if (line.getUnitCost() == null) {
                continue;
            }
            Long vid = line.getVariant().getId();
            BigDecimal fin = variantFinal.get(vid);
            if (fin == null) {
                fin = line.getUnitCost();
            }
            line.setFinalUnitCost(fin);
            n++;
        }
        salesOrderLineRepository.saveAll(lines);
        return n;
    }

    private void syncRunningFromBalances(List<CostItemBalance> rows) {
        for (CostItemBalance row : rows) {
            runningWacService.replaceSnapshot(
                    row.getItemType(),
                    row.getItemId(),
                    row.getClosingQty(),
                    row.getClosingValue(),
                    row.getAvgUnitCost());
        }
    }
}
