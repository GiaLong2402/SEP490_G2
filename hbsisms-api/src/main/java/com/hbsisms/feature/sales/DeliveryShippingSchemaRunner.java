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
        addOrderColumn("delivery_handler", "varchar(20)");
        addOrderColumn("shipping_quote_sent_at", "timestamptz");
        addOrderColumn("shipping_quote_expires_at", "timestamptz");
        addOrderColumn("shipping_quote_version", "int not null default 0");
        // AWAITING_SHIPPING_QUOTE = 24 chars — cột state cũ varchar(20) bị truncate.
        widenOrderColumn("state", "varchar(40)");
        addOrderColumn("shipping_fee_payer", "varchar(20) not null default 'CUSTOMER'");
        addOrderColumn("shipping_fee_waived", "numeric(14,2) not null default 0");
        addOrderColumn("shipping_fee_override_reason", "varchar(500)");

        addDeliveryColumn("recipient_name", "varchar(160)");
        addDeliveryColumn("recipient_phone", "varchar(20)");
        addDeliveryColumn("address_text", "varchar(500)");
        addDeliveryColumn("shipper_type", "varchar(20)");
        addDeliveryColumn("shipper_name", "varchar(160)");
        addDeliveryColumn("actual_cost", "numeric(14,2)");
        addDeliveryColumn("failure_reason", "varchar(40)");
        addDeliveryColumn("redelivery_fee", "numeric(14,2)");

        ensureFeeRuleTable();
        ensureShippingCarrierTable();
        ensureShippingQuoteIndex();
        migratePartnerDelivery();
        backfillShipperNameFromCarrier();
    }

    private void ensureShippingQuoteIndex() {
        try {
            jdbc.execute(
                    "create index if not exists idx_order_shipping_quote_expires "
                            + "on \"" + SCHEMA + "\".sales_order (state, shipping_quote_expires_at)");
        } catch (Exception ex) {
            log.warn("Could not ensure shipping quote expiry index: {}", ex.getMessage());
        }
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

    private void addOrderColumn(String column, String ddlType) {
        addColumn("sales_order", column, ddlType);
    }

    private void addDeliveryColumn(String column, String ddlType) {
        addColumn("delivery", column, ddlType);
    }

    private void widenOrderColumn(String column, String ddlType) {
        try {
            jdbc.execute(
                    "alter table \"" + SCHEMA + "\".sales_order alter column " + column + " type " + ddlType);
            log.info("Widened {}.sales_order.{} → {}", SCHEMA, column, ddlType);
        } catch (Exception ex) {
            log.warn("Could not widen sales_order.{}: {}", column, ex.getMessage());
        }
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
