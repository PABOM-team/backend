package com.pabom.backend.event.export.infrastructure;

import com.pabom.backend.event.export.application.ExportQuery;
import java.math.BigDecimal;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.sql.Types;
import java.time.Instant;
import java.util.Calendar;
import java.util.TimeZone;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowCallbackHandler;
import org.springframework.stereotype.Repository;

@Repository
@RequiredArgsConstructor
public class ExportRepository {

    private final JdbcTemplate jdbc;
    private final ObjectProvider<PerfEventReader> perfReaderProvider;

    public void events(ExportQuery query, Consumer<Event> consume) {
        Filters filters = accountFilters(query, true);
        boolean mysql = isMysql();
        var perfReader = perfReaderProvider.getIfAvailable();
        String extraColumn = perfReader != null && perfReader.usesKeyset() ? ", e.id AS event_id" : "";
        String sql = """
                SELECT e.event_uid, e.event_name, e.source, e.device_id, e.session_id, e.screen_id,
                       e.props_json, e.occurred_at, e.received_at, e.platform, e.clock_skew,
                       u.id AS export_user_id, u.account_type, u.test_cohort%s
                FROM events e LEFT JOIN users u ON u.id = e.user_id AND u.status <> 'WITHDRAWN'
                WHERE e.occurred_at >= ? AND e.occurred_at < ?
                """.formatted(extraColumn) + filters.sql();
        if (perfReader != null && perfReader.readEvents(sql, filters.parameters(), mysql,
                row -> mapEvent(row, mysql), consume)) {
            return;
        }
        stream(sql + " ORDER BY e.occurred_at, e.id", filters.parameters(), mysql,
                row -> consume.accept(mapEvent(row, mysql)));
    }

    private Event mapEvent(ResultSet row, boolean mysql) throws SQLException {
        return new Event(
                row.getString("event_uid"), row.getString("event_name"), row.getString("source"),
                row.getObject("export_user_id", Long.class), row.getString("device_id"),
                row.getString("session_id"), row.getString("screen_id"), row.getString("props_json"),
                instant(row, "occurred_at", mysql), instant(row, "received_at", mysql),
                row.getString("account_type"), row.getString("test_cohort"), row.getString("platform"),
                row.getBoolean("clock_skew"));
    }

    public void metrics(ExportQuery query, Consumer<MetricEvent> consume) {
        Filters filters = accountFilters(query, false);
        boolean mysql = isMysql();
        String jsonDuration = mysql
                ? """
                  CASE WHEN JSON_TYPE(JSON_EXTRACT(e.props_json, '$.duration_ms')) IN ('INTEGER', 'UNSIGNED INTEGER')
                       THEN CAST(JSON_EXTRACT(e.props_json, '$.duration_ms') AS CHAR) END
                  """
                : "CAST((e.props_json).\"duration_ms\" AS VARCHAR)";
        // 기간 내 회원 이벤트와 수행 시간의 순위를 DB에서 계산해 한 사람의 표본도 메모리에 모두 적재하지 않는다.
        String sql = """
                SELECT user_id, test_cohort, account_type, event_code, source, occurred_at, today_props,
                       registration_before_period, samples,
                       SUM(CASE WHEN duration_ms <= 10000 THEN 1 ELSE 0 END)
                           OVER (PARTITION BY user_id) AS within_limit,
                       AVG(CASE WHEN position_no BETWEEN FLOOR((samples + 1) / 2.0)
                                                    AND FLOOR((samples + 2) / 2.0)
                                THEN duration_ms END)
                           OVER (PARTITION BY user_id) AS median_ms
                FROM (
                    SELECT valid_durations.*,
                           ROW_NUMBER() OVER (
                               PARTITION BY user_id ORDER BY CASE WHEN duration_ms IS NULL THEN 1 ELSE 0 END,
                                                           duration_ms, id
                           ) AS position_no,
                           COUNT(duration_ms) OVER (PARTITION BY user_id) AS samples
                    FROM (
                        SELECT duration_numbers.*,
                               CASE WHEN numeric_duration <= 600000
                                    THEN numeric_duration END AS duration_ms
                        FROM (
                            SELECT selected_events.*,
                                   CASE WHEN REGEXP_LIKE(raw_duration, '^[0-9]{1,6}$')
                                        THEN CAST(raw_duration AS DECIMAL(6,0)) END AS numeric_duration
                            FROM (
                                SELECT e.id, u.id AS user_id, u.test_cohort, u.account_type, e.event_code, e.source, e.occurred_at,
                                       CASE WHEN e.event_code = 'EV-08' THEN e.props_json END AS today_props,
                                       CASE WHEN e.event_code = 'EV-04' AND e.source = 'CLIENT' THEN EXISTS (
                                           SELECT 1 FROM events prior
                                           WHERE prior.user_id = e.user_id AND prior.occurred_at < ?
                                             AND prior.event_code = 'EV-04' AND prior.source = 'CLIENT'
                                       ) ELSE FALSE END AS registration_before_period,
                                       CASE WHEN e.event_code IN ('EV-10', 'EV-12') AND e.source = 'SERVER'
                                            THEN %s END AS raw_duration
                                FROM users u LEFT JOIN events e ON e.user_id = u.id
                                     AND e.occurred_at >= ? AND e.occurred_at < ?
                                WHERE u.status <> 'WITHDRAWN' AND (e.id IS NOT NULL OR u.account_type = 'EVAL') %s
                            ) selected_events
                        ) duration_numbers
                    ) valid_durations
                ) ranked
                ORDER BY user_id, occurred_at, id
                """.formatted(jsonDuration, filters.sql());
        // 기간 전 이력은 M-01 최초 등록 확인에만 쓰고 집계 스트림에는 포함하지 않는다.
        var parameters = new ArrayList<>(filters.parameters());
        parameters.addFirst(query.start());
        stream(sql, parameters, mysql, row -> consume.accept(new MetricEvent(
                row.getLong("user_id"), row.getString("test_cohort"), row.getString("account_type"),
                row.getString("event_code"), row.getString("source"), instant(row, "occurred_at", mysql), row.getString("today_props"),
                row.getBoolean("registration_before_period"), row.getLong("samples"),
                row.getLong("within_limit"), row.getBigDecimal("median_ms"))));
    }

