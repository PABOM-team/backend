package com.pabom.backend.careguideline.application.service;

import static org.assertj.core.api.Assertions.*;

import com.pabom.backend.auth.domain.model.OAuthProvider;
import com.pabom.backend.careguideline.application.command.CareGuidelineImportFiles;
import com.pabom.backend.careguideline.domain.error.CareGuidelineErrorCode;
import com.pabom.backend.careguideline.domain.type.*;
import com.pabom.backend.careguideline.infrastructure.persistence.*;
import com.pabom.backend.careguideline.presentation.response.*;
import com.pabom.backend.global.error.BusinessException;
import com.pabom.backend.record.infrastructure.persistence.CareItemJpaRepository;
import com.pabom.backend.species.infrastructure.persistence.SpeciesJpaRepository;
import com.pabom.backend.user.domain.aggregate.User;
import com.pabom.backend.user.domain.repository.UserRepository;
import com.pabom.backend.user.domain.type.*;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.time.*;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.annotation.Transactional;

@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:pabom-guideline-import-test;MODE=MySQL;DB_CLOSE_DELAY=-1;DATABASE_TO_LOWER=TRUE",
        "spring.jpa.hibernate.ddl-auto=validate",
        "spring.flyway.enabled=true"
})
@ActiveProfiles("test")
@Transactional
class CareGuidelineImportServiceIntegrationTest {
    private static final Path CSV_DIR = Path.of("src/docs/care-guidelines/v1_2");

    @Autowired CareGuidelineImportService service;
    @Autowired UserRepository users;
    @Autowired CareGuidelineVersionJpaRepository versions;
    @Autowired CareStandardJpaRepository standards;
    @Autowired CareStageThresholdJpaRepository thresholds;
    @Autowired CareItemDescriptionJpaRepository descriptions;
    @Autowired CareItemCodeMappingJpaRepository mappings;
    @Autowired CareItemJpaRepository items;
    @Autowired CareEnvironmentStandardJpaRepository environments;
    @Autowired ApplicableCareGuidelineService applicable;
    @Autowired SpeciesCareStandardsQueryService query;
    @Autowired SpeciesJpaRepository species;
    @Autowired JdbcTemplate jdbc;

    @Test
    void dryRunValidatesAllFiveFilesWithoutChangingDatabase() throws Exception {
        Long adminId = user(UserRole.ADMIN).getId();

        CareGuidelineImportResponse response = service.importCsv(adminId, "1.2",
                CareGuidelineImportMode.DRY_RUN, false, null, files());

        assertThat(response.valid()).isTrue();
        assertThat(response.persisted()).isFalse();
        assertThat(response.counts()).isEqualTo(new CareGuidelineImportResponse.ImportCounts(3, 10, 46, 5, 14, 0));
        assertThat(versions.count()).isZero();
        assertThat(standards.count()).isZero();
        assertThat(items.findByCode("FEED")).isEmpty();
        assertThat(mappings.findAll()).allMatch(mapping -> mapping.getGuidelineCareItemId() == null);
    }

    @Test
    void commitStoresAllDataAndLinksLegacyItemMappings() throws Exception {
        Long adminId = user(UserRole.ADMIN).getId();

        CareGuidelineImportResponse response = service.importCsv(adminId, "1.2",
                CareGuidelineImportMode.COMMIT, false, null, files());

        assertThat(response.persisted()).isTrue();
        assertThat(response.status()).isEqualTo(GuidelineVersionStatus.DRAFT);
        var version = versions.findByVersionLabel("1.2").orElseThrow();
        assertThat(standards.findAllByGuidelineVersionId(version.getId())).hasSize(46);
        assertThat(thresholds.findAllByGuidelineVersionId(version.getId())).hasSize(5);
        assertThat(descriptions.findAllByGuidelineVersionId(version.getId())).hasSize(14);
        assertThat(items.findByCode("FEED")).isPresent();
        assertThat(items.findByCode("SHED_CHECK")).isPresent();
        assertThat(items.findByCode("FEEDING")).isPresent();
        assertThat(items.findByCode("SHED")).isPresent();
        assertThat(mappings.findByGuidelineItemCode("FEED").orElseThrow().getGuidelineCareItemId()).isNotNull();
        assertThat(mappings.findByGuidelineItemCode("SHED_CHECK").orElseThrow().getGuidelineCareItemId()).isNotNull();
    }

