package com.pabom.backend.record.application.service;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.BDDMockito.given;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.pabom.backend.auth.domain.model.OAuthProvider;
import com.pabom.backend.auth.infrastructure.token.ServiceTokenProvider;
import com.pabom.backend.careguideline.application.result.*;
import com.pabom.backend.careguideline.application.service.*;
import com.pabom.backend.careguideline.presentation.request.CompleteRoutineRequest;
import com.pabom.backend.careguideline.presentation.request.SkipRoutineRequest;
import com.pabom.backend.event.infrastructure.persistence.LoginEventJpaRepository;
import com.pabom.backend.file.application.port.FileStoragePort;
import com.pabom.backend.file.domain.entity.File;
import com.pabom.backend.file.domain.type.FilePurpose;
import com.pabom.backend.file.infrastructure.persistence.FileJpaRepository;
import com.pabom.backend.global.error.BusinessException;
import com.pabom.backend.pet.domain.entity.Pet;
import com.pabom.backend.pet.domain.type.*;
import com.pabom.backend.pet.infrastructure.persistence.PetJpaRepository;
import com.pabom.backend.pet.application.service.PetCommandService;
import com.pabom.backend.record.domain.entity.*;
import com.pabom.backend.record.domain.error.RecordErrorCode;
import com.pabom.backend.record.domain.type.*;
import com.pabom.backend.record.infrastructure.persistence.*;
import com.pabom.backend.record.presentation.request.*;
import com.pabom.backend.record.presentation.response.*;
import com.pabom.backend.user.domain.aggregate.User;
import com.pabom.backend.user.infrastructure.persistence.UserJpaRepository;
import java.math.BigDecimal;
import java.security.MessageDigest;
import java.time.*;
import java.util.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import jakarta.persistence.EntityManager;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import com.pabom.backend.record.presentation.response.PetPhotosResponse;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

@SpringBootTest(properties={"spring.datasource.url=jdbc:h2:mem:pabom-record-test;MODE=MySQL;DB_CLOSE_DELAY=-1;DATABASE_TO_LOWER=TRUE","spring.jpa.hibernate.ddl-auto=validate","spring.flyway.enabled=true"})
@AutoConfigureMockMvc
@ActiveProfiles("test")
class RecordServiceIntegrationTest {
    @Autowired RecordService service; @Autowired CareRecordJpaRepository records;
    @Autowired CareRecordRevisionJpaRepository revisions; @Autowired RoutineJpaRepository routines;
    @Autowired CareItemJpaRepository items; @Autowired PetJpaRepository pets; @Autowired FileJpaRepository files;
    @Autowired UserJpaRepository users; @Autowired LoginEventJpaRepository events;
    @Autowired ObjectMapper mapper; @Autowired JdbcTemplate jdbc;
    @org.springframework.test.context.bean.override.mockito.MockitoSpyBean Clock clock;
    @Autowired EntityManager entityManager;
    @Autowired MockMvc mvc;
    @Autowired ServiceTokenProvider tokens;
    @Autowired TransactionTemplate transactions;
    @Autowired PetCommandService petCommands;
    @Autowired RoutineActionService routineActions; @Autowired TodayQueryService todayService;
    @MockitoBean FileStoragePort storage;
    private User owner; private User other; private Pet pet;

    @BeforeEach void setup() {
        revisions.deleteAll(); records.deleteAll(); routines.deleteAll(); events.deleteAll(); pets.deleteAll(); files.deleteAll(); users.deleteAll();
        Instant now=clock.instant(); owner=users.saveAndFlush(User.pending(OAuthProvider.GOOGLE,"record-owner","owner",now));
        other=users.saveAndFlush(User.pending(OAuthProvider.GOOGLE,"record-other","other",now));
        pet=pets.saveAndFlush(Pet.create(owner.getId(),UUID.randomUUID().toString(),1L,"리플",List.of(),null,null,null,null,Certainty.UNKNOWN,Sex.UNKNOWN,Certainty.UNKNOWN,null,now));
        jdbc.update("update care_items set min_value=null,max_value=null where code='WEIGHT'");
    }

    @ParameterizedTest
    @ValueSource(ints = {0, 3, 5, 7})
    void albumSummaryCountsAndLimitsSignedPhotos(int count) {
        var at = clock.instant().minusSeconds(3600);
        for (int index = 0; index < count; index++) albumRecord("MEMO", at, albumFile(owner, FilePurpose.RECORD_PHOTO));
        org.mockito.Mockito.clearInvocations(storage);

        var summary = service.albumSummary(owner.getId(), pet.getId());
        assertThat(summary.totalCount()).isEqualTo(count);
        assertThat(summary.remainingCount()).isEqualTo(Math.max(0, count - 5));
        assertThat(summary.items()).hasSize(Math.min(count, 5));
        assertThat(summary.items()).extracting(AlbumSummaryResponse.Item::recordId)
                .isSortedAccordingTo(Comparator.reverseOrder());
        org.mockito.Mockito.verify(storage, org.mockito.Mockito.times(Math.min(count, 5)))
                .createDownloadUrl(org.mockito.ArgumentMatchers.anyString(), org.mockito.ArgumentMatchers.eq(Duration.ofMinutes(10)));
        org.mockito.Mockito.verifyNoMoreInteractions(storage);
    }

