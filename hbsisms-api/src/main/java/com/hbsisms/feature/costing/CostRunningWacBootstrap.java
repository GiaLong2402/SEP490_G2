package com.hbsisms.feature.costing;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * Sau DDL: seed dòng WAC thiếu, rồi luôn căn ĐG chạy = tồn lô; kéo unit_cost đơn chưa chốt
 * về ĐG lô-based nếu đang cao lệch (một lần khi boot — không cần bật/tắt env).
 */
@Component
@Order(47)
public class CostRunningWacBootstrap implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(CostRunningWacBootstrap.class);

    private final CostRunningWacService runningWacService;
    private final JdbcTemplate jdbc;

    public CostRunningWacBootstrap(CostRunningWacService runningWacService, JdbcTemplate jdbc) {
        this.runningWacService = runningWacService;
        this.jdbc = jdbc;
    }

    @Override
    public void run(ApplicationArguments args) {
        try {
            int seeded = runningWacService.bootstrapMissing();
            int synced = runningWacService.resyncFromPhysicalLots();
            int lines = jdbc.update(
                    """
                    update hbsisms.sales_order_line l
                    set unit_cost = r.avg_unit_cost
                    from hbsisms.cost_running_balance r
                    where r.item_type = 'FINISHED'
                      and r.item_id = l.variant_id
                      and l.final_unit_cost is null
                      and l.unit_cost is not null
                      and r.avg_unit_cost is not null
                      and r.avg_unit_cost > 0
                      and l.unit_cost > r.avg_unit_cost * 1.05
                    """);
            log.info(
                    "cost_running_balance: seeded={}, syncedFromLots={}, salesUnitCostAligned={}",
                    seeded,
                    synced,
                    lines);
        } catch (Exception ex) {
            log.warn("cost_running_balance bootstrap/sync skipped: {}", ex.getMessage());
        }
    }
}