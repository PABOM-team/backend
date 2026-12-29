package com.pabom.backend.migration;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.context.ActiveProfiles;

@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:pabom-migration-test;MODE=MySQL;DB_CLOSE_DELAY=-1;DATABASE_TO_LOWER=TRUE",
        "spring.jpa.hibernate.ddl-auto=validate",
        "spring.flyway.enabled=true"
})
@ActiveProfiles("test")
class DatabaseMigrationTest {

    private static final String INITIAL_VERSION = "20261011000100";
    private static final String FILE_VERSION = "20261017000100";
    private static final String PET_VERSION = "20261018000100";
    private static final String ADOPTED_AT_VERSION = "20261018000200";
    private static final String RECORD_VERSION = "20261020000100";
    private static final String PET_SOFT_DELETE_VERSION = "20261021000100";
    private static final String CARE_GUIDELINE_VERSION = "20261022000100";

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private Flyway flyway;

    @Test
    void addsNullableEmailToExistingActiveAndWithdrawnUsers() {
        var dataSource = new DriverManagerDataSource("jdbc:h2:mem:" + UUID.randomUUID()
                + ";MODE=MySQL;DB_CLOSE_DELAY=-1;DATABASE_TO_LOWER=TRUE", "sa", "");
        Flyway.configure().dataSource(dataSource).target("20261205000100").load().migrate();
        var jdbc = new JdbcTemplate(dataSource);
        jdbc.update("""
                INSERT INTO users (id, provider, provider_id, nickname, status, created_at, updated_at, withdrawn_at)
                VALUES (901, 'KAKAO', 'legacy-owner', 'owner', 'ACTIVE', CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, NULL),
                       (902, 'GOOGLE', NULL, NULL, 'WITHDRAWN', CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)
                """);
        jdbc.update("""
                INSERT INTO user_agreements (user_id, agreement_type, version, agreed, agreed_at)
                VALUES (901, 'TERMS', '1.0', TRUE, CURRENT_TIMESTAMP)
                """);

        var upgrade = Flyway.configure().dataSource(dataSource).target("20261206000100").load();
        assertThat(upgrade.migrate().migrationsExecuted).isEqualTo(1);
        upgrade.validate();

        assertThat(jdbc.queryForList("SELECT id FROM users ORDER BY id", Long.class))
                .containsExactly(901L, 902L);
        assertThat(jdbc.queryForList("SELECT email FROM users ORDER BY id", String.class))
                .containsExactly(null, null);
        assertThat(jdbc.queryForList("SELECT status FROM users ORDER BY id", String.class))
                .containsExactly("ACTIVE", "WITHDRAWN");
        assertThat(jdbc.queryForObject("SELECT provider_id FROM users WHERE id = 901", String.class))
                .isEqualTo("legacy-owner");
        assertThat(jdbc.queryForObject("SELECT user_id FROM user_agreements", Long.class)).isEqualTo(901L);
    }

    @Test
    void upgradesExistingFilesWithoutCreatingPendingUploads() {
        var dataSource = new DriverManagerDataSource("jdbc:h2:mem:" + UUID.randomUUID()
                + ";MODE=MySQL;DB_CLOSE_DELAY=-1;DATABASE_TO_LOWER=TRUE", "sa", "");
        Flyway.configure().dataSource(dataSource).target("20261208000200").load().migrate();
        var jdbc = new JdbcTemplate(dataSource);
        jdbc.update("""
                INSERT INTO users (id, provider, provider_id, nickname, status, created_at, updated_at)
                VALUES (901, 'KAKAO', 'legacy-owner', 'owner', 'ACTIVE', CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)
                """);
        jdbc.update("""
                INSERT INTO files (owner_id, purpose, content_type, size_bytes, width, height,
                                   storage_key, status, temp_expires_at, created_at)
                VALUES (901, 'PET_PHOTO', 'image/png', 1, 1, 1, 'files/legacy', 'TEMP',
                        CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)
                """);
        var upgrade = Flyway.configure().dataSource(dataSource).target("20261229000100").load();
        assertThat(upgrade.migrate().migrationsExecuted).isEqualTo(1);
        upgrade.validate();
        assertThat(jdbc.queryForList("SELECT storage_key FROM files", String.class)).containsExactly("files/legacy");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM pending_uploads", Long.class)).isZero();
    }

