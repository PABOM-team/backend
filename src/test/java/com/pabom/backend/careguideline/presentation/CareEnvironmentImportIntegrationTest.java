package com.pabom.backend.careguideline.presentation;

import static com.pabom.backend.careguideline.domain.type.CareGuidelineImportMode.COMMIT;
import static com.pabom.backend.careguideline.domain.type.CareGuidelineImportMode.DRY_RUN;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.doAnswer;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.pabom.backend.auth.application.port.ServiceTokenPort;
import com.pabom.backend.auth.domain.model.OAuthProvider;
import com.pabom.backend.careguideline.application.command.CareGuidelineImportFiles;
import com.pabom.backend.careguideline.application.service.CareGuidelineImportService;
import com.pabom.backend.careguideline.domain.entity.CareEnvironmentStandard;
import com.pabom.backend.careguideline.domain.error.CareGuidelineErrorCode;
import com.pabom.backend.careguideline.domain.type.CareGuidelineImportMode;
import com.pabom.backend.careguideline.infrastructure.persistence.CareEnvironmentStandardJpaRepository;
import com.pabom.backend.careguideline.infrastructure.persistence.CareGuidelineVersionJpaRepository;
import com.pabom.backend.global.error.BusinessException;
import com.pabom.backend.species.infrastructure.persistence.SpeciesJpaRepository;
import com.pabom.backend.user.domain.aggregate.User;
import com.pabom.backend.user.domain.repository.UserRepository;
import com.pabom.backend.user.domain.type.UserRole;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockMultipartHttpServletRequestBuilder;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:pabom-environment-append;MODE=MySQL;DB_CLOSE_DELAY=-1;DATABASE_TO_LOWER=TRUE",
        "spring.jpa.hibernate.ddl-auto=validate",
        "spring.flyway.enabled=true"
})
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@Transactional
class CareEnvironmentImportIntegrationTest {
    private static final String PATH = "/api/v1/admin/care-standards/environments/import";
    private static final String DATA = "$.success.data";
    private static final String VERSION = "1.2";
    private static final LocalDate EFFECTIVE_FROM = LocalDate.of(2020, 1, 2);
    private static final Path CSV_DIR = Path.of("src/docs/care-guidelines/v1_2");
    private static final String HEADER = "species_code,environment_code,min_value,max_value,unit,description,"
            + "evidence_source_label,source_refs,guideline_version\n";
    private static final String ROW = "LEOPARD,UVB,,,,안내,교재 확인,출처,1.2\n";

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper mapper;
    @Autowired CareGuidelineImportService service;
    @Autowired CareGuidelineVersionJpaRepository versions;
    @Autowired SpeciesJpaRepository species;
    @Autowired UserRepository users;
    @Autowired ServiceTokenPort tokens;
    @Autowired Clock clock;
    @Autowired JdbcTemplate jdbc;
    @MockitoSpyBean CareEnvironmentStandardJpaRepository environments;

    private Long adminId;
    private Long versionId;

    @BeforeAll
    void seedPublishedGuidelineThroughApi92Service() throws Exception {
        adminId = createUser(UserRole.ADMIN, false);
        versionId = importVersion(VERSION, true, EFFECTIVE_FROM, null);
    }

