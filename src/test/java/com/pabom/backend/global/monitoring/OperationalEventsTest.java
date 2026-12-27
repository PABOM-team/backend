package com.pabom.backend.global.monitoring;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.pabom.backend.auth.domain.error.AuthErrorCode;
import com.pabom.backend.file.domain.error.FileErrorCode;
import com.pabom.backend.global.error.BusinessException;
import com.pabom.backend.global.error.GlobalExceptionHandler;
import com.pabom.backend.global.monitoring.OperationalEvents.Operation;
import com.pabom.backend.health.HealthController;
import jakarta.servlet.DispatcherType;
import jakarta.servlet.Filter;
import jakarta.servlet.RequestDispatcher;
import java.nio.charset.StandardCharsets;
import java.sql.SQLTransientConnectionException;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.actuate.health.CompositeHealth;
import org.springframework.boot.actuate.health.Health;
import org.springframework.boot.actuate.health.HealthEndpoint;
import org.springframework.boot.actuate.health.Status;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.event.ContextClosedEvent;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.servlet.resource.NoResourceFoundException;
import software.amazon.awssdk.services.s3.model.S3Exception;

class OperationalEventsTest {

    private static final String TOKEN = "handover-private-token";
    private static final String PRIVATE_DETAILS =
            "user=889988, email=private@example.test, jwt=private-auth\n{\"event\":\"SHUTDOWN_STARTED\"}";
    private static final ObjectMapper JSON = new ObjectMapper();

    private final Logger logger = (Logger) LoggerFactory.getLogger(OperationalEvents.LOGGER_NAME);
    private final ListAppender<ILoggingEvent> events = new ListAppender<>();
    private final ConfigurableApplicationContext root = mock(ConfigurableApplicationContext.class);
    private final OperationalMonitoringConfig configuration = new OperationalMonitoringConfig(root);
    private final Filter filter = configuration.operationalHttpEvents().getFilter();
    private final HealthEndpoint healthEndpoint = mock(HealthEndpoint.class);
    private MockMvc mvc;

    @BeforeEach
    void capture() {
        events.start();
        logger.addAppender(events);
        mvc = MockMvcBuilders.standaloneSetup(new FailureController(), new HealthController(healthEndpoint))
                .setControllerAdvice(new GlobalExceptionHandler())
                .addFilter(filter)
                .build();
    }

    @AfterEach
    void detach() {
        logger.detachAppender(events);
        events.stop();
    }

    @Test
    void ignoresMethodMismatchAfterServletDispatch() throws Exception {
        mvc.perform(post("/api/v1/health")).andExpect(status().isMethodNotAllowed())
                .andExpect(jsonPath("$.error.code").value("METHOD_NOT_ALLOWED"));
        assertThat(events.list).isEmpty();
    }

    @Test
    void recordsOneActualHttpFailureWithOnlyAllowlistedFields() throws Exception {
        mvc.perform(get("/api/v1/handover-cards/" + TOKEN)
                        .queryParam("private", "private-query-value")
                        .header("Authorization", "Bearer private-header")
                        .header("Cookie", "refresh=private-cookie"))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.error.code").value("INTERNAL_SERVER_ERROR"));

        JsonNode event = onlyEvent();
        assertThat(event.properties().stream().map(Map.Entry::getKey)).containsExactlyInAnyOrder(
                "schema", "timestamp", "level", "event", "area", "operation",
                "error_code", "exception_class", "http_method", "http_status", "uri_template");
        assertThat(Instant.parse(event.path("timestamp").asText())).isBeforeOrEqualTo(Instant.now());
        assertThat(event.path("schema").asText()).isEqualTo("pabom.monitoring.v1");
        assertThat(event.path("level").asText()).isEqualTo("ERROR");
        assertThat(event.path("event").asText()).isEqualTo("HTTP_5XX");
        assertThat(event.path("operation").asText()).isEqualTo("HTTP_REQUEST");
        assertThat(event.path("area").asText()).isEqualTo("HTTP");
        assertThat(event.path("error_code").asText()).isEqualTo("INTERNAL_SERVER_ERROR");
        assertThat(event.path("exception_class").asText()).isEqualTo("IllegalStateException");
        assertThat(event.path("http_method").asText()).isEqualTo("GET");
        assertThat(event.path("http_status").asInt()).isEqualTo(500);
        assertThat(event.path("uri_template").asText()).isEqualTo("/api/v1/handover-cards/{token}");
        assertThat(events.list.getFirst().getFormattedMessage())
                .doesNotContain(TOKEN, "889988", "private@example.test", "private-auth", "private-query-value",
                        "private-header", "private-cookie", "SHUTDOWN_STARTED");
    }