    @Test
    void preservesPendingStagesWhenAddingFinalCheck() {
        var dataSource = new DriverManagerDataSource("jdbc:h2:mem:" + UUID.randomUUID()
                + ";MODE=MySQL;DB_CLOSE_DELAY=-1;DATABASE_TO_LOWER=TRUE", "sa", "");
        Flyway.configure().dataSource(dataSource).target("20261229000100").load().migrate();
        var jdbc = new JdbcTemplate(dataSource);
        jdbc.update("""
                INSERT INTO pending_uploads(storage_key, created_at, due_at, attempts, recheck)
                VALUES ('files/initial', CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, 0, FALSE),
                       ('files/recheck', CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, 2, TRUE)
                """);
        var upgrade = Flyway.configure().dataSource(dataSource).target("20261229000200").load();
        assertThat(upgrade.migrate().migrationsExecuted).isEqualTo(1);
        upgrade.validate();
        assertThat(jdbc.queryForList("SELECT final_check FROM pending_uploads", Boolean.class))
                .containsExactly(false, false);
        assertThat(jdbc.queryForObject("SELECT attempts FROM pending_uploads WHERE recheck = TRUE", Integer.class))
                .isEqualTo(2);
    }

    @Test
    void appliesAllMigrationsToAnEmptyDatabase() {
        Boolean success = jdbcTemplate.queryForObject(
                "SELECT success FROM flyway_schema_history WHERE version = ?",
                Boolean.class,
                INITIAL_VERSION
        );
        Boolean fileMigrationSuccess = jdbcTemplate.queryForObject(
                "SELECT success FROM flyway_schema_history WHERE version = ?",
                Boolean.class,
                FILE_VERSION
        );
        Boolean petMigrationSuccess = jdbcTemplate.queryForObject(
                "SELECT success FROM flyway_schema_history WHERE version = ?",
                Boolean.class,
                PET_VERSION
        );
        Boolean adoptedAtMigrationSuccess = jdbcTemplate.queryForObject(
                "SELECT success FROM flyway_schema_history WHERE version = ?",
                Boolean.class,
                ADOPTED_AT_VERSION
        );
        Boolean recordMigrationSuccess = jdbcTemplate.queryForObject(
                "SELECT success FROM flyway_schema_history WHERE version = ?",
                Boolean.class,
                RECORD_VERSION
        );
        Boolean petSoftDeleteMigrationSuccess = jdbcTemplate.queryForObject(
                "SELECT success FROM flyway_schema_history WHERE version = ?",
                Boolean.class,
                PET_SOFT_DELETE_VERSION
        );
        Boolean careGuidelineMigrationSuccess = jdbcTemplate.queryForObject(
                "SELECT success FROM flyway_schema_history WHERE version = ?",
                Boolean.class,
                CARE_GUIDELINE_VERSION
        );
        List<String> tables = jdbcTemplate.queryForList(
                """
                SELECT table_name
                  FROM information_schema.tables
                 WHERE table_schema = 'public'
                """,
                String.class
        );

        assertThat(success).isTrue();
        assertThat(fileMigrationSuccess).isTrue();
        assertThat(petMigrationSuccess).isTrue();
        assertThat(adoptedAtMigrationSuccess).isTrue();
        assertThat(recordMigrationSuccess).isTrue();
        assertThat(petSoftDeleteMigrationSuccess).isTrue();
        assertThat(careGuidelineMigrationSuccess).isTrue();
        assertThat(tables).contains(
                "users",
                "refresh_tokens",
                "user_agreements",
                "events",
                "files",
                "species",
                "morphs",
                "life_stages",
                "pets",
                "pet_morphs",
                "care_items",
                "routines",
                "care_records",
                "care_record_revisions"
                ,"care_guideline_versions"
                ,"care_standards"
                ,"care_stage_thresholds"
                ,"care_item_descriptions"
                ,"care_item_code_mappings"
                ,"routine_postponement_events"
        );
    }