    @Test
    void importsTheOriginalBomFileAndOnlyChangesEnvironmentRows() throws Exception {
        String older = "older-env";
        var olderFile = environment(HEADER + "LEOPARD,OTHER_VERSION_ONLY,,,,안내,교재 확인,출처," + older + "\n");
        Long olderId = importVersion(older, true, EFFECTIVE_FROM.minusDays(1), olderFile);
        var file = csv("environments", "environments_DRAFT", VERSION);
        seedPetData();
        var before = snapshotPreservedTables();
        Map<String, JsonNode> beforeApi = new HashMap<>();
        for (String code : List.of("LEOPARD", "CRESTED", "BALL_PYTHON")) {
            JsonNode data = standards(code);
            assertThat(data.path("guidelineVersion").asText()).isEqualTo(VERSION);
            assertThat(data.path("environments").isArray()).isTrue();
            assertThat(data.path("environments").isEmpty()).isTrue();
            beforeApi.put(code, data.path("lifeStages"));
        }

        mvc.perform(request(VERSION, DRY_RUN, file))
                .andExpect(status().isOk())
                .andExpect(jsonPath(DATA + ".versionLabel").value(VERSION))
                .andExpect(jsonPath(DATA + ".mode").value("DRY_RUN"))
                .andExpect(jsonPath(DATA + ".valid").value(true))
                .andExpect(jsonPath(DATA + ".persisted").value(false))
                .andExpect(jsonPath(DATA + ".environmentsCount").value(17));
        assertThat(environments.existsByGuidelineVersionId(versionId)).isFalse();
        assertThat(snapshotPreservedTables()).isEqualTo(before);

        mvc.perform(request(VERSION, COMMIT, file))
                .andExpect(status().isOk())
                .andExpect(jsonPath(DATA + ".versionLabel").value(VERSION))
                .andExpect(jsonPath(DATA + ".mode").value("COMMIT"))
                .andExpect(jsonPath(DATA + ".valid").value(true))
                .andExpect(jsonPath(DATA + ".persisted").value(true))
                .andExpect(jsonPath(DATA + ".environmentsCount").value(17));

        assertThat(snapshotPreservedTables()).isEqualTo(before);
        assertThat(environmentCodes(olderId)).containsExactly("OTHER_VERSION_ONLY");
        assertThat(environmentCodes(versionId)).hasSize(17).doesNotContain("OTHER_VERSION_ONLY");
        var expectedCounts = Map.of("LEOPARD", 6, "CRESTED", 6, "BALL_PYTHON", 5);
        for (var expected : expectedCounts.entrySet()) {
            JsonNode data = standards(expected.getKey());
            assertThat(data.path("guidelineVersion").asText()).isEqualTo(VERSION);
            assertThat(data.path("lifeStages")).isEqualTo(beforeApi.get(expected.getKey()));
            assertThat(data.path("environments")).hasSize(expected.getValue());
            assertThat(data.path("environments")).extracting(row -> row.path("environmentCode").asText())
                    .isSorted().doesNotContain("OTHER_VERSION_ONLY");
        }
        JsonNode optionalBasking = standards("CRESTED").path("environments").get(0);
        assertThat(optionalBasking.path("environmentCode").asText()).isEqualTo("BASKING_TEMP");
        assertThat(optionalBasking.path("minValue").isNull()).isTrue();
        assertThat(optionalBasking.path("maxValue").isNull()).isTrue();
        assertThat(optionalBasking.path("description").asText()).isEqualTo("필수 아님");
        assertThat(optionalBasking.path("unit").asText()).isEqualTo("C");
        assertThat(optionalBasking.path("evidenceLevel").asText()).isEqualTo("TEXTBOOK");
        assertThat(optionalBasking.path("sourceRefs").asText()).isEqualTo("표 21.2");
        assertThat(standards("BALL_PYTHON").path("environments")).filteredOn(
                row -> row.path("environmentCode").asText().equals("UVB")).singleElement().satisfies(row -> {
                    assertThat(row.path("evidenceLevel").isNull()).isTrue();
                    assertThat(row.path("evidenceSourceLabel").asText()).isEqualTo("추론");
                    assertThat(row.path("sourceRefs").asText()).isEqualTo("p.137, p.145; RVC");
                });
        for (var mode : CareGuidelineImportMode.values()) {
            mvc.perform(request(VERSION, mode, file)).andExpect(status().isConflict())
                    .andExpect(jsonPath("$.error.code").value("ENVIRONMENT_STANDARDS_ALREADY_IMPORTED"));
        }
        assertThat(environmentCodes(versionId)).hasSize(17);
    }

