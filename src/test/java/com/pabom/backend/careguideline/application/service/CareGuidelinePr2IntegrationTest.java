package com.pabom.backend.careguideline.application.service;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.BDDMockito.given;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.pabom.backend.auth.domain.model.OAuthProvider;
import com.pabom.backend.auth.infrastructure.token.ServiceTokenProvider;
import com.pabom.backend.careguideline.application.command.CareGuidelineImportFiles;
import com.pabom.backend.careguideline.application.csv.Utf8CsvParser;
import com.pabom.backend.careguideline.domain.error.CareGuidelineErrorCode;
import com.pabom.backend.careguideline.presentation.response.ImportValidationIssue;
import com.pabom.backend.careguideline.application.result.PetRoutineResult;
import com.pabom.backend.careguideline.application.result.TodayEmptyReason;
import com.pabom.backend.careguideline.application.result.TodayResult;
import com.pabom.backend.careguideline.application.result.TodayTaskStatus;
import com.pabom.backend.careguideline.domain.type.CareGuidelineImportMode;
import com.pabom.backend.careguideline.domain.entity.CareGuidelineVersion;
import com.pabom.backend.careguideline.domain.entity.CareStandard;
import com.pabom.backend.careguideline.domain.error.CareGuidelineQueryErrorCode;
import com.pabom.backend.careguideline.infrastructure.persistence.CareGuidelineVersionJpaRepository;
import com.pabom.backend.careguideline.infrastructure.persistence.CareStandardJpaRepository;
import com.pabom.backend.global.error.BusinessException;
import com.pabom.backend.event.infrastructure.persistence.LoginEventJpaRepository;
import com.pabom.backend.file.application.port.FileStoragePort;
import com.pabom.backend.pet.application.command.CreatePetCommand;
import com.pabom.backend.pet.application.command.PatchValue;
import com.pabom.backend.pet.application.command.UpdatePetCommand;
import com.pabom.backend.pet.application.result.PetResult;
import com.pabom.backend.pet.application.service.PetCommandService;
import com.pabom.backend.pet.domain.error.PetErrorCode;
import com.pabom.backend.pet.domain.type.Certainty;
import com.pabom.backend.pet.domain.type.Sex;
import com.pabom.backend.record.domain.entity.CareItem;
import com.pabom.backend.record.domain.entity.CareRecord;
import com.pabom.backend.record.domain.entity.Routine;
import com.pabom.backend.record.domain.type.CycleSource;
import com.pabom.backend.record.domain.type.FeedingOutcome;
import com.pabom.backend.record.domain.type.RecordType;
import com.pabom.backend.record.domain.type.TimePrecision;
import com.pabom.backend.record.infrastructure.persistence.CareItemJpaRepository;
import com.pabom.backend.record.infrastructure.persistence.CareRecordJpaRepository;
import com.pabom.backend.record.infrastructure.persistence.RoutineJpaRepository;
import com.pabom.backend.careguideline.presentation.request.UpdateRoutineRequest;
import com.pabom.backend.careguideline.presentation.request.PostponeRoutineRequest;
import com.pabom.backend.global.error.BaseErrorCode;
import com.pabom.backend.record.domain.error.RoutineErrorCode;
import com.pabom.backend.record.domain.error.RecordErrorCode;
import com.pabom.backend.record.application.service.RecordService;
import com.pabom.backend.record.presentation.request.CreateRecordRequest;
import com.pabom.backend.record.presentation.request.UpdateRecordRequest;
import com.pabom.backend.species.domain.entity.LifeStage;
import com.pabom.backend.species.domain.entity.Species;
import com.pabom.backend.species.infrastructure.persistence.LifeStageJpaRepository;
import com.pabom.backend.species.infrastructure.persistence.SpeciesJpaRepository;
import com.pabom.backend.user.domain.aggregate.User;
import com.pabom.backend.user.domain.repository.UserRepository;
import com.pabom.backend.user.domain.type.UserRole;
import com.pabom.backend.user.domain.type.UserStatus;
import java.io.IOException;
import jakarta.persistence.EntityManager;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.time.*;
import java.util.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:pabom-guideline-pr2-test;MODE=MySQL;DB_CLOSE_DELAY=-1;DATABASE_TO_LOWER=TRUE",
        "spring.jpa.hibernate.ddl-auto=validate",
        "spring.flyway.enabled=true"
})
@ActiveProfiles("test")
@AutoConfigureMockMvc
@Import(CareGuidelinePr2IntegrationTest.FixedClockConfig.class)
@Transactional
class CareGuidelinePr2IntegrationTest {
    private static final Path CSV_DIR = Path.of("src/docs/care-guidelines/v1_2");
    private static final Instant NOW = Instant.parse("2026-11-01T03:00:00Z");

    @Autowired CareGuidelineImportService importService;
    @Autowired SpeciesCareStandardsQueryService standardsQueryService;
    @Autowired PetRoutineQueryService routineQueryService;
    @Autowired PetCommandService petCommandService;
    @Autowired UserRepository users;
    @Autowired SpeciesJpaRepository species;
    @Autowired LifeStageJpaRepository stages;
    @Autowired RoutineJpaRepository routines;
    @Autowired CareItemJpaRepository items;
    @Autowired CareGuidelineVersionJpaRepository versions;
    @Autowired CareStandardJpaRepository standards;
    @Autowired ApplicableCareGuidelineService applicableGuidelines;
    @Autowired TodayQueryService todayQueryService;
    @Autowired RoutineCommandService routineCommandService;
    @Autowired CareRecordJpaRepository records;
    @Autowired LoginEventJpaRepository events;
    @Autowired RecordService recordService;
    @Autowired RoutineActionService routineActionService;
    @Autowired EntityManager entityManager;
    @Autowired JdbcTemplate jdbc;
    @Autowired MockMvc mvc;
    @Autowired ServiceTokenProvider tokens;
    @Autowired ObjectMapper mapper;
    @Autowired Utf8CsvParser csvParser;
    @Autowired FixedClockConfig clockConfig;
    @MockitoBean FileStoragePort storage;

    User admin;
    User owner;
    User other;
    Species leopard;

    @BeforeEach
    void setUp() throws Exception {
        admin = user("admin", UserRole.ADMIN);
        owner = user("owner", UserRole.USER);
        other = user("other", UserRole.USER);
        importService.importCsv(admin.getId(), "1.2", CareGuidelineImportMode.COMMIT,
                true, LocalDate.of(2026, 11, 1), files());
        leopard = species.findByCode("LEOPARD").orElseThrow();
    }

    @Test
    void returnsPublishedStandardsForBothStagesAndUnknownFallbackWithCommonDescription() {
        var result = standardsQueryService.get(leopard.getId());

        assertThat(result.guidelineVersion()).isEqualTo("1.2");
        assertThat(result.lifeStages()).extracting(stage -> stage.lifeStage())
                .containsExactly("JUVENILE", "ADULT", "UNKNOWN");
        assertThat(result.lifeStages().get(2).appliedLifeStage()).isEqualTo("JUVENILE");
        assertThat(result.lifeStages().get(2).careItems()).isEqualTo(result.lifeStages().getFirst().careItems());
        assertThat(result.lifeStages().getFirst().careItems())
                .filteredOn(item -> item.careItemCode().equals("WEIGHT"))
                .singleElement().extracting(item -> item.description()).isNotNull();
    }

