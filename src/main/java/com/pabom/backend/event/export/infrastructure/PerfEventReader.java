package com.pabom.backend.event.export.infrastructure;

import com.mysql.cj.conf.PropertyKey;
import com.mysql.cj.jdbc.JdbcConnection;
import com.pabom.backend.event.export.infrastructure.ExportRepository.Event;
import jakarta.annotation.PostConstruct;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceUtils;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronizationManager;

@Component
@Profile("perf")
@Slf4j
class PerfEventReader {

    private static final String ORDER_BY = " ORDER BY e.occurred_at, e.id";
    private static final String AFTER_KEY =
            " AND (e.occurred_at > ? OR (e.occurred_at = ? AND e.id > ?))";
    private static final String STATUS_SQL = """
            SHOW SESSION STATUS WHERE Variable_name IN
            ('Com_stmt_fetch', 'Com_stmt_prepare', 'Created_tmp_tables', 'Created_tmp_disk_tables')
            """;

    private final JdbcTemplate jdbc;
    private final Strategy strategy;
    private final int size;
    private final boolean diagnostics;

    PerfEventReader(JdbcTemplate jdbc, @Value("${app.perf.csv.strategy:A}") Strategy strategy,
                    @Value("${app.perf.csv.size:500}") int size,
                    @Value("${app.perf.csv.diagnostics:false}") boolean diagnostics) {
        if (size <= 0) {
            throw new IllegalArgumentException("app.perf.csv.size must be positive");
        }
        this.jdbc = jdbc;
        this.strategy = strategy;
        this.size = size;
        this.diagnostics = diagnostics;
    }

    @PostConstruct
    void reportSelection() {
        log.info("Perf Events CSV strategy={} size={} diagnostics={}", strategy,
                strategy == Strategy.A ? Integer.MIN_VALUE : size, diagnostics);
    }

    boolean usesKeyset() {
        return strategy == Strategy.D;
    }

    boolean readEvents(String baseSql, List<Object> parameters, boolean mysql,
                       EventMapper mapper, Consumer<Event> consume) {
        if (strategy == Strategy.A) {
            logSql(baseSql + ORDER_BY);
            return false;
        }
        if (!mysql || !TransactionSynchronizationManager.isActualTransactionActive()
                || !TransactionSynchronizationManager.isCurrentTransactionReadOnly()) {
            throw new IllegalStateException("Perf Events CSV requires a read-only MySQL transaction");
        }
        jdbc.execute((ConnectionCallback<Void>) connection -> {
            var before = diagnostics ? status(connection) : Map.<String, Long>of();
            var stats = strategy == Strategy.B
                    ? readCursor(connection, baseSql + ORDER_BY, parameters, mapper, consume)
                    : readPages(connection, baseSql, parameters, mapper, consume);
            if (diagnostics) {
                var delta = status(connection);
                delta.replaceAll((name, value) -> value - before.get(name));
                log.info("Perf Events CSV strategy={} rows={} statements={} autoCommit={} isolation={} sessionDelta={}",
                        strategy, stats.rows(), stats.statements(),
                        connection.getAutoCommit(), connection.getTransactionIsolation(), delta);
            }
            return null;
        });
        return true;
    }

    private ReadStats readCursor(Connection connection, String sql, List<Object> parameters,
                                 EventMapper mapper, Consumer<Event> consume) throws SQLException {
        logSql(sql);
        // MySQL Connector/J reads useCursorFetch during preparation and execution.
        // Explicit server preparation keeps the pool's PreparedStatement defaults intact.
        var mysql = connection.unwrap(JdbcConnection.class);
        var cursorFetch = mysql.getPropertySet().getBooleanProperty(PropertyKey.useCursorFetch);
        boolean previous = cursorFetch.getValue();
        cursorFetch.setValue(true);
        try (var statement = mysql.serverPrepareStatement(sql, ResultSet.TYPE_FORWARD_ONLY, ResultSet.CONCUR_READ_ONLY)) {
            statement.setFetchSize(size);
            var page = read(statement, parameters, mapper, consume);
            return new ReadStats(page.rows(), 1);
        } finally {
            cursorFetch.setValue(previous);
        }
    }

    private ReadStats readPages(Connection connection, String baseSql, List<Object> parameters,
                                EventMapper mapper, Consumer<Event> consume) throws SQLException {
        String offsetSql = baseSql + ORDER_BY + " LIMIT ? OFFSET ?";
        String firstKeysetSql = baseSql + ORDER_BY + " LIMIT ?";
        String nextKeysetSql = baseSql + AFTER_KEY + ORDER_BY + " LIMIT ?";
        if (usesKeyset()) {
            logSql(firstKeysetSql);
            logSql(nextKeysetSql);
        } else {
            logSql(offsetSql);
        }

        long rows = 0;
        long statements = 0;
        Key after = null;
        Page page;
        do {
            var pageParameters = new ArrayList<>(parameters);
            String sql;
            if (usesKeyset()) {
                sql = after == null ? firstKeysetSql : nextKeysetSql;
                if (after != null) {
                    pageParameters.add(after.occurredAt());
                    pageParameters.add(after.occurredAt());
                    pageParameters.add(after.id());
                }
                pageParameters.add(size);
            } else {
                sql = offsetSql;
                pageParameters.add(size);
                pageParameters.add(rows);
            }
            try (var statement = connection.prepareStatement(sql, ResultSet.TYPE_FORWARD_ONLY, ResultSet.CONCUR_READ_ONLY)) {
                page = read(statement, pageParameters, mapper, consume);
            }
            rows += page.rows();
            statements++;
            after = page.lastKey();
        } while (page.rows() == size);
        return new ReadStats(rows, statements);
    }

    private Page read(PreparedStatement statement, List<Object> parameters,
                      EventMapper mapper, Consumer<Event> consume) throws SQLException {
        DataSourceUtils.applyTransactionTimeout(statement, jdbc.getDataSource());
        ExportRepository.bind(statement, parameters, true);
        int rows = 0;
        Key lastKey = null;
        try (var result = statement.executeQuery()) {
            while (result.next()) {
                var event = mapper.map(result);
                consume.accept(event);
                if (usesKeyset()) {
                    lastKey = new Key(event.occurredAt(), result.getLong("event_id"));
                }
                rows++;
            }
        }
        return new Page(rows, lastKey);
    }

    private void logSql(String sql) {
        if (diagnostics) {
            log.info("Perf Events CSV strategy={} sql={}", strategy, sql.strip().replaceAll("\\s+", " "));
        }
    }

    private Map<String, Long> status(Connection connection) throws SQLException {
        var values = new HashMap<String, Long>();
        try (var statement = connection.createStatement();
             var result = statement.executeQuery(STATUS_SQL)) {
            while (result.next()) {
                values.put(result.getString(1), result.getLong(2));
            }
        }
        return values;
    }

    @FunctionalInterface
    interface EventMapper {
        Event map(ResultSet result) throws SQLException;
    }

    enum Strategy { A, B, C, D }

    private record Key(Instant occurredAt, long id) {}
    private record Page(int rows, Key lastKey) {}
    private record ReadStats(long rows, long statements) {}
}
