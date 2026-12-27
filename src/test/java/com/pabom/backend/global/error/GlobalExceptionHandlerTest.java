package com.pabom.backend.global.error;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.jayway.jsonpath.JsonPath;
import com.pabom.backend.auth.application.port.ServiceTokenPort;
import com.pabom.backend.auth.infrastructure.config.AuthWebProperties;
import com.pabom.backend.config.SecurityConfig;
import com.pabom.backend.health.HealthController;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.actuate.health.Health;
import org.springframework.boot.actuate.health.HealthEndpoint;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.servlet.resource.NoResourceFoundException;
import org.springframework.web.servlet.resource.ResourceHttpRequestHandler;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.nullValue;
import static org.mockito.BDDMockito.given;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.handler;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(HealthController.class)
@Import({SecurityConfig.class, GlobalExceptionHandlerTest.FailingController.class})
@EnableConfigurationProperties(AuthWebProperties.class)
@ActiveProfiles("test")
class GlobalExceptionHandlerTest {

    private static final String INTERNAL_FAILURE_PATH = "/test-internal-error";
    private static final String HANDOVER_FAILURE_PATH = "/api/v1/handover-cards/test-private-code";

    @Autowired
    private MockMvc mvc;

    @MockitoBean
    private HealthEndpoint healthEndpoint;

    @MockitoBean
    private ServiceTokenPort serviceTokenPort;

    private final Logger logger = (Logger) LoggerFactory.getLogger(GlobalExceptionHandler.class);
    private final ListAppender<ILoggingEvent> logs = new ListAppender<>();

    @BeforeEach
    void captureExceptionHandlerLogs() {
        logs.start();
        logger.addAppender(logs);
    }

    @AfterEach
    void detachLogAppender() {
        logger.detachAppender(logs);
        logs.stop();
    }

    @Test
    void returnsMethodNotAllowedWithAllowHeaderWithoutLogging() throws Exception {
        var result = mvc.perform(post("/api/v1/health"))
                .andExpect(status().isMethodNotAllowed())
                .andExpect(header().string("Allow", "GET"))
                .andExpect(jsonPath("$.resultType").value("FAIL"))
                .andExpect(jsonPath("$.success").value(nullValue()))
                .andExpect(jsonPath("$.error.code").value("METHOD_NOT_ALLOWED"))
                .andExpect(jsonPath("$.error.message").value("지원하지 않는 HTTP 메서드입니다."))
                .andExpect(jsonPath("$.error.details").value(nullValue()))
                .andExpect(jsonPath("$.meta.path").value("/api/v1/health"))
                .andExpect(jsonPath("$.meta.timestamp").isString())
                .andReturn();

        assertThat(result.getResolvedException()).isInstanceOf(HttpRequestMethodNotSupportedException.class);
        assertThat(logs.list).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "/nonexistent-monitoring-check",
            "/api/v1/nonexistent-monitoring-check",
            "/.env.vault",
            "/node_modules/",
            "/robots.txt"
    })
    void returnsCommonNotFoundResponseWithoutLogging(String path) throws Exception {
        LocalDateTime beforeRequest = LocalDateTime.now(ZoneOffset.UTC);

        var result = mvc.perform(get(path + "?probe=test-query"))
                .andExpect(handler().handlerType(ResourceHttpRequestHandler.class))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.resultType").value("FAIL"))
                .andExpect(jsonPath("$.success").value(nullValue()))
                .andExpect(jsonPath("$.error.code").value("RESOURCE_NOT_FOUND"))
                .andExpect(jsonPath("$.error.message").value("요청한 리소스를 찾을 수 없습니다."))
                .andExpect(jsonPath("$.error.details").value(nullValue()))
                .andExpect(jsonPath("$.meta.path").value(path))
                .andReturn();

        assertThat(result.getResolvedException()).isInstanceOf(NoResourceFoundException.class);
        String timestamp = JsonPath.read(result.getResponse().getContentAsString(), "$.meta.timestamp");
        assertThat(LocalDateTime.parse(timestamp)).isBetween(beforeRequest, LocalDateTime.now(ZoneOffset.UTC));
        assertThat(logs.list).isEmpty();
    }

    @Test
    void logsUnexpectedExceptionWithStackTrace() throws Exception {
        mvc.perform(get(INTERNAL_FAILURE_PATH))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.error.code").value("INTERNAL_SERVER_ERROR"));

        assertThat(logs.list).singleElement().satisfies(event -> {
            assertThat(event.getLevel()).isEqualTo(Level.ERROR);
            assertThat(event.getThrowableProxy().getClassName()).isEqualTo(IllegalStateException.class.getName());
            assertThat(event.getThrowableProxy().getStackTraceElementProxyArray()).isNotEmpty();
        });
    }

    @Test
    void logsUnexpectedHandoverExceptionWithoutSensitiveDetails() throws Exception {
        mvc.perform(get(HANDOVER_FAILURE_PATH))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.error.code").value("INTERNAL_SERVER_ERROR"));

        assertThat(logs.list).singleElement().satisfies(event -> {
            assertThat(event.getLevel()).isEqualTo(Level.ERROR);
            assertThat(event.getFormattedMessage()).isEqualTo(
                    "Unhandled handover exception. uri=/api/v1/handover-cards type=IllegalStateException");
            assertThat(event.getThrowableProxy()).isNull();
        });
    }

    @Test
    void returnsPayloadTooLargeForMultipartSizeException() throws Exception {
        mvc.perform(get("/test-upload-size-error"))
                .andExpect(status().isPayloadTooLarge())
                .andExpect(jsonPath("$.error.code").value("FILE_TOO_LARGE"));
    }

    @Test
    void returnsOkForHealthCheck() throws Exception {
        given(healthEndpoint.health()).willReturn(Health.up().build());

        mvc.perform(get("/api/v1/health"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UP"));
    }

    @RestController
    static class FailingController {

        @GetMapping({INTERNAL_FAILURE_PATH, HANDOVER_FAILURE_PATH})
        void fail() {
            throw new IllegalStateException("private exception detail");
        }

        @GetMapping("/test-upload-size-error")
        void failUpload() {
            throw new MaxUploadSizeExceededException(1024);
        }
    }
}