    @Test
    void commitPublishesWithEffectiveDate() throws Exception {
        Long adminId = user(UserRole.ADMIN).getId();
        LocalDate effectiveFrom = LocalDate.of(2026, 11, 1);

        service.importCsv(adminId, "1.2", CareGuidelineImportMode.COMMIT,
                true, effectiveFrom, files());

        var version = versions.findByVersionLabel("1.2").orElseThrow();
        assertThat(version.getStatus()).isEqualTo(GuidelineVersionStatus.PUBLISHED);
        assertThat(version.getEffectiveFrom()).isEqualTo(effectiveFrom);
        assertThat(version.getPublishedAt()).isNotNull();
    }

    @Test
    void rejectsDuplicateVersion() throws Exception {
        Long adminId = user(UserRole.ADMIN).getId();
        service.importCsv(adminId, "1.2", CareGuidelineImportMode.COMMIT, false, null, files());

        assertThatThrownBy(() -> service.importCsv(adminId, "1.2", CareGuidelineImportMode.COMMIT,
                false, null, files()))
                .isInstanceOfSatisfying(BusinessException.class, exception ->
                        assertThat(exception.errorCode()).isEqualTo(CareGuidelineErrorCode.GUIDELINE_VERSION_DUPLICATED));
    }

    @Test
    void reportsHeaderAndRequiredValueLocationsAndDoesNotPersist() throws Exception {
        Long adminId = user(UserRole.ADMIN).getId();
        CareGuidelineImportFiles invalid = files();
        String stages = new String(invalid.stages().getBytes(), StandardCharsets.UTF_8)
                .replaceFirst("stage_code", "wrong_header");
        String items = new String(invalid.items().getBytes(), StandardCharsets.UTF_8)
                .replace("FEED,급여,FEED", "FEED,,FEED");
        invalid = new CareGuidelineImportFiles(csv("stages", stages), csv("items", items),
                invalid.standards(), invalid.stageThresholds(), invalid.descriptions());

        CareGuidelineImportFiles requestFiles = invalid;
        assertThatThrownBy(() -> service.importCsv(adminId, "1.2", CareGuidelineImportMode.COMMIT,
                false, null, requestFiles))
                .isInstanceOfSatisfying(BusinessException.class, exception -> {
                    assertThat(exception.errorCode()).isEqualTo(CareGuidelineErrorCode.GUIDELINE_IMPORT_INVALID);
                    CareGuidelineImportErrorDetails details = (CareGuidelineImportErrorDetails) exception.details();
                    List<ImportValidationIssue> issues = details.errors();
                    assertThat(details.counts().standards()).isEqualTo(46);
                    assertThat(issues).anyMatch(issue -> issue.file().equals("stages.csv") && issue.row() == 1
                            && issue.code().equals("INVALID_HEADER"));
                    assertThat(issues).anyMatch(issue -> issue.file().equals("items.csv") && issue.row() == 2
                            && issue.column().equals("item_name") && issue.code().equals("REQUIRED_VALUE"));
                });
        assertThat(versions.count()).isZero();
    }

    @Test
    void reportsDuplicateAndReferenceErrorsAndRollsBackCommit() throws Exception {
        Long adminId = user(UserRole.ADMIN).getId();
        CareGuidelineImportFiles valid = files();
        String standardsText = new String(valid.standards().getBytes(), StandardCharsets.UTF_8);
        String firstDataRow = standardsText.lines().skip(1).findFirst().orElseThrow();
        standardsText = standardsText.replaceFirst("LEOPARD,JUVENILE,FEED", "NO_SPECIES,JUVENILE,FEED")
                + System.lineSeparator() + firstDataRow + System.lineSeparator() + firstDataRow;
        CareGuidelineImportFiles invalid = new CareGuidelineImportFiles(valid.stages(), valid.items(),
                csv("standards", standardsText), valid.stageThresholds(), valid.descriptions());

        assertThatThrownBy(() -> service.importCsv(adminId, "1.2", CareGuidelineImportMode.COMMIT,
                false, null, invalid))
                .isInstanceOfSatisfying(BusinessException.class, exception -> {
                    CareGuidelineImportErrorDetails details = (CareGuidelineImportErrorDetails) exception.details();
                    List<ImportValidationIssue> issues = details.errors();
                    assertThat(issues).anyMatch(issue -> issue.code().equals("REFERENCE_NOT_FOUND"));
                    assertThat(issues).anyMatch(issue -> issue.code().equals("DUPLICATED_ROW"));
                });
        assertThat(versions.count()).isZero();
        assertThat(standards.count()).isZero();
    }

