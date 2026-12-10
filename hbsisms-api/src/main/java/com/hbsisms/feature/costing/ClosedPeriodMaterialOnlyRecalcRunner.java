package com.hbsisms.feature.costing;

import com.hbsisms.feature.production.ProductionOrderRepository;
import java.math.BigDecimal;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * One-shot khi startup: kỳ CLOSED còn {@code overhead_allocated > 0} → tính lại chuỗi chốt
 * chỉ NVL (OH không chia lệnh). An toàn chạy lại — không còn OH trên lệnh thì bỏ qua.
 */
@Component
@Order(96)
public class ClosedPeriodMaterialOnlyRecalcRunner implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(ClosedPeriodMaterialOnlyRecalcRunner.class);

    private final CostPeriodRepository periodRepository;
    private final CostItemBalanceRepository balanceRepository;
    private final ProductionOrderRepository productionOrderRepository;
    private final CostPeriodCloseChainService closeChainService;

    public ClosedPeriodMaterialOnlyRecalcRunner(
            CostPeriodRepository periodRepository,
            CostItemBalanceRepository balanceRepository,
            ProductionOrderRepository productionOrderRepository,
            CostPeriodCloseChainService closeChainService) {
        this.periodRepository = periodRepository;
        this.balanceRepository = balanceRepository;
        this.productionOrderRepository = productionOrderRepository;
        this.closeChainService = closeChainService;
    }

    @Override
    @Transactional
    public void run(ApplicationArguments args) {
        List<CostPeriod> closed = periodRepository.findAllByStatusOrderByPeriodStartAsc(CostPeriodStatus.CLOSED);
        if (closed.isEmpty()) {
            return;
        }
        int recalced = 0;
        for (CostPeriod period : closed) {
            boolean hasOh = productionOrderRepository.findByCostClosedPeriodId(period.getId()).stream()
                    .anyMatch(o -> o.getOverheadAllocated() != null
                            && o.getOverheadAllocated().compareTo(BigDecimal.ZERO) > 0);
            if (!hasOh) {
                continue;
            }
            List<CostItemBalance> rows =
                    balanceRepository.findByPeriod_IdOrderByItemTypeAscItemIdAsc(period.getId());
            CostPeriodCloseChainService.CloseChainStats stats = closeChainService.applyAfterFinalize(period, rows);
            recalced++;
            log.warn(
                    "RECALC closed period {} #{} material-only: orders={}, lots={}, salesLines={}",
                    period.getPeriodStart(),
                    period.getId(),
                    stats.orders(),
                    stats.lots(),
                    stats.salesLines());
        }
        if (recalced > 0) {
            log.warn(
                    "RECALC closed periods (strip OH from unit finals): {} kỳ — OH chỉ còn trừ lãi ròng trên báo cáo.",
                    recalced);
        }
    }
}
