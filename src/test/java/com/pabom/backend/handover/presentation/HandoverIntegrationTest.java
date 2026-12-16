package com.pabom.backend.handover.presentation;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.pabom.backend.auth.application.port.ServiceTokenPort;
import com.pabom.backend.auth.domain.model.OAuthProvider;
import com.pabom.backend.careguideline.application.service.TodayQueryService;
import com.pabom.backend.careguideline.domain.entity.CareGuidelineVersion;
import com.pabom.backend.careguideline.domain.entity.CareStandard;
import com.pabom.backend.careguideline.infrastructure.persistence.CareGuidelineVersionJpaRepository;
import com.pabom.backend.careguideline.infrastructure.persistence.CareStandardJpaRepository;
import com.pabom.backend.file.application.port.FileStoragePort;
import com.pabom.backend.file.application.service.FileCleanupService;
import com.pabom.backend.file.domain.entity.File;
import com.pabom.backend.file.domain.type.FilePurpose;
import com.pabom.backend.file.infrastructure.persistence.FileJpaRepository;
import com.pabom.backend.careguideline.application.result.TodayTaskStatus;
import com.pabom.backend.handover.application.HandoverLifecycle;
import com.pabom.backend.handover.application.HandoverService;
import com.pabom.backend.handover.infrastructure.HandoverCardRepository;
import com.pabom.backend.notification.application.port.CareTaskQueryPort;
import com.pabom.backend.pet.application.service.PetCommandService;
import com.pabom.backend.pet.domain.entity.Pet;
import com.pabom.backend.pet.domain.type.Certainty;
import com.pabom.backend.pet.domain.type.Sex;
import com.pabom.backend.pet.infrastructure.persistence.PetJpaRepository;
import com.pabom.backend.record.domain.entity.CareRecord;
import com.pabom.backend.record.domain.entity.Routine;
import com.pabom.backend.record.domain.type.TimePrecision;
import com.pabom.backend.record.infrastructure.persistence.CareItemJpaRepository;
import com.pabom.backend.record.infrastructure.persistence.CareRecordJpaRepository;
import com.pabom.backend.record.infrastructure.persistence.RoutineJpaRepository;
import com.pabom.backend.user.application.service.WithdrawalCleanupService;
import com.pabom.backend.user.application.service.WithdrawalService;
import com.pabom.backend.user.domain.aggregate.User;
import com.pabom.backend.user.infrastructure.persistence.UserJpaRepository;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.stream.IntStream;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.support.TransactionTemplate;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:pabom-handover;MODE=MySQL;DB_CLOSE_DELAY=-1;DATABASE_TO_LOWER=TRUE",
        "spring.jpa.hibernate.ddl-auto=validate", "spring.flyway.enabled=true",
        "app.handover.cleanup-interval-ms=3600000", "app.files.cleanup-interval-ms=3600000",
        "app.handover.preview-requests-per-minute=10"
})
@AutoConfigureMockMvc
@ActiveProfiles("test")
class HandoverIntegrationTest {
    private static final String BASE = "/api/v1/handover-cards";
    private static final Instant NOW = Instant.parse("2026-12-08T09:00:00Z");
    private static final LocalDate TODAY = LocalDate.of(2026, 12, 8);

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired ServiceTokenPort tokens;
    @Autowired UserJpaRepository users;
    @Autowired PetJpaRepository pets;
    @Autowired CareItemJpaRepository items;
    @Autowired CareRecordJpaRepository records;
    @Autowired RoutineJpaRepository routines;
    @Autowired FileJpaRepository files;
    @Autowired CareGuidelineVersionJpaRepository versions;
    @Autowired CareStandardJpaRepository standards;
    @Autowired HandoverCardRepository cards;
    @Autowired HandoverLifecycle lifecycle;
    @Autowired HandoverService service;
    @Autowired PetCommandService petCommands;
    @Autowired WithdrawalService withdrawal;
    @Autowired WithdrawalCleanupService withdrawalCleanup;
    @Autowired FileCleanupService cleanup;
    @Autowired TodayQueryService todayQuery;
    @Autowired CareTaskQueryPort notifications;
    @Autowired JdbcTemplate jdbc;
    @Autowired TransactionTemplate transactions;
    @MockitoBean Clock clock;
    @MockitoBean FileStoragePort storage;
    private User owner;
    private User receiver;
    private Pet original;
    private Long weightId;
    private String address;

    @BeforeEach
    void setUp() {
        setTime(NOW);
        when(storage.createDownloadUrl(anyString(), any(Duration.class)))
                .thenAnswer(invocation -> "https://example.com/" + invocation.getArgument(0));
        address = "test-" + UUID.randomUUID();
        owner = user("유나", true);
        receiver = user("수신자", true);
        original = pet(owner, null);
        weightId = items.findByCode("WEIGHT").orElseThrow().getId();
    }