    @Test
    void publishesSixFileSuccessorToExistingV12AndPreservesExistingPetData() throws Exception {
        String environmentFileName = "pabom_v1_2_environments_DRAFT.csv";
        var legacyFiles = files();
        var originalEnvironment = file("environments", environmentFileName);
        var duplicate = new CareGuidelineImportFiles(legacyFiles.stages(), legacyFiles.items(), legacyFiles.standards(),
                legacyFiles.stageThresholds(), legacyFiles.descriptions(), originalEnvironment);
        assertThatThrownBy(() -> importService.importCsv(admin.getId(), "1.2", CareGuidelineImportMode.DRY_RUN,
                true, LocalDate.of(2026, 11, 1), duplicate)).isInstanceOfSatisfying(BusinessException.class,
                        error -> assertThat(error.errorCode()).isEqualTo(CareGuidelineErrorCode.GUIDELINE_VERSION_DUPLICATED));

        PetResult pet = petCommandService.create(owner.getId(), command(UUID.randomUUID(), null, Certainty.UNKNOWN));
        Map<String, Routine> petRoutines = routinesByCode(pet.id());
        UpdateRoutineRequest customize = new UpdateRoutineRequest();
        customize.setIntervalDays(5);
        routineCommandService.update(owner.getId(), petRoutines.get("FEED").getId(), customize);
        saveRecord(pet.id(), petRoutines.get("WATER"), NOW.minusSeconds(60), RecordType.DONE, null);
        entityManager.flush();
        entityManager.clear();

        var beforeRoutines = jdbc.queryForList("SELECT * FROM routines WHERE pet_id = ? ORDER BY id", pet.id());
        var beforeRecords = jdbc.queryForList("SELECT * FROM care_records WHERE pet_id = ? ORDER BY id", pet.id());
        var beforeResponse = routineQueryService.get(owner.getId(), pet.id());
        assertThat(beforeRoutines).isNotEmpty();
        assertThat(beforeRecords).hasSize(1);
        assertThat(beforeResponse).anyMatch(row -> "1.2".equals(row.guidelineVersion()))
                .anyMatch(row -> row.cycleSource() == CycleSource.USER_CUSTOM && row.intervalDays() == 5);
        assertThat(readSpeciesStandards(leopard.getId()).path("environments").isEmpty()).isTrue();

        // 이 테스트의 고정 시각보다 하루 뒤에 게시한 뒤, 적용 버전 선택은 날짜를 넘긴 시계로 검증한다.
        LocalDate effectiveFrom = LocalDate.of(2026, 11, 2);
        var successor = new CareGuidelineImportFiles(legacyFiles.stages(), legacyFiles.items(),
                relabel(legacyFiles.standards()), relabel(legacyFiles.stageThresholds()),
                relabel(legacyFiles.descriptions()), relabel(originalEnvironment));
        var dryRun = importService.importCsv(admin.getId(), "1.2-env", CareGuidelineImportMode.DRY_RUN,
                true, effectiveFrom, successor);
        assertThat(dryRun.persisted()).isFalse();
        assertThat(dryRun.counts().environments()).isEqualTo(17);
        assertThat(versions.findByVersionLabel("1.2-env")).isEmpty();
        var committed = importService.importCsv(admin.getId(), "1.2-env", CareGuidelineImportMode.COMMIT,
                true, effectiveFrom, successor);
        assertThat(committed.counts()).isEqualTo(dryRun.counts());
        entityManager.flush();
        entityManager.clear();
        assertThat(readSpeciesStandards(leopard.getId()).path("guidelineVersion").asText()).isEqualTo("1.2");

        clockConfig.setNow(NOW.plus(Duration.ofDays(1)));
        try {
            assertAllEnvironmentRowsMatchOriginal(originalEnvironment);
            assertThat(routineQueryService.get(owner.getId(), pet.id())).isEqualTo(beforeResponse);
            assertThat(jdbc.queryForList("SELECT * FROM routines WHERE pet_id = ? ORDER BY id", pet.id()))
                    .isEqualTo(beforeRoutines);
            assertThat(jdbc.queryForList("SELECT * FROM care_records WHERE pet_id = ? ORDER BY id", pet.id()))
                    .isEqualTo(beforeRecords);
        } finally {
            clockConfig.setNow(NOW);
        }
    }

    private JsonNode readSpeciesStandards(Long speciesId) throws Exception {
        var response = mvc.perform(get("/api/v1/species/{speciesId}/care-standards", speciesId))
                .andExpect(status().isOk()).andReturn().getResponse();
        return mapper.readTree(response.getContentAsByteArray()).at("/success/data");
    }

    private void assertAllEnvironmentRowsMatchOriginal(MockMultipartFile original) throws Exception {
        List<ImportValidationIssue> issues = new ArrayList<>();
        var table = csvParser.parse("environments", original, List.of("species_code", "environment_code",
                "min_value", "max_value", "unit", "description", "evidence_source_label", "source_refs",
                "guideline_version"), issues);
        assertThat(issues).isEmpty();
        assertThat(table.rows()).hasSize(17);
        Map<String, JsonNode> bySpeciesAndCode = new HashMap<>();
        for (Species entry : species.findAll()) {
            JsonNode data = readSpeciesStandards(entry.getId());
            assertThat(data.path("guidelineVersion").asText()).isEqualTo("1.2-env");
            assertThat(data.path("lifeStages")).hasSize(3);
            for (JsonNode row : data.path("environments")) {
                assertThat(bySpeciesAndCode.put(entry.getCode() + "/" + row.path("environmentCode").asText(), row))
                        .isNull();
            }
        }
        assertThat(bySpeciesAndCode).hasSize(17);
        for (var originalRow : table.rows()) {
            String key = originalRow.get("species_code") + "/" + originalRow.get("environment_code");
            JsonNode actual = bySpeciesAndCode.get(key);
            assertThat(actual).as(key).isNotNull();
            assertThat(actual.path("description").asText()).isEqualTo(originalRow.get("description"));
            assertThat(actual.path("sourceRefs").asText()).isEqualTo(originalRow.get("source_refs"));
            String label = originalRow.get("evidence_source_label");
            assertThat(actual.path("evidenceSourceLabel").asText()).isEqualTo(label);
            String level = switch (label) {
                case "교재 확인" -> "TEXTBOOK";
                case "팀 결정: B 우선" -> "TEAM_JUDGMENT";
                default -> null;
            };
            assertThat(actual.path("evidenceLevel").asText(null)).isEqualTo(level);
            String unit = originalRow.get("unit");
            assertThat(actual.path("unit").asText(null)).isEqualTo(unit.isEmpty() ? null : unit);
            assertRangeValue(actual.path("minValue"), originalRow.get("min_value"));
            assertRangeValue(actual.path("maxValue"), originalRow.get("max_value"));
        }
    }

    private void assertRangeValue(JsonNode actual, String source) {
        if (source.isEmpty()) {
            assertThat(actual.isNull()).isTrue();
        } else {
            assertThat(actual.isNumber()).isTrue();
            assertThat(actual.decimalValue()).isEqualByComparingTo(new BigDecimal(source));
        }
    }

    private MockMultipartFile relabel(MultipartFile original) throws IOException {
        String source = new String(original.getBytes(), StandardCharsets.UTF_8);
        return new MockMultipartFile(original.getName(), original.getOriginalFilename(), "text/csv",
                source.replaceAll(",1\\.2(?=\\R|$)", ",1.2-env").getBytes(StandardCharsets.UTF_8));
    }

    @Test
    void reportsUnknownSpecies() {
        assertThatThrownBy(() -> standardsQueryService.get(999999L))
                .isInstanceOf(BusinessException.class);
    }

    @Test
    void excludesDraftAndFutureVersions() {
        versions.save(CareGuidelineVersion.create("1.1", true,
                LocalDate.of(2026, 10, 1), owner.getId(), NOW));
        versions.save(CareGuidelineVersion.create("1.3-draft", false,
                LocalDate.of(2026, 10, 1), owner.getId(), NOW));
        versions.save(CareGuidelineVersion.create("2.0", true,
                LocalDate.of(2026, 11, 2), owner.getId(), NOW));

        assertThat(applicableGuidelines.requireApplicable().getVersionLabel()).isEqualTo("1.2");
    }

    @Test
    void rejectsPublishedVersionsWithSameEffectiveDate() {
        versions.save(CareGuidelineVersion.create("1.2-conflict", true,
                LocalDate.of(2026, 11, 1), owner.getId(), NOW));

        assertThatThrownBy(applicableGuidelines::requireApplicable)
                .isInstanceOfSatisfying(BusinessException.class, exception ->
                        assertThat(exception.errorCode()).isEqualTo(
                                CareGuidelineQueryErrorCode.GUIDELINE_VERSION_CONFLICT));
    }

    @Test
    void createsUnknownRoutinesOnceWithJuvenileFallbackAndCalculatedDueDates() {
        UUID requestId = UUID.randomUUID();
        PetResult created = petCommandService.create(owner.getId(), command(requestId, null, Certainty.UNKNOWN));
        PetResult replay = petCommandService.create(owner.getId(), command(requestId, null, Certainty.UNKNOWN));
        List<Routine> saved = routines.findAllByPetIdOrderByIdAsc(created.id());

        assertThat(replay.id()).isEqualTo(created.id());
        assertThat(saved).isNotEmpty().allMatch(routine -> routine.getCycleSource() == CycleSource.GUIDELINE)
                .allMatch(routine -> routine.getGuidelineVersionId().equals(
                        versions.findByVersionLabel("1.2").orElseThrow().getId()));
        assertThat(saved).anyMatch(routine -> !routine.isActive());
        Map<String, Routine> byCode = routinesByCode(created.id());
        assertThat(byCode.get("FEED").getIntervalDays()).isEqualTo(1);
        assertThat(byCode.get("FEED").getNextDueAt()).isEqualTo(NOW);
        assertThat(byCode.get("HUMID_HIDE").getNextDueAt()).isEqualTo(NOW);
        assertThat(byCode.get("WATER").getNextDueAt()).isEqualTo(NOW);
        assertThat(byCode.get("WEIGHT").getNextDueAt()).isEqualTo(NOW);
        assertThat(byCode.get("MULTIVITAMIN").getNextDueAt()).isEqualTo(NOW.plus(7, java.time.temporal.ChronoUnit.DAYS));
        assertThat(byCode.get("SHED_CHECK").getNextDueAt()).isEqualTo(NOW.plus(7, java.time.temporal.ChronoUnit.DAYS));
        assertThat(byCode.get("CLEAN").getNextDueAt()).isEqualTo(NOW.plus(30, java.time.temporal.ChronoUnit.DAYS));
        assertThat(byCode.get("UVB_LAMP").getNextDueAt()).isNull();
        assertThat(routineQueryService.get(owner.getId(), created.id())).filteredOn(result ->
                        result.careItemCode().equals("FEED"))
                .singleElement().extracting(PetRoutineResult::nextDueAt)
                .isEqualTo(OffsetDateTime.ofInstant(NOW, ApplicableCareGuidelineService.SERVICE_ZONE));
    }

