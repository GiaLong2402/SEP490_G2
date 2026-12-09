package com.hbsisms.feature.customer;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * Khi {@code ddl-auto=validate}: đảm bảo cột {@code customer.version} và bảng {@code payment_allocation}.
 * Phần công nợ (credit_enabled, pending_*, chk_b2b_terms) đã bỏ cùng tính năng công nợ.
 */
@Component
@Order(21)
public class DebtSchemaRunner implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(DebtSchemaRunner.class);

    private static final String SCHEMA = "hbsisms";
    private static final String T = "\"" + SCHEMA + "\".";
    private static final String TABLE = "customer";

    private final JdbcTemplate jdbc;

    public DebtSchemaRunner(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public void run(ApplicationArguments args) {
        // Cột gốc công nợ — DB cũ có thể thiếu → seed/API SELECT fail (credit_limit does not exist).
        addColumnIfMissing(
                "credit_limit",
                "alter table \"" + SCHEMA + "\".\"" + TABLE
                        + "\" add column if not exists credit_limit numeric(14,2) not null default 0");
        addColumnIfMissing(
                "net_days",
                "alter table \"" + SCHEMA + "\".\"" + TABLE
                        + "\" add column if not exists net_days smallint not null default 0");
        addColumnIfMissing(
                "current_debt",
                "alter table \"" + SCHEMA + "\".\"" + TABLE
                        + "\" add column if not exists current_debt numeric(14,2) not null default 0");
        addColumnIfMissing(
                "version",
                "alter table \"" + SCHEMA + "\".\"" + TABLE
                        + "\" add column if not exists version bigint not null default 0");
        ensurePaymentAllocationTable();
    }

    private void ensurePaymentAllocationTable() {
        try {
            jdbc.execute(
                    "create table if not exists "
                            + T
                            + "payment_allocation ("
                            + "id bigserial primary key, "
                            + "payment_id bigint not null references "
                            + T
                            + "payment (id) on delete cascade, "
                            + "order_id bigint not null references "
                            + T
                            + "sales_order (id) on delete cascade, "
                            + "amount numeric(14,2) not null, "
                            + "created_at timestamptz not null default now(), "
                            + "constraint uk_alloc_payment_order unique (payment_id, order_id), "
                            + "constraint chk_alloc_amount_positive check (amount > 0))");
            jdbc.execute(
                    "create index if not exists idx_alloc_payment on "
                            + T
                            + "payment_allocation (payment_id)");
            jdbc.execute(
                    "create index if not exists idx_alloc_order on "
                            + T
                            + "payment_allocation (order_id)");
            log.info("Ensured {}.payment_allocation table", SCHEMA);
        } catch (Exception ex) {
            log.warn("Could not ensure payment_allocation: {}", ex.getMessage());
        }
    }

    private void addColumnIfMissing(String column, String ddl) {
        try {
            var rows = jdbc.queryForList(
                    """
                    select 1
                    from information_schema.columns
                    where table_schema = ? and table_name = ? and column_name = ?
                    """,
                    SCHEMA,
                    TABLE,
                    column);
            if (!rows.isEmpty()) {
                return;
            }
            jdbc.execute(ddl);
            log.info("Added {}.{}.{}", SCHEMA, TABLE, column);
        } catch (Exception ex) {
            log.warn("Could not add {}.{}.{}: {}", SCHEMA, TABLE, column, ex.getMessage());
        }
    }
}
