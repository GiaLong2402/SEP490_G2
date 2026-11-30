package com.hbsisms.feature.inventory;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/** Best-effort DDL kiểm kê (trạng thái mới, lịch sử đếm, audit duyệt) khi ddl-auto=validate. */
@Component
@Order(52)
public class StocktakeSchemaRunner implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(StocktakeSchemaRunner.class);
    private static final String T = "\"hbsisms\".";

    private final JdbcTemplate jdbc;

    public StocktakeSchemaRunner(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public void run(ApplicationArguments args) {
        alter("stocktake", "recount_count", "integer not null default 0");
        alter("stocktake", "decided_by", "bigint");
        alter("stocktake", "decided_at", "timestamptz");
        alter("stocktake", "decision_note", "text");
        try {
            jdbc.execute("alter table " + T + "stocktake alter column status type varchar(32)");
        } catch (Exception ex) {
            log.warn("Could not widen stocktake.status: {}", ex.getMessage());
        }
        ensureStatusCheck();
        ensureHistoryTable();
    }

    /** Mở rộng CHECK status cho PENDING_APPROVAL / AWAITING_RECOUNT. */
    private void ensureStatusCheck() {
        try {
            jdbc.queryForList(
                            "select conname from pg_constraint where conrelid = 'hbsisms.stocktake'::regclass and contype = 'c'",
                            String.class)
                    .stream()
                    .filter(name -> name != null && name.toLowerCase().contains("status"))
                    .forEach(name -> {
                        try {
                            jdbc.execute("alter table " + T + "stocktake drop constraint if exists " + name);
                        } catch (Exception ignore) {
                            // best-effort
                        }
                    });
            jdbc.execute(
                    "alter table "
                            + T
                            + "stocktake add constraint stocktake_status_check check (status in ("
                            + "'DRAFT','COUNTING','PENDING_APPROVAL','AWAITING_RECOUNT','DONE','CANCELLED'))");
            log.info("Ensured stocktake.status check constraint");
        } catch (Exception ex) {
            log.warn("Could not ensure stocktake.status check: {}", ex.getMessage());
        }
    }

    private void alter(String table, String column, String type) {
        try {
            jdbc.execute("alter table " + T + table + " add column if not exists " + column + " " + type);
            log.info("Ensured {}.{}", table, column);
        } catch (Exception ex) {
            log.warn("Could not ensure {}.{}: {}", table, column, ex.getMessage());
        }
    }

    private void ensureHistoryTable() {
        try {
            jdbc.execute(
                    "create table if not exists "
                            + T
                            + "stocktake_count_history ("
                            + "id bigserial primary key, "
                            + "stocktake_id bigint not null references "
                            + T
                            + "stocktake(id) on delete cascade, "
                            + "round_no integer not null, "
                            + "line_id bigint not null, "
                            + "system_qty integer not null, "
                            + "counted_qty integer not null, "
                            + "recorded_at timestamptz not null, "
                            + "recorded_by bigint references "
                            + T
                            + "app_user(id)"
                            + ")");
            jdbc.execute(
                    "create index if not exists idx_stch_stocktake_round on "
                            + T
                            + "stocktake_count_history (stocktake_id, round_no)");
            log.info("Ensured {}.stocktake_count_history", "hbsisms");
        } catch (Exception ex) {
            log.warn("Could not ensure stocktake_count_history: {}", ex.getMessage());
        }
    }
}