    @Test
    void appliesSpeciesSpecificItemsAndDefaultDisabledSchedules() {
        Species crested = species.findByCode("CRESTED").orElseThrow();
        Species ballPython = species.findByCode("BALL_PYTHON").orElseThrow();

        PetResult crestedPet = petCommandService.create(owner.getId(),
                command(UUID.randomUUID(), crested.getId(), null, Certainty.UNKNOWN));
        PetResult ballPythonPet = petCommandService.create(owner.getId(),
                command(UUID.randomUUID(), ballPython.getId(), null, Certainty.UNKNOWN));

        Map<String, Routine> crestedRoutines = routinesByCode(crestedPet.id());
        Map<String, Routine> ballPythonRoutines = routinesByCode(ballPythonPet.id());
        assertThat(crestedRoutines).containsKeys("MIST", "FEED_INSECT")
                .doesNotContainKeys("HUMID_HIDE", "MULTIVITAMIN");
        assertThat(crestedRoutines.get("MIST").getNextDueAt()).isEqualTo(NOW);
        assertThat(crestedRoutines.get("FEED_INSECT").isActive()).isFalse();
        assertThat(crestedRoutines.get("FEED_INSECT").getNextDueAt()).isNull();
        assertThat(ballPythonRoutines).containsKey("MIST")
                .doesNotContainKeys("FEED_INSECT", "HUMID_HIDE", "MULTIVITAMIN");
        assertThat(ballPythonRoutines.get("MIST").getNextDueAt()).isEqualTo(NOW);
    }

    @Test
    void synchronizesRoutinesWhenLifeStageActuallyChanges() {
        LifeStage juvenile = stage("JUVENILE");
        LifeStage adult = stage("ADULT");
        PetResult pet = petCommandService.create(owner.getId(),
                command(UUID.randomUUID(), juvenile.getId(), Certainty.CONFIRMED));
        Map<String, Routine> before = routinesByCode(pet.id());
        int routineCount = before.size();

        UpdateRoutineRequest customFeed = new UpdateRoutineRequest();
        customFeed.setIntervalDays(5);
        customFeed.setIsEnabled(false);
        routineCommandService.update(owner.getId(), before.get("FEED").getId(), customFeed);

        UpdateRoutineRequest disableShedCheck = new UpdateRoutineRequest();
        disableShedCheck.setIsEnabled(false);
        routineCommandService.update(owner.getId(), before.get("SHED_CHECK").getId(), disableShedCheck);

        PostponeRoutineRequest postponeWeight = new PostponeRoutineRequest();
        postponeWeight.setPostponeTo(LocalDate.of(2026, 11, 5));
        routineActionService.postpone(owner.getId(), before.get("WEIGHT").getId(), postponeWeight);
        saveRecord(pet.id(), before.get("WATER"), NOW.minusSeconds(60), RecordType.DONE, null);

        PetResult updated = petCommandService.update(owner.getId(), pet.id(), stagePatch(adult.getId()));
        Map<String, Routine> after = routinesByCode(pet.id());

        assertThat(updated.lifeStageId()).isEqualTo(adult.getId());
        assertThat(after).hasSize(routineCount);
        assertThat(after.get("FEED").getId()).isEqualTo(before.get("FEED").getId());
        assertThat(after.get("FEED").getCycleSource()).isEqualTo(CycleSource.USER_CUSTOM);
        assertThat(after.get("FEED").getIntervalDays()).isEqualTo(5);
        assertThat(after.get("FEED").isActive()).isFalse();
        assertThat(after.get("SHED_CHECK").isActive()).isFalse();
        assertThat(after.get("MULTIVITAMIN").getIntervalDays()).isEqualTo(14);
        assertThat(after.get("MULTIVITAMIN").getNextDueAt())
                .isEqualTo(Instant.parse("2026-11-15T03:00:00Z"));
        assertThat(after.get("WEIGHT").getIntervalDays()).isEqualTo(30);
        assertThat(after.get("WEIGHT").getPostponedBaseDue()).isEqualTo(LocalDate.of(2026, 11, 1));
        assertThat(after.get("WEIGHT").getNextDueAt())
                .isEqualTo(Instant.parse("2026-11-05T03:00:00Z"));
        assertThat(records.findAllByUserId(owner.getId())).hasSize(1);

        assertThat(routineQueryService.get(owner.getId(), pet.id()))
                .filteredOn(result -> result.careItemCode().equals("MULTIVITAMIN"))
                .singleElement().satisfies(result -> {
                    assertThat(result.intervalDays()).isEqualTo(14);
                    assertThat(result.defaultCycleDays()).isEqualTo(14);
                    assertThat(result.cycleSource()).isEqualTo(CycleSource.GUIDELINE);
                });
        assertThat(routineQueryService.get(owner.getId(), pet.id()))
                .filteredOn(result -> result.careItemCode().equals("FEED"))
                .singleElement().satisfies(result -> {
                    assertThat(result.intervalDays()).isEqualTo(5);
                    assertThat(result.defaultCycleDays()).isNull();
                    assertThat(result.cycleSource()).isEqualTo(CycleSource.USER_CUSTOM);
                });
        assertThat(todayQueryService.get(owner.getId(), pet.id(), LocalDate.of(2026, 11, 15))
                .pets().stream().flatMap(group -> group.tasks().stream()))
                .filteredOn(task -> task.itemCode().equals("MULTIVITAMIN"))
                .singleElement().extracting(task -> task.status())
                .isEqualTo(TodayTaskStatus.DUE);

        petCommandService.update(owner.getId(), pet.id(), stagePatch(adult.getId()));
        assertThat(routines.findAllByPetIdOrderByIdAsc(pet.id())).hasSize(routineCount);
    }

    @Test
    void createsOnlyNewlyApplicableRoutineWithoutDuplicatingExistingRoutines() {
        LifeStage juvenile = stage("JUVENILE");
        LifeStage adult = stage("ADULT");
        CareGuidelineVersion version = versions.findByVersionLabel("1.2").orElseThrow();
        CareItem memo = items.findByCode("MEMO").orElseThrow();
        standards.save(CareStandard.of(version.getId(), leopard.getId(), adult.getId(), memo.getId(),
                9, 7, 14, "OX", null, null, true,
                "TEAM_JUDGMENT", "팀", "성체 전용 테스트 기준"));
        PetResult pet = petCommandService.create(owner.getId(),
                command(UUID.randomUUID(), juvenile.getId(), Certainty.CONFIRMED));
        int juvenileRoutineCount = routines.findAllByPetIdOrderByIdAsc(pet.id()).size();

        petCommandService.update(owner.getId(), pet.id(), stagePatch(adult.getId()));
        List<Routine> adultRoutines = routines.findAllByPetIdOrderByIdAsc(pet.id());

        assertThat(adultRoutines).hasSize(juvenileRoutineCount + 1);
        assertThat(adultRoutines).filteredOn(routine -> routine.getCareItemId().equals(memo.getId()))
                .singleElement().satisfies(routine -> {
                    assertThat(routine.getIntervalDays()).isEqualTo(9);
                    assertThat(routine.getCycleSource()).isEqualTo(CycleSource.GUIDELINE);
                    assertThat(routine.isActive()).isTrue();
                });

        petCommandService.update(owner.getId(), pet.id(), stagePatch(adult.getId()));
        assertThat(routines.findAllByPetIdOrderByIdAsc(pet.id())).hasSize(juvenileRoutineCount + 1);
    }

