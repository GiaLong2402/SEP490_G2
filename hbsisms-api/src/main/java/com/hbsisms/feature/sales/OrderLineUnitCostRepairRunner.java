package com.hbsisms.feature.sales;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * One-shot: sửa {@code sales_order_line.unit_cost} (và lot nếu lệch) khi data demo/sai
 * làm lãi gộp âm (COGS ≫ doanh thu).
 *
 * Bật tạm: {@code app.repair.order-unit-cost=true} hoặc {@code REPAIR_ORDER_UNIT_COST=true} rồi
 * restart API một lần; tắt lại sau khi log báo đã sửa.
 */
@Component
@Order(95)
@ConditionalOnProperty(name = "app.repair.order-unit-cost", havingValue = "true")
public class OrderLineUnitCostRepairRunner implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(OrderLineUnitCostRepairRunner.class);

    private final JdbcTemplate jdbc;

    public OrderLineUnitCostRepairRunner(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public void run(ApplicationArguments args) {
        Integer badLines = jdbc.queryForObject(
                """
                select count(*)::int
                from hbsisms.sales_order_line l
                join hbsisms.sales_order o on o.id = l.order_id
                where o.state = 'COMPLETED'
                  and l.unit_price is not null and l.unit_price > 0
                  and (l.unit_cost is null or l.unit_cost > l.unit_price)
                """,
                Integer.class);
        int lineUpdated = jdbc.update(
                """
                update hbsisms.sales_order_line l
                set unit_cost = round(l.unit_price * 0.70, 2)
                from hbsisms.sales_order o
                where o.id = l.order_id
                  and o.state = 'COMPLETED'
                  and l.unit_price is not null and l.unit_price > 0
                  and (l.unit_cost is null or l.unit_cost > l.unit_price)
                """);
        int lotUpdated = jdbc.update(
                """
                update hbsisms.lot lo
                set unit_cost = round(v.list_price * 0.70, 2)
                from hbsisms.product_variant v
                where v.id = lo.variant_id
                  and lo.unit_cost is not null
                  and v.list_price is not null and v.list_price > 0
                  and lo.unit_cost > v.list_price
                """);
        log.warn(
                "REPAIR order-unit-cost: badLinesBefore={}, linesUpdated={}, lotsUpdated={}",
                badLines,
                lineUpdated,
                lotUpdated);
        log.warn("Tắt app.repair.order-unit-cost / REPAIR_ORDER_UNIT_COST sau khi sửa xong.");
    }
}