    @Test
    void appliesExistingAuthenticationAndRequestValidation() throws Exception {
        var file = environment(HEADER + ROW);
        mvc.perform(multipart(PATH).file(file).param("versionLabel", VERSION).param("mode", "DRY_RUN"))
                .andExpect(status().isUnauthorized()).andExpect(jsonPath("$.error.code").value("AUTH_REQUIRED"));
        mvc.perform(multipart(PATH).file(file).param("versionLabel", VERSION).param("mode", "DRY_RUN")
                        .header("Authorization", "Bearer invalid"))
                .andExpect(status().isUnauthorized()).andExpect(jsonPath("$.error.code").value("TOKEN_INVALID"));
        mvc.perform(multipart(PATH).file(file).param("versionLabel", VERSION).param("mode", "DRY_RUN")
                        .header("Authorization", bearer(createUser(UserRole.USER, false))))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.error.code").value("ADMIN_REQUIRED"));
        mvc.perform(multipart(PATH).file(file).param("versionLabel", VERSION).param("mode", "DRY_RUN")
                        .header("Authorization", bearer(createUser(UserRole.ADMIN, true))))
                .andExpect(status().isUnauthorized()).andExpect(jsonPath("$.error.code").value("USER_WITHDRAWN"));

        mvc.perform(adminRequest().file(file).param("versionLabel", VERSION).param("mode", "UNKNOWN"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.error.details.field").value("mode"));
        mvc.perform(adminRequest().file(file).param("versionLabel", VERSION))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.error.details.field").value("mode"));
        mvc.perform(adminRequest().file(file).param("mode", "DRY_RUN"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.error.details.field").value("versionLabel"));
        mvc.perform(adminRequest().param("mode", "DRY_RUN").param("versionLabel", VERSION))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.error.details.field").value("environments"));
        mvc.perform(request(" 1.2", DRY_RUN, file)).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.details.errors[0].column").value("versionLabel"));
        assertThat(environmentCodes(versionId)).isEmpty();
    }

    @Test
    void rejectsMissingAndDraftVersionsInBothModes() throws Exception {
        importVersion("draft", false, null, null);
        for (var mode : CareGuidelineImportMode.values()) {
            mvc.perform(request("absent", mode, environment(HEADER + ROW)))
                    .andExpect(status().isNotFound()).andExpect(jsonPath("$.error.code").value("GUIDELINE_VERSION_NOT_FOUND"));
            mvc.perform(request("draft", mode, environment(HEADER + ROW)))
                    .andExpect(status().isConflict()).andExpect(jsonPath("$.error.code").value("GUIDELINE_VERSION_NOT_PUBLISHED"));
        }
    }

    static Stream<Arguments> invalidCsvCases() {
        return Stream.of(
                Arguments.of("", "FILE_REQUIRED", null),
                Arguments.of(HEADER, "REQUIRED_ROW_MISSING", null),
                Arguments.of(HEADER.replace("unit,", "") + ROW, "INVALID_HEADER", null),
                Arguments.of(HEADER + "LEOPARD,UVB,,,,\"닫히지 않음,교재 확인,출처,1.2", "INVALID_CSV", null),
                Arguments.of(HEADER + ROW.replace("안내", "잘못된\"안내"), "INVALID_CSV", null),
                Arguments.of(HEADER + ROW.replace("안내", "\"안내\"뒤쪽 문자"), "INVALID_CSV", null),
                Arguments.of(HEADER + "LEOPARD,UVB,,,,안내,교재 확인,출처", "INVALID_COLUMN_COUNT", null),
                Arguments.of(HEADER + ROW + ROW.replace("UVB", "HEAT_SOURCE").replace(",1.2", ",1.3"),
                        "INVALID_VALUE", "guideline_version"),
                Arguments.of(HEADER + ROW.replace("LEOPARD", "UNREGISTERED"), "REFERENCE_NOT_FOUND", "species_code"),
                Arguments.of(HEADER + ROW.replace("UVB", "uvb"), "INVALID_VALUE", "environment_code"),
                Arguments.of(HEADER + ROW.replace("안내", ""), "REQUIRED_VALUE", "description"),
                Arguments.of(HEADER + ROW.replace("출처", ""), "REQUIRED_VALUE", "source_refs"),
                Arguments.of(HEADER + ROW.replace("교재 확인", "미분류"), "INVALID_VALUE", "evidence_source_label"),
                Arguments.of(HEADER + "LEOPARD,DAY_TEMP,29,27,C,안내,교재 확인,출처,1.2\n", "INVALID_VALUE", "max_value"),
                Arguments.of(HEADER + "LEOPARD,DAY_TEMP,27,,C,안내,교재 확인,출처,1.2\n", "INVALID_VALUE", "max_value"),
                Arguments.of(HEADER + "LEOPARD,DAY_TEMP,27,29,F,안내,교재 확인,출처,1.2\n", "INVALID_VALUE", "unit"),
                Arguments.of(HEADER + "LEOPARD,DAY_TEMP,not-a-number,29,C,안내,교재 확인,출처,1.2\n", "INVALID_VALUE", "min_value"),
                Arguments.of(HEADER + "LEOPARD,HUMIDITY,40,101,%,안내,교재 확인,출처,1.2\n", "INVALID_VALUE", "max_value"),
                Arguments.of(HEADER + ROW + ROW, "DUPLICATED_ROW", "environment_code"));
    }

    @ParameterizedTest
    @MethodSource("invalidCsvCases")
    void validatesCsvInBothModes(String source, String code, String column) throws Exception {
        assertCsvRejected(environment(source), code, column);
    }

    @Test
    void validatesEncodingAndTwoMegabyteCsvLimit() throws Exception {
        assertCsvRejected(new MockMultipartFile("environments", "invalid.csv", "text/csv",
                new byte[]{(byte) 0xC3, 0x28}), "INVALID_ENCODING", null);
        assertCsvRejected(new MockMultipartFile("environments", "too-large.csv", "text/csv",
                new byte[2 * 1024 * 1024 + 1]), "FILE_TOO_LARGE", null);
    }

    @Test
    void requiresActualJuvenileAndAdultStandardsOfTheTargetVersion() throws Exception {
        long id = speciesId("LEOPARD");
        jdbc.update("""
                DELETE FROM care_standards WHERE guideline_version_id = ? AND species_id = ?
                  AND life_stage_id = (SELECT id FROM life_stages WHERE code = 'ADULT')
                """, versionId, id);
        assertCsvRejected(environment(HEADER + ROW), "REFERENCE_NOT_FOUND", "species_code");
        jdbc.update("DELETE FROM care_standards WHERE guideline_version_id = ? AND species_id = ?", versionId, id);
        assertCsvRejected(environment(HEADER + ROW), "REFERENCE_NOT_FOUND", "species_code");
    }

    @Test
    void partialRowsBlockEvenDisjointImportsAfterDryRun() throws Exception {
        var first = environment(HEADER + ROW);
        var disjoint = environment(HEADER + ROW.replace("UVB", "HEAT_SOURCE"));
        mvc.perform(request(VERSION, DRY_RUN, disjoint)).andExpect(status().isOk());
        mvc.perform(request(VERSION, COMMIT, first)).andExpect(status().isOk())
                .andExpect(jsonPath(DATA + ".environmentsCount").value(1));
        var before = jdbc.queryForList("SELECT * FROM care_environment_standards WHERE guideline_version_id = ?", versionId);
        for (var mode : CareGuidelineImportMode.values()) {
            mvc.perform(request(VERSION, mode, disjoint)).andExpect(status().isConflict())
                    .andExpect(jsonPath("$.error.code").value("ENVIRONMENT_STANDARDS_ALREADY_IMPORTED"));
        }
        assertThat(jdbc.queryForList("SELECT * FROM care_environment_standards WHERE guideline_version_id = ?", versionId))
                .isEqualTo(before);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    void onlyOneConcurrentCommitCanWriteEvenWithDisjointCodes(boolean disjoint) throws Exception {
        String label = disjoint ? "race-disjoint" : "race-same";
        Long id = importVersion(label, true, EFFECTIVE_FROM.minusDays(disjoint ? 70 : 71), null);
        String firstRows = ROW + ROW.replace("UVB", "WATER_SUPPLY");
        String secondRows = disjoint ? firstRows.replace("UVB", "OTHER_UVB").replace("WATER_SUPPLY", "OTHER_WATER") : firstRows;
        var first = environment(HEADER + firstRows.replace(",1.2", "," + label));
        var second = environment(HEADER + secondRows.replace(",1.2", "," + label));
        var ready = new CountDownLatch(2);
        try (var executor = Executors.newFixedThreadPool(2)) {
            var attemptOne = executor.submit(() -> concurrentCommit(label, first, ready));
            var attemptTwo = executor.submit(() -> concurrentCommit(label, second, ready));
            assertThat(List.of(attemptOne.get(15, TimeUnit.SECONDS), attemptTwo.get(15, TimeUnit.SECONDS)))
                    .containsExactlyInAnyOrder(true, false);
        }
        List<String> firstBatch = List.of("UVB", "WATER_SUPPLY");
        List<List<String>> allowedBatches = disjoint
                ? List.of(firstBatch, List.of("OTHER_UVB", "OTHER_WATER"))
                : List.of(firstBatch);
        assertThat(allowedBatches).contains(environmentCodes(id));
    }

    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    void rollsBackFirstInsertWhenTheNextInsertViolatesUniqueConstraint() throws Exception {
        String label = "rollback";
        Long id = importVersion(label, true, EFFECTIVE_FROM.minusDays(72), null);
        var file = environment(HEADER + (ROW + ROW.replace("UVB", "HEAT_SOURCE")).replace(",1.2", "," + label));
        doAnswer(invocation -> {
            List<CareEnvironmentStandard> rows = invocation.getArgument(0);
            CareEnvironmentStandard first = environments.saveAndFlush(rows.getFirst());
            assertThat(environments.existsByGuidelineVersionId(id)).isTrue();
            environments.saveAndFlush(CareEnvironmentStandard.of(id, first.getSpeciesId(),
                    first.getEnvironmentCode(), first.getDisplayName(), first.getMinValue(), first.getMaxValue(),
                    first.getUnit(), first.getDescription(), first.getEvidenceLevel(),
                    first.getEvidenceSourceLabel(), first.getSourceRefs()));
            return rows;
        }).when(environments).saveAll(anyList());

        assertThatThrownBy(() -> service.importEnvironments(adminId, label, COMMIT, file))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThat(environmentCodes(id)).isEmpty();
        assertThat(versions.findByVersionLabel(label)).isPresent();
    }

    private boolean concurrentCommit(String label, MockMultipartFile file, CountDownLatch ready) throws InterruptedException {
        ready.countDown();
        assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
        try {
            assertThat(service.importEnvironments(adminId, label, COMMIT, file).persisted()).isTrue();
            return true;
        } catch (BusinessException e) {
            assertThat(e.errorCode()).isEqualTo(CareGuidelineErrorCode.ENVIRONMENT_STANDARDS_ALREADY_IMPORTED);
            return false;
        }
    }

    private void assertCsvRejected(MockMultipartFile file, String code, String column) throws Exception {
        for (var mode : CareGuidelineImportMode.values()) {
            var result = mvc.perform(request(VERSION, mode, file)).andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error.code").value("GUIDELINE_IMPORT_INVALID"))
                    .andReturn().getResponse();
            JsonNode errors = mapper.readTree(result.getContentAsByteArray()).at("/error/details/errors");
            assertThat(errors).anySatisfy(error -> {
                assertThat(error.path("file").asText()).isEqualTo(file.getOriginalFilename());
                assertThat(error.path("code").asText()).isEqualTo(code);
                assertThat(error.path("column").asText(null)).isEqualTo(column);
                if (column != null) assertThat(error.path("row").asInt()).isGreaterThan(1);
            });
        }
        assertThat(environmentCodes(versionId)).isEmpty();
    }

    private MockMultipartHttpServletRequestBuilder request(String version, CareGuidelineImportMode mode, MockMultipartFile file) {
        var request = adminRequest().file(file);
        request.param("versionLabel", version).param("mode", mode.name());
        return request;
    }

    private MockMultipartHttpServletRequestBuilder adminRequest() {
        var request = multipart(PATH);
        request.header("Authorization", bearer(adminId));
        return request;
    }

    private String bearer(Long userId) {
        return "Bearer " + tokens.issueAccessToken(userId, clock.instant()).value();
    }

    private Long createUser(UserRole role, boolean withdrawn) {
        var now = clock.instant();
        User user = User.pending(OAuthProvider.GOOGLE, UUID.randomUUID().toString(), "테스트", now);
        user.activate(now);
        ReflectionTestUtils.setField(user, "role", role);
        if (withdrawn) user.withdraw(now);
        return users.save(user).getId();
    }

    private Long importVersion(String label, boolean publish, LocalDate date, MockMultipartFile environment) throws IOException {
        service.importCsv(adminId, label, COMMIT, publish, date, new CareGuidelineImportFiles(
                csv("stages", "stages_FINAL", label), csv("items", "items_FINAL", label),
                csv("standards", "standards_FINAL", label), csv("stageThresholds", "stage_thresholds_FINAL", label),
                csv("descriptions", "descriptions_FINAL", label), environment));
        return versions.findByVersionLabel(label).orElseThrow().getId();
    }

    private MockMultipartFile csv(String part, String suffix, String label) throws IOException {
        String name = "pabom_v1_2_" + suffix + ".csv";
        byte[] bytes = Files.readAllBytes(CSV_DIR.resolve(name));
        if (!VERSION.equals(label)) {
            bytes = new String(bytes, StandardCharsets.UTF_8).replaceAll(",1\\.2(?=\\R|$)", "," + label)
                    .getBytes(StandardCharsets.UTF_8);
        }
        return new MockMultipartFile(part, name, "text/csv", bytes);
    }

    private MockMultipartFile environment(String text) {
        return new MockMultipartFile("environments", "environments.csv", "text/csv", text.getBytes(StandardCharsets.UTF_8));
    }

    private JsonNode standards(String code) throws Exception {
        var response = mvc.perform(get("/api/v1/species/{speciesId}/care-standards", speciesId(code)))
                .andExpect(status().isOk()).andReturn().getResponse();
        return mapper.readTree(response.getContentAsByteArray()).at("/success/data");
    }

    private long speciesId(String code) {
        return species.findByCode(code).orElseThrow().getId();
    }

    private List<String> environmentCodes(Long id) {
        return jdbc.queryForList("""
                SELECT environment_code FROM care_environment_standards
                WHERE guideline_version_id = ? ORDER BY environment_code
                """, String.class, id);
    }

    private Map<String, List<Map<String, Object>>> snapshotPreservedTables() {
        Map<String, List<Map<String, Object>>> result = new HashMap<>();
        for (String table : List.of("care_guideline_versions", "species", "life_stages", "care_items",
                "care_item_code_mappings", "care_standards", "care_stage_thresholds", "care_item_descriptions",
                "pets", "routines", "care_records", "care_record_revisions")) {
            result.put(table, jdbc.queryForList("SELECT * FROM " + table + " ORDER BY id"));
        }
        for (String table : List.of("pets", "routines", "care_records", "care_record_revisions")) {
            assertThat(result.get(table)).as(table).hasSize(1);
        }
        return result;
    }

    private void seedPetData() {
        jdbc.update("""
                INSERT INTO pets(id, user_id, client_request_id, species_id, name, stage_certainty,
                    sex, sex_certainty, created_at, updated_at)
                VALUES (900, ?, 'seed-pet', ?, '도마뱀', 'UNKNOWN', 'UNKNOWN', 'UNKNOWN',
                    CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)
                """, adminId, speciesId("LEOPARD"));
        jdbc.update("""
                INSERT INTO routines(id, pet_id, care_item_id, active, interval_days, guideline_version_id,
                    next_due_at, updated_at)
                VALUES (900, 900, (SELECT id FROM care_items WHERE code = 'FEED'), TRUE, 9, ?,
                    CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)
                """, versionId);
        jdbc.update("""
                INSERT INTO care_records(id, user_id, pet_id, care_item_id, routine_id, client_request_id,
                    request_hash, record_type, source, occurred_at, time_precision, memo, standard_version_label,
                    revision_no, created_at, updated_at)
                VALUES (900, ?, 900, (SELECT id FROM care_items WHERE code = 'FEED'), 900, 'seed-record', 'hash',
                    'MANUAL', 'MANUAL', CURRENT_TIMESTAMP, 'EXACT', '기존 메모', '1.2', 2,
                    CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)
                """, adminId);
        jdbc.update("""
                INSERT INTO care_record_revisions(id, care_record_id, change_type, changed_fields_json,
                    before_json, after_json, created_at)
                VALUES (900, 900, 'EDIT', '["memo"]', '{}', '{"memo":"기존 메모"}', CURRENT_TIMESTAMP)
                """);
    }
}