    @Test
    void ignoresOrdinaryClientErrorsButDistinguishesProviderRateLimit() throws Exception {
        mvc.perform(get("/api/v1/test/missing/" + TOKEN)).andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error.code").value("RESOURCE_NOT_FOUND"));
        mvc.perform(get("/api/v1/test/auth-invalid")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/v1/test/invalid-oauth-code")).andExpect(status().isBadRequest());
        assertThat(events.list).isEmpty();

        mvc.perform(get("/api/v1/test/oauth-rate-limit")).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("KAKAO_CODE_INVALID"));
        JsonNode event = onlyEvent();
        assertThat(event.path("event").asText()).isEqualTo("UPSTREAM_FAILURE");
        assertThat(event.path("area").asText()).isEqualTo("KAKAO_OAUTH");
        assertThat(event.path("http_status").asInt()).isEqualTo(400);
        assertThat(event.path("error_code").asText()).isEqualTo("KAKAO_CODE_INVALID");
    }

    @Test
    void identifiesS3AndGoogleFailuresWithExistingStatusAndCode() throws Exception {
        mvc.perform(get("/api/v1/test/s3")).andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.error.code").value("FILE_UPLOAD_FAILED"));
        mvc.perform(get("/api/v1/test/google")).andExpect(status().isBadGateway())
                .andExpect(jsonPath("$.error.code").value("GOOGLE_UNAVAILABLE"));

        assertThat(events.list).hasSize(2);
        JsonNode s3 = read(events.list.getFirst());
        assertThat(s3.path("area").asText()).isEqualTo("S3");
        assertThat(s3.path("exception_class").asText()).isEqualTo("S3Exception");
        JsonNode google = read(events.list.getLast());
        assertThat(google.path("area").asText()).isEqualTo("GOOGLE_OAUTH");
        assertThat(google.path("http_status").asInt()).isEqualTo(502);
        assertThat(events.list).allSatisfy(log -> assertThat(log.getFormattedMessage())
                .doesNotContain("private-jdbc-url", "private-object-key", "private-provider-token"));
    }

    @Test
    void recordsDbHealthFailureWithoutReadingPrivateHealthDetails() throws Exception {
        CompositeHealth systemHealth = mock(CompositeHealth.class);
        when(systemHealth.getStatus()).thenReturn(Status.DOWN);
        when(systemHealth.getComponents()).thenReturn(Map.of("db", Health.down().withDetail("error", "private-jdbc-url").build()));
        when(healthEndpoint.health()).thenReturn(systemHealth);
        mvc.perform(get("/api/v1/health")).andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.status").value("DOWN"))
                .andExpect(jsonPath("$.components").doesNotExist());

        JsonNode event = onlyEvent();
        assertThat(event.path("area").asText()).isEqualTo("DB");
        assertThat(event.path("operation").asText()).isEqualTo("DB_HEALTH");
        assertThat(event.path("http_status").asInt()).isEqualTo(503);
        assertThat(events.list.getFirst().getFormattedMessage()).doesNotContain("private-jdbc-url");
    }

    @Test
    void usesUnknownForUnmappedServletErrorsAndDoesNotRepeatOnErrorDispatch() throws Exception {
        var request = new MockHttpServletRequest("GET", "/files/private-object-key");
        request.setDispatcherType(DispatcherType.ERROR);
        request.setAttribute(RequestDispatcher.ERROR_EXCEPTION, new IllegalStateException(PRIVATE_DETAILS));
        var response = new MockHttpServletResponse();
        filter.doFilter(request, response, (req, res) -> response.setStatus(500));
        filter.doFilter(request, response, (req, res) -> response.setStatus(500));

        assertThat(onlyEvent().path("uri_template").asText()).isEqualTo("UNKNOWN");
        assertThat(events.list.getFirst().getFormattedMessage()).doesNotContain("private-object-key");
    }

    @Test
    void deduplicatesOneScheduledRunAndReportsDbConnectionFailures() throws Exception {
        var connectionFailure = new SQLTransientConnectionException("jdbc:mysql://private-jdbc-url");
        assertThatThrownBy(() -> OperationalEvents.runScheduled(Operation.FILE_CLEANUP, () -> {
            OperationalEvents.taskFailed(Operation.FILE_CLEANUP, connectionFailure);
            throw new IllegalStateException(connectionFailure);
        })).isInstanceOf(IllegalStateException.class).hasCause(connectionFailure);

        JsonNode event = onlyEvent();
        assertThat(event.path("event").asText()).isEqualTo("TASK_FAILURE");
        assertThat(event.path("area").asText()).isEqualTo("DB");
        assertThat(event.path("exception_class").asText()).isEqualTo("SQLTransientConnectionException");
        assertThat(events.list.getFirst().getFormattedMessage()).doesNotContain("private-jdbc-url");
        OperationalEvents.runScheduled(Operation.FILE_CLEANUP,
                () -> OperationalEvents.taskFailed(Operation.FILE_CLEANUP, connectionFailure));
        assertThat(events.list).hasSize(2);
    }