    @Test
    void albumFiltersAndPaginatesTiedTimesWithoutSigningLookahead() throws Exception {
        var at = clock.instant().minusSeconds(3600);
        var memo = albumRecord("MEMO", at, albumFile(owner, FilePurpose.RECORD_PHOTO));
        var weight = albumRecord("WEIGHT", at, albumFile(owner, FilePurpose.RECORD_PHOTO));
        var latest = albumRecord("MEMO", at.plusSeconds(5), albumFile(owner, FilePurpose.RECORD_PHOTO));
        albumRecord("MEMO", at.plusSeconds(10), null);
        given(storage.createDownloadUrl(org.mockito.ArgumentMatchers.anyString(), org.mockito.ArgumentMatchers.eq(Duration.ofMinutes(10))))
                .willReturn("https://example.com/photo");
        org.mockito.Mockito.clearInvocations(storage);

        var first = service.album(owner.getId(), pet.getId(), " memo,WEIGHT,memo, ", null, 1);
        assertThat(first.totalCount()).isEqualTo(3);
        assertThat(first.items()).extracting(AlbumResponse.Item::recordId).containsExactly(latest.getId());
        assertThat(first.items().getFirst().photo().url()).isEqualTo("https://example.com/photo");
        org.mockito.Mockito.verify(storage).createDownloadUrl(org.mockito.ArgumentMatchers.anyString(),
                org.mockito.ArgumentMatchers.eq(Duration.ofMinutes(10)));
        var second = service.album(owner.getId(), pet.getId(), "MEMO,WEIGHT", first.nextCursor(), 1);
        var last = service.album(owner.getId(), pet.getId(), "MEMO,WEIGHT", second.nextCursor(), 1);
        assertThat(second.items()).extracting(AlbumResponse.Item::recordId).containsExactly(weight.getId());
        assertThat(last.items()).extracting(AlbumResponse.Item::recordId).containsExactly(memo.getId());
        assertThat(last.totalCount()).isEqualTo(3);
        assertThat(last.nextCursor()).isNull();
        assertThat(service.album(owner.getId(), pet.getId(), "MEMO", null, 50).totalCount()).isEqualTo(2);
        org.mockito.Mockito.clearInvocations(storage);
        assertThat(service.album(owner.getId(), pet.getId(), "FEEDING", null, 20).items()).isEmpty();
        org.mockito.Mockito.verifyNoInteractions(storage);

        mvc.perform(albumGet("", owner.getId()))
                .andExpect(status().isOk()).andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.header()
                        .string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.resultType").value("SUCCESS"))
                .andExpect(jsonPath("$.success.data.totalCount").value(3))
                .andExpect(jsonPath("$.meta.path").value(albumPath()));
    }

    @Test
    void albumDefaultAndMaximumPageSizesAreApplied() throws Exception {
        File file = albumFile(owner, FilePurpose.RECORD_PHOTO);
        Instant at = clock.instant().minusSeconds(3600);
        for (int index = 0; index < 51; index++) albumRecord("MEMO", at, file);
        mvc.perform(albumGet("", owner.getId())).andExpect(status().isOk())
                .andExpect(jsonPath("$.success.data.items.length()").value(20))
                .andExpect(jsonPath("$.success.data.totalCount").value(51));
        mvc.perform(albumGet("?size=50", owner.getId())).andExpect(status().isOk())
                .andExpect(jsonPath("$.success.data.items.length()").value(50))
                .andExpect(jsonPath("$.success.data.nextCursor").isString());
    }