    @Test
    void requiresAdminRole() throws Exception {
        Long userId = user(UserRole.USER).getId();

        assertThatThrownBy(() -> service.importCsv(userId, "1.2", CareGuidelineImportMode.DRY_RUN,
                false, null, files()))
                .isInstanceOfSatisfying(BusinessException.class, exception ->
                        assertThat(exception.errorCode()).isEqualTo(CareGuidelineErrorCode.ADMIN_REQUIRED));
    }

    @Test
    void rejectsOutOfRangeCycleAndUnknownStandard() throws Exception {
        Long adminId = user(UserRole.ADMIN).getId();
        CareGuidelineImportFiles valid = files();
        String standardsText = new String(valid.standards().getBytes(), StandardCharsets.UTF_8)
                .replaceFirst("LEOPARD,JUVENILE,FEED,1,1,2", "LEOPARD,UNKNOWN,FEED,9,1,2");
        CareGuidelineImportFiles invalid = new CareGuidelineImportFiles(valid.stages(), valid.items(),
                csv("standards", standardsText), valid.stageThresholds(), valid.descriptions());

        assertThatThrownBy(() -> service.importCsv(adminId, "1.2", CareGuidelineImportMode.DRY_RUN,
                false, null, invalid))
                .isInstanceOfSatisfying(BusinessException.class, exception -> {
                    CareGuidelineImportErrorDetails details = (CareGuidelineImportErrorDetails) exception.details();
                    List<ImportValidationIssue> issues = details.errors();
                    assertThat(issues).anyMatch(issue -> "stage_code".equals(issue.column())
                            && issue.message().contains("UNKNOWN"));
                    assertThat(issues).anyMatch(issue -> "default_cycle_days".equals(issue.column()));
                });
        assertThat(versions.count()).isZero();
    }

