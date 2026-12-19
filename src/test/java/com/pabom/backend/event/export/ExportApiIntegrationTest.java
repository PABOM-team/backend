package com.pabom.backend.event.export;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.pabom.backend.auth.domain.model.OAuthProvider;
import com.pabom.backend.auth.infrastructure.token.ServiceTokenProvider;
import com.pabom.backend.event.application.dto.EventBatch;
import com.pabom.backend.event.application.service.EventCollectionService;
import com.pabom.backend.event.domain.entity.LoginEvent;
import com.pabom.backend.event.domain.type.EventSource;
import com.pabom.backend.event.domain.type.EventType;
import com.pabom.backend.event.export.application.ExportService;
import com.pabom.backend.event.export.infrastructure.ExportRepository;
import com.pabom.backend.event.export.infrastructure.ExportRepository.Event;
import com.pabom.backend.event.export.presentation.CsvWriter;
import com.pabom.backend.event.infrastructure.persistence.LoginEventJpaRepository;
import com.pabom.backend.user.domain.aggregate.User;
import com.pabom.backend.user.infrastructure.persistence.UserJpaRepository;
import java.io.IOException;
import java.io.StringWriter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.support.TransactionTemplate;

@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:pabom-exports;MODE=MySQL;DB_CLOSE_DELAY=-1;DATABASE_TO_LOWER=TRUE",
        "spring.jpa.hibernate.ddl-auto=validate",
        "spring.flyway.enabled=true",
        "app.exports.hmac-secret=test-only-export-secret-at-least-32-bytes"
})
@AutoConfigureMockMvc
@ActiveProfiles("test")
class ExportApiIntegrationTest {

    private static final String PATH = "/api/v1/admin/exports/";
    private static final String START = "2026-11-15T15:00:00Z";
    private static final String FROM = "2026-11-16";
    private static final String TO = "2026-11-29";

    @Autowired MockMvc mvc;
    @Autowired ServiceTokenProvider tokens;
    @Autowired UserJpaRepository users;
    @Autowired LoginEventJpaRepository events;
    @Autowired JdbcTemplate jdbc;
    @Autowired ObjectMapper mapper;
    @Autowired TransactionTemplate transactions;
    @Autowired EventCollectionService collector;

    private long admin;

    @MockitoSpyBean ExportRepository exportRepository;
    @MockitoSpyBean Clock clock;

    @DynamicPropertySource
    static void useDisposableMysqlWhenConfigured(DynamicPropertyRegistry registry) {
        String url = System.getenv("EXPORT_TEST_MYSQL_URL");
        if (url != null && !url.isBlank()) {
            registry.add("spring.datasource.url", () -> url);
            registry.add("spring.datasource.driver-class-name", () -> "com.mysql.cj.jdbc.Driver");
            registry.add("spring.datasource.username", () -> System.getenv("EXPORT_TEST_MYSQL_USER"));
            registry.add("spring.datasource.password", () -> System.getenv("EXPORT_TEST_MYSQL_PASSWORD"));
        }
    }

    @BeforeEach
    void prepare() {
        org.mockito.Mockito.doReturn(Clock.fixed(Instant.parse("2027-02-01T00:00:00Z"), ZoneId.of("Asia/Seoul")))
                .when(clock).withZone(ZoneId.of("Asia/Seoul"));
        events.deleteAll();
        users.deleteAll();
        admin = user("admin", null);
        jdbc.update("UPDATE users SET role = 'ADMIN' WHERE id = ?", admin);
    }

