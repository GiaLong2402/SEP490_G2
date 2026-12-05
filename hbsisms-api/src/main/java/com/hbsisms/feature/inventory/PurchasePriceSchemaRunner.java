package com.hbsisms.feature.inventory;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/** Bảng giá mua NVL theo ngày hiệu lực (hội đồng mức 2). */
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
        ensurePurchasePriceHistoryTable();
    }

    private void ensurePurchasePriceHistoryTable() {
        try {
            jdbc.execute(
                    "create table if not exists "
                            + T
                            + "purchase_price_history ("
                            + "id bigserial primary key, "
                            + "raw_material_id bigint not null references "
                            + T
                            + "raw_material(id) on delete cascade, "
                            + "unit_price numeric(14,2) not null, "
                            + "effective_from date not null, "
                            + "effective_to date, "
                            + "note varchar(500), "
                            + "created_by_user_id bigint, "
                            + "created_at timestamptz not null default now()"
                            + ")");
            jdbc.execute(
                    "create index if not exists idx_pph_raw_from on "
                            + T
                            + "purchase_price_history (raw_material_id, effective_from)");
            jdbc.execute(
                    "create index if not exists idx_pph_raw_open on "
                            + T
                            + "purchase_price_history (raw_material_id, effective_to)");
            log.info("Ensured {}.purchase_price_history", "hbsisms");
        } catch (Exception ex) {
            log.warn("Could not ensure {}.purchase_price_history: {}", "hbsisms", ex.getMessage());
        }
    }
}
