package com.hbsisms.feature.catalog;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * Best-effort: thêm {@code volume_tier.unit_price} khi ddl-auto=validate / khi Hibernate
 * không thêm được NOT NULL vì bảng đã có dòng.
 */
@Component
@Order(41)
public class VolumeTierSchemaRunner implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(VolumeTierSchemaRunner.class);

    private static final String SCHEMA = "hbsisms";
    private static final String T = "\"" + SCHEMA + "\".";

    private final JdbcTemplate jdbc;

    public VolumeTierSchemaRunner(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public void run(ApplicationArguments args) {
        try {
            var cols = jdbc.queryForList(
                    """
                    select 1
                    from information_schema.columns
                    where table_schema = ? and table_name = 'volume_tier' and column_name = 'unit_price'
                    """,
                    SCHEMA);
            if (cols.isEmpty()) {
                jdbc.execute("alter table " + T + "volume_tier add column unit_price numeric(14,2)");
                log.info("Added {}.volume_tier.unit_price", SCHEMA);
            }
            jdbc.execute(
                    "update " + T + "volume_tier vt set unit_price = coalesce(vt.unit_price, v.list_price, 0) "
                            + "from " + T + "product_variant v where v.id = vt.variant_id and vt.unit_price is null");
            jdbc.execute("alter table " + T + "volume_tier alter column unit_price set default 0");
            jdbc.execute("alter table " + T + "volume_tier alter column unit_price set not null");
            log.info("Ensured {}.volume_tier.unit_price not null", SCHEMA);
        } catch (Exception ex) {
            log.warn("Could not ensure volume_tier.unit_price: {}", ex.getMessage());
        }
    }
}
