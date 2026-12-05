package com.hbsisms.feature.catalog;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * Migrate {@code volume_tier} from absolute {@code unit_price} to {@code discount_percent}.
 *
 * <p>Chỉ xóa hàng legacy (chưa có {@code discount_percent}). Không wipe bậc % đã cấu hình
 * khi cột {@code unit_price} còn sót / Hibernate tạo lại.
 */
@Component
@Order(48)
public class VolumeTierPercentSchemaRunner implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(VolumeTierPercentSchemaRunner.class);
    private static final String T = "\"hbsisms\".";

    private final JdbcTemplate jdbc;

    public VolumeTierPercentSchemaRunner(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public void run(ApplicationArguments args) {
        try {
            boolean hasUnitPrice = columnExists("volume_tier", "unit_price");
            boolean hasDiscount = columnExists("volume_tier", "discount_percent");

            if (!hasDiscount) {
                jdbc.execute(
                        "alter table " + T + "volume_tier add column discount_percent numeric(5,2)");
                log.info("Added {}.volume_tier.discount_percent", "hbsisms");
                hasDiscount = true;
            }

            if (hasUnitPrice) {
                // Chỉ bỏ hàng cũ theo giá tuyệt đối (chưa migrate %); giữ bậc đã nhập %.
                int removed = jdbc.update(
                        "delete from " + T + "volume_tier where discount_percent is null");
                jdbc.execute("alter table " + T + "volume_tier drop column if exists unit_price");
                log.info(
                        "Dropped {}.volume_tier.unit_price; removed {} legacy rows without discount_percent",
                        "hbsisms",
                        removed);
            }

            if (hasDiscount) {
                try {
                    jdbc.execute(
                            "alter table " + T + "volume_tier alter column discount_percent set not null");
                } catch (Exception ignored) {
                    // còn null legacy hoặc đã NOT NULL
                }
            }
        } catch (Exception ex) {
            log.warn("Could not migrate {}.volume_tier to discount_percent: {}", "hbsisms", ex.getMessage());
        }
    }

    private boolean columnExists(String table, String column) {
        Integer count = jdbc.queryForObject(
                "select count(*) from information_schema.columns "
                        + "where table_schema = 'hbsisms' and table_name = ? and column_name = ?",
                Integer.class,
                table,
                column);
        return count != null && count > 0;
    }
}