    @Test
    void appliesCrestedDietOutcomesToCreateUpdateListDetailAndHistory() {
        Species crested = species.findByCode("CRESTED").orElseThrow();
        PetResult pet = petCommandService.create(owner.getId(),
                command(UUID.randomUUID(), crested.getId(), null, Certainty.UNKNOWN));

        var found = recordService.create(owner.getId(), recordRequest(
                pet.id(), "FEED", FeedingOutcome.EATING_TRACE_FOUND));
        recordService.create(owner.getId(), recordRequest(
                pet.id(), "FEED", FeedingOutcome.EATING_TRACE_NOT_FOUND));
        recordService.create(owner.getId(), recordRequest(
                pet.id(), "FEED", FeedingOutcome.NOT_OBSERVED));

        assertThat(recordService.list(owner.getId(), pet.id(), "FEED", null,
                null, null, null, 20).items())
                .extracting(item -> item.outcome(), item -> item.detailSummary())
                .contains(tuple(FeedingOutcome.EATING_TRACE_FOUND, "먹은 흔적 있음"),
                        tuple(FeedingOutcome.EATING_TRACE_NOT_FOUND, "먹은 흔적 없음"),
                        tuple(FeedingOutcome.NOT_OBSERVED, "관찰 못함"));

        UpdateRecordRequest update = new UpdateRecordRequest();
        update.setRevisionNo(1);
        update.setOutcome(FeedingOutcome.EATING_TRACE_NOT_FOUND);
        var updated = recordService.update(owner.getId(), found.record().id(), update);
        assertThat(updated.record().outcome()).isEqualTo(FeedingOutcome.EATING_TRACE_NOT_FOUND);
        assertThat(recordService.get(owner.getId(), found.record().id()).revisions())
                .singleElement().satisfies(revision -> {
                    assertThat(revision.changedFields()).contains("outcome");
                    assertThat(revision.before().get("outcome").asText()).isEqualTo("EATING_TRACE_FOUND");
                    assertThat(revision.after().get("outcome").asText()).isEqualTo("EATING_TRACE_NOT_FOUND");
                });

        assertError(() -> recordService.create(owner.getId(),
                recordRequest(pet.id(), "FEED", FeedingOutcome.ATE_ALL)),
                RecordErrorCode.OUTCOME_NOT_ALLOWED);
    }

    @Test
    void keepsLegacyOutcomesForCrestedInsectLeopardAndBallPython() {
        Species crested = species.findByCode("CRESTED").orElseThrow();
        Species ballPython = species.findByCode("BALL_PYTHON").orElseThrow();
        PetResult crestedPet = petCommandService.create(owner.getId(),
                command(UUID.randomUUID(), crested.getId(), null, Certainty.UNKNOWN));
        PetResult leopardPet = petCommandService.create(owner.getId(),
                command(UUID.randomUUID(), leopard.getId(), null, Certainty.UNKNOWN));
        PetResult ballPythonPet = petCommandService.create(owner.getId(),
                command(UUID.randomUUID(), ballPython.getId(), null, Certainty.UNKNOWN));

        assertThat(recordService.create(owner.getId(), recordRequest(
                crestedPet.id(), "FEED_INSECT", FeedingOutcome.ATE_PART)).record().outcome())
                .isEqualTo(FeedingOutcome.ATE_PART);
        assertThat(recordService.create(owner.getId(), recordRequest(
                leopardPet.id(), "FEED", FeedingOutcome.ATE_ALL)).record().outcome())
                .isEqualTo(FeedingOutcome.ATE_ALL);
        assertThat(recordService.create(owner.getId(), recordRequest(
                ballPythonPet.id(), "FEED", FeedingOutcome.REFUSED)).record().outcome())
                .isEqualTo(FeedingOutcome.REFUSED);

        assertError(() -> recordService.create(owner.getId(), recordRequest(
                leopardPet.id(), "FEED", FeedingOutcome.EATING_TRACE_FOUND)),
                RecordErrorCode.OUTCOME_NOT_ALLOWED);
        assertError(() -> recordService.create(owner.getId(), recordRequest(
                ballPythonPet.id(), "FEED", FeedingOutcome.EATING_TRACE_NOT_FOUND)),
                RecordErrorCode.OUTCOME_NOT_ALLOWED);
    }

    @Test
    void appliesCrestedDietOutcomeToRoutineCompletion() {
        Species crested = species.findByCode("CRESTED").orElseThrow();
        PetResult pet = petCommandService.create(owner.getId(),
                command(UUID.randomUUID(), crested.getId(), null, Certainty.UNKNOWN));
        Routine feed = routinesByCode(pet.id()).get("FEED");

        var completed = routineActionService.complete(owner.getId(), feed.getId(),
                new com.pabom.backend.careguideline.presentation.request.CompleteRoutineRequest(
                        UUID.randomUUID(), OffsetDateTime.ofInstant(NOW, ZoneOffset.UTC),
                        TimePrecision.EXACT, FeedingOutcome.EATING_TRACE_FOUND,
                        null, null, null));

        assertThat(completed.record().outcome()).isEqualTo(FeedingOutcome.EATING_TRACE_FOUND);

        PetResult rejectedPet = petCommandService.create(owner.getId(),
                command(UUID.randomUUID(), crested.getId(), null, Certainty.UNKNOWN));
        Routine rejectedFeed = routinesByCode(rejectedPet.id()).get("FEED");
        assertError(() -> routineActionService.complete(owner.getId(), rejectedFeed.getId(),
                new com.pabom.backend.careguideline.presentation.request.CompleteRoutineRequest(
                        UUID.randomUUID(), OffsetDateTime.ofInstant(NOW, ZoneOffset.UTC),
                        TimePrecision.EXACT, FeedingOutcome.ATE_ALL, null, null, null)),
                RecordErrorCode.OUTCOME_NOT_ALLOWED);
    }

    @Test
    void readsAndCorrectsNonOutcomeFieldsOfLegacyCrestedDietRecord() {
        Species crested = species.findByCode("CRESTED").orElseThrow();
        PetResult pet = petCommandService.create(owner.getId(),
                command(UUID.randomUUID(), crested.getId(), null, Certainty.UNKNOWN));
        Routine feed = routinesByCode(pet.id()).get("FEED");
        CareRecord legacy = saveRecord(pet.id(), feed, NOW.minusSeconds(60),
                RecordType.DONE, FeedingOutcome.ATE_ALL);

        assertThat(recordService.get(owner.getId(), legacy.getId()).record().outcome())
                .isEqualTo(FeedingOutcome.ATE_ALL);
        UpdateRecordRequest update = new UpdateRecordRequest();
        update.setRevisionNo(1);
        update.setMemo("과거 결과값 유지");
        assertThat(recordService.update(owner.getId(), legacy.getId(), update).record().outcome())
                .isEqualTo(FeedingOutcome.ATE_ALL);
    }

    @Test
    void appliesAdultDefaultsAndReportsOutOfRange() {
        Long adultId = stage("ADULT").getId();
        PetResult pet = petCommandService.create(owner.getId(), command(UUID.randomUUID(), adultId, Certainty.CONFIRMED));
        Routine feed = routines.findAllByPetIdOrderByIdAsc(pet.id()).stream()
                .filter(routine -> items.findById(routine.getCareItemId()).orElseThrow().getCode().equals("FEED"))
                .findFirst().orElseThrow();
        assertThat(feed.getIntervalDays()).isEqualTo(3);
        ReflectionTestUtils.setField(feed, "intervalDays", 99);
        ReflectionTestUtils.setField(feed, "cycleSource", CycleSource.USER_CUSTOM);
        routines.saveAndFlush(feed);

        PetRoutineResult result = routineQueryService.get(owner.getId(), pet.id()).stream()
                .filter(routine -> routine.careItemCode().equals("FEED")).findFirst().orElseThrow();
        assertThat(result.defaultCycleDays()).isNull();
        assertThat(result.minDays()).isNull();
        assertThat(result.maxDays()).isNull();
        assertThat(result.isOutOfRange()).isNull();
        assertThat(result.cycleSource()).isEqualTo(CycleSource.USER_CUSTOM);
    }

    @Test
    void normalizesLegacyCodeAndDoesNotExposeDuplicateMeaning() {
        PetResult pet = petCommandService.create(owner.getId(), command(UUID.randomUUID(), stage("JUVENILE").getId(), Certainty.CONFIRMED));
        CareItem legacy = items.findByCode("FEEDING").orElseThrow();
        routines.saveAndFlush(Routine.active(pet.id(), legacy.getId(), 7, NOW));

        assertThat(routineQueryService.get(owner.getId(), pet.id()))
                .filteredOn(routine -> routine.careItemCode().equals("FEED"))
                .hasSize(1);
    }

    @Test
    void hidesOtherUsersAndSoftDeletedPets() {
        PetResult pet = petCommandService.create(owner.getId(), command(UUID.randomUUID(), null, Certainty.UNKNOWN));
        assertThatThrownBy(() -> routineQueryService.get(other.getId(), pet.id()))
                .isInstanceOfSatisfying(BusinessException.class,
                        exception -> assertThat(exception.errorCode()).isEqualTo(PetErrorCode.PET_NOT_FOUND));

        petCommandService.delete(owner.getId(), pet.id());
        assertThatThrownBy(() -> routineQueryService.get(owner.getId(), pet.id()))
                .isInstanceOfSatisfying(BusinessException.class,
                        exception -> assertThat(exception.errorCode()).isEqualTo(PetErrorCode.PET_NOT_FOUND));
    }

