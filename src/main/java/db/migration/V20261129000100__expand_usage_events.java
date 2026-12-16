package db.migration;

import java.sql.Statement;
import org.flywaydb.core.api.migration.BaseJavaMigration;
import org.flywaydb.core.api.migration.Context;

public class V20261129000100__expand_usage_events extends BaseJavaMigration {

    @Override
    public void migrate(Context context) throws Exception {
        boolean h2 = "H2".equals(context.getConnection().getMetaData().getDatabaseProductName());
        try (Statement sql = context.getConnection().createStatement()) {
            sql.execute("ALTER TABLE events ADD COLUMN event_uid VARCHAR(36)");
            sql.execute("ALTER TABLE events ADD COLUMN source VARCHAR(20)");
            sql.execute("ALTER TABLE events ADD COLUMN device_id VARCHAR(36)");
            sql.execute("ALTER TABLE events ADD COLUMN session_id VARCHAR(36)");
            sql.execute("ALTER TABLE events ADD COLUMN screen_id VARCHAR(100)");
            sql.execute("ALTER TABLE events ADD COLUMN app_version VARCHAR(100)");
            sql.execute("ALTER TABLE events ADD COLUMN props_json JSON");
            sql.execute("ALTER TABLE events ADD COLUMN received_at DATETIME(6)");
            String eventUid = h2 ? "CAST(RANDOM_UUID() AS VARCHAR(36))" : "UUID()";
            sql.execute("UPDATE events SET event_uid = " + eventUid
                    + ", source = 'SERVER', received_at = occurred_at");
            // 기존 로그인 행의 Boolean을 보존하고 기존 기록 이벤트에는 로그인 속성을 붙이지 않는다.
            String loginProps = h2
                    ? "JSON_OBJECT('is_new_user': is_new_user)"
                    : "JSON_OBJECT('is_new_user', CAST(IF(is_new_user, 'true', 'false') AS JSON))";
            sql.execute("UPDATE events SET props_json = " + loginProps + " WHERE event_code = 'EV-02'");
            sql.execute("ALTER TABLE events MODIFY COLUMN event_uid VARCHAR(36) NOT NULL");
            sql.execute("ALTER TABLE events MODIFY COLUMN source VARCHAR(20) NOT NULL");
            sql.execute("ALTER TABLE events MODIFY COLUMN received_at DATETIME(6) NOT NULL");
            sql.execute("ALTER TABLE events ADD CONSTRAINT uk_events_event_uid UNIQUE (event_uid)");
            sql.execute("CREATE INDEX idx_events_occurred_at ON events (occurred_at)");
            sql.execute("CREATE INDEX idx_events_name_occurred_at ON events (event_name, occurred_at)");
        }
    }
}
