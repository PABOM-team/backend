package com.pabom.backend.event;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.everyItem;
import static org.hamcrest.Matchers.is;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.pabom.backend.auth.domain.model.OAuthProvider;
import com.pabom.backend.auth.infrastructure.token.ServiceTokenProvider;
import com.pabom.backend.event.application.dto.EventBatch;
import com.pabom.backend.event.application.dto.EventBatchResult;
import com.pabom.backend.event.application.service.EventCollectionService;
import com.pabom.backend.event.application.service.ServerEventRecorder;
import com.pabom.backend.event.domain.type.EventType;
import com.pabom.backend.event.domain.type.EventSource;
import com.pabom.backend.event.presentation.EventController;
import com.pabom.backend.global.error.BusinessException;
import com.pabom.backend.user.domain.aggregate.User;
import com.pabom.backend.user.infrastructure.persistence.UserJpaRepository;
import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.support.TransactionTemplate;

@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:pabom-events;MODE=MySQL;DB_CLOSE_DELAY=-1;DATABASE_TO_LOWER=TRUE",
        "spring.jpa.hibernate.ddl-auto=validate",
        "spring.flyway.enabled=true",
        "app.events.rate-limit.requests=2"
})
@AutoConfigureMockMvc
@ActiveProfiles("test")
class EventApiIntegrationTest {

    private static final String PATH = "/api/v1/events";
    private static final String DATA = "$.success.data";

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper mapper;
    @Autowired Clock clock;
    @Autowired JdbcTemplate jdbc;
    @Autowired UserJpaRepository users;
    @Autowired ServiceTokenProvider tokens;
    @Autowired EventCollectionService collector;
    @Autowired EventController controller;
    @Autowired ServerEventRecorder recorder;
    @Autowired TransactionTemplate transactions;

    @Test
    void storesAuthenticatedAndAnonymousEventsAndUsesExistingJwtFallback() throws Exception {
        Instant now = clock.instant();
        User user = users.save(User.pending(OAuthProvider.GOOGLE, "events-test-user", "테스트", now));
        String token = tokens.issueAccessToken(user.getId(), now).value();
        ObjectNode signed = event("today_viewed", now.minusSeconds(10), "{\"due_count\":3}");
        send(batch(signed), "Bearer " + token).andExpect(status().isAccepted())
                .andExpect(jsonPath(DATA + ".accepted").value(1));
        Map<String, Object> stored = jdbc.queryForMap("SELECT * FROM events WHERE event_uid = ?",
                signed.get("eventId").asText());
        assertThat(stored).containsEntry("user_id", user.getId()).containsEntry("source", "CLIENT")
                .containsEntry("event_code", "EV-08");
        assertThat(stored.get("occurred_at")).isNotEqualTo(stored.get("received_at"));
        assertThat(mapper.readTree((byte[]) stored.get("props_json")).path("due_count").intValue()).isEqualTo(3);

        for (String authorization : Arrays.asList(null, "Bearer invalid")) {
            ObjectNode anonymous = event("pet_registration_started", now, "{\"entry\":\"pets\"}");
            send(batch(anonymous), authorization).andExpect(status().isAccepted())
                    .andExpect(jsonPath(DATA + ".accepted").value(1));
            assertThat(jdbc.queryForMap("SELECT user_id FROM events WHERE event_uid = ?",
                    anonymous.get("eventId").asText())).containsEntry("user_id", null);
        }
    }

    @Test
    void acceptsOnlyTwoEnabledClientTypesAndRejectsAllServerTypes() throws Exception {
        Instant now = clock.instant();
        var client = Arrays.stream(EventType.values()).filter(type -> type.source() == EventSource.CLIENT)
                .map(type -> event(type.eventName(), now, null)).toArray(ObjectNode[]::new);
        var server = Arrays.stream(EventType.values()).filter(type -> type.source() == EventSource.SERVER)
                .map(type -> event(type.eventName(), now, null)).toArray(ObjectNode[]::new);
        long before = lastEventId();
        send(batch(client), null).andExpect(status().isAccepted())
                .andExpect(jsonPath(DATA + ".accepted").value(2))
                .andExpect(jsonPath(DATA + ".rejected.length()").value(10))
                .andExpect(jsonPath(DATA + ".rejected[*].reason",
                        everyItem(is("UNKNOWN_EVENT"))));
        send(batch(server), null).andExpect(status().isAccepted())
                .andExpect(jsonPath(DATA + ".accepted").value(0))
                .andExpect(jsonPath(DATA + ".rejected.length()").value(12))
                .andExpect(jsonPath(DATA + ".rejected[*].reason",
                        everyItem(is("UNKNOWN_EVENT"))));
        assertThat(eventCodesAfter(before)).containsExactlyInAnyOrder("EV-04", "EV-08");
    }