    @Test
    void keepsDeletedPetRoutinesAndCreatesFreshRoutinesForReregistration() {
        PetResult deleted = petCommandService.create(owner.getId(), command(UUID.randomUUID(), null, Certainty.UNKNOWN));
        int originalRoutineCount = routines.findAllByPetIdOrderByIdAsc(deleted.id()).size();
        petCommandService.delete(owner.getId(), deleted.id());

        PetResult replacement = petCommandService.create(owner.getId(), command(UUID.randomUUID(), null, Certainty.UNKNOWN));

        assertThat(routines.findAllByPetIdOrderByIdAsc(deleted.id())).hasSize(originalRoutineCount);
        assertThat(routines.findAllByPetIdOrderByIdAsc(replacement.id())).hasSize(originalRoutineCount);
    }

    @Test
    void returnsDueAndSingleOverdueTaskWithSummaryAndNextUpcoming() {
        PetResult pet = petCommandService.create(owner.getId(), command(UUID.randomUUID(), null, Certainty.UNKNOWN));
        Map<String, Routine> byCode = routinesByCode(pet.id());
        Instant nov2Noon = Instant.parse("2026-11-02T03:00:00Z");
        Routine feed = byCode.get("FEED");
        feed.customize(3, null, feed.getStartDate(), false, feed.getNextDueAt(), true, null, null, NOW);
        byCode.get("WATER").updateNextDueAt(nov2Noon, NOW);
        byCode.values().stream().filter(routine -> !Set.of("FEED", "WATER", "CLEAN").contains(
                        items.findById(routine.getCareItemId()).orElseThrow().getCode()))
                .forEach(this::disable);
        routines.saveAll(byCode.values());

        var result = todayQueryService.get(owner.getId(), null, LocalDate.of(2026, 11, 2));

        assertThat(result.pets()).singleElement().satisfies(group -> assertThat(group.tasks())
                .extracting(task -> task.status(), task -> task.routineId())
                .containsExactly(tuple(TodayTaskStatus.OVERDUE, byCode.get("FEED").getId()),
                        tuple(TodayTaskStatus.DUE, byCode.get("WATER").getId())));
        assertThat(result.summary().overdueCount()).isEqualTo(1);
        assertThat(result.summary().dueCount()).isEqualTo(1);
        assertThat(result.pets().getFirst().tasks().getFirst().overdueDays()).isEqualTo(1);
        assertThat(result.nextUpcoming().itemCode()).isEqualTo("WATER");
        assertThat(result.nextUpcoming().dueDate()).isEqualTo(LocalDate.of(2026, 11, 3));
        assertThat(result.emptyReason()).isNull();
    }

    @Test
    void keepsPostponedDateWhenCycleChangesAndDropsItWhenScheduleIsReset() {
        PetResult pet = petCommandService.create(owner.getId(), command(UUID.randomUUID(), null, Certainty.UNKNOWN));
        Routine feed = routinesByCode(pet.id()).get("FEED");
        var postpone = new PostponeRoutineRequest();
        LocalDate postponed = LocalDate.of(2026, 11, 10);
        postpone.setPostponeTo(postponed);
        routineActionService.postpone(owner.getId(), feed.getId(), postpone);

        UpdateRoutineRequest update = new UpdateRoutineRequest();
        update.setIntervalDays(3);
        var changed = routineCommandService.update(owner.getId(), feed.getId(), update).routine();
        assertThat(changed.nextDueAt().toLocalDate()).isEqualTo(postponed);
        assertThat(todayTask(owner.getId(), pet.id(), postponed.plusDays(3), feed.getId()).dueDate())
                .isEqualTo(postponed.plusDays(3));

        var reset = routineCommandService.reset(owner.getId(), feed.getId()).routine();
        assertThat(reset.nextDueAt().toInstant()).isEqualTo(NOW);
        assertThat(todayTask(owner.getId(), pet.id(), LocalDate.of(2026, 11, 1), feed.getId()).originalDueDate())
                .isNull();
        assertThat(routines.findById(feed.getId()).orElseThrow().getPostponedAt()).isNull();
    }

    @Test
    void calculatesDoneSkippedAndNeedsResultWithoutDuplicateRoutineCards() {
        PetResult pet = petCommandService.create(owner.getId(), command(UUID.randomUUID(), null, Certainty.UNKNOWN));
        Map<String, Routine> byCode = routinesByCode(pet.id());
        byCode.values().stream().filter(routine -> !Set.of("FEED", "WATER", "WEIGHT").contains(
                        items.findById(routine.getCareItemId()).orElseThrow().getCode()))
                .forEach(this::disable);
        routines.saveAll(byCode.values());
        Instant occurred = Instant.parse("2026-11-02T03:00:00Z");
        saveRecord(pet.id(), byCode.get("FEED"), occurred, RecordType.DONE, null);
        saveRecord(pet.id(), byCode.get("WATER"), occurred, RecordType.DONE, null);
        saveRecord(pet.id(), byCode.get("WEIGHT"), occurred, RecordType.SKIPPED, null);

        var result = todayQueryService.get(owner.getId(), pet.id(), LocalDate.of(2026, 11, 2));

        assertThat(result.pets().getFirst().tasks()).hasSize(3)
                .extracting(task -> task.status())
                .containsExactly(TodayTaskStatus.NEEDS_RESULT, TodayTaskStatus.SKIPPED, TodayTaskStatus.DONE);
        assertThat(result.summary().needsResultCount()).isEqualTo(1);
        assertThat(result.summary().doneCount()).isEqualTo(1);
        assertThat(result.summary().skippedCount()).isEqualTo(1);
        assertThat(result.emptyReason()).isNull();

        saveRecord(pet.id(), byCode.get("FEED"), occurred.plusSeconds(1), RecordType.DONE, FeedingOutcome.ATE_ALL);
        var allDone = todayQueryService.get(owner.getId(), pet.id(), LocalDate.of(2026, 11, 2));
        assertThat(allDone.pets().getFirst().tasks()).hasSize(3);
        assertThat(allDone.emptyReason()).isEqualTo(TodayEmptyReason.ALL_DONE);
    }

    @Test
    void returnsEmptyReasonsAndRejectsOtherUsersPetFilter() {
        assertThat(todayQueryService.get(other.getId(), null, LocalDate.of(2026, 11, 2)).emptyReason())
                .isEqualTo(TodayEmptyReason.NO_PETS);
        PetResult pet = petCommandService.create(owner.getId(), command(UUID.randomUUID(), null, Certainty.UNKNOWN));
        routinesByCode(pet.id()).values().forEach(this::disable);

        assertThat(todayQueryService.get(owner.getId(), null, LocalDate.of(2026, 11, 2)).emptyReason())
                .isEqualTo(TodayEmptyReason.NOTHING_DUE);
        assertThatThrownBy(() -> todayQueryService.get(other.getId(), pet.id(), LocalDate.of(2026, 11, 2)))
                .isInstanceOf(BusinessException.class);
    }

    @Test
    void usesRecordedFoodNameOnlyForCompletedFeedingAndKeepsRoutineDefault() {
        PetResult pet = petCommandService.create(owner.getId(),
                command(UUID.randomUUID(), stage("JUVENILE").getId(), Certainty.CONFIRMED));
        Routine feed = routinesByCode(pet.id()).get("FEED");
        assertThat(routineQueryService.get(owner.getId(), pet.id()))
                .filteredOn(result -> result.routineId().equals(feed.getId()))
                .singleElement().extracting(PetRoutineResult::foodName).isEqualTo("귀뚜라미");

        var detail = new com.fasterxml.jackson.databind.ObjectMapper().createObjectNode()
                .put("foodName", "인공 사료");
        CreateRecordRequest create = new CreateRecordRequest(UUID.randomUUID(), pet.id(), "FEED",
                OffsetDateTime.ofInstant(NOW.minusSeconds(60), ZoneOffset.UTC), TimePrecision.EXACT,
                FeedingOutcome.ATE_ALL, null, detail, null, null, null);
        var created = recordService.create(owner.getId(), create);

        assertThat(created.record().detail().path("foodName").asText()).isEqualTo("인공 사료");
        assertThat(recordService.get(owner.getId(), created.record().id()).record().detail()
                .path("foodName").asText()).isEqualTo("인공 사료");
        assertThat(todayTask(owner.getId(), pet.id(), LocalDate.of(2026, 11, 1), feed.getId()).foodName())
                .isEqualTo("인공 사료");

        UpdateRecordRequest update = new UpdateRecordRequest();
        update.setRevisionNo(created.record().revisionNo());
        update.setDetail(new com.fasterxml.jackson.databind.ObjectMapper().createObjectNode()
                .put("foodName", "밀웜"));
        var updated = recordService.update(owner.getId(), created.record().id(), update);

        assertThat(updated.record().detail().path("foodName").asText()).isEqualTo("밀웜");
        assertThat(todayTask(owner.getId(), pet.id(), LocalDate.of(2026, 11, 1), feed.getId()).foodName())
                .isEqualTo("밀웜");
        assertThat(recordService.get(owner.getId(), created.record().id()).revisions())
                .singleElement().satisfies(revision -> {
                    assertThat(revision.changeType()).isEqualTo(
                            com.pabom.backend.record.domain.type.RevisionChangeType.EDIT);
                    assertThat(revision.changedFields()).containsExactly("detail");
                });
        assertThat(routines.findById(feed.getId()).orElseThrow().getFoodName()).isNull();
        assertThat(routineQueryService.get(owner.getId(), pet.id()))
                .filteredOn(result -> result.routineId().equals(feed.getId()))
                .singleElement().extracting(PetRoutineResult::foodName).isEqualTo("귀뚜라미");
        assertThat(todayTask(owner.getId(), pet.id(), LocalDate.of(2026, 11, 2), feed.getId()).foodName())
                .isEqualTo("귀뚜라미");
    }