    @Test
    void addsNullablePetDeletedAtColumnAndCleanupIndex() {
        var column = jdbcTemplate.queryForMap(
                """
                SELECT data_type, is_nullable
                  FROM information_schema.columns
                 WHERE table_schema = 'public'
                   AND table_name = 'pets'
                   AND column_name = 'deleted_at'
                """
        );
        List<String> indexes = jdbcTemplate.queryForList(
                "SELECT index_name FROM information_schema.indexes "
                        + "WHERE table_schema='public' AND table_name='pets'",
                String.class
        );

        assertThat(column.get("DATA_TYPE").toString()).isEqualToIgnoringCase("timestamp");
        assertThat(column.get("IS_NULLABLE").toString()).isEqualToIgnoringCase("yes");
        assertThat(indexes).contains("idx_pets_deleted_at");
    }

    @Test
    void addsNullableAdoptedAtDateColumn() {
        var column = jdbcTemplate.queryForMap(
                """
                SELECT data_type, is_nullable
                  FROM information_schema.columns
                 WHERE table_schema = 'public'
                   AND table_name = 'pets'
                   AND column_name = 'adopted_at'
                """
        );

        assertThat(column.get("DATA_TYPE").toString()).isEqualToIgnoringCase("date");
        assertThat(column.get("IS_NULLABLE").toString()).isEqualToIgnoringCase("yes");
    }

    @Test
    void addsNullableRoutineFoodNameColumn() {
        var column = jdbcTemplate.queryForMap(
                "SELECT character_maximum_length, is_nullable FROM information_schema.columns "
                        + "WHERE table_schema='public' AND table_name='routines' AND column_name='food_name'");

        assertThat(column.get("CHARACTER_MAXIMUM_LENGTH").toString()).isEqualTo("20");
        assertThat(column.get("IS_NULLABLE").toString()).isEqualToIgnoringCase("yes");
    }

    @Test
    void createsDeclaredConstraintsAndIndexes() {
        List<String> constraints = jdbcTemplate.queryForList(
                """
                SELECT constraint_name
                  FROM information_schema.table_constraints
                 WHERE table_schema = 'public'
                """,
                String.class
        );
        List<String> indexes = jdbcTemplate.queryForList(
                """
                SELECT index_name
                  FROM information_schema.indexes
                 WHERE table_schema = 'public'
                """,
                String.class
        );

        assertThat(constraints).contains(
                "pk_users",
                "uk_users_provider_provider_id",
                "pk_refresh_tokens",
                "uk_refresh_tokens_token_hash",
                "fk_refresh_tokens_user",
                "pk_user_agreements",
                "fk_user_agreements_user",
                "pk_events",
                "fk_events_user",
                "pk_species",
                "uk_species_code",
                "pk_morphs",
                "uk_morphs_species_code",
                "fk_morphs_species",
                "pk_pets",
                "uk_pets_user_client_request",
                "fk_pets_user",
                "fk_pets_species",
                "pk_pet_morphs",
                "fk_pet_morphs_pet",
                "fk_pet_morphs_morph"
                ,"pk_care_items",
                "uk_care_items_code",
                "pk_routines",
                "pk_care_records",
                "uk_care_records_user_client_request",
                "pk_care_record_revisions",
                "fk_care_record_revisions_record",
                "uk_care_records_routine_active_action_date",
                "fk_care_records_guideline_version",
                "pk_routine_postponement_events",
                "fk_routine_postponement_events_routine"
        );
        assertThat(indexes).contains(
                "idx_refresh_tokens_family_id",
                "idx_refresh_tokens_user_id",
                "idx_user_agreements_user_id",
                "idx_events_user_id",
                "idx_morphs_species_id",
                "idx_pets_user_created_at",
                "idx_pet_morphs_morph_id"
                ,"idx_routines_pet_active",
                "idx_care_records_user_occurred",
                "idx_care_record_revisions_record",
                "idx_routine_postponement_events_routine"
        );
    }

