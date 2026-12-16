package com.pabom.backend.event;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

class EventMigrationTest {

    @Test
    void preservesExistingUsersAndOnlyBackfillsExplicitAccountTypes() {
        var dataSource = new DriverManagerDataSource(
                "jdbc:h2:mem:account-type-upgrade;MODE=MySQL;DB_CLOSE_DELAY=-1;DATABASE_TO_LOWER=TRUE", "sa", "");
        Flyway.configure().dataSource(dataSource).target("20261202000100").load().migrate();
        var jdbc = new JdbcTemplate(dataSource);
        jdbc.update("""
                INSERT INTO users (provider, provider_id, nickname, status, role, test_cohort, created_at, updated_at)
                VALUES ('GOOGLE', 'before-team', 'Existing nickname', 'ACTIVE', 'ADMIN', 'TEAM', CURRENT_TIMESTAMP, CURRENT_TIMESTAMP),
                       ('GOOGLE', 'before-demo', NULL, 'ACTIVE', 'USER', ' demo ', CURRENT_TIMESTAMP, CURRENT_TIMESTAMP),
                       ('GOOGLE', 'before-beta', NULL, 'ACTIVE', 'USER', 'BETA_2', CURRENT_TIMESTAMP, CURRENT_TIMESTAMP),
                       ('GOOGLE', 'before-none', NULL, 'ACTIVE', 'USER', NULL, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP),
                       ('GOOGLE', 'before-eval', NULL, 'ACTIVE', 'USER', 'EVAL', CURRENT_TIMESTAMP, CURRENT_TIMESTAMP),
                       ('GOOGLE', 'before-tester', NULL, 'ACTIVE', 'USER', 'TESTER_NONKEEPER', CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)
                """);
        var before = jdbc.queryForList("SELECT * FROM users ORDER BY id");
        Flyway.configure().dataSource(dataSource).load().migrate();

        var after = jdbc.queryForList("SELECT * FROM users ORDER BY id");
        assertThat(after).extracting(row -> row.remove("account_type"))
                .containsExactly("TEAM", "DEMO", "GENERAL", "GENERAL", "EVAL", "TESTER_NONKEEPER");
        assertThat(after).allSatisfy(row -> {
            assertThat(row).containsEntry("email", null);
            row.remove("email");
        });
        assertThat(after).containsExactlyElementsOf(before);
        jdbc.update("""
                INSERT INTO users (provider, provider_id, status, created_at, updated_at)
                VALUES ('GOOGLE', 'after-new', 'ACTIVE', CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)
                """);
        assertThat(jdbc.queryForMap("SELECT account_type, role, test_cohort FROM users WHERE provider_id = 'after-new'"))
                .containsEntry("account_type", "GENERAL").containsEntry("role", "USER").containsEntry("test_cohort", null);
    }

    @Test
    void backfillsExistingLoginAndRecordEventsBeforeApplyingUniqueConstraint() throws Exception {
        var dataSource = new DriverManagerDataSource(
                "jdbc:h2:mem:usage-event-upgrade;MODE=MySQL;DB_CLOSE_DELAY=-1;DATABASE_TO_LOWER=TRUE", "sa", "");
        Flyway.configure().dataSource(dataSource).target("20261121000200").load().migrate();
        var jdbc = new JdbcTemplate(dataSource);
        jdbc.update("""
                INSERT INTO events (event_code, event_name, is_new_user, occurred_at)
                VALUES ('EV-02', 'login_succeeded', TRUE, '2026-11-29 08:30:00.123456'),
                       ('EV-02', 'login_succeeded', FALSE, '2026-11-29 08:30:00.123456'),
                       ('EV-12', 'record_created_manual', FALSE, '2026-11-29 08:31:00.123456')
                """);

        Flyway.configure().dataSource(dataSource).load().migrate();

        var rows = jdbc.queryForList("SELECT * FROM events ORDER BY id");
        assertThat(rows).hasSize(3).allSatisfy(row -> {
            assertThat(row).containsEntry("source", "SERVER")
                    .containsEntry("device_id", null)
                    .containsEntry("session_id", null)
                    .containsEntry("platform", null)
                    .containsEntry("clock_skew", false);
            assertThat(row.get("received_at")).isEqualTo(row.get("occurred_at"));
        });
        assertThat(rows.stream().map(row -> row.get("event_uid"))).doesNotContainNull().doesNotHaveDuplicates();
        var mapper = new ObjectMapper();
        assertThat(mapper.readTree((byte[]) rows.get(0).get("props_json")).path("is_new_user").booleanValue()).isTrue();
        assertThat(mapper.readTree((byte[]) rows.get(1).get("props_json")).path("is_new_user").isBoolean()).isTrue();
        assertThat(mapper.readTree((byte[]) rows.get(1).get("props_json")).path("is_new_user").booleanValue()).isFalse();
        assertThat(rows.get(2)).containsEntry("props_json", null);
        assertThatThrownBy(() -> jdbc.update("UPDATE events SET event_uid = ? WHERE id = ?",
                rows.get(0).get("event_uid"), rows.get(1).get("id"))).isInstanceOf(DuplicateKeyException.class);
    }
}