    @Test
    void fallsBackToDefaultFoodNameForLegacyCompletedRecordWithoutDetail() {
        PetResult pet = petCommandService.create(owner.getId(),
                command(UUID.randomUUID(), stage("JUVENILE").getId(), Certainty.CONFIRMED));
        Routine feed = routinesByCode(pet.id()).get("FEED");
        saveRecord(pet.id(), feed, NOW.minusSeconds(60), RecordType.DONE, FeedingOutcome.ATE_ALL);

        assertThat(todayTask(owner.getId(), pet.id(), LocalDate.of(2026, 11, 1), feed.getId()).foodName())
                .isEqualTo("귀뚜라미");
    }

    @Test
    void customizesCycleStartDateAndActivatesDefaultDisabledRoutine() {
        Species crested = species.findByCode("CRESTED").orElseThrow();
        PetResult pet = petCommandService.create(owner.getId(),
                command(UUID.randomUUID(), crested.getId(), null, Certainty.UNKNOWN));
        Map<String, Routine> byCode = routinesByCode(pet.id());
        UpdateRoutineRequest feedUpdate = new UpdateRoutineRequest();
        feedUpdate.setIntervalDays(365);
        feedUpdate.setStartDate(LocalDate.of(2026, 11, 5));
        feedUpdate.setReason(com.pabom.backend.record.domain.type.RoutineModificationReason.PREFERENCE);
        feedUpdate.setReasonNote("사용자 지정");

        var updated = routineCommandService.update(owner.getId(), byCode.get("FEED").getId(), feedUpdate);

        assertThat(updated.routine().cycleSource()).isEqualTo(CycleSource.USER_CUSTOM);
        assertThat(updated.routine().defaultCycleDays()).isNull();
        assertThat(updated.routine().isOutOfRange()).isNull();
        assertThat(updated.routine().startDate()).isEqualTo(LocalDate.of(2026, 11, 5));
        assertThat(updated.routine().nextDueAt()).isEqualTo(OffsetDateTime.parse("2026-11-05T12:00:00+09:00"));
        assertThat(updated.routine().reasonNote()).isEqualTo("사용자 지정");

        UpdateRoutineRequest enable = new UpdateRoutineRequest();
        enable.setIsEnabled(true);
        var insect = routineCommandService.update(owner.getId(), byCode.get("FEED_INSECT").getId(), enable);
        assertThat(insect.routine().nextDueAt()).isEqualTo(OffsetDateTime.parse("2026-11-08T12:00:00+09:00"));
        routineCommandService.update(owner.getId(), byCode.get("FEED_INSECT").getId(), enable);
        assertThat(events.findAll().stream().filter(event -> owner.getId().equals(event.getUserId())
                && event.getEventCode().equals("EV-07"))).isEmpty();
    }

    @Test
    void storesClearsAndResetsFoodNameWithoutChangingSchedule() {
        PetResult pet = petCommandService.create(owner.getId(),
                command(UUID.randomUUID(), stage("JUVENILE").getId(), Certainty.CONFIRMED));
        Map<String, Routine> byCode = routinesByCode(pet.id());
        Routine feed = byCode.get("FEED");
        Instant due = feed.getNextDueAt();
        int interval = feed.getIntervalDays();
        CycleSource source = feed.getCycleSource();

        UpdateRoutineRequest custom = new UpdateRoutineRequest();
        custom.setFoodName("  밀웜  ");
        assertThat(routineCommandService.update(owner.getId(), feed.getId(), custom).routine().foodName())
                .isEqualTo("밀웜");
        assertThat(routineQueryService.get(owner.getId(), pet.id()))
                .filteredOn(result -> result.careItemCode().equals("FEED"))
                .singleElement().extracting(PetRoutineResult::foodName).isEqualTo("밀웜");
        Routine stored = routines.findById(feed.getId()).orElseThrow();
        assertThat(stored.getIntervalDays()).isEqualTo(interval);
        assertThat(stored.getNextDueAt()).isEqualTo(due);
        assertThat(stored.getCycleSource()).isEqualTo(source);

        UpdateRoutineRequest omitted = new UpdateRoutineRequest();
        omitted.setReasonNote("유지 확인");
        assertThat(routineCommandService.update(owner.getId(), feed.getId(), omitted).routine().foodName())
                .isEqualTo("밀웜");

        UpdateRoutineRequest clear = new UpdateRoutineRequest();
        clear.setFoodName(null);
        assertThat(routineCommandService.update(owner.getId(), feed.getId(), clear).routine().foodName())
                .isEqualTo("귀뚜라미");

        custom.setFoodName("슈퍼밀웜");
        routineCommandService.update(owner.getId(), feed.getId(), custom);
        assertThat(routineCommandService.reset(owner.getId(), feed.getId()).routine().foodName())
                .isEqualTo("귀뚜라미");

        UpdateRoutineRequest nonFeed = new UpdateRoutineRequest();
        nonFeed.setFoodName("금지");
        assertError(() -> routineCommandService.update(owner.getId(), byCode.get("WATER").getId(), nonFeed),
                com.pabom.backend.auth.domain.error.AuthErrorCode.VALIDATION_FAILED);
        assertError(() -> routineCommandService.update(other.getId(), feed.getId(), custom),
                RoutineErrorCode.ROUTINE_NOT_FOUND);
    }

    @Test
    void recalculatesFromLastRecordLocksStartDateAndResetsToCurrentGuideline() {
        PetResult pet = petCommandService.create(owner.getId(), command(UUID.randomUUID(), null, Certainty.UNKNOWN));
        Routine feed = routinesByCode(pet.id()).get("FEED");
        saveRecord(pet.id(), feed, Instant.parse("2026-11-04T03:00:00Z"), RecordType.DONE, FeedingOutcome.ATE_ALL);
        UpdateRoutineRequest interval = new UpdateRoutineRequest();
        interval.setIntervalDays(5);
        routineCommandService.update(owner.getId(), feed.getId(), interval);
        assertThat(routines.findById(feed.getId()).orElseThrow().getNextDueAt())
                .isEqualTo(Instant.parse("2026-11-09T03:00:00Z"));

        UpdateRoutineRequest start = new UpdateRoutineRequest();
        start.setStartDate(LocalDate.of(2026, 11, 10));
        assertThatThrownBy(() -> routineCommandService.update(owner.getId(), feed.getId(), start))
                .isInstanceOfSatisfying(BusinessException.class,
                        exception -> assertThat(exception.errorCode()).isEqualTo(RoutineErrorCode.ROUTINE_START_DATE_LOCKED));

        var reset = routineCommandService.reset(owner.getId(), feed.getId());
        assertThat(reset.routine().cycleSource()).isEqualTo(CycleSource.GUIDELINE);
        assertThat(reset.routine().intervalDays()).isEqualTo(1);
        assertThat(reset.routine().nextDueAt()).isEqualTo(OffsetDateTime.parse("2026-11-05T12:00:00+09:00"));
        assertThat(records.findAllByUserId(owner.getId())).hasSize(1);
    }

    @Test
    void rejectsResetWhenCurrentGuidelineHasNoMatchingStandard() {
        PetResult pet = petCommandService.create(owner.getId(), command(UUID.randomUUID(), null, Certainty.UNKNOWN));
        CareItem memo = items.findByCode("MEMO").orElseThrow();
        Routine routine = routines.saveAndFlush(Routine.active(pet.id(), memo.getId(), 7, NOW));

        assertThatThrownBy(() -> routineCommandService.reset(owner.getId(), routine.getId()))
                .isInstanceOfSatisfying(BusinessException.class, exception ->
                        assertThat(exception.errorCode()).isEqualTo(
                                CareGuidelineQueryErrorCode.CARE_STANDARD_NOT_FOUND));
    }