    @Test
    void seedsSpeciesMorphsAndLifeStagesExactlyOnce() {
        assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM species", Integer.class)).isEqualTo(3);
        assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM morphs", Integer.class)).isEqualTo(17);
        assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM life_stages", Integer.class)).isEqualTo(3);
        assertThat(jdbcTemplate.queryForList(
                "select code from life_stages order by display_order", String.class))
                .containsExactly("JUVENILE", "ADULT", "UNKNOWN");
        assertThat(jdbcTemplate.queryForObject(
                "select juvenile.code from life_stages unknown_stage "
                        + "join life_stages juvenile on juvenile.id=unknown_stage.guideline_fallback_stage_id "
                        + "where unknown_stage.code='UNKNOWN'", String.class))
                .isEqualTo("JUVENILE");

        flyway.migrate();

        assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM species", Integer.class)).isEqualTo(3);
        assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM morphs", Integer.class)).isEqualTo(17);
    }

    @Test
    void createsPushNotificationTablesWithDuplicatePreventionKeys() {
        List<String> tables = jdbcTemplate.queryForList(
                "SELECT table_name FROM information_schema.tables WHERE table_schema = 'public'",
                String.class);
        List<String> constraints = jdbcTemplate.queryForList(
                "SELECT constraint_name FROM information_schema.table_constraints WHERE table_schema = 'public'",
                String.class);
        List<String> indexes = jdbcTemplate.queryForList(
                "SELECT index_name FROM information_schema.indexes WHERE table_schema = 'public'",
                String.class);

        assertThat(tables).contains("push_tokens", "notification_settings", "notification_logs", "push_tickets");
        assertThat(constraints).contains(
                "pk_push_tokens",
                "uk_push_tokens_token",
                "fk_push_tokens_user",
                "pk_notification_settings",
                "fk_notification_settings_user",
                "pk_notification_logs",
                "uk_notification_logs_user_type_date",
                "fk_notification_logs_user",
                "pk_push_tickets",
                "uk_push_tickets_ticket_id"
        );
        assertThat(indexes).contains("idx_push_tokens_user_id", "idx_push_tickets_created_at");
    }

    @Test
    void doesNotRunVersionedMigrationTwice() {
        assertThat(flyway.migrate().migrationsExecuted).isZero();
    }

    @Test
    void seedsOnlyRecordItemMetadataWithoutInventingGuidelineRanges() {
        assertThat(jdbcTemplate.queryForList(
                "select code from care_items order by id", String.class))
                .containsExactly("FEEDING", "WEIGHT", "SHED", "MEMO");
        var weight = jdbcTemplate.queryForMap(
                "select unit,min_value,max_value from care_items where code='WEIGHT'");
        assertThat(weight.get("UNIT")).isEqualTo("g");
        assertThat(weight.get("MIN_VALUE")).isNull();
        assertThat(weight.get("MAX_VALUE")).isNull();
    }

    @Test
    void createsReusableLegacyCareItemCodeMappingsWithoutImportingCsvData() {
        assertThat(jdbcTemplate.queryForList(
                "select legacy.code || '->' || mapping.guideline_item_code "
                        + "from care_item_code_mappings mapping "
                        + "join care_items legacy on legacy.id=mapping.legacy_care_item_id order by mapping.id",
                String.class))
                .containsExactly("FEEDING->FEED", "SHED->SHED_CHECK");
        assertThat(jdbcTemplate.queryForObject(
                "select count(*) from care_guideline_versions", Integer.class)).isZero();
        assertThat(jdbcTemplate.queryForObject(
                "select count(*) from care_standards", Integer.class)).isZero();
    }
}