    @Test
    void returnsPartialSuccessAndDoesNotReplaceExistingEvent() throws Exception {
        Instant now = clock.instant();
        ObjectNode first = event("today_viewed", now, "{\"due_count\":2}");
        ObjectNode repeat = first.deepCopy();
        repeat.putObject("props").put("due_count", 9);
        ObjectNode disabled = event("page_viewed", now, null);
        send(batch(first, repeat, disabled,
                event("today_viewed", now, "{\"due_count\":\"3\"}"),
                event("today_viewed", now.minusSeconds(8 * 86400), null),
                event("not_an_event", now, null)), null)
                .andExpect(status().isAccepted())
                .andExpect(jsonPath(DATA + ".accepted").value(1))
                .andExpect(jsonPath(DATA + ".duplicated").value(1))
                .andExpect(jsonPath(DATA + ".rejected[0].reason").value("UNKNOWN_EVENT"))
                .andExpect(jsonPath(DATA + ".rejected[1].reason").value("INVALID_PROPS"))
                .andExpect(jsonPath(DATA + ".rejected[2].reason").value("OUT_OF_RANGE"))
                .andExpect(jsonPath(DATA + ".rejected[3].reason").value("UNKNOWN_EVENT"));

        send(batch(repeat, event("today_viewed", now, null), disabled), null)
                .andExpect(status().isAccepted())
                .andExpect(jsonPath(DATA + ".accepted").value(1))
                .andExpect(jsonPath(DATA + ".duplicated").value(1))
                .andExpect(jsonPath(DATA + ".rejected[0].reason").value("UNKNOWN_EVENT"));
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM events WHERE event_uid = ?", Integer.class,
                disabled.get("eventId").asText())).isZero();
        byte[] props = jdbc.queryForObject("SELECT props_json FROM events WHERE event_uid = ?", byte[].class,
                first.get("eventId").asText());
        assertThat(mapper.readTree(props).path("due_count").intValue()).isEqualTo(2);
    }

    @Test
    void deduplicatesConcurrentRequestsAtTheDatabase() throws Exception {
        Instant now = clock.instant();
        UUID eventId = UUID.randomUUID();
        var item = new EventBatch.Item(eventId, "today_viewed", now.atOffset(ZoneOffset.UTC), null, null);
        var batch = new EventBatch(UUID.randomUUID(), UUID.randomUUID(), null, List.of(item));
        var ready = new CountDownLatch(2);
        try (var executor = Executors.newFixedThreadPool(2)) {
            var requests = IntStream.range(0, 2).mapToObj(index -> executor.submit(() -> {
                ready.countDown();
                if (!ready.await(5, TimeUnit.SECONDS)) {
                    throw new IllegalStateException("Concurrent requests did not start");
                }
                return collector.collect(batch, null, now);
            })).toList();
            EventBatchResult first = requests.get(0).get(10, TimeUnit.SECONDS);
            EventBatchResult second = requests.get(1).get(10, TimeUnit.SECONDS);
            assertThat(first.accepted() + second.accepted()).isEqualTo(1);
            assertThat(first.duplicated() + second.duplicated()).isEqualTo(1);
        }
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM events WHERE event_uid = ?", Integer.class,
                eventId.toString())).isEqualTo(1);
    }

    @Test
    void enforcesStructureBatchSizeAndActualBodySize() throws Exception {
        Instant now = clock.instant();
        send(batch(), null).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("VALIDATION_FAILED"));
        ObjectNode malformed = event("page_viewed", now, null).put("eventId", "1-1-1-1-1");
        send(batch(malformed), null).andExpect(status().isBadRequest());
        malformed.put("eventId", UUID.randomUUID().toString()).put("occurredAt", "2026-11-29");
        send(batch(malformed), null).andExpect(status().isBadRequest());
        send(batch(event("page_viewed", now, null)).put("appVersion", "https://pabom.app/private"), null)
                .andExpect(status().isBadRequest());
        mvc.perform(post(PATH).contentType("application/json").content("{"))
                .andExpect(status().isBadRequest());
        var many = IntStream.range(0, 51).mapToObj(i -> event("today_viewed", now, null))
                .toArray(ObjectNode[]::new);
        send(batch(many), null).andExpect(status().isPayloadTooLarge())
                .andExpect(jsonPath("$.error.code").value("EVENT_BATCH_TOO_LARGE"));
        send(batch(Arrays.copyOf(many, 50)), null).andExpect(status().isAccepted())
                .andExpect(jsonPath(DATA + ".accepted").value(50));

        String exact = batch(event("page_viewed", now, null)).toString();
        exact += " ".repeat(65536 - exact.length());
        mvc.perform(post(PATH).contentType("application/json").content(exact))
                .andExpect(status().isAccepted());
        mvc.perform(post(PATH).contentType("application/json").content(exact + " "))
                .andExpect(status().isPayloadTooLarge());
        MockHttpServletRequest unknownLength = new MockHttpServletRequest() {
            @Override public long getContentLengthLong() {
                return -1;
            }
        };
        unknownLength.setContent(new byte[65537]);
        assertThatThrownBy(() -> controller.collect(null, unknownLength))
                .isInstanceOfSatisfying(BusinessException.class,
                        error -> assertThat(error.errorCode().getCode()).isEqualTo("EVENT_BATCH_TOO_LARGE"));
    }

    @Test
    void appliesIndependentDeviceAndSessionLimits() throws Exception {
        ObjectNode batch = batch(event("page_viewed", clock.instant(), null));
        send(batch, null).andExpect(status().isAccepted());
        send(batch, null).andExpect(status().isAccepted());
        ObjectNode sameDevice = batch.deepCopy().put("sessionId", UUID.randomUUID().toString());
        ObjectNode sameSession = batch.deepCopy().put("deviceId", UUID.randomUUID().toString());
        send(sameDevice, null).andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.error.code").value("RATE_LIMITED"));
        send(sameSession, null).andExpect(status().isTooManyRequests());
    }

    @Test
    void serverRecordsCommitAndRollbackWithBusinessTransaction() {
        Instant now = clock.instant();
        int before = serverCompletionCount();
        transactions.executeWithoutResult(status -> {
            recorder.record(EventType.TASK_COMPLETED, null, now, Map.of("has_value", false));
            assertThat(serverCompletionCount()).isEqualTo(before + 1);
            status.setRollbackOnly();
        });
        assertThat(serverCompletionCount()).isEqualTo(before);
        transactions.executeWithoutResult(status ->
                recorder.record(EventType.TASK_COMPLETED, null, now, Map.of("has_value", false)));
        assertThat(serverCompletionCount()).isEqualTo(before + 1);
    }

    @Test
    void documentsOptionalSecurityAndCompleteExamples() throws Exception {
        var response = mvc.perform(get("/v3/api-docs")).andExpect(status().isOk()).andReturn();
        JsonNode operation = mapper.readTree(response.getResponse().getContentAsByteArray())
                .at("/paths/~1api~1v1~1events/post");
        assertThat(operation.path("security").get(0).isEmpty()).isTrue();
        assertThat(operation.path("security").get(1).path("Authorization").isArray()).isTrue();
        assertThat(operation.at("/requestBody/content/application~1json/schema/$ref").asText()).endsWith("/EventBatch");
        for (String status : List.of("202", "400", "413", "429")) {
            JsonNode examples = operation.at("/responses/" + status + "/content/application~1json/examples");
            if (examples.isMissingNode()) {
                JsonNode example = operation.at("/responses/" + status + "/content/application~1json/example");
                assertCompleteExample(example);
                continue;
            }
            assertThat(examples.size()).isEqualTo("202".equals(status) ? 4 : 1);
            examples.forEach(example -> assertCompleteExample(example.path("value")));
        }
    }

    private void assertCompleteExample(JsonNode example) {
        assertThat(example.has("resultType") && example.has("success") && example.has("error")).isTrue();
        assertThat(example.at("/meta/path").asText()).isEqualTo(PATH);
    }

    @Test
    void storesOnlyEnabledServerTypesAndPreservesHistoricalEvents() {
        Instant now = clock.instant();
        UUID historicalUid = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO events(event_uid, event_code, event_name, source, is_new_user, occurred_at, received_at)
                VALUES (?, 'EV-02', 'login_succeeded', 'SERVER', TRUE, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)
                """, historicalUid.toString());
        long before = lastEventId();
        transactions.executeWithoutResult(status -> Arrays.stream(EventType.values())
                .filter(type -> type.source() == EventSource.SERVER)
                .forEach(type -> recorder.record(type, null, now, Map.of())));
        assertThat(eventCodesAfter(before)).containsExactlyInAnyOrder("EV-10", "EV-12");
        assertThat(jdbc.queryForObject("SELECT event_code FROM events WHERE event_uid = ?", String.class,
                historicalUid.toString())).isEqualTo("EV-02");
    }

    private long lastEventId() {
        return jdbc.queryForObject("SELECT COALESCE(MAX(id), 0) FROM events", Long.class);
    }

    private List<String> eventCodesAfter(long id) {
        return jdbc.queryForList("SELECT event_code FROM events WHERE id > ?", String.class, id);
    }

    private int serverCompletionCount() {
        return jdbc.queryForObject("SELECT COUNT(*) FROM events WHERE event_code = 'EV-10' AND source = 'SERVER'",
                Integer.class);
    }

    private ResultActions send(ObjectNode body, String authorization) throws Exception {
        var request = post(PATH).contentType("application/json").content(body.toString());
        if (authorization != null) {
            request.header("Authorization", authorization);
        }
        return mvc.perform(request);
    }

    private ObjectNode batch(ObjectNode... items) {
        ObjectNode batch = mapper.createObjectNode().put("deviceId", UUID.randomUUID().toString())
                .put("sessionId", UUID.randomUUID().toString()).put("appVersion", "1.0.0");
        batch.putArray("events").addAll(List.of(items));
        return batch;
    }

    private ObjectNode event(String name, Instant occurredAt, String props) {
        ObjectNode event = mapper.createObjectNode().put("eventId", UUID.randomUUID().toString())
                .put("name", name).put("occurredAt", OffsetDateTime.ofInstant(occurredAt, ZoneOffset.UTC).toString());
        if (props != null) {
            try {
                event.set("props", mapper.readTree(props));
            } catch (Exception exception) {
                throw new AssertionError(exception);
            }
        }
        return event;
    }
}
