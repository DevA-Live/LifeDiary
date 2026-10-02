package com.lifediary;

import javax.sql.DataSource;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

/** Development-schema compatibility: Hibernate update does not relax existing NOT NULL columns. */
@Component
public class OptionalScheduleTimeMigration implements ApplicationRunner {
    private final DataSource dataSource;
    public OptionalScheduleTimeMigration(DataSource dataSource) { this.dataSource = dataSource; }
    @Override public void run(ApplicationArguments arguments) throws Exception {
        try (var connection = dataSource.getConnection()) {
            if (!connection.getMetaData().getDatabaseProductName().equals("MySQL")) return;
            for (var column : new String[]{"start_at", "end_at"}) {
                boolean required = false;
                try (var columns = connection.getMetaData().getColumns(connection.getCatalog(), null, "schedules", column)) {
                    if (columns.next()) required = columns.getInt("NULLABLE") == java.sql.DatabaseMetaData.columnNoNulls;
                }
                if (required) try (var statement = connection.createStatement()) {
                    // Identifiers are the fixed allowlist above; no user input is used in DDL.
                    statement.executeUpdate("ALTER TABLE schedules MODIFY COLUMN " + column + " DATETIME(6) NULL");
                }
            }
        }
    }
}
