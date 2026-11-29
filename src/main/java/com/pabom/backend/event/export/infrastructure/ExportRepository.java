package com.pabom.backend.event.export.infrastructure;

import com.pabom.backend.event.export.application.ExportQuery;
import java.math.BigDecimal;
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
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowCallbackHandler;
import org.springframework.stereotype.Repository;

@Repository
@RequiredArgsConstructor
public class ExportRepository {

    private final JdbcTemplate jdbc;

    public void events(ExportQuery query, Consumer<Event> consume) {
        Filters filters = filters(query);
        boolean mysql = isMysql();
        String sql = """
                SELECT e.event_uid, e.event_name, e.source, e.device_id, e.session_id, e.screen_id,
                       e.props_json, e.occurred_at, e.received_at,
                       CASE WHEN u.status <> 'WITHDRAWN' THEN u.id END AS export_user_id
                FROM events e LEFT JOIN users u ON u.id = e.user_id
                WHERE
                """ + filters.sql() + " ORDER BY e.occurred_at, e.id";
        stream(sql, filters.parameters(), mysql, row -> consume.accept(new Event(
                row.getString("event_uid"), row.getString("event_name"), row.getString("source"),
                row.getObject("export_user_id", Long.class), row.getString("device_id"),
                row.getString("session_id"), row.getString("screen_id"), row.getString("props_json"),
                instant(row, "occurred_at", mysql), instant(row, "received_at", mysql))));
    }

    public void metrics(ExportQuery query, Consumer<MetricEvent> consume) {
        Filters filters = filters(query);
        boolean mysql = isMysql();
        String jsonDuration = mysql
                ? "CAST(JSON_EXTRACT(props_json, '$.duration_ms') AS CHAR)"
                : "CAST((props_json).\"duration_ms\" AS VARCHAR)";
        // 기간 내 회원 이벤트와 수행 시간의 순위를 DB에서 계산해 한 사람의 표본도 메모리에 모두 적재하지 않는다.
        String sql = """
                SELECT user_id, test_cohort, event_code, source, occurred_at, today_props, samples,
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
                               CASE WHEN numeric_duration <= 9223372036854775807
                                    THEN numeric_duration END AS duration_ms
                        FROM (
                            SELECT selected_events.*,
                                   CASE WHEN REGEXP_LIKE(raw_duration, '^[0-9]{1,19}$')
                                        THEN CAST(raw_duration AS DECIMAL(19,0)) END AS numeric_duration
                            FROM (
                                SELECT e.id, e.user_id, u.test_cohort, e.event_code, e.source, e.occurred_at,
                                       CASE WHEN e.event_code = 'EV-08' THEN e.props_json END AS today_props,
                                       CASE WHEN e.event_code IN ('EV-10', 'EV-12') AND e.source = 'SERVER'
                                            THEN %s END AS raw_duration
                                FROM events e JOIN users u ON u.id = e.user_id
                                WHERE u.status <> 'WITHDRAWN' AND %s
                            ) selected_events
                        ) duration_numbers
                    ) valid_durations
                ) ranked
                ORDER BY user_id, occurred_at, id
                """.formatted(jsonDuration, filters.sql());
        stream(sql, filters.parameters(), mysql, row -> consume.accept(new MetricEvent(
                row.getLong("user_id"), row.getString("test_cohort"), row.getString("event_code"),
                row.getString("source"), instant(row, "occurred_at", mysql), row.getString("today_props"),
                row.getLong("samples"), row.getLong("within_limit"), row.getBigDecimal("median_ms"))));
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
            return statement;
        }, handle);
    }

    private Filters filters(ExportQuery query) {
        String sql = "e.occurred_at >= ? AND e.occurred_at < ?";
        var values = new ArrayList<Object>(List.of(query.start(), query.end()));
        if (!query.includeExcluded()) {
            sql += " AND (u.test_cohort IS NULL OR u.test_cohort NOT IN ('TEAM', 'DEMO'))";
        }
        if (query.cohort() != null) {
            // cohort는 현재 연결된 사용자의 값으로 필터링한다. 탈퇴·비로그인 이벤트는 그룹에 연결할 수 없다.
            sql += " AND u.status <> 'WITHDRAWN' AND u.test_cohort = ?";
            values.add(query.cohort());
        }
        return new Filters(sql, values);
    }

    // 저장에 사용하는 Hibernate Instant 매핑과 동일한 JDBC 타입으로 기간과 시각을 읽는다.
    private Instant instant(ResultSet row, String column, boolean mysql) throws SQLException {
        return mysql ? row.getTimestamp(column, utcCalendar()).toInstant() : row.getObject(column, Instant.class);
    }

    private Calendar utcCalendar() {
        return Calendar.getInstance(TimeZone.getTimeZone("UTC"));
    }

    private record Filters(String sql, List<Object> parameters) {}

    public record Event(String uid, String name, String source, Long userId, String deviceId, String sessionId,
                        String screenId, String props, Instant occurredAt, Instant receivedAt) {}

    public record MetricEvent(long userId, String cohort, String code, String source, Instant occurredAt,
                              String todayProps, long samples, long withinLimit, BigDecimal medianMs) {}
}
