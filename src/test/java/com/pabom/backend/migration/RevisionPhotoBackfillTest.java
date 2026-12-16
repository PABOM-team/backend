package com.pabom.backend.migration;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

class RevisionPhotoBackfillTest {

    @Test
    void backfillsBothSnapshotsAndPreservesUnknownLegacyFormats() {
        var dataSource = new DriverManagerDataSource("jdbc:h2:mem:" + UUID.randomUUID()
                + ";MODE=MySQL;DB_CLOSE_DELAY=-1;DATABASE_TO_LOWER=TRUE", "sa", "");
        Flyway.configure().dataSource(dataSource).target("20261129000200").load().migrate();
        var jdbc = new JdbcTemplate(dataSource);
        jdbc.update("""
                INSERT INTO users (id, provider, provider_id, nickname, status, created_at, updated_at)
                VALUES (901, 'GOOGLE', 'backfill-owner', 'owner', 'ACTIVE', CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)
                """);
        jdbc.update("""
                INSERT INTO pets (id, user_id, client_request_id, species_id, name, stage_certainty,
                    sex, sex_certainty, created_at, updated_at)
                VALUES (901, 901, 'backfill-pet', 1, 'pet', 'UNKNOWN', 'UNKNOWN', 'UNKNOWN',
                    CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)
                """);
        jdbc.update("""
                INSERT INTO care_records (id, user_id, pet_id, care_item_id, client_request_id, request_hash,
                    record_type, source, occurred_at, time_precision, revision_no, created_at, updated_at)
                VALUES (901, 901, 901, (SELECT id FROM care_items WHERE code = 'MEMO'), 'backfill-record',
                    'hash', 'MANUAL', 'MANUAL', CURRENT_TIMESTAMP, 'EXACT', 1, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)
                """);
        List<String> snapshots = List.of("{\"photoFileId\":11}", "{\"photoFileId\":22}",
                "{\"photoFileId\":null}", "{\"photoFileId\":33}", "{\"photoFileId\":44}", "{}", "bad",
                "{\"photoFileId\":55}", "{\"photoFileId\":66,\"photoFileId\":77}", "{\"photoFileId\":null}");
        for (int index = 0; index < snapshots.size(); index += 2) {
            jdbc.update("""
                    INSERT INTO care_record_revisions
                    (id, care_record_id, change_type, changed_fields_json, before_json, after_json, created_at)
                    VALUES (?, 901, 'EDIT', '[]', ?, ?, CURRENT_TIMESTAMP)
                    """, index + 1, snapshots.get(index), snapshots.get(index + 1));
        }

        var flyway = Flyway.configure().dataSource(dataSource).target("20261130000200").load();
        assertThat(flyway.migrate().migrationsExecuted).isEqualTo(2);
        flyway.validate();

        assertThat(jdbc.queryForList("SELECT before_photo_file_id FROM care_record_revisions ORDER BY id", Long.class))
                .containsExactly(11L, null, 44L, null, null);
        assertThat(jdbc.queryForList("SELECT after_photo_file_id FROM care_record_revisions ORDER BY id", Long.class))
                .containsExactly(22L, 33L, null, 55L, null);
        assertThat(jdbc.queryForList("SELECT photo_refs_unknown FROM care_record_revisions ORDER BY id", Boolean.class))
                .containsExactly(false, false, true, true, true);
        assertThat(jdbc.queryForList("SELECT before_json FROM care_record_revisions ORDER BY id", String.class))
                .containsExactly(snapshots.get(0), snapshots.get(2), snapshots.get(4), snapshots.get(6), snapshots.get(8));
        assertThat(jdbc.queryForObject("SELECT checksum FROM flyway_schema_history WHERE version = '20261130000200'",
                Integer.class)).isNotNull();
    }
}