    @Test
    void protectsDownloadAndValidatesQueryWithoutReturningCsvOnErrors() throws Exception {
        mvc.perform(request("events", FROM, TO).accept("text/csv"))
                .andExpect(status().isUnauthorized()).andExpect(jsonPath("$.error.code").value("AUTH_REQUIRED"));
        mvc.perform(request("events", FROM, TO).header("Authorization", token(user("ordinary", "TEAM"))))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.error.code").value("FORBIDDEN"));
        checked("wrong", FROM, TO).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("EXPORT_TYPE_INVALID"));
        checked("events", "2026-11-31", TO).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("VALIDATION_FAILED"));
        checked("events", "2026-1-01", TO).andExpect(status().isBadRequest());
        mvc.perform(get(PATH + "events").param("to", TO).header("Authorization", token(admin)))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.error.code").value("VALIDATION_FAILED"));
        mvc.perform(request("events", FROM, TO).param("includeExcluded", "yes").header("Authorization", token(admin)))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.error.code").value("VALIDATION_FAILED"));
        checked("events", TO, FROM).andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.error.code").value("DATE_RANGE_INVALID"));
        checked("events", "2026-01-01", "2026-03-03").andExpect(status().isOk());
        checked("events", "2026-01-01", "2026-03-04").andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.error.code").value("DATE_RANGE_INVALID"));
    }

    @Test
    void exportsOrderedKstEventsAndExcludesTeamAndDemoByDefault() throws Exception {
        long member = user("member-private-id", "UT1");
        long team = user("team-private-id", "TEAM", "TEAM");
        long demo = user("demo-private-id", "DEMO", "DEMO");
        long removed = user("removed-private-id", "UT1");
        add(EventType.PAGE_VIEWED, member, "2026-11-15T14:59:59.999999Z", "{}");
        add(EventType.PAGE_VIEWED, member, START, "{\"screen_id\":\"SCR-H01\"}");
        add(EventType.LOGIN_SUCCEEDED, member, START, "{\"is_new_user\":false}");
        add(EventType.LEGAL_GUIDE_VIEWED, null, "2026-11-16T00:00:00Z", "{}");
        add(EventType.PAGE_VIEWED, removed, "2026-11-16T01:00:00Z", "{}");
        transactions.executeWithoutResult(status -> events.anonymizeByUserId(removed));
        add(EventType.PAGE_VIEWED, team, "2026-11-17T00:00:00Z", "{}");
        add(EventType.PAGE_VIEWED, demo, "2026-11-18T00:00:00Z", "{}");
        add(EventType.PAGE_VIEWED, member, "2026-11-29T14:59:59.999999Z", "{}");
        add(EventType.PAGE_VIEWED, member, "2026-11-29T15:00:00Z", "{}");

        var response = checked("events", FROM, TO).andExpect(status().isOk())
                .andExpect(header().string("Content-Type", "text/csv; charset=UTF-8"))
                .andExpect(header().string("Content-Disposition", "attachment; filename=pabom_events_" + FROM + "_" + TO + ".csv"))
                .andReturn().getResponse();
        assertThat(response.getContentAsByteArray()).startsWith((byte) 0xef, (byte) 0xbb, (byte) 0xbf);
        assertThat(response.getHeader("Content-Length")).isEqualTo(Integer.toString(response.getContentAsByteArray().length));
        String body = response.getContentAsString();
        List<String> rows = body.lines().toList();
        assertThat(rows).hasSize(6);
        assertThat(rows.get(0)).isEqualTo("\ufeff" + ExportService.EVENTS_HEADER);
        String key = rows.get(1).split(",")[3];
        assertThat(key).matches("u_[a-f0-9]{64}");
        assertThat(rows.get(1)).contains("page_viewed,CLIENT," + key,
                "2026-11-16T00:00:00+09:00", "2026-11-16T00:00:01+09:00");
        String csvProps = rows.get(1).split(",")[7];
        assertThat(mapper.readTree(csvProps.substring(1, csvProps.length() - 1).replace("\"\"", "\""))
                .path("screen_id").asText()).isEqualTo("SCR-H01");
        assertThat(rows.get(2)).contains("login_succeeded,SERVER," + key);
        assertThat(rows.get(3)).contains("legal_guide_viewed,CLIENT,,");
        assertThat(rows.get(4)).contains("page_viewed,CLIENT,,");
        assertThat(rows.get(5)).contains("2026-11-29T23:59:59.999999+09:00");
        assertThat(body).doesNotContain("member-private-id", "nickname-fixture", "team-private-id");

        String cohort = csv("events", "UT1", false);
        assertThat(cohort.lines()).hasSize(4);
        assertThat(cohort).contains(key);
        assertThat(csv("events", "TEAM", false).lines()).hasSize(1);
        assertThat(csv("events", "TEAM", true).lines()).hasSize(2);
        assertThat(csv("events", null, true).lines()).hasSize(8);
        assertThat(csv("metrics", "UT1", false)).contains(key);
    }

    @Test
    void calculatesObservedMetricsAndLeavesUnresolvedValuesBlank() throws Exception {
        long user = user("metric-member", "UT1", "EVAL");
        add(EventType.PET_REGISTRATION_STARTED, user, START, "{}");
        add(EventType.TODAY_VIEWED, user, "2026-11-15T15:00:30Z", "{\"due_count\":null}");
        add(EventType.TODAY_VIEWED, user, "2026-11-15T15:01:00Z", "{\"due_count\":0}");
        add(EventType.TODAY_VIEWED, user, "2026-11-15T15:03:00Z", "{\"due_count\":1}");
        add(EventType.TASK_COMPLETED, user, "2026-11-16T00:00:00Z", "{\"duration_ms\":0}");
        add(EventType.TASK_COMPLETED, user, "2026-11-16T01:00:00Z", "{\"duration_ms\":10000}");
        add(EventType.RECORD_CREATED_MANUAL, user, "2026-11-17T00:00:00Z", "{\"duration_ms\":10001}");
        add(EventType.RECORD_CREATED_MANUAL, user, "2026-11-23T00:00:00Z", "{\"duration_ms\":20000}");
        add(EventType.RECORD_CREATED_MANUAL, user, "2026-11-23T01:00:00Z", "{}");
        add(EventType.TASK_COMPLETED, user, "2026-11-24T00:00:00Z", "{\"duration_ms\":\"5\"}");
        add(EventType.TASK_COMPLETED, user, "2026-11-24T01:00:00Z", "{\"duration_ms\":-10}");
        add(EventType.RECORD_CREATED_MANUAL, user, "2026-11-24T01:00:02Z", "{\"duration_ms\":600001}");
        add(EventType.RECORD_CREATED_MANUAL, user, "2026-11-24T01:00:03Z", "{\"duration_ms\":5000.5}");
        add(EventType.HISTORY_VIEWED, user, "2026-11-24T01:00:00Z", "{}");
        add(EventType.HISTORY_VIEWED, user, "2026-11-24T01:00:01Z", "{}");
        add(EventType.RECORD_DETAIL_OPENED, user, "2026-11-24T01:00:02Z", "{}");

        long ambiguous = user("ambiguous-member", "UT2", "EVAL");
        add(EventType.PET_REGISTRATION_STARTED, ambiguous, START, "{}");
        add(EventType.PET_REGISTRATION_STARTED, ambiguous, "2026-11-15T15:00:01Z", "{}");
        add(EventType.TODAY_VIEWED, ambiguous, "2026-11-15T15:00:02Z", "{\"due_count\":1}");
        add(EventType.TASK_CHECK_OPENED, ambiguous, "2026-11-16T00:00:00Z", "{}");
        add(EventType.TASK_COMPLETED, ambiguous, "2026-11-16T00:00:01Z", "{}");

        long other = user("anonymous-start-member", "UT3", "EVAL");
        add(EventType.PET_REGISTRATION_STARTED, null, START, "{}");
        add(EventType.TODAY_VIEWED, other, "2026-11-15T15:00:02Z", "{\"due_count\":1}");
        add(EventType.TASK_COMPLETED, other, "2026-11-16T00:00:01Z", "{\"duration_ms\":0}");

        assertThat(csv("metrics", "UT1", false)).contains(",UT1,180,true,10000.5,4,0.5,2,2,false,2,EVAL");
        assertThat(csv("metrics", "UT2", false)).contains(",UT2,,,,0,,1,0,false,0,EVAL");
        assertThat(csv("metrics", "UT3", false)).contains(",UT3,,,0,1,1,1,0,false,0,EVAL");
        assertThat(checked("metrics", FROM, "2026-11-18").andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString()).contains(",UT1,180,true,10000,3,0.666667,,,,0");
    }

    @Test
    void usesCorrectedTimeForKstDateAndM01Ordering() throws Exception {
        long eval = user("clock-skew", "Timing", "EVAL");
        Instant midnight = Instant.parse(START);
        var starts = new EventBatch.Item(UUID.randomUUID(), "pet_registration_started",
                midnight.minusSeconds(172800).atOffset(ZoneOffset.UTC), null, null);
        var view = new EventBatch.Item(UUID.randomUUID(), "today_viewed",
                midnight.plusSeconds(86410).atOffset(ZoneOffset.UTC), null,
                mapper.createObjectNode().put("due_count", 1));
        assertThat(collector.collect(new EventBatch(UUID.randomUUID(), UUID.randomUUID(), null, List.of(starts)),
                eval, midnight).accepted()).isEqualTo(1);
        assertThat(collector.collect(new EventBatch(UUID.randomUUID(), UUID.randomUUID(), null, List.of(view)),
                eval, midnight.plusSeconds(5)).accepted()).isEqualTo(1);
        assertThat(csv("metrics", "Timing", false)).contains(",Timing,5,true,,0,");
        assertThat(csv("events", "Timing", false)).contains("2026-11-16T00:00:00+09:00",
                "2026-11-16T00:00:05+09:00", ",EVAL,Timing,,true");
    }

    @ParameterizedTest
    @CsvSource({"180,true,false", "180,true,true", "181,false,true"})
    void preservesFirstCompletedSetupAfterLaterRegistrations(int seconds, boolean withinGoal, boolean laterView)
            throws Exception {
        long member = user("m01-completed", "First");
        Instant firstView = Instant.parse(START).plusSeconds(seconds);
        add(EventType.TODAY_VIEWED, member, firstView.toString(), "{\"due_count\":1}");
        add(EventType.PET_REGISTRATION_STARTED, member, START, "{}");
        add(EventType.PET_REGISTRATION_STARTED, member, firstView.plusSeconds(10).toString(), "{}");
        if (laterView) {
            add(EventType.TODAY_VIEWED, member, firstView.plusSeconds(11).toString(), "{\"due_count\":1}");
        }

        assertThat(csv("metrics", "First", false).lines().skip(1))
                .singleElement().asString().contains(",First," + seconds + "," + withinGoal + ",");
    }

    @Test
    void excludesRepeatedStartOnlyFromM01EvenIfAnotherFlowCompletes() throws Exception {
        long member = user("m01-reentry", "Reentry", "EVAL");
        add(EventType.PET_REGISTRATION_STARTED, member, START, "{}");
        add(EventType.TODAY_VIEWED, member, "2026-11-15T15:00:01Z", "{\"due_count\":0}");
        add(EventType.PET_REGISTRATION_STARTED, member, "2026-11-15T15:00:02Z", "{}");
        add(EventType.TODAY_VIEWED, member, "2026-11-15T15:00:03Z", "{\"due_count\":1}");
        add(EventType.PET_REGISTRATION_STARTED, member, "2026-11-15T15:00:04Z", "{}");
        add(EventType.TODAY_VIEWED, member, "2026-11-15T15:00:05Z", "{\"due_count\":1}");
        add(EventType.TASK_COMPLETED, member, "2026-11-16T01:00:00Z", "{\"duration_ms\":3000}");
        add(EventType.RECORD_CREATED_MANUAL, member, "2026-11-23T01:00:00Z", "{\"duration_ms\":5000}");
        add(EventType.HISTORY_VIEWED, member, "2026-11-23T01:00:01Z", "{}");

        assertThat(csv("metrics", "Reentry", false).lines().skip(1)).singleElement().asString()
                .endsWith(",Reentry,,,4000,2,1,1,1,false,1,EVAL");
        assertThat(csv("events", "Reentry", false).lines()).hasSize(10);
    }

    @Test
    void usesOnlyTheFirstViewWithAValidPositiveDueCount() throws Exception {
        long member = user("m01-due-count", "Due");
        add(EventType.PET_REGISTRATION_STARTED, member, START, "{}");
        Instant at = Instant.parse(START);
        for (String props : List.of("{}", "{\"due_count\":null}", "{\"due_count\":0}",
                "{\"due_count\":-1}", "{\"due_count\":\"3\"}", "{\"due_count\":1.5}", "{\"due_count\":2147483648}")) {
            at = at.plusSeconds(1);
            add(EventType.TODAY_VIEWED, member, at.toString(), props);
        }
        assertThat(csv("metrics", "Due", false).lines().skip(1)).singleElement().asString()
                .endsWith(",Due,,,,0,,,,,0,GENERAL");
        add(EventType.TODAY_VIEWED, member, at.plusSeconds(12).toString(), "{\"due_count\":1}");
        assertThat(csv("metrics", "Due", false).lines().skip(1)).singleElement().asString()
                .contains(",Due,19,true,");
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void doesNotCountAdditionalRegistrationWhenFirstStartPredatesReport(boolean completedBeforeReport) throws Exception {
        long returning = user("m01-returning", "Returning");
        long newMember = user("m01-new", "New");
        long onlyStart = user("m01-only-start", "StartOnly");
        long onlyView = user("m01-only-view", "ViewOnly");
        add(EventType.PET_REGISTRATION_STARTED, returning, "2026-11-15T14:58:00Z", "{}");
        if (completedBeforeReport) {
            add(EventType.TODAY_VIEWED, returning, "2026-11-15T14:58:59Z", "{\"due_count\":1}");
        }
        add(EventType.PET_REGISTRATION_STARTED, returning, START, "{}");
        add(EventType.TODAY_VIEWED, returning, "2026-11-15T15:00:05Z", "{\"due_count\":1}");
        add(EventType.PET_REGISTRATION_STARTED, newMember, START, "{}");
        add(EventType.TODAY_VIEWED, newMember, "2026-11-15T15:00:10Z", "{\"due_count\":1}");
        add(EventType.PET_REGISTRATION_STARTED, onlyStart, START, "{}");
        add(EventType.TODAY_VIEWED, onlyView, "2026-11-15T15:00:20Z", "{\"due_count\":1}");

        List<String> rows = csv("metrics", null, false).lines().skip(1).toList();
        assertThat(rows).hasSize(4);
        assertThat(rows.get(0)).endsWith(",Returning,,,,0,,,,,0,GENERAL");
        assertThat(rows.get(1)).contains(",New,10,true,");
        assertThat(rows.get(2)).endsWith(",StartOnly,,,,0,,,,,0,GENERAL");
        assertThat(rows.get(3)).endsWith(",ViewOnly,,,,0,,,,,0,GENERAL");
        assertThat(csv("events", "Returning", false).lines()).hasSize(3);
    }

    @Test
    void treatsRetransmittedRegistrationEventAsOneStart() throws Exception {
        long member = user("m01-retransmit", "Retry");
        Instant at = Instant.parse(START);
        UUID device = UUID.randomUUID();
        UUID session = UUID.randomUUID();
        var start = new EventBatch.Item(UUID.randomUUID(), "pet_registration_started",
                at.atOffset(ZoneOffset.UTC), null, null);
        var batch = new EventBatch(device, session, null, List.of(start));
        var view = new EventBatch.Item(UUID.randomUUID(), "today_viewed",
                at.plusSeconds(20).atOffset(ZoneOffset.UTC), null, mapper.createObjectNode().put("due_count", 1));

        assertThat(collector.collect(batch, member, at).accepted()).isEqualTo(1);
        assertThat(collector.collect(batch, member, at.plusSeconds(1)).duplicated()).isEqualTo(1);
        assertThat(collector.collect(new EventBatch(device, session, null, List.of(view)),
                member, at.plusSeconds(20)).accepted()).isEqualTo(1);
        assertThat(csv("metrics", "Retry", false)).contains(",Retry,20,true,");
        assertThat(csv("events", "Retry", false).lines()).hasSize(3);
    }

    @Test
    void combinesAccountTypeAndCohortWithoutBypassingExclusions() throws Exception {
        for (String type : List.of("GENERAL", "EVAL", "TEAM", "DEMO", "TESTER_NONKEEPER")) {
            add(EventType.TODAY_VIEWED, user("account-" + type, "Group A", type), START, "{}");
        }
        add(EventType.TODAY_VIEWED, user("eval-b", "Group B", "EVAL"), START, "{}");
        for (String export : List.of("events", "metrics")) {
            assertThat(csv(export, "Group A", false).lines()).hasSize(3);
            assertThat(csv(export, "Group A", true).lines()).hasSize(6);
            assertThat(csv(export, "Group A", false, "EVAL").lines()).hasSize(2);
            assertThat(csv(export, "Group A", false, "TESTER_NONKEEPER").lines()).hasSize(1);
            assertThat(csv(export, "Group A", true, "TESTER_NONKEEPER").lines()).hasSize(2);
            assertThat(csv(export, "Group C", false, "EVAL").lines()).hasSize(1);
        }
        mvc.perform(request("events", FROM, TO).param("accountType", "ADMIN").header("Authorization", token(admin)))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.error.code").value("VALIDATION_FAILED"));
    }

    @Test
    void evaluatesOnlyEvalAccountsIncludingParticipantsWithoutEventsAcrossNewYear() throws Exception {
        long meets = user("meets", "Beta", "EVAL");
        long partial = user("partial", "Beta", "EVAL");
        user("none", "Beta", "EVAL");
        user("other-group", "Other", "EVAL");
        long general = user("general", "Beta", "GENERAL");
        long withdrawn = user("withdrawn", "Beta", "EVAL");
        jdbc.update("UPDATE users SET status = 'WITHDRAWN' WHERE id = ?", withdrawn);
        LocalDate from = LocalDate.parse("2026-12-28");
        String to = "2027-01-10";
        var kst = ZoneId.of("Asia/Seoul");
        for (int day : List.of(0, 1, 6, 7, 8, 13)) {
            Instant at = from.plusDays(day).atStartOfDay(kst).toInstant();
            add(EventType.RECORD_CREATED_MANUAL, meets, at.toString(), "{\"duration_ms\":null}");
            add(EventType.TASK_COMPLETED, meets, at.plusSeconds(2).toString(), "{}");
            add(EventType.TASK_COMPLETED, general, at.toString(), "{}");
            if (day < 7) {
                add(EventType.TASK_COMPLETED, partial, at.toString(), "{}");
            }
        }
        add(EventType.TASK_COMPLETED, meets, from.atStartOfDay(kst).toInstant().minusSeconds(1).toString(), "{}");
        add(EventType.TASK_COMPLETED, meets, from.plusDays(14).atStartOfDay(kst).toInstant().toString(), "{}");
        var query = request("metrics", from.toString(), to).param("cohort", "Beta")
                .header("Authorization", token(admin));
        String completed = mvc.perform(query).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(completed.lines()).hasSize(5);
        assertThat(completed).contains(",Beta,,,,0,,3,3,true,0,EVAL", ",Beta,,,,0,,3,0,false,0,EVAL",
                ",Beta,,,,0,,0,0,false,0,EVAL", ",Beta,,,,0,,,,,0,GENERAL");

        org.mockito.Mockito.doReturn(Clock.fixed(Instant.parse("2027-01-10T14:59:59Z"), kst))
                .when(clock).withZone(kst);
        String ongoing = mvc.perform(query).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(ongoing).contains(",Beta,,,,0,,3,,,0,EVAL", ",Beta,,,,0,,0,,,0,EVAL")
                .doesNotContain(",true,", ",false,");
        org.mockito.Mockito.doReturn(Clock.fixed(Instant.parse("2027-01-10T15:00:00Z"), kst))
                .when(clock).withZone(kst);
        assertThat(mvc.perform(query).andExpect(status().isOk()).andReturn().getResponse().getContentAsString())
                .isEqualTo(completed);

        var shortQuery = request("metrics", from.toString(), "2027-01-03").param("accountType", "EVAL")
                .param("cohort", "Beta").header("Authorization", token(admin));
        String shortReport = mvc.perform(shortQuery).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertThat(shortReport.lines()).hasSize(4);
        assertThat(shortReport).contains(",Beta,,,,0,,3,,,0,EVAL", ",Beta,,,,0,,0,,,0,EVAL");
    }

    @Test
    void returnsJsonWithoutPartialCsvWhenQueryFailsAfterWritingManyRows() throws Exception {
        List<Path> previousExports = temporaryExports();
        Instant at = Instant.parse(START);
        Event row = new Event(UUID.randomUUID().toString(), "page_viewed", "CLIENT", null, null,
                null, null, "{}", at, at, null, null, null, false);
        doAnswer(invocation -> {
            Consumer<Event> writeRow = invocation.getArgument(1);
            for (int i = 0; i < 500; i++) {
                writeRow.accept(row);
            }
            throw new IllegalStateException("simulated database cursor failure");
        }).when(exportRepository).events(any(), any());

        var response = mvc.perform(request("events", FROM, TO).accept("text/csv")
                        .header("Authorization", token(admin)))
                .andExpect(status().isInternalServerError())
                .andExpect(header().doesNotExist("Content-Disposition"))
                .andExpect(jsonPath("$.error.code").value("INTERNAL_SERVER_ERROR"))
                .andReturn().getResponse();
        assertThat(response.getContentAsString()).doesNotContain("page_viewed", ExportService.EVENTS_HEADER);
        assertThat(temporaryExports()).isSubsetOf(previousExports);
    }

    private static List<Path> temporaryExports() throws IOException {
        try (var files = Files.list(Path.of(System.getProperty("java.io.tmpdir")))) {
            return files.filter(path -> path.getFileName().toString().startsWith("pabom-export-")).toList();
        }
    }

    @Test
    void returnsHeaderOnlyAndDocumentsCsvAndErrors() throws Exception {
        assertThat(csv("metrics", null, false)).isEqualTo("\ufeff" + ExportService.METRICS_HEADER + "\r\n");
        assertThat(csv("events", null, false)).isEqualTo("\ufeff" + ExportService.EVENTS_HEADER + "\r\n");
        String operation = "$.paths['/api/v1/admin/exports/{type}'].get";
        mvc.perform(get("/v3/api-docs")).andExpect(status().isOk())
                .andExpect(jsonPath(operation + ".security[0].Authorization").isArray())
                .andExpect(jsonPath(operation + ".responses['200'].headers['Content-Disposition']").exists())
                .andExpect(jsonPath(operation + ".responses['200'].content['text/csv; charset=UTF-8'].examples.events.value").exists())
                .andExpect(jsonPath(operation + ".responses['200'].content['text/csv; charset=UTF-8'].examples.metrics.value").exists())
                .andExpect(jsonPath(operation + ".responses['400'].content['application/json'].examples.EXPORT_TYPE_INVALID.value.error.code")
                        .value("EXPORT_TYPE_INVALID"))
                .andExpect(jsonPath(operation + ".responses['422']").exists());
    }

    @Test
    void escapesCsvAndSpreadsheetFormulas() {
        var buffer = new StringWriter();
        new CsvWriter(buffer).row("a,b", "a\"b", "a\nb", "  =1+1", "\tordinary", null);
        assertThat(buffer.toString()).isEqualTo("\"a,b\",\"a\"\"b\",\"a\nb\",'  =1+1,'\tordinary,\r\n");
    }

    private long user(String providerId, String cohort) {
        return user(providerId, cohort, "GENERAL");
    }

    private long user(String providerId, String cohort, String accountType) {
        long id = users.saveAndFlush(User.pending(OAuthProvider.GOOGLE, providerId,
                "nickname-fixture", Instant.now())).getId();
        jdbc.update("UPDATE users SET test_cohort = ?, account_type = ? WHERE id = ?", cohort, accountType, id);
        return id;
    }

    private void add(EventType type, Long userId, String time, String props) throws Exception {
        Instant at = Instant.parse(time);
        var json = mapper.readTree(props);
        LoginEvent event = type.source() == EventSource.CLIENT
                ? LoginEvent.client(type, UUID.randomUUID(), userId, at, at.plusSeconds(1),
                        UUID.randomUUID(), UUID.randomUUID(), "SCR-H01", null, json)
                : LoginEvent.server(type, userId, at, at.plusSeconds(1), json);
        events.saveAndFlush(event);
    }

    private String csv(String type, String cohort, boolean includeExcluded) throws Exception {
        return csv(type, cohort, includeExcluded, null);
    }

    private String csv(String type, String cohort, boolean includeExcluded, String accountType) throws Exception {
        var request = request(type, FROM, TO).param("includeExcluded", Boolean.toString(includeExcluded));
        if (accountType != null) {
            request.param("accountType", accountType);
        }
        if (cohort != null) {
            request.param("cohort", cohort);
        }
        return mvc.perform(request.header("Authorization", token(admin))).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
    }

    private ResultActions checked(String type, String from, String to) throws Exception {
        return mvc.perform(request(type, from, to).header("Authorization", token(admin)));
    }

    private MockHttpServletRequestBuilder request(String type, String from, String to) {
        return get(PATH + type).param("from", from).param("to", to);
    }

    private String token(long userId) {
        return "Bearer " + tokens.issueAccessToken(userId, Instant.now()).value();
    }
}