    @Test
    void selectsLatestDailyRecordByKstAndIdEvenWhenThereIsALaterRecord() {
        PetResult pet = petCommandService.create(owner.getId(), command(UUID.randomUUID(), null, Certainty.UNKNOWN));
        Routine feed = routinesByCode(pet.id()).get("FEED");
        LocalDate date = LocalDate.of(2026, 11, 1);
        Instant start = date.atStartOfDay(RoutineDueDateCalculator.SERVICE_ZONE).toInstant();
        Instant next = date.plusDays(1).atStartOfDay(RoutineDueDateCalculator.SERVICE_ZONE).toInstant();
        saveRecord(pet.id(), feed, start.minusSeconds(1), RecordType.DONE, FeedingOutcome.ATE_ALL);
        saveRecord(pet.id(), feed, start, RecordType.DONE, FeedingOutcome.ATE_ALL);
        CareRecord winner = saveRecord(pet.id(), feed, start, RecordType.SKIPPED, null);
        jdbc.update("UPDATE care_records SET photo_file_id = ? WHERE id = ?",
                saveTempRecordPhoto(other.getId()), winner.getId());
        saveRecord(pet.id(), feed, start, RecordType.DONE, FeedingOutcome.ATE_ALL).delete(NOW);
        records.save(CareRecord.manual(other.getId(), pet.id(), feed.getCareItemId(), feed.getId(),
                UUID.randomUUID().toString(), "other", start.plusSeconds(1), TimePrecision.EXACT,
                FeedingOutcome.ATE_ALL, null, null, null, null, NOW));
        CareRecord followingDay = saveRecord(pet.id(), feed, next, RecordType.DONE, FeedingOutcome.ATE_ALL);
        entityManager.flush();
        entityManager.clear();

        var daily = todayTask(owner.getId(), pet.id(), date, feed.getId());
        assertThat(daily.status()).isEqualTo(TodayTaskStatus.SKIPPED);
        assertThat(daily.lastRecord().recordId()).isEqualTo(winner.getId());
        assertThat(daily.lastRecord().firstPhoto()).isNull();
        assertThat(daily.lastRecord().photoCount()).isZero();
        assertThat(todayTask(owner.getId(), pet.id(), date.plusDays(1), feed.getId()).lastRecord().recordId())
                .isEqualTo(followingDay.getId());
        assertThat(todayQueryService.getForDate(owner.getId(), date).pets().getFirst().tasks())
                .contains(daily);
    }

    @Test
    @EnabledIfEnvironmentVariable(named = "PABOM_QUERY_BENCHMARK", matches = "1")
    void measuresReadQueriesWithH2Statistics() throws Exception {
        given(storage.createDownloadUrl(anyString(), any(Duration.class)))
                .willReturn("https://example.test/photo");
        System.out.println("H2 " + jdbc.queryForObject("SELECT H2VERSION()", String.class));
        for (int history : List.of(2, 120)) {
            for (int petCount : List.of(1, 5, 10)) {
                User account = user("benchmark", UserRole.USER);
                List<Long> petIds = new ArrayList<>();
                int activeCount = 0;
                for (int index = 0; index < petCount; index++) {
                    Long stageId = stage(List.of("JUVENILE", "ADULT", "UNKNOWN").get(index % 3)).getId();
                    Long petId = petCommandService.create(account.getId(),
                            command(UUID.randomUUID(), stageId, Certainty.CONFIRMED)).id();
                    petIds.add(petId);
                    for (Routine routine : routines.findAllByPetIdOrderByIdAsc(petId)) {
                        if (!routine.isActive() || routine.getIntervalDays() == null) continue;
                        activeCount++;
                        Long photoId = saveTempRecordPhoto(account.getId());
                        for (int day = 0; day < history; day++) {
                            records.save(CareRecord.manual(account.getId(), petId, routine.getCareItemId(),
                                    routine.getId(), UUID.randomUUID().toString(), "benchmark",
                                    NOW.minus(Duration.ofDays(day)), TimePrecision.EXACT, null, null, null,
                                    null, day == 0 ? photoId : null, NOW));
                        }
                    }
                }
                entityManager.flush();
                jdbc.execute("ANALYZE");
                System.out.printf(Locale.ROOT, "fixture pets=%d history=%d active=%d records=%d photos=%d%n",
                        petCount, history, activeCount, activeCount * history, activeCount);
                Long petId = petIds.getFirst();
                String pet = "/api/v1/pets/" + petId;
                String authorization = "Bearer " + tokens.issueAccessToken(account.getId(), Instant.now()).value();
                for (String path : List.of("/api/v1/today?date=2026-11-01", pet + "/routines",
                        "/api/v1/species/" + leopard.getId() + "/care-standards",
                        "/api/v1/records?petId=" + petId, pet + "/photos", pet + "/photos/summary")) {
                    measureRequests(path, authorization);
                }
                if (petCount == 10 && history == 120) {
                    printReadPlans(account.getId(), petIds);
                }
            }
        }
    }

    private void printReadPlans(Long userId, List<Long> petIds) {
        Long petId = petIds.getFirst();
        String ids = petIds.stream().map(String::valueOf).collect(java.util.stream.Collectors.joining(","));
        String routineIds = jdbc.queryForList("SELECT id FROM routines WHERE active AND interval_days IS NOT NULL "
                        + "AND pet_id IN (" + ids + ") ORDER BY id", Long.class).stream()
                .map(String::valueOf).collect(java.util.stream.Collectors.joining(","));
        String latest = """
                SELECT candidate.id FROM care_records candidate
                WHERE candidate.routine_id = routine.id AND candidate.user_id = ? AND candidate.deleted_at IS NULL
                %s ORDER BY candidate.occurred_at DESC, candidate.id DESC FETCH FIRST 1 ROW ONLY
                """;
        String routineFilter = " FROM routines routine WHERE routine.id IN (" + routineIds + ")";
        var from = OffsetDateTime.parse("2026-11-01T00:00:00+09:00");
        var until = from.plusDays(1);
        printPlan("today history before", "SELECT r.* FROM care_records r WHERE r.user_id = ? "
                + "AND r.routine_id IN (" + routineIds + ") AND r.deleted_at IS NULL", userId);
        String selected = "SELECT r.* FROM care_records r WHERE r.id IN (SELECT ("
                + latest.formatted("") + ")" + routineFilter + " UNION SELECT ("
                + latest.formatted("AND candidate.occurred_at >= ? AND candidate.occurred_at < ?")
                + ")" + routineFilter + """
                 AND EXISTS (SELECT 1 FROM care_records newer
                             WHERE newer.user_id = ? AND newer.occurred_at >= ? AND newer.deleted_at IS NULL))
                """;
        printPlan("today latest and daily", selected, userId, userId, from, until, userId, until);
        printPlan("today historical date", selected, userId, userId, from.minusDays(1), from, userId, from);
        printPlan("today routines before", "SELECT * FROM routines WHERE pet_id IN (" + ids + ") AND active");
        printPlan("today routines after", "SELECT * FROM routines WHERE pet_id IN (" + ids + ") ORDER BY id");
        printPlan("pet routines", "SELECT * FROM routines WHERE pet_id = ? ORDER BY id", petId);
        Long versionId = versions.findByVersionLabel("1.2").orElseThrow().getId();
        Long juvenile = stage("JUVENILE").getId();
        Long adult = stage("ADULT").getId();
        Long itemId = items.findByCode("FEED").orElseThrow().getId();
        String standardWhere = " FROM care_standards WHERE guideline_version_id = ? AND species_id = ?";
        printPlan("standards before", "SELECT *" + standardWhere + " AND life_stage_id = ?",
                versionId, leopard.getId(), juvenile);
        printPlan("standards after", "SELECT *" + standardWhere + " AND life_stage_id IN (?, ?)",
                versionId, leopard.getId(), juvenile, adult);
        printPlan("environment standards", "SELECT * FROM care_environment_standards WHERE guideline_version_id = ? "
                + "AND species_id = ? ORDER BY environment_code", versionId, leopard.getId());
        String descriptions = "SELECT * FROM care_item_descriptions WHERE guideline_version_id = ? AND ";
        printPlan("description specific before", descriptions + "species_id = ? AND care_item_id = ?",
                versionId, leopard.getId(), itemId);
        printPlan("description fallback before", descriptions + "species_id IS NULL AND care_item_id = ?",
                versionId, itemId);
        String itemIds = jdbc.queryForList("SELECT DISTINCT care_item_id FROM care_standards "
                        + "WHERE guideline_version_id = ? AND species_id = ?", Long.class, versionId, leopard.getId())
                .stream().map(String::valueOf).collect(java.util.stream.Collectors.joining(","));
        printPlan("descriptions after", descriptions + "care_item_id IN (" + itemIds
                + ") AND (species_id = ? OR species_id IS NULL)", versionId, leopard.getId());
        String recordWhere = " FROM care_records WHERE user_id = ? AND pet_id = ? AND deleted_at IS NULL";
        printPlan("records page", "SELECT *" + recordWhere
                + " ORDER BY occurred_at DESC, id DESC FETCH FIRST 21 ROWS ONLY", userId, petId);
        printPlan("records count before", "SELECT COUNT(id)" + recordWhere, userId, petId);
        String albumFrom = """
                FROM care_records r JOIN care_items i ON i.id = r.care_item_id
                JOIN files f ON f.id = r.photo_file_id AND f.owner_id = r.user_id
                JOIN pets p ON p.id = r.pet_id AND p.user_id = r.user_id
                WHERE r.user_id = ? AND r.pet_id = ? AND r.deleted_at IS NULL AND p.deleted_at IS NULL
                  AND f.purpose = 'RECORD_PHOTO' AND f.status = 'TEMP'
                """;
        printPlan("photos page", "SELECT r.*, i.*, f.storage_key, f.width, f.height " + albumFrom
                + " ORDER BY r.occurred_at DESC, r.id DESC FETCH FIRST 31 ROWS ONLY", userId, petId);
        printPlan("photos summary counts", "SELECT i.code, i.name, COUNT(r.id) " + albumFrom
                + " GROUP BY i.code, i.name ORDER BY COUNT(r.id) DESC, i.code", userId, petId);
        printPlan("photos summary recent", "SELECT r.*, i.*, f.storage_key, f.width, f.height " + albumFrom
                + " ORDER BY r.occurred_at DESC, r.id DESC FETCH FIRST 5 ROWS ONLY", userId, petId);
        printPlan("handover files", """
                SELECT f.* FROM files f JOIN pets p ON p.id = f.album_pet_id AND p.user_id = f.owner_id
                WHERE f.owner_id = ? AND f.album_pet_id = ? AND p.deleted_at IS NULL
                  AND f.status = 'TEMP'
                ORDER BY f.album_date DESC, f.id ASC
                """, userId, petId);
    }

