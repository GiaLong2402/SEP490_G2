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
                "supplier.goods_groups",
                "alter table " + T + "supplier add column if not exists goods_groups varchar(60)");
        // Chưa nhà cung cấp nào có nhóm hàng (vừa thêm cột, kể cả khi Hibernate ddl-auto=update tự thêm) → đoán một lần.
        if (count("select count(*) from " + T + "supplier where goods_groups is not null") == 0) {
            backfillGoodsGroups();
        }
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
        // Theo dõi giao hàng của nhà cung cấp (sớm / đúng hẹn / trễ).
        exec(
                "goods_receipt.delivered_on",
                "alter table " + T + "goods_receipt add column if not exists delivered_on date");
        exec(
                "goods_receipt.delivery_status",
                "alter table " + T + "goods_receipt add column if not exists delivery_status varchar(20)");
        exec(
                "goods_receipt.delivery_days",
                "alter table " + T + "goods_receipt add column if not exists delivery_days integer");
        exec(
                "goods_receipt.short_pending",
                "alter table " + T + "goods_receipt add column if not exists short_pending boolean");
        exec(
                "goods_receipt.shelf_life_rejected",
                "alter table " + T + "goods_receipt add column if not exists shelf_life_rejected boolean");
        // Giao dư quá mức: số nhà cung cấp giao và phần dư chờ Chủ quyết.
        exec(
                "goods_receipt_line.qty_delivered",
                "alter table " + T + "goods_receipt_line add column if not exists qty_delivered numeric(12,3)");
        exec(
                "goods_receipt_line.qty_excess_pending",
                "alter table " + T + "goods_receipt_line add column if not exists qty_excess_pending numeric(12,3)");
        exec(
                "goods_receipt_line.excess_unit_price",
                "alter table " + T + "goods_receipt_line add column if not exists excess_unit_price numeric(14,2)");
        exec(
                "goods_receipt_line.qty_tolerance_percent",
                "alter table " + T + "goods_receipt_line add column if not exists qty_tolerance_percent numeric(5,2)");
        exec(
                "goods_receipt_line.min_shelf_life_days",
                "alter table " + T + "goods_receipt_line add column if not exists min_shelf_life_days integer");
        exec(
                "idx_goods_receipt_supplier",
                "create index if not exists idx_goods_receipt_supplier on " + T + "goods_receipt (supplier_id)");
    }

    private long count(String sql) {
        try {
            Long n = jdbc.queryForObject(sql, Long.class);
            return n == null ? 0 : n;
        } catch (Exception ex) {
            log.warn("Could not run {}: {}", sql, ex.getMessage());
            return -1;
        }
    }

    /**
     * Khi chưa nhà cung cấp nào có nhóm hàng: đoán nhóm cho nhà cung cấp sẵn có từ những gì đã nhập của họ (nguyên liệu Khu lạnh →
     * Kho lạnh; tên có "khay" → Khay, "túi" → Túi, gia vị…) và từ tên nhà cung cấp (hải sản, tàu → Kho lạnh; gia vị →
     * Gia vị). Chỉ điền nhà cung cấp còn trống; sau đó người dùng tự sửa trong form nhà cung cấp.
     */
    private void backfillGoodsGroups() {
        String materialGroup = "case when loc.code like 'LANH%' then 'COLD' "
                + "when lower(m.name) like '%khay%' then 'TRAY' "
                + "when lower(m.name) like '%túi%' then 'BAG' "
                + "when lower(m.name) ~ '(gia vị|muối|đường|tiêu|ớt|tỏi|bột ngọt|mắm|sa tế|spice)' then 'SPICE' end";
        String sql = "select r.supplier_id, " + materialGroup + " from " + T + "goods_receipt_line l "
                + "join " + T + "goods_receipt r on r.id = l.goods_receipt_id "
                + "join " + T + "raw_material m on m.id = l.raw_material_id "
                + "left join " + T + "location loc on loc.id = m.storage_location_id "
                + "where r.supplier_id is not null "
                + "union select s.id, case when lower(s.name) ~ '(hải sản|đánh bắt|tàu|thủy sản)' then 'COLD' end "
                + "from " + T + "supplier s "
                + "union select s.id, case when lower(s.name) ~ '(gia vị|spice)' then 'SPICE' end "
                + "from " + T + "supplier s";
        try {
            java.util.Map<Long, java.util.EnumSet<GoodsGroup>> bySupplier = new java.util.HashMap<>();
            jdbc.query(sql, rs -> {
                String group = rs.getString(2);
                if (group != null) {
                    bySupplier.computeIfAbsent(rs.getLong(1), k -> java.util.EnumSet.noneOf(GoodsGroup.class))
                            .add(GoodsGroup.valueOf(group));
                }
            });
            GoodsGroupsConverter converter = new GoodsGroupsConverter();
            bySupplier.forEach((id, groups) -> jdbc.update(
                    "update " + T + "supplier set goods_groups = ? where id = ? and goods_groups is null",
                    converter.convertToDatabaseColumn(groups), id));
            log.info("Backfilled goods groups for {} suppliers", bySupplier.size());
        } catch (Exception ex) {
            log.warn("Could not backfill supplier goods groups: {}", ex.getMessage());
        }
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
