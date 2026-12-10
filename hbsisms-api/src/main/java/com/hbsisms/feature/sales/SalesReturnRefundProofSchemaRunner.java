package com.hbsisms.feature.sales;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/** Best-effort: cột minh chứng hoàn tiền trên {@code sales_return}. */
@Component
@Order(24)
public class SalesReturnRefundProofSchemaRunner implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(SalesReturnRefundProofSchemaRunner.class);
    private static final String SCHEMA = "hbsisms";

    private final JdbcTemplate jdbc;

    public SalesReturnRefundProofSchemaRunner(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public void run(ApplicationArguments args) {
        addColumn("refund_proof_url", "varchar(1000)");
        widenRefundProofUrl();
        addColumn("refunded_amount", "numeric(14,2)");
        addColumn("refund_note", "varchar(500)");
    }

    private void addColumn(String column, String ddlType) {
        try {
            var rows = jdbc.queryForList(
                    """
                    select 1
                    from information_schema.columns
                    where table_schema = ? and table_name = 'sales_return' and column_name = ?
                    """,
                    SCHEMA,
                    column);
            if (!rows.isEmpty()) {
                return;
            }
            jdbc.execute(
                    "alter table \""
                            + SCHEMA
                            + "\".sales_return add column if not exists "
                            + column
                            + " "
                            + ddlType);
            log.info("Added {}.sales_return.{}", SCHEMA, column);
        } catch (Exception ex) {
            log.warn("Could not add sales_return.{}: {}", column, ex.getMessage());
        }
    }

    private void widenRefundProofUrl() {
        try {
            jdbc.execute(
                    "alter table \""
                            + SCHEMA
                            + "\".sales_return alter column refund_proof_url type varchar(1000)");
        } catch (Exception ignored) {
            // cột đã đủ dài hoặc dialect khác — bỏ qua
        }
    }
}