    @Test
    void fiveEndpointsAndLookupTimeNicknameWithIdempotentCreate() throws Exception {
        record(owner, original, NOW.minusSeconds(3600), null);
        var request = createBody(original, true, 14, List.of(), true);
        var created = data(create(owner, request).andExpect(status().isCreated())
                .andExpect(jsonPath("$.success.data.snapshotPreview.historyCount").value(1)));
        String code = created.path("code").asText();
        assertThat(code).matches("[A-Za-z0-9_-]{12}");
        assertThat(created.path("expiresAt").asText()).isEqualTo("2026-12-15T18:00:00+09:00");
        assertThat(data(create(owner, request).andExpect(status().isCreated()))).isEqualTo(created);
        jdbc.update("update users set nickname = ? where id = ?", "바뀐 닉네임", owner.getId());
        preview(code, null).andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store")).andExpect(header().string("X-Robots-Tag", "noindex"))
                .andExpect(jsonPath("$.success.data.senderNickname").value("바뀐 닉네임"))
                .andExpect(jsonPath("$.success.data.cannotAcceptReason").value("LOGIN_REQUIRED"))
                .andExpect(jsonPath("$.success.data.photo").value(org.hamcrest.Matchers.nullValue()))
                .andExpect(jsonPath("$.success.data.photos").isEmpty());
        preview(code, owner).andExpect(jsonPath("$.success.data.cannotAcceptReason").value("SELF"));
        preview(code, receiver).andExpect(jsonPath("$.success.data.canAccept").value(true));
        accept(code, owner, acceptBody()).andExpect(status().isBadRequest());
        accept(code, user("약관 대기", false), acceptBody()).andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error.code").value("TERMS_NOT_AGREED"));
        mvc.perform(get(BASE).header("Authorization", token(owner)).param("status", "ACTIVE"))
                .andExpect(jsonPath("$.success.data.items[0].viewCount").value(3));
        mvc.perform(get(BASE).header("Authorization", token(receiver)))
                .andExpect(jsonPath("$.success.data.items").isEmpty());
        mvc.perform(delete(BASE + "/" + code).header("Authorization", token(receiver)))
                .andExpect(status().isNotFound());
        mvc.perform(delete(BASE + "/" + code).header("Authorization", token(owner)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.success.data.status").value("REVOKED"));
        assertInactive(code, "REVOKED");
        accept(code, receiver, acceptBody()).andExpect(status().isConflict());
        assertThat(cards.findBySenderIdAndRequestId(owner.getId(), request.path("clientRequestId").asText()).orElseThrow()
                .getSnapshot()).isNull();
    }

    @Test
    void defaultsToKstTodayAndAllowsExplicitTodayAndFarFuture() throws Exception {
        setTime(Instant.parse("2026-12-08T15:00:00Z"));
        record(owner, original, NOW, null);
        LocalDate kstToday = TODAY.plusDays(1);

        String defaultCode = createCard(createBody(original, false, 14, List.of(), false));
        preview(defaultCode, null).andExpect(jsonPath("$.success.data.handoverDate").value(kstToday.toString()));

        String todayCode = createCard(createBody(original, false, 14, List.of(), false)
                .put("handoverDate", kstToday.toString()));
        preview(todayCode, null).andExpect(jsonPath("$.success.data.handoverDate").value(kstToday.toString()));

        String futureDate = kstToday.plusYears(100).toString();
        var created = data(create(owner, createBody(original, false, 14, List.of(), false)
                .put("handoverDate", futureDate)).andExpect(status().isCreated())
                .andExpect(jsonPath("$.success.data.expiresAt").value("2026-12-16T00:00:00+09:00")));
        preview(created.path("code").asText(), null)
                .andExpect(jsonPath("$.success.data.handoverDate").value(futureDate));
    }

    @Test
    void rejectsPastKstDateWithoutRevokingCardAndPreservesIdenticalReplay() throws Exception {
        setTime(Instant.parse("2026-12-08T14:59:59Z"));
        record(owner, original, NOW, null);
        var request = createBody(original, false, 14, List.of(), false).put("handoverDate", TODAY.toString());
        var created = data(create(owner, request).andExpect(status().isCreated()));

        setTime(Instant.parse("2026-12-08T15:00:00Z"));
        var newRequest = request.deepCopy().put("clientRequestId", UUID.randomUUID().toString());
        create(owner, newRequest).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("VALIDATION_FAILED"));
        preview(created.path("code").asText(), null).andExpect(jsonPath("$.success.data.status").value("ACTIVE"));
        assertThat(data(create(owner, request).andExpect(status().isCreated()))).isEqualTo(created);
    }

    @Test
    void validatesConsentPeriodsAndPhotoScopeAndKeepsPreviousOnFailure() throws Exception {
        var request = createBody(original, false, 28, List.of(), false);
        String old = createCard(request);
        request.put("clientRequestId", UUID.randomUUID().toString());
        request.put("consentAgreed", false);
        create(owner, request).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("VALIDATION_FAILED"));
        request.remove("consentAgreed");
        create(owner, request).andExpect(status().isBadRequest());
        request.put("consentAgreed", true);
        ((ObjectNode) request.get("share")).put("recordDays", 7);
        create(owner, request).andExpect(status().isBadRequest());
        Pet otherPet = pet(owner, null);
        File otherPetPhoto = file(owner, FilePurpose.RECORD_PHOTO);
        record(owner, otherPet, NOW, otherPetPhoto);
        File foreign = file(receiver, FilePurpose.RECORD_PHOTO);
        File deleted = file(owner, FilePurpose.RECORD_PHOTO);
        CareRecord removed = record(owner, original, NOW, deleted);
        removed.delete(NOW);
        records.saveAndFlush(removed);
        for (var photoIds : List.of(List.of(otherPetPhoto.getId()), List.of(foreign.getId()), List.of(deleted.getId()),
                List.of(otherPetPhoto.getId(), otherPetPhoto.getId()), IntStream.range(1, 12).mapToObj(i -> (long) i).toList())) {
            create(owner, createBody(original, true, 28, photoIds, false)).andExpect(status().isBadRequest());
        }
        preview(old, receiver).andExpect(jsonPath("$.success.data.canAccept").value(true));
        String replacement = createCard(createBody(original, true, 28, List.of(), false));
        assertInactive(old, "REVOKED");
        preview(replacement, null).andExpect(jsonPath("$.success.data.senderNickname").value(org.hamcrest.Matchers.nullValue()));
        setTime(NOW.plus(Duration.ofDays(7)));
        mvc.perform(get(BASE).header("Authorization", token(owner)).param("status", "EXPIRED"))
                .andExpect(jsonPath("$.success.data.items[0].status").value("EXPIRED"));
        accept(replacement, receiver, acceptBody()).andExpect(status().isConflict());
        lifecycle.expireDue();
        assertInactive(replacement, "EXPIRED");
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "14", "28", "omitted", "null"})
    void createsAndAcceptsWithoutRecordsOrPhotos(String days) throws Exception {
        var request = createBody(original, false, null, List.of(), false);
        var share = (ObjectNode) request.path("share");
        int expected = 14;
        if ("null".equals(days)) {
            share.putNull("recordDays");
        } else if (!"omitted".equals(days)) {
            expected = Integer.parseInt(days);
            share.put("recordDays", expected);
        }
        var created = data(create(owner, request).andExpect(status().isCreated())
                .andExpect(jsonPath("$.success.data.snapshotPreview.historyCount").value(0))
                .andExpect(jsonPath("$.success.data.snapshotPreview.routinesCount").value(0))
                .andExpect(jsonPath("$.success.data.snapshotPreview.hasPhoto").value(false)));
        assertThat(data(create(owner, request).andExpect(status().isCreated()))).isEqualTo(created);
        String code = created.path("code").asText();
        preview(code, null).andExpect(status().isOk())
                .andExpect(jsonPath("$.success.data.recordDays").value(expected))
                .andExpect(jsonPath("$.success.data.historyCount").value(0))
                .andExpect(jsonPath("$.success.data.history").isEmpty())
                .andExpect(jsonPath("$.success.data.photos").isEmpty())
                .andExpect(jsonPath("$.success.data.routines").value(org.hamcrest.Matchers.nullValue()));
        mvc.perform(get(BASE).header("Authorization", token(owner)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success.data.items[0].share.recordDays").value(expected));
        var acceptRequest = acceptBody();
        var accepted = data(accept(code, receiver, acceptRequest).andExpect(status().isCreated())
                .andExpect(jsonPath("$.success.data.pet.registrationSource").value("HANDOVER"))
                .andExpect(jsonPath("$.success.data.pet.photoFileId").value(org.hamcrest.Matchers.nullValue())));
        assertThat(records.findAllByUserId(receiver.getId())).isEmpty();
        assertThat(data(accept(code, receiver, acceptRequest).andExpect(status().isCreated()))).isEqualTo(accepted);
        mvc.perform(get("/api/v1/pets").header("Authorization", token(receiver)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success.data[0].id").value(accepted.at("/pet/id").asLong()));
    }

    @ParameterizedTest
    @ValueSource(strings = {"7", "-1", "0.0", "14.5", "\"14\"", "true", "[]", "{}"})
    void rejectsInvalidRecordDays(String days) throws Exception {
        var request = createBody(original, false, null, List.of(), false);
        ((ObjectNode) request.path("share")).set("recordDays", json.readTree(days));
        create(owner, request).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("VALIDATION_FAILED"));
    }

    @ParameterizedTest
    @ValueSource(ints = {5, 0})
    void previewsOnlyActiveRoutinesAndImportsAllStates(int activeCount) throws Exception {
        int total = activeCount == 0 ? 3 : 8;
        String prefix = "TEST_" + original.getId() + "_";
        var visibleNames = new ArrayList<String>();
        var enabledItems = new HashSet<Long>();
        for (int i = 0; i < total; i++) {
            String itemName = "테스트 루틴 " + i;
            String itemCode = prefix + i;
            jdbc.update("INSERT INTO care_items (code, name, input_type, outcome_allowed, active) VALUES (?, ?, 'NUMBER', FALSE, TRUE)",
                    itemCode, itemName);
            Long itemId = items.findByCode(itemCode).orElseThrow().getId();
            boolean active = activeCount > 0 && i != 1 && i != 4 && i != 6;
            if (active) {
                visibleNames.add(itemName);
                enabledItems.add(itemId);
            }
            routines.save(Routine.handover(original.getId(), itemId, 3, active, null, null, TODAY, null, NOW));
        }
        var request = createBody(original, true, 0, List.of(), false);
        var created = data(create(owner, request).andExpect(status().isCreated())
                .andExpect(jsonPath("$.success.data.snapshotPreview.routinesCount").value(activeCount)));
        String code = created.path("code").asText();
        // 이전 버전에서 저장한 전체 루틴 집계값을 재현한다.
        jdbc.update("UPDATE handover_cards SET routine_count = ? WHERE code = ?", total, code);
        assertThat(data(create(owner, request).andExpect(status().isCreated()))).isEqualTo(created);
        var preview = data(preview(code, null).andExpect(status().isOk())
                .andExpect(jsonPath("$.success.data.history").isEmpty())
                .andExpect(jsonPath("$.success.data.routines").isArray()));
        assertThat(preview.path("routines")).extracting(row -> row.path("itemName").asText())
                .containsExactlyElementsOf(visibleNames);
        assertThat(preview.path("routines")).allSatisfy(row -> assertThat(row.has("active")).isFalse());

        var accepted = data(accept(code, receiver, acceptBody()).andExpect(status().isCreated())
                .andExpect(jsonPath("$.success.data.routinesImported").value(true)));
        assertThat(routines.findAllByPetIdOrderByIdAsc(accepted.at("/pet/id").asLong()))
                .hasSize(total).allSatisfy(routine -> {
                    boolean active = enabledItems.contains(routine.getCareItemId());
                    assertThat(routine.isActive()).isEqualTo(active);
                    if (active) assertThat(routine.getNextDueAt()).isEqualTo(Instant.parse("2026-12-08T03:00:00Z"));
                    else assertThat(routine.getNextDueAt()).isNull();
                });
        assertThat(records.findAllByUserId(receiver.getId())).isEmpty();
    }

    @Test
    void skipsHistoryWithRecordsPresentButStillCopiesSelectedPhotos() throws Exception {
        File selected = file(owner, FilePurpose.RECORD_PHOTO);
        CareRecord originalRecord = record(owner, original, NOW, selected);
        String code = createCard(createBody(original, false, 0, List.of(selected.getId()), false));
        preview(code, null).andExpect(status().isOk())
                .andExpect(jsonPath("$.success.data.recordDays").value(0))
                .andExpect(jsonPath("$.success.data.historyCount").value(0))
                .andExpect(jsonPath("$.success.data.history").isEmpty())
                .andExpect(jsonPath("$.success.data.photos[0].photoId").value(selected.getId()));
        var accepted = data(accept(code, receiver, acceptBody()).andExpect(status().isCreated()));
        assertThat(records.findAllByUserId(receiver.getId())).isEmpty();
        assertThat(records.findById(originalRecord.getId()).orElseThrow().getDeletedAt()).isNull();
        mvc.perform(get("/api/v1/pets/" + accepted.at("/pet/id").asLong() + "/photos")
                        .param("kind", "HANDOVER").header("Authorization", token(receiver)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success.data.items[0].itemType").value("HANDOVER"));
    }

    @ParameterizedTest
    @ValueSource(ints = {14, 28})
    void preservesKstPeriodAndHistoryOrdering(int days) throws Exception {
        var from = TODAY.minusDays(days - 1L).atStartOfDay(ZoneId.of("Asia/Seoul")).toInstant();
        record(owner, original, from.minusSeconds(1), null);
        record(owner, original, from, null);
        record(owner, original, NOW.minusSeconds(1), null);
        var deleted = record(owner, original, NOW, null);
        deleted.delete(NOW);
        records.saveAndFlush(deleted);
        var created = data(create(owner, createBody(original, false, days, List.of(), false))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.success.data.snapshotPreview.historyCount").value(2)));
        var preview = data(preview(created.path("code").asText(), null).andExpect(status().isOk())
                .andExpect(jsonPath("$.success.data.recordDays").value(days))
                .andExpect(jsonPath("$.success.data.historyCount").value(2)));
        assertThat(preview.path("history")).extracting(row -> OffsetDateTime.parse(row.path("occurredAt").asText()).toInstant())
                .containsExactly(NOW.minusSeconds(1), from);
        assertThat(preview.at("/history/1/date").asText()).isEqualTo(TODAY.minusDays(days - 1L).toString());
    }

    @Test
    void copiesSnapshotWithIndependentRecordsRoutinesAndPhotos() throws Exception {
        File representative = file(owner, FilePurpose.PET_PHOTO);
        original = pet(owner, representative);
        File selected = file(owner, FilePurpose.RECORD_PHOTO);
        File unselected = file(owner, FilePurpose.RECORD_PHOTO);
        CareRecord originalRecord = record(owner, original, NOW.minusSeconds(3600), selected);
        record(owner, original, NOW.minusSeconds(7200), unselected);
        Routine senderRoutine = Routine.active(original.getId(), weightId, 3, NOW);
        senderRoutine.finishOccurrence(TODAY.minusDays(1), true, NOW.plusSeconds(3600), NOW);
        routines.saveAndFlush(senderRoutine);
        String code = createCard(createBody(original, true, null, List.of(selected.getId()), false));
        originalRecord.edit(NOW, TimePrecision.EXACT, null, new java.math.BigDecimal("24.0"),
                null, null, null, NOW);
        records.saveAndFlush(originalRecord);
        senderRoutine.customize(10, true, null, false, null, true, null, null, NOW);
        routines.saveAndFlush(senderRoutine);
        fileRelease(selected.getId());
        cleanup.processDueFiles();
        assertThat(files.findById(selected.getId())).isPresent();

        var request = acceptBody();
        var response = data(accept(code, receiver, request).andExpect(status().isCreated())
                .andExpect(jsonPath("$.success.data.pet.registrationSource").value("HANDOVER"))
                .andExpect(jsonPath("$.success.data.pet.acquisitionType").value("RECEIVED"))
                .andExpect(jsonPath("$.success.data.routines[0].intervalDays").value(3))
                .andExpect(jsonPath("$.success.data.routines[0].source").value("HANDOVER"))
                .andExpect(jsonPath("$.success.data.routines[0].nextDueAt").value("2026-12-08T12:00:00+09:00"))
                .andExpect(jsonPath("$.success.data.routinesImported").value(true))
                .andExpect(jsonPath("$.success.data.reportsCreated").doesNotExist()));
        assertThat(data(accept(code, receiver, request).andExpect(status().isCreated()))).isEqualTo(response);
        Long petId = response.at("/pet/id").asLong();
        long photoId = response.at("/pet/photoFileId").asLong();
        assertThat(photoId).isNotEqualTo(representative.getId());
        assertThat(files.findById(photoId).orElseThrow().getOwnerId()).isEqualTo(receiver.getId());
        assertThat(records.findAllByUserId(receiver.getId())).hasSize(2).allSatisfy(record -> {
            assertThat(record.getPhotoFileId()).isNull();
            assertThat(record.getRoutineId()).isNull();
            assertThat(record.getValueNum()).isEqualByComparingTo("18.2");
        });
        var copied = records.findAllByUserId(receiver.getId()).getFirst();
        mvc.perform(get("/api/v1/records/" + copied.getId()).header("Authorization", token(receiver)))
                .andExpect(status().isOk());
        assertThat(todayQuery.get(receiver.getId(), petId, TODAY).pets()).singleElement()
                .satisfies(group -> assertThat(group.tasks()).hasSize(1));
        assertThat(notifications.findDueTasks(receiver.getId(), TODAY)).singleElement()
                .satisfies(group -> assertThat(group.itemNames()).hasSize(1));
        LocalDate nextOccurrence = TODAY.plusDays(3);
        assertThat(todayQuery.get(receiver.getId(), petId, nextOccurrence).pets()).singleElement()
                .satisfies(group -> assertThat(group.tasks()).singleElement().satisfies(task -> {
                    assertThat(task.status()).isEqualTo(TodayTaskStatus.DUE);
                    assertThat(task.dueDate()).isEqualTo(nextOccurrence);
                    assertThat(task.lastRecord()).isNull();
                }));

        String album = "/api/v1/pets/" + petId + "/photos";
        var entry = data(mvc.perform(get(album).param("kind", "HANDOVER").header("Authorization", token(receiver)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.success.data.items[0].itemType").value("HANDOVER")))
                .at("/items/0");
        assertThat(entry.path("recordId").isNull()).isTrue();
        assertThat(entry.at("/photos/0/photoId").asLong()).isNotEqualTo(selected.getId());
        mvc.perform(get(album).param("startItemId", entry.path("itemId").asText()).header("Authorization", token(receiver)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.success.data.items.length()").value(1));
        mvc.perform(get(album + "/summary").header("Authorization", token(receiver)))
                .andExpect(jsonPath("$.success.data.totalPhotoCount").value(1));
        mvc.perform(get("/api/v1/users/me/photo-usage").header("Authorization", token(receiver)))
                .andExpect(jsonPath("$.success.data.used").value(2));
        assertInactive(code, "ACCEPTED");
        accept(code, user("다른 수신자", true), acceptBody()).andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("HANDOVER_ALREADY_ACCEPTED"));
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void usesGuidelinesWhenNotSharedOrImportDeclined(boolean shared) throws Exception {
        var version = versions.saveAndFlush(CareGuidelineVersion.create("handover-" + UUID.randomUUID(),
                true, TODAY, owner.getId(), NOW));
        standards.saveAndFlush(CareStandard.of(version.getId(), 1L, 2L, weightId,
                2, 1, 3, "CHECK", null, null, true, "TEST", "test", "[]"));
        try {
            record(owner, original, NOW, null);
            routines.saveAndFlush(Routine.active(original.getId(), weightId, 3, NOW));
            String code = createCard(createBody(original, shared, 14, List.of(), false));
            if (!shared) preview(code, null).andExpect(jsonPath("$.success.data.routines").value(org.hamcrest.Matchers.nullValue()));
            var request = acceptBody();
            if (shared) request.put("importRoutines", false);
            accept(code, receiver, request).andExpect(status().isCreated())
                    .andExpect(jsonPath("$.success.data.routinesImported").value(false))
                    .andExpect(jsonPath("$.success.data.routines.length()").value(1))
                    .andExpect(jsonPath("$.success.data.routines[0].source").value("GUIDELINE"))
                    .andExpect(jsonPath("$.success.data.routines[0].intervalDays").value(2));
        } finally {
            jdbc.update("update care_guideline_versions set status = 'DRAFT' where id = ?", version.getId());
        }
    }

    @Test
    void allows206PhotosOnAcceptButEnforcesNewUploadLimit() throws Exception {
        for (int i = 0; i < 195; i++) record(receiver, petForReceiver(), NOW, file(receiver, FilePurpose.RECORD_PHOTO));
        original = pet(owner, file(owner, FilePurpose.PET_PHOTO));
        var selection = IntStream.range(0, 10).mapToObj(i ->
                record(owner, original, NOW, file(owner, FilePurpose.RECORD_PHOTO)).getPhotoFileId()).toList();
        String code = createCard(createBody(original, false, 14, selection, false));
        long receivedPet = data(accept(code, receiver, acceptBody()).andExpect(status().isCreated())).at("/pet/id").asLong();
        mvc.perform(get("/api/v1/users/me/photo-usage").header("Authorization", token(receiver)))
                .andExpect(jsonPath("$.success.data.used").value(206))
                .andExpect(jsonPath("$.success.data.limit").value(200))
                .andExpect(jsonPath("$.success.data.warnAt").value(160));
        mvc.perform(multipart("/api/v1/files").file(new MockMultipartFile("file", "photo.png", "image/png", new byte[]{1}))
                        .param("purpose", "RECORD_PHOTO").header("Authorization", token(receiver)))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.error.code").value("PHOTO_LIMIT_EXCEEDED"));
        var album = "/api/v1/pets/" + receivedPet + "/photos";
        var first = data(mvc.perform(get(album).param("size", "3").header("Authorization", token(receiver)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.success.data.items.length()").value(3)));
        var next = data(mvc.perform(get(album).param("cursor", first.path("nextCursor").asText())
                .header("Authorization", token(receiver))).andExpect(status().isOk()));
        assertThat(next.path("items").size()).isEqualTo(7);
        assertThat(next.at("/items/0/itemId")).isNotEqualTo(first.at("/items/0/itemId"));

        String additional = createCard(createBody(original, false, 14, List.of(), false));
        preview(additional, receiver).andExpect(jsonPath("$.success.data.photos").isEmpty())
                .andExpect(jsonPath("$.success.data.photo.url").isString());
        accept(additional, receiver, acceptBody()).andExpect(status().isCreated());
        mvc.perform(get("/api/v1/users/me/photo-usage").header("Authorization", token(receiver)))
                .andExpect(jsonPath("$.success.data.used").value(207));
    }

    @Test
    void concurrentAcceptCreatesOnlyOnePetAndOwnerDeletionIsTransactional() throws Exception {
        record(owner, original, NOW, null);
        String code = createCard(createBody(original, false, 14, List.of(), false));
        User second = user("두번째 수신자", true);
        CountDownLatch start = new CountDownLatch(1);
        try (var pool = Executors.newFixedThreadPool(2)) {
            var first = pool.submit(() -> { start.await(); return accept(code, receiver, acceptBody()).andReturn().getResponse().getStatus(); });
            var other = pool.submit(() -> { start.await(); return accept(code, second, acceptBody()).andReturn().getResponse().getStatus(); });
            start.countDown();
            assertThat(List.of(first.get(10, TimeUnit.SECONDS), other.get(10, TimeUnit.SECONDS)))
                    .containsExactlyInAnyOrder(201, 409);
        }
        String waiting = createCard(createBody(original, false, 14, List.of(), false));
        assertThatThrownBy(() -> transactions.executeWithoutResult(status -> {
            petCommands.delete(owner.getId(), original.getId());
            throw new IllegalStateException("rollback");
        })).isInstanceOf(IllegalStateException.class);
        preview(waiting, receiver).andExpect(jsonPath("$.success.data.status").value("ACTIVE"));
        petCommands.delete(owner.getId(), original.getId());
        assertInactive(waiting, "REVOKED");
        assertInactive(code, "ACCEPTED");
        accept(waiting, receiver, acceptBody()).andExpect(status().isConflict());
    }

    @Test
    void acceptanceRollsBackAndWithdrawalKeepsIndependentReferenceUntilLastOwnerDeletes() throws Exception {
        File representative = file(owner, FilePurpose.PET_PHOTO);
        original = pet(owner, representative);
        File selected = file(owner, FilePurpose.RECORD_PHOTO);
        record(owner, original, NOW, selected);
        String code = createCard(createBody(original, false, 14, List.of(selected.getId()), false));
        long before = files.count();
        var invalid = acceptBody().put("acquiredOn", "2027-12-08");
        accept(code, receiver, invalid).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("ADOPTED_AT_INVALID"));
        assertThat(files.count()).isEqualTo(before);
        var rolledBackRequest = json.treeToValue(acceptBody(), HandoverDtos.AcceptRequest.class);
        assertThatThrownBy(() -> transactions.executeWithoutResult(status -> {
            service.accept(code, receiver.getId(), rolledBackRequest);
            throw new IllegalStateException("rollback after every write");
        })).isInstanceOf(IllegalStateException.class);
        assertThat(files.count()).isEqualTo(before);
        assertThat(pets.findAllOwned(receiver.getId())).isEmpty();
        assertThat(records.findAllByUserId(receiver.getId())).isEmpty();
        preview(code, receiver).andExpect(jsonPath("$.success.data.canAccept").value(true));
        var response = data(accept(code, receiver, acceptBody()).andExpect(status().isCreated()));
        long petId = response.at("/pet/id").asLong();
        String waiting = createCard(createBody(original, false, 14, List.of(selected.getId()), false));

        withdrawal.withdraw(owner.getId());
        preview(waiting, null).andExpect(status().isNotFound());
        withdrawalCleanup.processDueJobs();
        assertThat(files.findById(representative.getId())).isEmpty();
        assertThat(files.findById(selected.getId())).isEmpty();
        verify(storage, never()).delete(representative.getStorageKey());
        verify(storage, never()).delete(selected.getStorageKey());

        var received = files.findAlbumFiles(receiver.getId(), petId).getFirst();
        mvc.perform(delete("/api/v1/files/" + received.getId()).header("Authorization", token(receiver)))
                .andExpect(status().isNoContent()).andExpect(content().string(""));
        doThrow(new IllegalStateException("S3 unavailable")).doNothing().when(storage).delete(selected.getStorageKey());
        cleanup.processDueFiles();
        assertThat(files.findById(received.getId())).isPresent();
        setTime(NOW.plus(Duration.ofMinutes(5)));
        cleanup.processDueFiles();
        verify(storage, times(2)).delete(selected.getStorageKey());
        assertThat(files.findById(received.getId())).isEmpty();
        assertThat(pets.findById(petId)).isPresent();
        withdrawal.withdraw(receiver.getId());
        withdrawalCleanup.processDueJobs();
        verify(storage).delete(representative.getStorageKey());
        assertThat(pets.findById(petId)).isEmpty();
    }

    @Test
    void simultaneousDeleteAndAcceptLeaveNoActiveCard() throws Exception {
        record(owner, original, NOW, null);
        String code = createCard(createBody(original, false, 14, List.of(), false));
        CountDownLatch start = new CountDownLatch(1);
        try (var pool = Executors.newFixedThreadPool(2)) {
            var accepted = pool.submit(() -> {
                start.await();
                return accept(code, receiver, acceptBody()).andReturn().getResponse().getStatus();
            });
            var deleted = pool.submit(() -> {
                start.await();
                petCommands.delete(owner.getId(), original.getId());
                return true;
            });
            start.countDown();
            assertThat(deleted.get(10, TimeUnit.SECONDS)).isTrue();
            int status = accepted.get(10, TimeUnit.SECONDS);
            assertThat(status).isIn(201, 409);
            assertInactive(code, status == 201 ? "ACCEPTED" : "REVOKED");
            assertThat(records.findAllByUserId(receiver.getId())).hasSize(status == 201 ? 1 : 0);
        }
    }

    @Test
    void openApiDocumentsExistingApisAndHandoverExamplesTogether() throws Exception {
        mvc.perform(get("/v3/api-docs/swagger-config")).andExpect(status().isOk())
                .andExpect(jsonPath("$.url").value("/v3/api-docs"))
                .andExpect(jsonPath("$.urls").doesNotHaveJsonPath());

        JsonNode docs = json.readTree(mvc.perform(get("/v3/api-docs")).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsByteArray());
        var paths = docs.path("paths");
        assertThat(paths.path("/api/v1/auth/{provider}/login-url").has("get")).isTrue();
        assertThat(paths.path("/api/v1/pets").has("post")).isTrue();
        assertThat(paths.path("/api/v1/records").has("get")).isTrue();
        assertThat(paths.path("/api/v1/users/me").has("get")).isTrue();
        var collection = paths.path(BASE);
        var card = paths.path(BASE + "/{code}");
        var create = collection.path("post");
        var list = collection.path("get");
        var preview = card.path("get");
        var revoke = card.path("delete");
        var accept = paths.path(BASE + "/{code}/accept").path("post");
        for (var operation : List.of(create, list, preview, revoke, accept)) {
            assertThat(operation.at("/tags/0").asText()).isEqualTo("Handover");
        }
        assertThat(preview.at("/security/0").isObject()).isTrue();
        assertThat(preview.at("/security/0").isEmpty()).isTrue();
        assertThat(preview.at("/security/1/Authorization").isArray()).isTrue();
        assertThat(create.at("/responses/201/content/application~1json/schema/$ref").asText())
                .startsWith("#/components/schemas/");
        assertThat(create.at("/requestBody/content/application~1json/examples/요청/value/consentAgreed").asBoolean()).isTrue();
        assertThat(create.path("description").asText()).contains("KST 기준 과거", "400 VALIDATION_FAILED", "7일");
        assertThat(create.at("/responses/201/content/application~1json/examples/카드 생성/value/success/data/status").asText())
                .isEqualTo("ACTIVE");
        assertThat(create.at("/responses/400/content/application~1json/examples/VALIDATION_FAILED/value/error/code").asText())
                .isEqualTo("VALIDATION_FAILED");
        assertThat(create.at("/responses/400/content/application~1json/examples").has("HANDOVER_RECORD_REQUIRED")).isFalse();
        assertThat(create.at("/requestBody/content/application~1json/examples/기록 미공유/value/share/recordDays").asInt(-1))
                .isZero();
        assertThat(preview.at("/responses/200/content/application~1json/examples/기록 미공유 및 활성 루틴 0개/value/success/data/history"))
                .isEqualTo(json.createArrayNode());
        assertThat(accept.at("/requestBody/content/application~1json/examples/요청/value/importRoutines").asBoolean()).isTrue();
        assertThat(accept.at("/responses/201/content/application~1json/examples/체크리스트 가져오기/value/success/data/pet/registrationSource").asText())
                .isEqualTo("HANDOVER");
        assertThat(accept.at("/responses/409/content/application~1json/examples/HANDOVER_ALREADY_ACCEPTED/value/error/code").asText())
                .isEqualTo("HANDOVER_ALREADY_ACCEPTED");
        assertThat(preview.at("/responses/200/content/application~1json/examples/만료/value/success/data").has("pet")).isFalse();
        assertThat(preview.at("/responses/200/content/application~1json/examples/공유 옵션 해제/value/success/data/photos").size()).isZero();
        assertThat(list.at("/responses/200/content/application~1json/examples/빈 목록/value/success/data/items").isArray()).isTrue();
        assertThat(revoke.at("/responses/200/content/application~1json/examples/취소 완료/value/success/data/status").asText())
                .isEqualTo("REVOKED");
    }

    @Test
    void publicPreviewIsRateLimited() throws Exception {
        for (int i = 0; i < 10; i++) preview("abcdefghijkl", null).andExpect(status().isNotFound());
        preview("abcdefghijkl", null).andExpect(status().isTooManyRequests())
                .andExpect(header().string("Cache-Control", "no-store")).andExpect(jsonPath("$.error.code").value("RATE_LIMITED"));
        mvc.perform(get(BASE)).andExpect(status().isUnauthorized()).andExpect(jsonPath("$.error.code").value("AUTH_REQUIRED"));
    }

    private Pet receiverPet;
    private Pet petForReceiver() {
        if (receiverPet == null) receiverPet = pet(receiver, null);
        return receiverPet;
    }

    private void setTime(Instant now) {
        when(clock.instant()).thenReturn(now);
        when(clock.getZone()).thenReturn(ZoneOffset.UTC);
        when(clock.withZone(any(ZoneId.class))).thenAnswer(invocation -> Clock.fixed(now, invocation.getArgument(0)));
    }

    private User user(String name, boolean active) {
        User user = User.pending(OAuthProvider.GOOGLE, UUID.randomUUID().toString(), name, NOW);
        user.recordLogin("private@example.com", NOW);
        if (active) user.activate(NOW);
        return users.saveAndFlush(user);
    }

    private Pet pet(User user, File file) {
        return pets.saveAndFlush(Pet.create(user.getId(), UUID.randomUUID().toString(), 1L, "모찌", List.of(),
                "달마시안", TODAY.minusMonths(8), TODAY, null, Certainty.UNKNOWN, Sex.UNKNOWN, Certainty.UNKNOWN,
                file == null ? null : file.getId(), NOW));
    }

    private File file(User user, FilePurpose purpose) {
        return files.saveAndFlush(File.temporary(user.getId(), purpose, "image/jpeg", 100, 10, 10,
                "fixture/" + UUID.randomUUID(), NOW));
    }

    private CareRecord record(User user, Pet pet, Instant time, File photo) {
        return records.saveAndFlush(CareRecord.manual(user.getId(), pet.getId(), weightId, null,
                UUID.randomUUID().toString(), "request-hash", time, TimePrecision.EXACT, null,
                new java.math.BigDecimal("18.2"), null, null, photo == null ? null : photo.getId(), NOW));
    }

    private void fileRelease(Long fileId) {
        transactions.executeWithoutResult(status -> cleanup.registerReleasedFiles(List.of(fileId)));
    }

    private String token(User user) {
        return "Bearer " + tokens.issueAccessToken(user.getId(), Instant.now()).value();
    }

    private ObjectNode createBody(Pet pet, boolean share, Integer days, List<Long> photos, boolean nickname) {
        var body = json.createObjectNode().put("clientRequestId", UUID.randomUUID().toString()).put("petId", pet.getId())
                .put("consentAgreed", true).put("shareSenderNickname", nickname);
        var scope = body.putObject("share").put("routines", share);
        if (days != null) scope.put("recordDays", days);
        var selection = scope.putArray("photoIds");
        photos.forEach(selection::add);
        return body;
    }

    private String createCard(ObjectNode request) throws Exception {
        return data(create(owner, request).andExpect(status().isCreated())).path("code").asText();
    }

    private ResultActions create(User user, ObjectNode request) throws Exception {
        return mvc.perform(post(BASE).header("Authorization", token(user)).contentType("application/json").content(request.toString()));
    }

    private ObjectNode acceptBody() { return json.createObjectNode().put("clientRequestId", UUID.randomUUID().toString()); }

    private ResultActions accept(String code, User user, ObjectNode request) throws Exception {
        return mvc.perform(post(BASE + "/" + code + "/accept").header("Authorization", token(user))
                .contentType("application/json").content(request.toString()));
    }

    private ResultActions preview(String code, User user) throws Exception {
        var request = get(BASE + "/" + code).with(servlet -> { servlet.setRemoteAddr(address); return servlet; });
        if (user != null) request.header("Authorization", token(user));
        return mvc.perform(request);
    }

    private void assertInactive(String code, String status) throws Exception {
        var inactive = data(preview(code, null).andExpect(status().isOk())
                .andExpect(jsonPath("$.success.data.status").value(status)));
        assertThat(inactive.fieldNames()).toIterable()
                .containsExactlyInAnyOrder("code", "status", "expiresAt", "canAccept", "cannotAcceptReason");
    }

    private JsonNode data(ResultActions response) throws Exception {
        return json.readTree(response.andReturn().getResponse().getContentAsByteArray()).at("/success/data");
    }
}