    private boolean isMysql() {
        return Boolean.TRUE.equals(jdbc.execute((ConnectionCallback<Boolean>)
                connection -> "MySQL".equals(connection.getMetaData().getDatabaseProductName())));
    }

    private void stream(String sql, List<Object> parameters, boolean mysql, RowCallbackHandler handle) {
        jdbc.query(connection -> {
            var statement = connection.prepareStatement(sql, ResultSet.TYPE_FORWARD_ONLY, ResultSet.CONCUR_READ_ONLY);
            // Connector/J의 행 스트리밍을 활성화하여 전체 CSV 결과를 JDBC 버퍼에 쌓지 않는다.
            statement.setFetchSize(mysql ? Integer.MIN_VALUE : 128);
            bind(statement, parameters, mysql);
            return statement;
        }, handle);
    }

    static void bind(PreparedStatement statement, List<Object> parameters, boolean mysql) throws SQLException {
        for (int i = 0; i < parameters.size(); i++) {
            Object value = parameters.get(i);
            if (value instanceof Instant time) {
                if (mysql) {
                    statement.setTimestamp(i + 1, Timestamp.from(time), utcCalendar());
                } else {
                    statement.setObject(i + 1, time, Types.TIMESTAMP_WITH_TIMEZONE);
                }
            } else {
                statement.setObject(i + 1, value);
            }
        }
    }

    private Filters accountFilters(ExportQuery query, boolean allowAnonymous) {
        String sql = "";
        var values = new ArrayList<Object>(List.of(query.start(), query.end()));
        if (!query.includeExcluded()) {
            sql += allowAnonymous
                    ? " AND (u.id IS NULL OR u.account_type IN ('GENERAL', 'EVAL'))"
                    : " AND u.account_type IN ('GENERAL', 'EVAL')";
        }
        if (query.cohort() != null) {
            // cohort는 현재 연결된 사용자의 값으로 필터링한다. 탈퇴·비로그인 이벤트는 그룹에 연결할 수 없다.
            sql += " AND u.test_cohort = ?";
            values.add(query.cohort());
        }
        if (query.accountType() != null) {
            sql += " AND u.account_type = ?";
            values.add(query.accountType().name());
        }
        return new Filters(sql, values);
    }

    // 저장에 사용하는 Hibernate Instant 매핑과 동일한 JDBC 타입으로 기간과 시각을 읽는다.
    private Instant instant(ResultSet row, String column, boolean mysql) throws SQLException {
        if (!mysql) {
            return row.getObject(column, Instant.class);
        }
        Timestamp value = row.getTimestamp(column, utcCalendar());
        return value == null ? null : value.toInstant();
    }

    private static Calendar utcCalendar() {
        return Calendar.getInstance(TimeZone.getTimeZone("UTC"));
    }

    private record Filters(String sql, List<Object> parameters) {}

    public record Event(String uid, String name, String source, Long userId, String deviceId, String sessionId,
                        String screenId, String props, Instant occurredAt, Instant receivedAt,
                        String accountType, String cohort, String platform, boolean clockSkew) {}

    public record MetricEvent(long userId, String cohort, String accountType, String code, String source, Instant occurredAt,
                              String todayProps, boolean registrationBeforePeriod, long samples, long withinLimit,
                              BigDecimal medianMs) {}
}