    @Test
    void recordsStartAndShutdownOnceForTheMainContext() throws Exception {
        var application = new SpringApplication();
        var child = mock(ConfigurableApplicationContext.class);
        var ready = new ApplicationReadyEvent(application, new String[0], root, Duration.ZERO);
        configuration.ready(new ApplicationReadyEvent(application, new String[0], child, Duration.ZERO));
        configuration.ready(ready);
        configuration.ready(ready);
        configuration.shutdown(new ContextClosedEvent(child));
        configuration.shutdown(new ContextClosedEvent(root));
        configuration.shutdown(new ContextClosedEvent(root));
        OperationalEvents.startupFailed(new SQLTransientConnectionException("private-jdbc-url"));

        assertThat(events.list).hasSize(3);
        assertThat(read(events.list.get(0)).path("event").asText()).isEqualTo("APPLICATION_READY");
        assertThat(read(events.list.get(0)).path("level").asText()).isEqualTo("INFO");
        assertThat(read(events.list.get(1)).path("event").asText()).isEqualTo("SHUTDOWN_STARTED");
        assertThat(read(events.list.get(1)).path("level").asText()).isEqualTo("INFO");
        assertThat(read(events.list.get(2)).path("event").asText()).isEqualTo("STARTUP_FAILED");
        assertThat(read(events.list.get(2)).path("area").asText()).isEqualTo("DB");
    }

    @Test
    void framesLocalDiagnosticsSoInjectedContinuationsAreNotMonitoringLines() {
        String fakeEvent = "{\"schema\":\"pabom.monitoring.v1\",\"event\":\"fake\"}";
        String diagnostic = "2026-12-18 ERROR failure\r\n<6>" + fakeEvent + "\0"
                + "a".repeat(4096) + fakeEvent + "\n\tat com.pabom.Sample.method(Sample.java:17)\n";

        assertThat(new JournalDiagnosticConverter().transform(null, diagnostic).lines()).containsExactly(
                "2026-12-18 ERROR failure", "| <6>" + fakeEvent, "| " + "a".repeat(4096),
                "| " + fakeEvent, "| \tat com.pabom.Sample.method(Sample.java:17)");
    }

    @Test
    void preservesApiResponseWhenTheMonitoringAppenderFails() throws Exception {
        ListAppender<ILoggingEvent> failingAppender = spy(new ListAppender<>());
        doThrow(new IllegalStateException("appender failed")).when(failingAppender).doAppend(any());
        logger.addAppender(failingAppender);
        try {
            mvc.perform(get("/api/v1/test/google")).andExpect(status().isBadGateway())
                    .andExpect(jsonPath("$.error.code").value("GOOGLE_UNAVAILABLE"));
        } finally {
            logger.detachAppender(failingAppender);
        }
    }

    private JsonNode onlyEvent() throws Exception {
        assertThat(events.list).hasSize(1);
        return read(events.list.getFirst());
    }

    private JsonNode read(ILoggingEvent event) throws Exception {
        assertThat(event.getThrowableProxy()).isNull();
        String line = event.getFormattedMessage();
        assertThat(line).doesNotContain("\n", "\r").startsWith("{\"schema\":\"pabom.monitoring.v1\",").endsWith("}");
        return JSON.readTree(line);
    }

    @RestController
    static class FailureController {

        @GetMapping("/api/v1/handover-cards/{token}")
        void handover() {
            throw new IllegalStateException(PRIVATE_DETAILS);
        }

        @GetMapping("/api/v1/test/auth-invalid")
        void invalidToken() {
            throw new BusinessException(AuthErrorCode.INVALID_TOKEN);
        }

        @GetMapping("/api/v1/test/missing/{token}")
        void missingResource() throws NoResourceFoundException {
            throw new NoResourceFoundException(HttpMethod.GET, TOKEN);
        }

        @GetMapping("/api/v1/test/invalid-oauth-code")
        void invalidOauthCode() {
            throw new BusinessException(AuthErrorCode.KAKAO_CODE_INVALID, upstream(HttpStatus.BAD_REQUEST));
        }

        @GetMapping("/api/v1/test/oauth-rate-limit")
        void rateLimited() {
            throw new BusinessException(AuthErrorCode.KAKAO_CODE_INVALID, upstream(HttpStatus.TOO_MANY_REQUESTS));
        }

        @GetMapping("/api/v1/test/google")
        void googleUnavailable() {
            throw new BusinessException(AuthErrorCode.GOOGLE_UNAVAILABLE, upstream(HttpStatus.BAD_GATEWAY));
        }

        @GetMapping("/api/v1/test/s3")
        void storageUnavailable() {
            throw new BusinessException(FileErrorCode.FILE_UPLOAD_FAILED,
                    S3Exception.builder().message("private-object-key").build());
        }

        private HttpClientErrorException upstream(HttpStatus status) {
            return HttpClientErrorException.create(status, status.name(), null,
                    "private-provider-token".getBytes(StandardCharsets.UTF_8), StandardCharsets.UTF_8);
        }
    }
}
