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
        try {
            var rows = jdbc.queryForList(
                    """
                    select 1
                    from information_schema.columns
                    where table_schema = ? and table_name = 'sales_return' and column_name = 'refund_proof_url'
                    """,
                    SCHEMA);
            if (!rows.isEmpty()) {
                return;
            }
            jdbc.execute(
                    "alter table \""
                            + SCHEMA
                            + "\".sales_return add column if not exists refund_proof_url varchar(500)");
            log.info("Added {}.sales_return.refund_proof_url", SCHEMA);
        } catch (Exception ex) {
            log.warn("Could not add sales_return.refund_proof_url: {}", ex.getMessage());
        }
    }
}
