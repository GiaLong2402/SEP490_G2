package com.hbsisms.feature.inventory;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * Gỡ bảng giá mua theo hiệu lực (đã bỏ feature áp giá / revalue WAC).
 * Giá vốn NVL chỉ còn từ phiếu nhập → sổ WAC.
 */
@Component
@Order(49)
public class PurchasePriceSchemaRunner implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(PurchasePriceSchemaRunner.class);
    private static final String T = "\"hbsisms\".";

    private final JdbcTemplate jdbc;

    public PurchasePriceSchemaRunner(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public void run(ApplicationArguments args) {
        try {
            jdbc.execute("drop table if exists " + T + "purchase_price_history cascade");
            log.info("Dropped {}.purchase_price_history (feature removed)", "hbsisms");
        } catch (Exception ex) {
            log.warn("Could not drop {}.purchase_price_history: {}", "hbsisms", ex.getMessage());
        }
    }
}
