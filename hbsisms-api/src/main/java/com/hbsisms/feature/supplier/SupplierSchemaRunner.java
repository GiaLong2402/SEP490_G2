package com.hbsisms.feature.supplier;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/** Best-effort DDL bảng nhà cung cấp + cột nhà cung cấp / lệnh sản xuất trên phiếu nhập khi ddl-auto=validate. */
@Component
@Order(53)
public class SupplierSchemaRunner implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(SupplierSchemaRunner.class);
    private static final String T = "\"hbsisms\".";

    private final JdbcTemplate jdbc;

    public SupplierSchemaRunner(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public void run(ApplicationArguments args) {
        exec(
                "supplier table",
                "create table if not exists " + T + "supplier ("
                        + "id bigserial primary key, "
                        + "code varchar(20) not null unique, "
                        + "name varchar(160) not null, "
                        + "name_key varchar(160) not null unique, "
                        + "supplier_type varchar(20) not null default 'OTHER', "
                        + "contact_name varchar(120), "
                        + "phone varchar(20), "
                        + "email varchar(120), "
                        + "tax_code varchar(20), "
                        + "address varchar(300), "
                        + "note text, "
                        + "is_active boolean not null default true, "
                        + "created_at timestamptz not null default now(), "
                        + "updated_at timestamptz not null default now())");
        exec(
                "goods_receipt.supplier_id",
                "alter table " + T + "goods_receipt add column if not exists supplier_id bigint references "
                        + T + "supplier (id)");
        exec(
                "goods_receipt.for_production_order_id",
                "alter table " + T + "goods_receipt add column if not exists for_production_order_id bigint");
        exec(
                "goods_receipt.for_production_order_code",
                "alter table " + T + "goods_receipt add column if not exists for_production_order_code varchar(30)");
        // Theo dõi giao hàng của nhà cung cấp (sớm / đúng hẹn / trễ / không giao).
        exec(
                "goods_receipt.original_expected_date",
                "alter table " + T + "goods_receipt add column if not exists original_expected_date date");
        exec(
                "goods_receipt.delivered_on",
                "alter table " + T + "goods_receipt add column if not exists delivered_on date");
        exec(
                "goods_receipt.reschedule_count",
                "alter table " + T + "goods_receipt add column if not exists reschedule_count integer");
        exec(
                "goods_receipt.reschedule_note",
                "alter table " + T + "goods_receipt add column if not exists reschedule_note text");
        exec(
                "goods_receipt.delivery_status",
                "alter table " + T + "goods_receipt add column if not exists delivery_status varchar(20)");
        exec(
                "goods_receipt.delivery_days",
                "alter table " + T + "goods_receipt add column if not exists delivery_days integer");
        exec(
                "idx_goods_receipt_supplier",
                "create index if not exists idx_goods_receipt_supplier on " + T + "goods_receipt (supplier_id)");
    }

    private void exec(String what, String sql) {
        try {
            jdbc.execute(sql);
            log.info("Ensured {}", what);
        } catch (Exception ex) {
            log.warn("Could not ensure {}: {}", what, ex.getMessage());
        }
    }
}