    @Test
    void importsOriginalBomCsvAndQueriesOnlyTheApplicableVersion() throws Exception {
        Long adminId = user(UserRole.ADMIN).getId();
        LocalDate initialDate = LocalDate.of(2020, 1, 1);
        LocalDate nextDate = initialDate.plusDays(1);
        Long crestedId = species.findByCode("CRESTED").orElseThrow().getId();
        Long pythonId = species.findByCode("BALL_PYTHON").orElseThrow().getId();
        service.importCsv(adminId, "legacy", CareGuidelineImportMode.COMMIT, true, initialDate,
                withVersion("legacy", files()));
        assertThat(query.get(crestedId).environments()).isEmpty();
        int routineCount = jdbc.queryForObject("SELECT COUNT(*) FROM routines", Integer.class);
        int recordCount = jdbc.queryForObject("SELECT COUNT(*) FROM care_records", Integer.class);

        var request = withEnvironment(files(), file("environments", "pabom_v1_2_environments_DRAFT.csv"));
        var dryRun = service.importCsv(adminId, "1.2", CareGuidelineImportMode.DRY_RUN, true, nextDate, request);
        assertThat(dryRun.counts().environments()).isEqualTo(17);
        assertThat(dryRun.persisted()).isFalse();
        assertThat(environments.count()).isZero();
        assertThat(versions.count()).isEqualTo(1);
        assertThat(applicable.requireApplicable().getVersionLabel()).isEqualTo("legacy");

        var commit = service.importCsv(adminId, "1.2", CareGuidelineImportMode.COMMIT, true, nextDate, request);
        assertThat(commit.counts()).isEqualTo(dryRun.counts());
        assertThat(environments.count()).isEqualTo(17);
        var crested = query.get(crestedId);
        assertThat(crested.guidelineVersion()).isEqualTo("1.2");
        assertThat(crested.environments()).filteredOn(row -> row.environmentCode().equals("BASKING_TEMP"))
                .singleElement().satisfies(row -> {
                    assertThat(row.minValue()).isNull();
                    assertThat(row.maxValue()).isNull();
                    assertThat(row.unit()).isEqualTo("C");
                    assertThat(row.description()).isEqualTo("필수 아님");
                });
        assertThat(crested.environments()).filteredOn(row -> row.environmentCode().equals("HUMIDITY"))
                .singleElement().satisfies(row -> {
                    assertThat(row.minValue()).isEqualByComparingTo("50");
                    assertThat(row.maxValue()).isEqualByComparingTo("70");
                    assertThat(row.evidenceLevel()).isEqualTo("TEAM_JUDGMENT");
                    assertThat(row.sourceRefs()).isEqualTo("RVC, RSPCA; p.158");
                });
        assertThat(query.get(pythonId).environments()).noneMatch(row -> row.environmentCode().equals("BASKING_TEMP"));
        assertThat(query.get(pythonId).environments()).filteredOn(row -> row.environmentCode().equals("UVB"))
                .singleElement().satisfies(row -> {
                    assertThat(row.minValue()).isNull();
                    assertThat(row.unit()).isNull();
                    assertThat(row.evidenceSourceLabel()).isEqualTo("추론");
                    assertThat(row.evidenceLevel()).isNull();
                });
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM routines", Integer.class)).isEqualTo(routineCount);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM care_records", Integer.class)).isEqualTo(recordCount);

        // 새로 게시한 버전에 환경 CSV가 없으면 직전 버전 데이터를 섞어서 반환하지 않는다.
        service.importCsv(adminId, "next", CareGuidelineImportMode.COMMIT, true, nextDate.plusDays(1),
                withVersion("next", files()));
        assertThat(query.get(crestedId).environments()).isEmpty();
        assertThat(environments.count()).isEqualTo(17);
    }

    @Test
    void reportsInvalidEnvironmentRowsInDryRunAndCommit() throws Exception {
        Long adminId = user(UserRole.ADMIN).getId();
        String csv = """
                species_code,environment_code,min_value,max_value,unit,description,evidence_source_label,source_refs,guideline_version
                NO_SPECIES,DAY_TEMP,25,29,C,안내,교재 확인,출처,1.2
                LEOPARD,DAY_TEMP,35,29,C,안내,교재 확인,출처,1.2
                LEOPARD,DAY_TEMP,xx,29,F,안내,교재 확인,출처,1.2
                LEOPARD,HUMIDITY,-1,101,%,안내,교재 확인,출처,1.2
                LEOPARD,UVB,,,,,기타,출처,1.1
                LEOPARD,NIGHT_TEMP,,,,안내,교재 확인,출처,1.2
                """;
        var request = withEnvironment(files(), csv("environments", csv));
        for (CareGuidelineImportMode mode : CareGuidelineImportMode.values()) {
            assertThatThrownBy(() -> service.importCsv(adminId, "1.2", mode, false, null, request))
                    .isInstanceOfSatisfying(BusinessException.class, error -> {
                        assertThat(error.errorCode()).isEqualTo(CareGuidelineErrorCode.GUIDELINE_IMPORT_INVALID);
                        var details = (CareGuidelineImportErrorDetails) error.details();
                        assertThat(details.errors()).allMatch(issue -> "environments.csv".equals(issue.file()));
                        assertThat(details.errors()).extracting(ImportValidationIssue::row,
                                ImportValidationIssue::column, ImportValidationIssue::code).containsExactlyInAnyOrder(
                                tuple(2, "species_code", "REFERENCE_NOT_FOUND"),
                                tuple(3, "max_value", "INVALID_VALUE"),
                                tuple(4, "min_value", "INVALID_VALUE"),
                                tuple(4, "environment_code", "DUPLICATED_ROW"),
                                tuple(4, "unit", "INVALID_VALUE"),
                                tuple(5, "min_value", "INVALID_VALUE"),
                                tuple(5, "max_value", "INVALID_VALUE"),
                                tuple(6, "evidence_source_label", "INVALID_VALUE"),
                                tuple(6, "description", "REQUIRED_VALUE"),
                                tuple(6, "guideline_version", "INVALID_VALUE"),
                                tuple(7, "min_value", "INVALID_VALUE"),
                                tuple(7, "unit", "INVALID_VALUE"));
                    });
        }
        assertThat(versions.count()).isZero();
        assertThat(environments.count()).isZero();
    }

    @Test
    void refusesToPublishWhenCatalogSpeciesLosesItsAdultStandards() throws Exception {
        Long adminId = user(UserRole.ADMIN).getId();
        var original = files();
        String incomplete = String.join("\n", new String(original.standards().getBytes(), StandardCharsets.UTF_8)
                .lines().filter(line -> !line.startsWith("BALL_PYTHON,ADULT,")).toList());
        String environment = """
                species_code,environment_code,min_value,max_value,unit,description,evidence_source_label,source_refs,guideline_version
                LEOPARD,DAY_TEMP,25,29,C,25~29°C,교재 확인,"표 21.2, 표 16.1",1.2
                """;
        var request = new CareGuidelineImportFiles(original.stages(), original.items(), csv("standards", incomplete),
                original.stageThresholds(), original.descriptions(), csv("environments", environment));
        assertThatThrownBy(() -> service.importCsv(adminId, "1.2", CareGuidelineImportMode.COMMIT, true,
                LocalDate.of(2026, 11, 1), request)).isInstanceOfSatisfying(BusinessException.class, error -> {
                    assertThat(error.errorCode()).isEqualTo(CareGuidelineErrorCode.GUIDELINE_IMPORT_INVALID);
                    var details = (CareGuidelineImportErrorDetails) error.details();
                    assertThat(details.errors()).singleElement().satisfies(issue -> {
                        assertThat(issue.file()).isEqualTo("standards.csv");
                        assertThat(issue.code()).isEqualTo("REQUIRED_ROW_MISSING");
                        assertThat(issue.message()).contains("BALL_PYTHON");
                    });
                });
        assertThat(versions.count()).isZero();
        assertThat(environments.count()).isZero();
    }

    @Test
    void rejectsWrongEnvironmentHeaderAndMalformedUtf8() throws Exception {
        Long adminId = user(UserRole.ADMIN).getId();
        var wrongHeader = csv("environments", "wrong_header");
        var malformed = new MockMultipartFile("environments", "environments.csv", "text/csv",
                new byte[]{(byte) 0xC3, 0x28});
        assertEnvironmentFileError(adminId, wrongHeader, "INVALID_HEADER");
        assertEnvironmentFileError(adminId, malformed, "INVALID_ENCODING");
    }

    private void assertEnvironmentFileError(Long adminId, MockMultipartFile file, String code) throws IOException {
        var request = withEnvironment(files(), file);
        assertThatThrownBy(() -> service.importCsv(adminId, "1.2", CareGuidelineImportMode.DRY_RUN,
                false, null, request)).isInstanceOfSatisfying(BusinessException.class, error -> {
                    var details = (CareGuidelineImportErrorDetails) error.details();
                    assertThat(details.errors()).singleElement().satisfies(issue -> {
                        assertThat(issue.file()).isEqualTo("environments.csv");
                        assertThat(issue.code()).isEqualTo(code);
                    });
                });
    }

    private CareGuidelineImportFiles withEnvironment(CareGuidelineImportFiles files, MockMultipartFile environment) {
        return new CareGuidelineImportFiles(files.stages(), files.items(), files.standards(),
                files.stageThresholds(), files.descriptions(), environment);
    }

    private CareGuidelineImportFiles withVersion(String version, CareGuidelineImportFiles files) throws IOException {
        return new CareGuidelineImportFiles(files.stages(), files.items(),
                csv("standards", withVersion(version, files.standards().getBytes())),
                csv("stageThresholds", withVersion(version, files.stageThresholds().getBytes())),
                csv("descriptions", withVersion(version, files.descriptions().getBytes())));
    }

    private String withVersion(String version, byte[] bytes) {
        return new String(bytes, StandardCharsets.UTF_8).replaceAll(",1\\.2(?=\\R|$)", "," + version);
    }

    private User user(UserRole role) {
        User user = User.pending(OAuthProvider.GOOGLE, "guideline-" + role + "-" + System.nanoTime(),
                "관리자", Instant.now());
        ReflectionTestUtils.setField(user, "role", role);
        ReflectionTestUtils.setField(user, "status", UserStatus.ACTIVE);
        return users.save(user);
    }

    private CareGuidelineImportFiles files() throws IOException {
        return new CareGuidelineImportFiles(
                file("stages", "pabom_v1_2_stages_FINAL.csv"),
                file("items", "pabom_v1_2_items_FINAL.csv"),
                file("standards", "pabom_v1_2_standards_FINAL.csv"),
                file("stageThresholds", "pabom_v1_2_stage_thresholds_FINAL.csv"),
                file("descriptions", "pabom_v1_2_descriptions_FINAL.csv"));
    }

    private MockMultipartFile file(String part, String name) throws IOException {
        return new MockMultipartFile(part, name, "text/csv", Files.readAllBytes(CSV_DIR.resolve(name)));
    }

    private MockMultipartFile csv(String part, String content) {
        return new MockMultipartFile(part, part + ".csv", "text/csv", content.getBytes(StandardCharsets.UTF_8));
    }
}