    private void printPlan(String name, String sql, Object... args) {
        System.out.println("PLAN " + name);
        System.out.println(jdbc.queryForObject("EXPLAIN " + sql, String.class, args));
        System.out.println("ACTUAL " + name);
        System.out.println(jdbc.queryForObject("EXPLAIN ANALYZE " + sql, String.class, args));
    }

    private Long saveTempRecordPhoto(Long ownerId) {
        String key = "benchmark/" + UUID.randomUUID();
        jdbc.update("""
                INSERT INTO files (owner_id, purpose, content_type, size_bytes, width, height,
                                   storage_key, status, temp_expires_at, created_at)
                VALUES (?, 'RECORD_PHOTO', 'image/jpeg', 100, 10, 10, ?, 'TEMP', ?, ?)
                """, ownerId, key, OffsetDateTime.ofInstant(NOW.plus(Duration.ofDays(1)), ZoneOffset.UTC),
                OffsetDateTime.ofInstant(NOW, ZoneOffset.UTC));
        return jdbc.queryForObject("SELECT id FROM files WHERE storage_key = ?", Long.class, key);
    }

    private void measureRequests(String path, String authorization) throws Exception {
        int repetitions = 20;
        var session = entityManager.unwrap(org.hibernate.Session.class);
        var flushMode = session.getHibernateFlushMode();
        session.setHibernateFlushMode(org.hibernate.FlushMode.MANUAL);
        try {
            for (int index = 0; index < 8; index++) request(path, authorization);
            jdbc.execute("SET QUERY_STATISTICS TRUE");
            long[] elapsed = new long[repetitions];
            for (int index = 0; index < repetitions; index++) {
                elapsed[index] = request(path, authorization);
            }
            Arrays.sort(elapsed);
            var statistics = jdbc.query("""
                    SELECT sql_statement, execution_count, cumulative_execution_time, cumulative_row_count
                    FROM information_schema.query_statistics
                    WHERE LOWER(sql_statement) LIKE 'select%'
                      AND LOWER(sql_statement) NOT LIKE '%information_schema.query_statistics%'
                    ORDER BY sql_statement
                    """, (row, number) -> new QueryStats(row.getString(1), row.getLong(2),
                            row.getDouble(3), row.getLong(4)));
            System.out.printf(Locale.ROOT, "%s statements=%.2f sqlMs=%.3f apiMedianMs=%.3f rows=%.2f%n", path,
                    statistics.stream().mapToLong(QueryStats::count).sum() / (double) repetitions,
                    statistics.stream().mapToDouble(QueryStats::millis).sum() / repetitions,
                    (elapsed[9] + elapsed[10]) / 2_000_000.0,
                    statistics.stream().mapToLong(QueryStats::rows).sum() / (double) repetitions);
            statistics.forEach(row -> System.out.printf(Locale.ROOT, "  %d %.3f %d %s%n",
                    row.count(), row.millis(), row.rows(), row.sql()));
        } finally {
            jdbc.execute("SET QUERY_STATISTICS FALSE");
            session.setHibernateFlushMode(flushMode);
        }
    }

    private long request(String path, String authorization) throws Exception {
        entityManager.clear();
        long start = System.nanoTime();
        var result = mvc.perform(get(java.net.URI.create(path)).header("Authorization", authorization));
        long elapsed = System.nanoTime() - start;
        result.andExpect(status().isOk());
        return elapsed;
    }

    private record QueryStats(String sql, long count, double millis, long rows) {}

    private CreatePetCommand command(UUID requestId, Long stageId, Certainty certainty) {
        return command(requestId, leopard.getId(), stageId, certainty);
    }

    private UpdatePetCommand stagePatch(Long stageId) {
        return new UpdatePetCommand(
                PatchValue.absent(), PatchValue.absent(), PatchValue.absent(), PatchValue.absent(),
                PatchValue.absent(), PatchValue.of(stageId), PatchValue.absent(),
                PatchValue.absent(), PatchValue.absent(), PatchValue.absent());
    }

    private CreateRecordRequest recordRequest(Long petId, String itemCode, FeedingOutcome outcome) {
        return new CreateRecordRequest(UUID.randomUUID(), petId, itemCode,
                OffsetDateTime.ofInstant(NOW.minusSeconds(60), ZoneOffset.UTC),
                TimePrecision.EXACT, outcome, null, null, null, null, null);
    }

    private TodayResult.Task todayTask(Long userId, Long petId, LocalDate date, Long routineId) {
        return todayQueryService.get(userId, petId, date).pets().stream()
                .flatMap(group -> group.tasks().stream())
                .filter(task -> task.routineId().equals(routineId))
                .findFirst().orElseThrow();
    }

    private void assertError(org.assertj.core.api.ThrowableAssert.ThrowingCallable action,
            BaseErrorCode errorCode) {
        assertThatThrownBy(action).isInstanceOfSatisfying(BusinessException.class,
                exception -> assertThat(exception.errorCode()).isEqualTo(errorCode));
    }

    private CreatePetCommand command(UUID requestId, Long speciesId, Long stageId, Certainty certainty) {
        return new CreatePetCommand(requestId, speciesId, "테스트", List.of(), null,
                LocalDate.of(2026, 1, 1), null, stageId, certainty,
                Sex.UNKNOWN, Certainty.UNKNOWN, null);
    }

    private Map<String, Routine> routinesByCode(Long petId) {
        return routines.findAllByPetIdOrderByIdAsc(petId).stream().collect(java.util.stream.Collectors.toMap(
                routine -> items.findById(routine.getCareItemId()).orElseThrow().getCode(),
                routine -> routine));
    }

    private void disable(Routine routine) {
        routine.customize(null, false, routine.getStartDate(), routine.isStartDateCustom(),
                routine.getNextDueAt(), false, routine.getModificationReason(),
                routine.getModificationReasonNote(), NOW);
    }

    private CareRecord saveRecord(Long petId, Routine routine, Instant occurredAt,
            RecordType recordType, FeedingOutcome outcome) {
        CareRecord record = CareRecord.manual(owner.getId(), petId, routine.getCareItemId(), routine.getId(),
                UUID.randomUUID().toString(), UUID.randomUUID().toString().replace("-", ""),
                occurredAt, TimePrecision.DATE_ONLY, outcome, null, null, null, null, NOW);
        ReflectionTestUtils.setField(record, "recordType", recordType);
        return records.saveAndFlush(record);
    }

    private LifeStage stage(String code) {
        return stages.findByCode(code).orElseThrow();
    }

    private User user(String id, UserRole role) {
        User user = User.pending(OAuthProvider.GOOGLE, id + UUID.randomUUID(), id, NOW);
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

    @TestConfiguration
    static class FixedClockConfig {
        private final java.util.concurrent.atomic.AtomicReference<Instant> now =
                new java.util.concurrent.atomic.AtomicReference<>(NOW);

        void setNow(Instant instant) {
            now.set(instant);
        }

        @Bean
        @Primary
        Clock fixedClock() {
            return new Clock() {
                @Override public ZoneId getZone() { return ZoneOffset.UTC; }
                @Override public Clock withZone(ZoneId zone) {
                    return Clock.fixed(now.get(), zone);
                }
                @Override public Instant instant() { return now.get(); }
            };
        }
    }
}
