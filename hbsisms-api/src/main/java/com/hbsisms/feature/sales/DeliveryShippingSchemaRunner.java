package com.hbsisms.feature.sales;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * Best-effort: cột snapshot giao hàng + bảng phí khi {@code ddl-auto=validate}; gộp PARTNER → SHOP.
 */
@Component
@Order(24)
public class DeliveryShippingSchemaRunner implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(DeliveryShippingSchemaRunner.class);
    private static final String SCHEMA = "hbsisms";

    private final JdbcTemplate jdbc;

    public DeliveryShippingSchemaRunner(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public void run(ApplicationArguments args) {
        addOrderColumn("recipient_name", "varchar(160)");
        addOrderColumn("recipient_phone", "varchar(20)");
        addOrderColumn("ship_address_text", "varchar(500)");
        addOrderColumn("ship_lat", "numeric(9,6)");
        addOrderColumn("ship_lng", "numeric(9,6)");
        addOrderColumn("distance_km", "numeric(6,2)");
        addOrderColumn("distance_estimated", "boolean not null default false");
        addOrderColumn("shipping_fee_payer", "varchar(20) not null default 'CUSTOMER'");
        addOrderColumn("shipping_fee_waived", "numeric(14,2) not null default 0");
        addOrderColumn("shipping_fee_override_reason", "varchar(500)");
        // true = km chim bay / nhập tay → lần báo giá / khởi động sau sẽ thử lại Goong đường đi.
        addColumn("customer_address", "distance_estimated", "boolean not null default true");

        addDeliveryColumn("recipient_name", "varchar(160)");
        addDeliveryColumn("recipient_phone", "varchar(20)");
        addDeliveryColumn("address_text", "varchar(500)");
        addDeliveryColumn("shipper_type", "varchar(20)");
        addDeliveryColumn("shipper_name", "varchar(160)");
        addDeliveryColumn("actual_cost", "numeric(14,2)");
        addDeliveryColumn("failure_reason", "varchar(40)");
        addDeliveryColumn("redelivery_fee", "numeric(14,2)");
        addDeliveryColumn("proof_image_urls", "jsonb");

        ensureFeeRuleTable();
        ensureShippingCarrierTable();
        ensureShippingCarrierStopTable();
        ensureShippingCarrierDriverTable();
        addDeliveryColumn("carrier_id", "bigint");
        addDeliveryColumn("carrier_stop_id", "bigint");
        addDeliveryColumn("carrier_phone", "varchar(20)");
        addDeliveryColumn("driver_name", "varchar(120)");
        addDeliveryColumn("driver_phone", "varchar(20)");
        addDeliveryColumn("driver_license_plate", "varchar(20)");
        addDeliveryColumn("pickup_stop_name", "varchar(160)");
        addDeliveryColumn("pickup_stop_address_text", "varchar(500)");
        addDeliveryColumn("pickup_stop_lat", "numeric(9,6)");
        addDeliveryColumn("pickup_stop_lng", "numeric(9,6)");
        addDeliveryColumn("pickup_stop_distance_km", "numeric(8,2)");
        migratePartnerDelivery();
        backfillShipperNameFromCarrier();
        backfillCarrierPhoneFromStop();
        backfillPickupStopFromCarrierStop();
    }

    private void ensureShippingCarrierTable() {
        try {
            jdbc.execute(
                    """
                    create table if not exists "%s".shipping_carrier (
                      id bigserial primary key,
                      name varchar(160) not null,
                      route varchar(80),
                      phone varchar(20),
                      note varchar(500),
                      active boolean not null default true,
                      sort_order int not null default 0
                    )
                    """
                            .formatted(SCHEMA));
        } catch (Exception ex) {
            log.warn("Could not ensure shipping_carrier: {}", ex.getMessage());
        }
    }

    private void ensureShippingCarrierStopTable() {
        try {
            jdbc.execute(
                    """
                    create table if not exists "%s".shipping_carrier_stop (
                      id bigserial primary key,
                      carrier_id bigint not null references "%s".shipping_carrier(id) on delete cascade,
                      name varchar(160) not null,
                      address_text varchar(500) not null,
                      latitude numeric(9,6) not null,
                      longitude numeric(9,6) not null,
                      active boolean not null default true,
                      sort_order int not null default 0
                    )
                    """
                            .formatted(SCHEMA, SCHEMA));
            jdbc.execute(
                    """
                    create index if not exists idx_carrier_stop_carrier
                    on "%s".shipping_carrier_stop (carrier_id)
                    """
                            .formatted(SCHEMA));
        } catch (Exception ex) {
            log.warn("Could not ensure shipping_carrier_stop: {}", ex.getMessage());
        }
    }

    private void ensureShippingCarrierDriverTable() {
        try {
            jdbc.execute(
                    """
                    create table if not exists "%s".shipping_carrier_driver (
                      id bigserial primary key,
                      carrier_id bigint not null references "%s".shipping_carrier(id) on delete cascade,
                      name varchar(120) not null,
                      phone varchar(20) not null,
                      license_plate varchar(20)
                    )
                    """
                            .formatted(SCHEMA, SCHEMA));
            jdbc.execute(
                    """
                    create index if not exists idx_carrier_driver_carrier
                    on "%s".shipping_carrier_driver (carrier_id)
                    """
                            .formatted(SCHEMA));
        } catch (Exception ex) {
            log.warn("Could not ensure shipping_carrier_driver: {}", ex.getMessage());
        }
    }

    /** Copy carrier → shipper_name nếu chưa có. */
    private void backfillShipperNameFromCarrier() {
        try {
            int n = jdbc.update(
                    """
                    update "%s".delivery
                    set shipper_name = carrier
                    where carrier is not null and carrier <> ''
                      and (shipper_name is null or shipper_name = '')
                    """
                            .formatted(SCHEMA));
            if (n > 0) {
                log.info("Backfilled shipper_name from carrier ({} rows)", n);
            }
        } catch (Exception ex) {
            log.warn("Could not backfill shipper_name: {}", ex.getMessage());
        }
    }

    /** Copy SĐT từ danh bạ nhà xe cho chuyến đã gắn điểm dừng. */
    private void backfillCarrierPhoneFromStop() {
        try {
            int n = jdbc.update(
                    """
                    update "%s".delivery d
                    set carrier_phone = c.phone
                    from "%s".shipping_carrier_stop s
                    join "%s".shipping_carrier c on c.id = s.carrier_id
                    where d.carrier_stop_id = s.id
                      and c.phone is not null and c.phone <> ''
                      and (d.carrier_phone is null or d.carrier_phone = '')
                    """
                            .formatted(SCHEMA, SCHEMA, SCHEMA));
            if (n > 0) {
                log.info("Backfilled carrier_phone from shipping_carrier ({} rows)", n);
            }
        } catch (Exception ex) {
            log.warn("Could not backfill carrier_phone: {}", ex.getMessage());
        }
    }

    /** Copy tên/địa chỉ điểm dừng cho chuyến đã gắn carrier_stop_id nhưng thiếu snapshot. */
    private void backfillPickupStopFromCarrierStop() {
        try {
            int n = jdbc.update(
                    """
                    update "%s".delivery d
                    set pickup_stop_name = coalesce(nullif(d.pickup_stop_name, ''), s.name),
                        pickup_stop_address_text = coalesce(nullif(d.pickup_stop_address_text, ''), s.address_text),
                        pickup_stop_lat = coalesce(d.pickup_stop_lat, s.latitude),
                        pickup_stop_lng = coalesce(d.pickup_stop_lng, s.longitude),
                        shipper_name = coalesce(
                            nullif(d.shipper_name, ''),
                            case
                              when nullif(c.route, '') is null then c.name
                              else c.name || ' (' || c.route || ')'
                            end),
                        carrier_phone = coalesce(nullif(d.carrier_phone, ''), c.phone)
                    from "%s".shipping_carrier_stop s
                    join "%s".shipping_carrier c on c.id = s.carrier_id
                    where d.carrier_stop_id = s.id
                      and (
                        d.pickup_stop_name is null or d.pickup_stop_name = ''
                        or d.shipper_name is null or d.shipper_name = ''
                        or d.carrier_phone is null or d.carrier_phone = ''
                      )
                    """
                            .formatted(SCHEMA, SCHEMA, SCHEMA));
            if (n > 0) {
                log.info("Backfilled pickup stop snapshot from shipping_carrier_stop ({} rows)", n);
            }
        } catch (Exception ex) {
            log.warn("Could not backfill pickup stop snapshot: {}", ex.getMessage());
        }
    }

    private void addOrderColumn(String column, String ddlType) {
        addColumn("sales_order", column, ddlType);
    }

    private void addDeliveryColumn(String column, String ddlType) {
        addColumn("delivery", column, ddlType);
    }

    private void addColumn(String table, String column, String ddlType) {
        try {
            var rows = jdbc.queryForList(
                    """
                    select 1
                    from information_schema.columns
                    where table_schema = ? and table_name = ? and column_name = ?
                    """,
                    SCHEMA,
                    table,
                    column);
            if (!rows.isEmpty()) {
                return;
            }
            jdbc.execute(
                    "alter table \"" + SCHEMA + "\"." + table + " add column if not exists " + column + " " + ddlType);
            log.info("Added {}.{}.{}", SCHEMA, table, column);
        } catch (Exception ex) {
            log.warn("Could not add {}.{}: {}", table, column, ex.getMessage());
        }
    }

    private void ensureFeeRuleTable() {
        try {
            jdbc.execute(
                    """
                    create table if not exists "%s".delivery_fee_rule (
                      id bigserial primary key,
                      from_km numeric(8,2) not null,
                      to_km numeric(8,2),
                      fee numeric(14,2) not null default 0,
                      per_km_over numeric(14,2) not null default 0,
                      handler varchar(20) not null default 'SHOP',
                      customer_pays_carrier boolean not null default false,
                      note varchar(500),
                      active boolean not null default true,
                      sort_order int not null default 0
                    )
                    """
                            .formatted(SCHEMA));
            addColumn("delivery_fee_rule", "handler", "varchar(20) not null default 'SHOP'");
            addColumn("delivery_fee_rule", "customer_pays_carrier", "boolean not null default false");
            addColumn("delivery_fee_rule", "note", "varchar(500)");
        } catch (Exception ex) {
            log.warn("Could not ensure delivery_fee_rule: {}", ex.getMessage());
        }
    }

    private void migratePartnerDelivery() {
        try {
            int orders = jdbc.update(
                    "update \"" + SCHEMA + "\".sales_order set fulfillment_method = 'SHOP_DELIVERY' "
                            + "where fulfillment_method = 'PARTNER_DELIVERY'");
            int deliveries = jdbc.update(
                    "update \"" + SCHEMA + "\".delivery set fulfillment_method = 'SHOP_DELIVERY' "
                            + "where fulfillment_method = 'PARTNER_DELIVERY'");
            if (orders > 0 || deliveries > 0) {
                log.info(
                        "Migrated PARTNER_DELIVERY → SHOP_DELIVERY (orders={}, deliveries={})",
                        orders,
                        deliveries);
            }
        } catch (Exception ex) {
            log.warn("Could not migrate PARTNER_DELIVERY: {}", ex.getMessage());
        }
    }
}