    @Test
    void albumRejectsBadInputsAndPreservesJwtAndPetErrors() throws Exception {
        for (String query : List.of("?size=0", "?size=51", "?size=bad", "?cursor=bad!", "?itemCodes=UNKNOWN", "?itemCodes=,,")) {
            mvc.perform(albumGet(query, owner.getId())).andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error.code").value("VALIDATION_FAILED"));
        }
        var get = org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get(albumPath());
        mvc.perform(get).andExpect(status().isUnauthorized()).andExpect(jsonPath("$.error.code").value("AUTH_REQUIRED"));
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get(albumPath() + "/summary")
                .header("Authorization", "Bearer bad")).andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error.code").value("TOKEN_INVALID"));
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get(albumPath())
                .header("Authorization", "Bearer " + tokens.issueAccessToken(owner.getId(),
                        clock.instant().minus(Duration.ofDays(1))).value()))
                .andExpect(status().isUnauthorized()).andExpect(jsonPath("$.error.code").value("TOKEN_EXPIRED"));
        mvc.perform(albumGet("", other.getId())).andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error.code").value("PET_NOT_FOUND"));
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/api/v1/pets/999999/album")
                .header("Authorization", "Bearer " + tokens.issueAccessToken(owner.getId(), clock.instant()).value()))
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.error.code").value("PET_NOT_FOUND"));
        petCommands.delete(owner.getId(), pet.getId());
        mvc.perform(albumGet("/summary", owner.getId())).andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error.code").value("PET_NOT_FOUND"));
        String token = tokens.issueAccessToken(owner.getId(), clock.instant()).value();
        owner.withdraw(clock.instant());
        users.saveAndFlush(owner);
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get(albumPath())
                .header("Authorization", "Bearer " + token)).andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error.code").value("USER_WITHDRAWN"));
        org.mockito.Mockito.verifyNoInteractions(storage);
    }

    @Test
    void albumExcludesInvalidFileReferencesAndReflectsRecordLifecycle() {
        var at = clock.instant().minusSeconds(3600).truncatedTo(java.time.temporal.ChronoUnit.SECONDS);
        File foreign = albumFile(other, FilePurpose.RECORD_PHOTO);
        File wrongPurpose = albumFile(owner, FilePurpose.PET_PHOTO);
        File deleted = albumFile(owner, FilePurpose.RECORD_PHOTO);
        deleted.delete();
        files.saveAndFlush(deleted);
        albumRecord("MEMO", at, foreign);
        albumRecord("MEMO", at, wrongPurpose);
        albumRecord("MEMO", at, deleted);
        transactions.executeWithoutResult(status -> pets.findById(pet.getId()).orElseThrow()
                .updatePhotoFileId(wrongPurpose.getId(), at));
        assertThat(service.albumSummary(owner.getId(), pet.getId()).totalCount()).isZero();
        org.mockito.Mockito.verifyNoInteractions(storage);

        File original = albumFile(owner, FilePurpose.RECORD_PHOTO);
        File replacement = albumFile(owner, FilePurpose.RECORD_PHOTO);
        Long id = service.create(owner.getId(), new CreateRecordRequest(UUID.randomUUID(), pet.getId(), "MEMO",
                at.atOffset(ZoneOffset.UTC), TimePrecision.EXACT, null, null, null, "처음", original.getId(), null))
                .record().id();
        assertThat(service.album(owner.getId(), pet.getId(), null, null, 20).items().getFirst().photo().fileId())
                .isEqualTo(original.getId());
        var edit = new UpdateRecordRequest();
        edit.setRevisionNo(1);
        edit.setPhotoFileId(replacement.getId());
        edit.setMemo("정정");
        edit.setOccurredAt(at.plusSeconds(60).atOffset(ZoneOffset.UTC));
        service.update(owner.getId(), id, edit);
        var item = service.album(owner.getId(), pet.getId(), null, null, 20).items().getFirst();
        assertThat(item.photo().fileId()).isEqualTo(replacement.getId());
        assertThat(item.memo()).isEqualTo("정정");
        assertThat(item.occurredAt().toInstant()).isEqualTo(at.plusSeconds(60).truncatedTo(java.time.temporal.ChronoUnit.SECONDS));
        service.delete(owner.getId(), id);
        assertThat(service.albumSummary(owner.getId(), pet.getId()).totalCount()).isZero();
        service.restore(owner.getId(), id);
        assertThat(service.albumSummary(owner.getId(), pet.getId()).totalCount()).isOne();
        var removal = new UpdateRecordRequest();
        removal.setRevisionNo(records.findById(id).orElseThrow().getRevisionNo());
        removal.setPhotoFileId(null);
        service.update(owner.getId(), id, removal);
        assertThat(service.albumSummary(owner.getId(), pet.getId()).totalCount()).isZero();
        org.mockito.Mockito.verify(storage, org.mockito.Mockito.never()).delete(org.mockito.ArgumentMatchers.anyString());
    }

    @Test
    void albumSwaggerExposesBothRoutesAndResponseExamples() throws Exception {
        var response = mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/v3/api-docs"))
                .andExpect(status().isOk()).andReturn().getResponse();
        var paths = mapper.readTree(response.getContentAsByteArray()).path("paths");
        for (String suffix : List.of("", "/summary")) {
            var operation = paths.path("/api/v1/pets/{petId}/album" + suffix).path("get");
            var responses = operation.path("responses");
            assertThat(responses.path("200").path("content").path("application/json").path("examples").size()).isEqualTo(2);
            assertThat(responses.path("401").path("content").path("application/json").path("examples").size()).isEqualTo(4);
            assertThat(responses.has("400") && responses.has("404")).isTrue();
            assertThat(operation.path("security").isEmpty()).isFalse();
        }
    }

    @Test
    void photosApiReturnsGroupsDimensionsAndAnInclusiveAnchor() throws Exception {
        Instant at = clock.instant().minusSeconds(3600);
        File firstFile = albumFile(owner, FilePurpose.RECORD_PHOTO);
        CareRecord first = albumRecord("MEMO", at, firstFile);
        CareRecord anchor = albumRecord("MEMO", at, albumFile(owner, FilePurpose.RECORD_PHOTO));
        CareRecord latest = albumRecord("WEIGHT", at.plusSeconds(1), albumFile(owner, FilePurpose.RECORD_PHOTO));
        jdbc.update("update files set width = 0, height = 0 where id = ?", firstFile.getId());
        org.mockito.Mockito.when(storage.createDownloadUrl(org.mockito.ArgumentMatchers.anyString(),
                org.mockito.ArgumentMatchers.eq(Duration.ofMinutes(10)))).thenReturn("https://example.com/photo");

        var summary = service.photosSummary(owner.getId(), pet.getId());
        assertThat(summary.totalPhotoCount()).isEqualTo(3);
        assertThat(summary.totalItemCount()).isEqualTo(3);
        assertThat(summary.recent()).extracting(PetPhotosResponse.Recent::itemId)
                .containsExactly(latest.getId(), anchor.getId(), first.getId());
        assertThat(summary.kinds()).extracting(PetPhotosResponse.Kind::kind).containsExactly("MEMO", "WEIGHT");
        assertThat(summary.kinds().getFirst().photoCount()).isEqualTo(2);
        assertThat(summary.kinds().getFirst().itemCount()).isEqualTo(2);

        String path = "/api/v1/pets/" + pet.getId() + "/photos";
        String authorization = "Bearer " + tokens.issueAccessToken(owner.getId(), clock.instant()).value();
        var response = mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get(path)
                        .header("Authorization", authorization).param("kind", "MEMO").param("size", "1")
                        .param("startItemId", anchor.getId().toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success.data.items[0].recordId").value(anchor.getId()))
                .andExpect(jsonPath("$.success.data.items[0].itemType").value("RECORD"))
                .andExpect(jsonPath("$.success.data.items[0].photos[0].order").value(0))
                .andReturn().getResponse();
        String cursor = mapper.readTree(response.getContentAsString()).at("/success/data/nextCursor").asText();
        var second = service.photos(owner.getId(), pet.getId(), "MEMO", cursor, 1, null);
        assertThat(second.items()).extracting(PetPhotosResponse.Item::recordId).containsExactly(first.getId());
        assertThat(second.items().getFirst().photos().getFirst().width()).isNull();
        assertThat(second.items().getFirst().photos().getFirst().height()).isNull();
        assertThat(second.nextCursor()).isNull();
        assertError(() -> service.photos(owner.getId(), pet.getId(), "MEMO", null, 1, latest.getId()),
                RecordErrorCode.RECORD_NOT_FOUND);
        assertError(() -> service.photosSummary(other.getId(), pet.getId()),
                com.pabom.backend.pet.domain.error.PetErrorCode.PET_NOT_FOUND);

        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/api/v1/users/me/photo-usage")
                        .header("Authorization", authorization))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success.data.used").value(3))
                .andExpect(jsonPath("$.success.data.limit").value(200))
                .andExpect(jsonPath("$.success.data.warnAt").value(160));
        var preview = service.list(owner.getId(), pet.getId(), null, null, null, null, null, 10).items().getFirst();
        assertThat(preview.photoCount()).isOne();
        assertThat(preview.firstPhoto().photoId()).isEqualTo(latest.getPhotoFileId());
    }

    @Test
    void swaggerDocumentsPhotoContractsAndRestoreErrors() throws Exception {
        var response = mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/v3/api-docs"))
                .andExpect(status().isOk()).andReturn().getResponse();
        var paths = mapper.readTree(response.getContentAsString()).path("paths");
        assertThat(paths.path("/api/v1/pets/{petId}/photos/summary").path("get").path("responses").has("200")).isTrue();
        assertThat(paths.path("/api/v1/users/me/photo-usage").path("get").path("responses").has("200")).isTrue();
        var photos = paths.path("/api/v1/pets/{petId}/photos").path("get");
        assertThat(photos.path("parameters").findValuesAsText("name")).contains("kind", "cursor", "size", "startItemId");
        for (var write : List.of(paths.path("/api/v1/records").path("post"),
                paths.path("/api/v1/records/{recordId}").path("patch"))) {
            var invalidArray = write.at("/responses/400/content/application~1json/examples/PHOTO_FILE_IDS_UNSUPPORTED/value");
            assertThat(invalidArray.at("/error/code").asText()).isEqualTo("VALIDATION_FAILED");
            assertThat(invalidArray.at("/error/details/field").asText()).isEqualTo("photoFileIds");
        }
        var list = paths.path("/api/v1/records").path("get");
        assertThat(list.path("parameters").findValuesAsText("name")).doesNotContain("includeDeleted");
        assertThat(paths.path("/api/v1/records/{recordId}/restore").path("post").path("responses").path("409")
                .findValues("PHOTO_LIMIT_EXCEEDED")).isNotEmpty();
    }

    private String albumPath() {
        return "/api/v1/pets/" + pet.getId() + "/album";
    }

    private org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder albumGet(String suffix, Long userId) {
        return org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get(albumPath() + suffix)
                .header("Authorization", "Bearer " + tokens.issueAccessToken(userId, clock.instant()).value());
    }

    private File albumFile(User user, FilePurpose purpose) {
        return files.saveAndFlush(File.temporary(user.getId(), purpose, "image/png", 1, 1, 1,
                "album/" + UUID.randomUUID(), clock.instant()));
    }

    private CareRecord albumRecord(String code, Instant occurredAt, File file) {
        Long itemId = items.findByCodeAndActiveTrue(code).orElseThrow().getId();
        return records.saveAndFlush(CareRecord.manual(owner.getId(), pet.getId(), itemId, null,
                UUID.randomUUID().toString(), "album", occurredAt, TimePrecision.EXACT, null, null,
                null, "메모", file == null ? null : file.getId(), clock.instant()));
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void writesFirstDurationAndReplaysWithoutOverwriting(boolean complete) throws Exception {
        String path = durationPath(complete);
        String field = durationField(complete);
        ObjectNode body = durationBody(complete, 1).put(field, 7000);
        sendDuration(path, body).andExpect(status().is(complete ? 200 : 201));
        sendDuration(path, body).andExpect(status().is(complete ? 200 : 201));
        body.put(field, 9999);
        if (complete) {
            sendDuration(path, body).andExpect(status().isOk());
        } else {
            sendDuration(path, body).andExpect(status().isConflict())
                    .andExpect(jsonPath("$.error.code").value("CLIENT_REQUEST_ID_REUSED"));
        }
        assertThat(records.count()).isEqualTo(1);
        assertThat(durationProps(complete)).singleElement().satisfies(props -> {
            assertThat(props.path("duration_ms").longValue()).isEqualTo(7000);
            assertThat(props.path("item_code").textValue()).isEqualTo("FEEDING");
        });
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void acceptsOmittedNullZeroAndMaximumDuration(boolean complete) throws Exception {
        String path = durationPath(complete);
        int success = complete ? 200 : 201;
        String field = durationField(complete);
        long max = 600_000;
        ObjectNode legacy = durationBody(complete, 4);
        sendDuration(path, legacy).andExpect(status().is(success));
        if (complete) {
            sendDuration(path, legacy.put(field, 7000)).andExpect(status().isOk());
        }
        sendDuration(path, durationBody(complete, 3).putNull(field)).andExpect(status().is(success));
        sendDuration(path, durationBody(complete, 2).put(field, 0)).andExpect(status().is(success));
        sendDuration(path, durationBody(complete, 1).put(field, max)).andExpect(status().is(success));
        var props = durationProps(complete);
        assertThat(props).hasSize(4);
        assertThat(props.get(0).path("duration_ms").isNull()).isTrue();
        assertThat(props.get(1).path("duration_ms").isNull()).isTrue();
        assertThat(props.get(2).path("duration_ms").isIntegralNumber()).isTrue();
        assertThat(props.get(2).path("duration_ms").longValue()).isZero();
        assertThat(props.get(3).path("duration_ms").longValue()).isEqualTo(max);
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void ignoresInvalidDurationButRetainsBusinessValidation(boolean complete) throws Exception {
        String path = durationPath(complete);
        String field = durationField(complete);
        List<String> invalidValues = List.of("-1", "600001", "1.5", "1.0", "\"7000\"",
                "9223372036854775808", "true", "{}", "[]");
        for (int index = 0; index < invalidValues.size(); index++) {
            ObjectNode body = durationBody(complete, index + 1);
            body.set(field, mapper.readTree(invalidValues.get(index)));
            sendDuration(path, body).andExpect(status().is(complete ? 200 : 201));
        }
        assertThat(records.count()).isEqualTo(invalidValues.size());
        assertThat(durationProps(complete)).hasSize(invalidValues.size())
                .allSatisfy(props -> assertThat(props.path("duration_ms").isNull()).isTrue());

        ObjectNode failed = durationBody(complete, 1).put(field, -1);
        ObjectNode missingRequestId = failed.deepCopy();
        missingRequestId.remove("clientRequestId");
        sendDuration(path, missingRequestId).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("VALIDATION_FAILED"));
        if (complete) {
            path = "/api/v1/routines/999999/complete";
        } else {
            failed.put("petId", 999999);
        }
        sendDuration(path, failed).andExpect(status().isNotFound());
        assertThat(records.count()).isEqualTo(invalidValues.size());
        assertThat(durationProps(complete)).hasSize(invalidValues.size());
    }

    @Test
    void prefersStandardDurationRegardlessOfJsonOrderAndHonorsExplicitNull() throws Exception {
        String path = durationPath(true);
        sendDuration(path, durationBody(true, 3).put("uxDurationMs", 101).put("durationMs", 202))
                .andExpect(status().isOk());
        sendDuration(path, durationBody(true, 2).put("durationMs", 202).put("uxDurationMs", 303))
                .andExpect(status().isOk());
        sendDuration(path, durationBody(true, 1).put("durationMs", 202).putNull("uxDurationMs"))
                .andExpect(status().isOk());
        var props = durationProps(true);
        assertThat(props).hasSize(3);
        assertThat(props.get(0).path("duration_ms").intValue()).isEqualTo(101);
        assertThat(props.get(1).path("duration_ms").intValue()).isEqualTo(303);
        assertThat(props.get(2).path("duration_ms").isNull()).isTrue();
    }

    @Test
    void preservesPreviousManualRecordHashForCoercedDurationReplay() throws Exception {
        ObjectNode original = durationBody(false, 1).put("uxDurationMs", 7000);
        sendDuration(durationPath(false), original).andExpect(status().isCreated());

        // 이전 DTO의 필드 순서와 기본값으로 해시를 별도로 만들어 DB에 이미 저장된 요청과 같은지 검증한다.
        ObjectNode before = mapper.createObjectNode();
        before.set("clientRequestId", original.get("clientRequestId"));
        before.set("petId", original.get("petId"));
        before.set("itemCode", original.get("itemCode"));
        before.set("occurredAt", mapper.valueToTree(mapper.treeToValue(original.get("occurredAt"), OffsetDateTime.class)));
        before.putNull("timePrecision");
        before.set("outcome", original.get("outcome"));
        before.putNull("valueNum").putNull("detail").putNull("memo").putNull("photoFileId").put("uxDurationMs", 7000);
        String oldHash = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                .digest(mapper.writeValueAsBytes(before)));
        assertThat(jdbc.queryForObject("SELECT request_hash FROM care_records WHERE client_request_id = ?",
                String.class, original.path("clientRequestId").asText())).isEqualTo(oldHash);

        // 과거에는 숫자 문자열도 같은 Integer로 변환하여 승인했다.
        sendDuration(durationPath(false), original.put("uxDurationMs", "7000")).andExpect(status().isCreated());
        assertThat(durationProps(false)).singleElement()
                .satisfies(props -> assertThat(props.path("duration_ms").intValue()).isEqualTo(7000));
    }

    @Test
    void marksBackdatedOnlyWhenOccurrencePrecedesStorageByMoreThanAnHour() throws Exception {
        Instant now = Instant.parse("2026-12-31T15:10:00Z");
        org.mockito.Mockito.doReturn(now).when(clock).instant();
        for (long seconds : List.of(600L, 3600L, 3601L, 1200L)) {
            sendDuration(durationPath(false), durationBody(false, 1)
                    .put("occurredAt", now.minusSeconds(seconds).atOffset(ZoneOffset.ofHours(9)).toString()))
                    .andExpect(status().isCreated());
        }
        Instant sameDayNow = Instant.parse("2027-01-01T03:00:00Z");
        org.mockito.Mockito.doReturn(sameDayNow).when(clock).instant();
        sendDuration(durationPath(false), durationBody(false, 1)
                .put("occurredAt", sameDayNow.minusSeconds(7200).atOffset(ZoneOffset.ofHours(9)).toString()))
                .andExpect(status().isCreated());

        assertThat(durationProps(false)).extracting(props -> props.path("backdated").booleanValue())
                .containsExactly(false, false, true, false, true);
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void rollsBackRecordAndItsDurationEventTogether(boolean complete) {
        String path = durationPath(complete);
        transactions.executeWithoutResult(tx -> {
            try {
                sendDuration(path, durationBody(complete, 1).put(durationField(complete), 7000))
                        .andExpect(status().is(complete ? 200 : 201));
                assertThat(records.count()).isEqualTo(1);
                assertThat(durationProps(complete)).hasSize(1);
            } catch (Exception exception) {
                throw new IllegalStateException(exception);
            }
            tx.setRollbackOnly();
        });
        assertThat(records.count()).isZero();
        assertThat(durationProps(complete)).isEmpty();
    }

    private String durationPath(boolean complete) {
        if (!complete) {
            return "/api/v1/records";
        }
        Long itemId = items.findByCodeAndActiveTrue("FEEDING").orElseThrow().getId();
        Routine routine = routines.saveAndFlush(Routine.active(pet.getId(), itemId, 3, clock.instant()));
        return "/api/v1/routines/" + routine.getId() + "/complete";
    }

    private String durationField(boolean complete) {
        return complete ? "durationMs" : "uxDurationMs";
    }

    private ObjectNode durationBody(boolean complete, int daysAgo) {
        ObjectNode body = mapper.createObjectNode()
                .put("clientRequestId", UUID.randomUUID().toString())
                .put("occurredAt", OffsetDateTime.now(clock).minusDays(daysAgo).toString())
                .put("outcome", "ATE_ALL");
        if (!complete) {
            body.put("petId", pet.getId()).put("itemCode", "FEEDING");
        }
        return body;
    }

    private ResultActions sendDuration(String path, ObjectNode body) throws Exception {
        String token = tokens.issueAccessToken(owner.getId(), Instant.now()).value();
        return mvc.perform(post(path).contentType("application/json")
                .header("Authorization", "Bearer " + token).content(body.toString()));
    }

    private List<JsonNode> durationProps(boolean complete) {
        return jdbc.query("select props_json from events where event_code = ? and source = 'SERVER' order by id",
                (rs, index) -> {
                    try {
                        return mapper.readTree(rs.getBytes(1));
                    } catch (java.io.IOException exception) {
                        throw new IllegalStateException(exception);
                    }
                }, complete ? "EV-10" : "EV-12");
    }

    @Test void createsAllSupportedItemsWithoutRoutineAndHandlesDateOnlyAndIdempotency() throws Exception {
        UUID key=UUID.randomUUID();
        CreateRecordRequest sameRequest=request(key,"FEEDING",FeedingOutcome.ATE_PART,null,null,"일부 먹음",TimePrecision.EXACT);
        RecordMutationResponse feeding=service.create(owner.getId(), sameRequest);
        assertThat(feeding.routineUpdated()).isNull(); assertThat(feeding.record().routineId()).isNull();
        assertThat(service.create(owner.getId(),sameRequest).record().id()).isEqualTo(feeding.record().id());
        assertError(() -> service.create(owner.getId(),request(key,"FEEDING",FeedingOutcome.ATE_ALL,null,null,"일부 먹음",TimePrecision.EXACT)),RecordErrorCode.CLIENT_REQUEST_ID_REUSED);
        RecordMutationResponse weight=service.create(owner.getId(),request(UUID.randomUUID(),"WEIGHT",null,new BigDecimal("42.5"),null,null,TimePrecision.DATE_ONLY));
        assertThat(weight.record().occurredAt().toLocalTime()).isEqualTo(LocalTime.NOON);
        service.create(owner.getId(),request(UUID.randomUUID(),"SHED",null,null,mapper.readTree("{\"stage\":\"FINISHED\",\"observedDirectly\":true}"),null,TimePrecision.EXACT));
        service.create(owner.getId(),request(UUID.randomUUID(),"MEMO",null,null,null,"상태 양호",TimePrecision.EXACT));
        assertThat(records.count()).isEqualTo(4); assertThat(events.findAll()).hasSize(4).extracting(e -> e.getEventCode()).containsOnly("EV-12");
    }

    @Test void validatesItemSpecificValuesTimesContactsAndOwnership() {
        assertError(() -> service.create(owner.getId(),request(UUID.randomUUID(),"WEIGHT",null,null,null,null,TimePrecision.EXACT)),RecordErrorCode.VALUE_REQUIRED);
        assertError(() -> service.create(owner.getId(),request(UUID.randomUUID(),"MEMO",null,null,null," ",TimePrecision.EXACT)),RecordErrorCode.MEMO_REQUIRED);
        assertError(() -> service.create(owner.getId(),request(UUID.randomUUID(),"WEIGHT",FeedingOutcome.ATE_ALL,BigDecimal.ONE,null,null,TimePrecision.EXACT)),RecordErrorCode.OUTCOME_NOT_ALLOWED);
        CreateRecordRequest contact=request(UUID.randomUUID(),"MEMO",null,null,null,"010-1234-5678",TimePrecision.EXACT);
        assertError(() -> service.create(owner.getId(),contact),RecordErrorCode.MEMO_CONTACT_NOT_ALLOWED);
        CreateRecordRequest future=new CreateRecordRequest(UUID.randomUUID(),pet.getId(),"FEEDING",OffsetDateTime.now(clock).plusMinutes(6),null,null,null,null,null,null,null);
        assertError(() -> service.create(owner.getId(),future),RecordErrorCode.OCCURRED_AT_IN_FUTURE);
        CreateRecordRequest old=new CreateRecordRequest(UUID.randomUUID(),pet.getId(),"FEEDING",OffsetDateTime.parse("1999-12-31T00:00:00Z"),null,null,null,null,null,null,null);
        assertError(() -> service.create(owner.getId(),old),RecordErrorCode.OCCURRED_AT_TOO_OLD);
        assertThatThrownBy(() -> service.get(other.getId(),999L)).isInstanceOfSatisfying(BusinessException.class,e->assertThat(e.errorCode()).isEqualTo(RecordErrorCode.RECORD_NOT_FOUND));
    }

    @Test void paginatesFiltersUpdatesDeletesRestoresAndPreservesHistory() {
        RecordMutationResponse first=service.create(owner.getId(),request(UUID.randomUUID(),"FEEDING",FeedingOutcome.ATE_PART,null,null,"a",TimePrecision.EXACT));
        service.create(owner.getId(),request(UUID.randomUUID(),"WEIGHT",null,BigDecimal.TEN,null,null,TimePrecision.EXACT));
        service.create(owner.getId(),request(UUID.randomUUID(),"MEMO",null,null,null,"c",TimePrecision.EXACT));
        RecordListResponse page1=service.list(owner.getId(),pet.getId(),null,null,LocalDate.now(clock).minusDays(2),LocalDate.now(clock),null,2);
        assertThat(page1.items()).hasSize(2); assertThat(page1.nextCursor()).isNotNull(); assertThat(page1.lastFeeding()).isNotNull();
        assertThat(service.list(owner.getId(),pet.getId(),null,null,null,null,page1.nextCursor(),2).lastFeeding()).isNull();
        assertError(() -> service.list(owner.getId(),null,null,null,LocalDate.now(clock).minusDays(366),LocalDate.now(clock),null,20),com.pabom.backend.auth.domain.error.AuthErrorCode.VALIDATION_FAILED);
        UpdateRecordRequest update=new UpdateRecordRequest(); update.setRevisionNo(1); update.setMemo("수정");
        RecordMutationResponse edited=service.update(owner.getId(),first.record().id(),update);
        assertThat(edited.record().revisionNo()).isEqualTo(2);
        assertError(() -> service.update(owner.getId(),first.record().id(),update),RecordErrorCode.RECORD_CONFLICT);
        DeleteRecordResponse deleted=service.delete(owner.getId(),first.record().id());
        assertThat(service.delete(owner.getId(),first.record().id()).restorableUntil()).isEqualTo(deleted.restorableUntil());
        assertThat(revisions.countByCareRecordIdAndChangeType(first.record().id(),RevisionChangeType.DELETE)).isEqualTo(1);
        assertError(() -> service.get(owner.getId(), first.record().id()), RecordErrorCode.RECORD_NOT_FOUND);
        RecordMutationResponse restored=service.restore(owner.getId(),first.record().id()); assertThat(restored.record().deletedAt()).isNull();
        assertThat(service.get(owner.getId(),first.record().id()).revisions()).extracting(RevisionResponse::changeType).containsExactly(RevisionChangeType.EDIT,RevisionChangeType.DELETE,RevisionChangeType.RESTORE);
        assertError(() -> service.restore(owner.getId(),first.record().id()),RecordErrorCode.RECORD_NOT_DELETED);
        assertThat(events.findAll().stream().filter(event -> event.getEventCode().equals("EV-15"))).isEmpty();
    }

    @Test void linksExistingRoutineRecalculatesDueDateAndReturnsPhotoUrl() {
        CareItem feeding=items.findByCodeAndActiveTrue("FEEDING").orElseThrow();
        LocalDate startDate=LocalDate.now(clock.withZone(ZoneId.of("Asia/Seoul"))).minusDays(1);
        Instant startDueAt=startDate.atTime(12, 0).atZone(ZoneId.of("Asia/Seoul")).toInstant();
        Routine routine=routines.saveAndFlush(Routine.guideline(pet.getId(),feeding.getId(),7,true,null,startDate,startDueAt,clock.instant()));
        File photo=files.saveAndFlush(File.temporary(owner.getId(),FilePurpose.RECORD_PHOTO,"image/png",1,1,1,"record/photo.png",clock.instant()));
        given(storage.createDownloadUrl(org.mockito.ArgumentMatchers.anyString(),org.mockito.ArgumentMatchers.any())).willReturn("https://example.test/photo");
        CreateRecordRequest request=new CreateRecordRequest(UUID.randomUUID(),pet.getId(),"FEEDING",OffsetDateTime.now(clock).minusHours(1),TimePrecision.EXACT,FeedingOutcome.ATE_ALL,null,null,null,photo.getId(),100);
        RecordMutationResponse result=service.create(owner.getId(),request);
        assertThat(result.record().routineId()).isEqualTo(routine.getId());
        assertThat(result.routineUpdated().nextDueAt()).isEqualTo(result.record().occurredAt().toLocalDate()
                .plusDays(7).atTime(12, 0).atZone(ZoneId.of("Asia/Seoul")).toOffsetDateTime());
        assertThat(result.record().photo().url()).isEqualTo("https://example.test/photo");
        DeleteRecordResponse deleted=service.delete(owner.getId(),result.record().id());
        assertThat(deleted.routineUpdated().nextDueAt()).isEqualTo(startDueAt.atZone(ZoneId.of("Asia/Seoul")).toOffsetDateTime());
        Routine stored=routines.findById(routine.getId()).orElseThrow();
        assertThat(stored.getNextDueAt()).isEqualTo(startDueAt); assertThat(stored.getLastDoneOn()).isNull();
        RecordMutationResponse restored=service.restore(owner.getId(),result.record().id());
        assertThat(restored.routineUpdated().nextDueAt()).isEqualTo(result.routineUpdated().nextDueAt());
    }

    @Test void cancellingOnlyCompletionBringsTodayTaskBack() {
        CareItem feeding=items.findByCodeAndActiveTrue("FEEDING").orElseThrow();
        ZoneId kst=ZoneId.of("Asia/Seoul"); LocalDate today=LocalDate.now(clock.withZone(kst));
        Routine routine=routines.saveAndFlush(Routine.guideline(pet.getId(),feeding.getId(),3,true,null,today.minusDays(2),
                today.minusDays(2).atTime(12, 0).atZone(kst).toInstant(),clock.instant()));
        assertThat(todayTask(routine, today).status()).isEqualTo(TodayTaskStatus.OVERDUE);

        RoutineActionResult completed=routineActions.complete(owner.getId(),routine.getId(),new CompleteRoutineRequest(UUID.randomUUID(),
                OffsetDateTime.now(clock).minusMinutes(1),TimePrecision.EXACT,FeedingOutcome.ATE_ALL,null,null,null));
        assertThat(todayTask(routine, today).status()).isEqualTo(TodayTaskStatus.DONE);
        assertThat(todayTask(routine, today).lastRecord().photoCount()).isZero();

        File attached = albumFile(owner, FilePurpose.RECORD_PHOTO);
        UpdateRecordRequest edit = new UpdateRecordRequest();
        edit.setRevisionNo(1);
        edit.setPhotoFileId(attached.getId());
        service.update(owner.getId(), completed.record().id(), edit);
        var preview = todayTask(routine, today).lastRecord();
        assertThat(preview.photoCount()).isOne();
        assertThat(preview.firstPhoto().photoId()).isEqualTo(attached.getId());

        service.delete(owner.getId(),completed.record().id());

        TodayResult.Task task=todayTask(routine, today);
        assertThat(task.status()).isEqualTo(TodayTaskStatus.OVERDUE);
        assertThat(task.dueDate()).isEqualTo(today.minusDays(2));
        assertThat(task.overdueDays()).isEqualTo(2);
    }

    @Test void restoringCancelledRoutineActionConflictsWithNewActiveActionAndKeepsHistory() {
        CareItem feeding=items.findByCodeAndActiveTrue("FEEDING").orElseThrow();
        ZoneId kst=ZoneId.of("Asia/Seoul"); LocalDate today=LocalDate.now(clock.withZone(kst));
        Routine routine=routines.saveAndFlush(Routine.guideline(pet.getId(),feeding.getId(),3,true,null,today.minusDays(2),
                today.minusDays(2).atTime(12,0).atZone(kst).toInstant(),clock.instant()));
        RoutineActionResult completed=routineActions.complete(owner.getId(),routine.getId(),new CompleteRoutineRequest(
                UUID.randomUUID(),today.atTime(12,0).atZone(kst).toOffsetDateTime(),TimePrecision.DATE_ONLY,
                FeedingOutcome.ATE_ALL,null,null,null));
        service.delete(owner.getId(),completed.record().id());
        RoutineActionResult skipped=routineActions.skip(owner.getId(),routine.getId(),new SkipRoutineRequest(
                UUID.randomUUID(),today,SkipReasonCode.SCHEDULE,null));

        assertError(() -> service.restore(owner.getId(),completed.record().id()),RecordErrorCode.RECORD_CONFLICT);

        CareRecord cancelled=records.findById(completed.record().id()).orElseThrow();
        assertThat(cancelled.getDeletedAt()).isNotNull();
        assertThat(revisions.findAllByCareRecordIdOrderByIdAsc(completed.record().id()))
                .extracting(CareRecordRevision::getChangeType)
                .containsExactly(RevisionChangeType.DELETE);
        assertThat(todayTask(routine,today).status()).isEqualTo(TodayTaskStatus.SKIPPED);
        assertThat(routines.findById(routine.getId()).orElseThrow().getNextDueAt())
                .isEqualTo(today.plusDays(3).atTime(12,0).atZone(kst).toInstant());
        assertThat(records.findById(skipped.record().id()).orElseThrow().getDeletedAt()).isNull();
    }

    @Test void todayFallsBackToStartDateWhenRoutineHasNoDueDateOrRecord() {
        CareItem feeding=items.findByCodeAndActiveTrue("FEEDING").orElseThrow();
        LocalDate today=LocalDate.now(clock.withZone(ZoneId.of("Asia/Seoul")));
        Routine routine=routines.saveAndFlush(Routine.guideline(pet.getId(),feeding.getId(),3,true,null,today,null,clock.instant()));

        TodayResult.Task task=todayTask(routine, today);

        assertThat(task.status()).isEqualTo(TodayTaskStatus.DUE);
        assertThat(task.dueDate()).isEqualTo(today);
    }

    @Test void deletingLatestRoutineRecordRecalculatesFromPreviousRecord() {
        CareItem feeding=items.findByCodeAndActiveTrue("FEEDING").orElseThrow();
        ZoneId kst=ZoneId.of("Asia/Seoul"); LocalDate today=LocalDate.now(clock.withZone(kst));
        Routine routine=routines.saveAndFlush(Routine.guideline(pet.getId(),feeding.getId(),7,true,null,today.minusDays(5),
                today.minusDays(5).atTime(12, 0).atZone(kst).toInstant(),clock.instant()));
        OffsetDateTime earlierAt=OffsetDateTime.now(clock).minusDays(3);
        service.create(owner.getId(),new CreateRecordRequest(UUID.randomUUID(),pet.getId(),"FEEDING",earlierAt,TimePrecision.EXACT,FeedingOutcome.ATE_ALL,null,null,null,null,null));
        RecordMutationResponse latest=service.create(owner.getId(),new CreateRecordRequest(UUID.randomUUID(),pet.getId(),"FEEDING",OffsetDateTime.now(clock).minusHours(1),TimePrecision.EXACT,FeedingOutcome.ATE_ALL,null,null,null,null,null));

        service.delete(owner.getId(),latest.record().id());

        LocalDate earlierOn=earlierAt.atZoneSameInstant(kst).toLocalDate();
        Routine stored=routines.findById(routine.getId()).orElseThrow();
        assertThat(stored.getNextDueAt()).isEqualTo(earlierOn.plusDays(7).atTime(12, 0).atZone(kst).toInstant());
        assertThat(stored.getLastDoneOn()).isEqualTo(earlierOn);
    }

    @Test void deletingOnlyRecordOfRoutineWithoutStartDateLeavesNoDueDate() {
        CareItem feeding=items.findByCodeAndActiveTrue("FEEDING").orElseThrow();
        Routine routine=routines.saveAndFlush(Routine.active(pet.getId(),feeding.getId(),7,clock.instant()));
        RecordMutationResponse created=service.create(owner.getId(),request(UUID.randomUUID(),"FEEDING",FeedingOutcome.ATE_ALL,null,null,null,TimePrecision.EXACT));

        service.delete(owner.getId(),created.record().id());

        assertThat(routines.findById(routine.getId()).orElseThrow().getNextDueAt()).isNull();
    }

    @Test void enforcesDeletedInactiveExpiredImmutableRangeAndFileErrors() {
        var created=service.create(owner.getId(),request(UUID.randomUUID(),"FEEDING",FeedingOutcome.ATE_ALL,null,null,null,TimePrecision.EXACT));
        service.delete(owner.getId(),created.record().id());
        UpdateRecordRequest deletedUpdate=new UpdateRecordRequest(); deletedUpdate.setRevisionNo(1); deletedUpdate.setMemo("x");
        assertError(() -> service.update(owner.getId(),created.record().id(),deletedUpdate),RecordErrorCode.RECORD_DELETED);
        jdbc.update("update care_records set deleted_at=? where id=?",java.sql.Timestamp.from(clock.instant().minus(Duration.ofDays(31))),created.record().id()); entityManager.clear();
        assertError(() -> service.restore(owner.getId(),created.record().id()),RecordErrorCode.RESTORE_WINDOW_EXPIRED);
        assertError(() -> service.get(owner.getId(),created.record().id()),RecordErrorCode.RECORD_NOT_FOUND);

        UpdateRecordRequest immutable;
        try { immutable=mapper.readValue("{\"revisionNo\":1,\"petId\":999}",UpdateRecordRequest.class); }
        catch (Exception exception) { throw new AssertionError(exception); }
        var editable=service.create(owner.getId(),request(UUID.randomUUID(),"MEMO",null,null,null,"ok",TimePrecision.EXACT));
        assertError(() -> service.update(owner.getId(),editable.record().id(),immutable),RecordErrorCode.FIELD_NOT_EDITABLE);
        assertError(() -> service.create(owner.getId(),request(UUID.randomUUID(),"UNKNOWN",null,null,null,null,TimePrecision.EXACT)),RecordErrorCode.CARE_ITEM_INVALID);
        CreateRecordRequest missingFile=new CreateRecordRequest(UUID.randomUUID(),pet.getId(),"MEMO",OffsetDateTime.now(clock).minusHours(1),TimePrecision.EXACT,null,null,null,"ok",99999L,null);
        assertError(() -> service.create(owner.getId(),missingFile),com.pabom.backend.file.domain.error.FileErrorCode.FILE_NOT_FOUND);

        jdbc.update("update care_items set min_value=1,max_value=10 where code='WEIGHT'"); entityManager.clear();
        assertError(() -> service.create(owner.getId(),request(UUID.randomUUID(),"WEIGHT",null,new BigDecimal("11"),null,null,TimePrecision.EXACT)),RecordErrorCode.VALUE_OUT_OF_RANGE);
        jdbc.update("update pets set status='ENDED' where id=?",pet.getId()); entityManager.clear();
        assertError(() -> service.create(owner.getId(),request(UUID.randomUUID(),"MEMO",null,null,null,"ok",TimePrecision.EXACT)),RecordErrorCode.PET_NOT_ACTIVE);
    }

    @Test void petDeletionSoftDeletesOnlyActiveRecordsAndBlocksEveryRecordAccessPath() {
        var active=service.create(owner.getId(),request(UUID.randomUUID(),"FEEDING",FeedingOutcome.ATE_ALL,null,null,null,TimePrecision.EXACT));
        var alreadyDeleted=service.create(owner.getId(),request(UUID.randomUUID(),"MEMO",null,null,null,"old",TimePrecision.EXACT));
        service.delete(owner.getId(),alreadyDeleted.record().id());
        Instant originalDeletedAt=records.findById(alreadyDeleted.record().id()).orElseThrow().getDeletedAt();

        petCommands.delete(owner.getId(),pet.getId());
        entityManager.clear();

        Pet deletedPet=pets.findById(pet.getId()).orElseThrow();
        assertThat(deletedPet.getDeletedAt()).isNotNull();
        assertThat(records.findById(active.record().id()).orElseThrow().getDeletedAt()).isNotNull();
        assertThat(records.findById(alreadyDeleted.record().id()).orElseThrow().getDeletedAt()).isEqualTo(originalDeletedAt);
        assertThat(revisions.countByCareRecordIdAndChangeType(active.record().id(),RevisionChangeType.DELETE)).isZero();
        assertThat(revisions.countByCareRecordIdAndChangeType(alreadyDeleted.record().id(),RevisionChangeType.DELETE)).isEqualTo(1);
        assertThat(service.list(owner.getId(),null,null,null,null,null,null,20).items()).isEmpty();
        assertError(() -> service.get(owner.getId(),active.record().id()),RecordErrorCode.RECORD_NOT_FOUND);
        assertError(() -> service.restore(owner.getId(),alreadyDeleted.record().id()),RecordErrorCode.RECORD_NOT_FOUND);
        assertError(() -> service.create(owner.getId(),request(UUID.randomUUID(),"MEMO",null,null,null,"new",TimePrecision.EXACT)),
                com.pabom.backend.pet.domain.error.PetErrorCode.PET_NOT_FOUND);
    }

    private CreateRecordRequest request(UUID id,String code,FeedingOutcome outcome,BigDecimal value,com.fasterxml.jackson.databind.JsonNode detail,String memo,TimePrecision precision) {
        return new CreateRecordRequest(id,pet.getId(),code,OffsetDateTime.now(clock).minusHours(1),precision,outcome,value,detail,memo,null,100);
    }
    private TodayResult.Task todayTask(Routine routine,LocalDate date) {
        return todayService.get(owner.getId(),pet.getId(),date).pets().stream().flatMap(p->p.tasks().stream())
                .filter(t->t.routineId().equals(routine.getId())).findFirst().orElseThrow();
    }
    private void assertError(org.assertj.core.api.ThrowableAssert.ThrowingCallable action,Object code) { assertThatThrownBy(action).isInstanceOfSatisfying(BusinessException.class,e->assertThat(e.errorCode()).isEqualTo(code)); }
}
