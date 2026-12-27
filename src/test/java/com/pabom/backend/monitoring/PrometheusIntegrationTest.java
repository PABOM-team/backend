package com.pabom.backend.monitoring;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.verify;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.pabom.backend.auth.application.port.ServiceTokenPort;
import com.pabom.backend.careguideline.application.service.PetRoutineQueryService;
import com.pabom.backend.file.application.port.FileStoragePort;
import com.pabom.backend.global.error.BusinessException;
import com.pabom.backend.notification.application.port.PushSenderPort;
import com.pabom.backend.pet.domain.error.PetErrorCode;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Set;
import org.apache.coyote.AbstractProtocol;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.context.config.ConfigDataEnvironmentPostProcessor;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalManagementPort;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.web.embedded.tomcat.TomcatWebServer;
import org.springframework.boot.web.servlet.context.ServletWebServerInitializedEvent;
import org.springframework.context.ApplicationListener;
import org.springframework.context.annotation.Bean;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "management.server.port=0",
        "spring.datasource.url=jdbc:h2:mem:pabom-metrics-test;MODE=MySQL;DB_CLOSE_DELAY=-1;DB_CLOSE_ON_EXIT=FALSE"
})
@ActiveProfiles({"dev", "test"})
class PrometheusIntegrationTest {

    private static final String PROMETHEUS = "/actuator/prometheus";
    private static final String HEALTH = "/api/v1/health";
    private static final String PET_ROUTINE_TEMPLATE = "/api/v1/pets/{petId}/routines";
    private static final Set<String> HTTP_BUCKETS = Set.of(
            "0.01", "0.025", "0.05", "0.1", "0.25", "0.5", "1.0", "2.0", "5.0", "10.0", "30.0", "+Inf"
    );

    @LocalServerPort
    int apiPort;

    @LocalManagementPort
    int managementPort;

    @Autowired
    ObjectMapper objectMapper;

    @Autowired
    ServiceTokenPort tokenPort;

    @Autowired
    ManagementConnector managementConnector;

    @MockitoBean
    PetRoutineQueryService routineQueryService;

    @MockitoBean
    FileStoragePort fileStorage;

    @MockitoBean
    PushSenderPort pushSender;

    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();

    @ParameterizedTest
    @CsvSource({"dev, 9080", "prod, 9081"})
    void loadsLoopbackDefaultsAndManagementPortOverrides(String profile, int defaultPort) {
        MockEnvironment environment = new MockEnvironment().withProperty("spring.profiles.active", profile);
        ConfigDataEnvironmentPostProcessor.applyTo(environment);

        assertThat(environment.getProperty("management.server.port", Integer.class)).isEqualTo(defaultPort);
        assertThat(environment.getProperty("management.server.address")).isEqualTo("127.0.0.1");
        assertThat(environment.getProperty("management.endpoints.web.exposure.include"))
                .isEqualTo("health,info,prometheus");
        environment.setProperty("MANAGEMENT_SERVER_PORT", "19080");
        assertThat(environment.getProperty("management.server.port", Integer.class)).isEqualTo(19080);
    }

    @Test
    void rejectsUnsupportedGetRequestsOnApiConnectorWithMappedMethods() throws Exception {
        Map<String, String> methods = Map.of(
                "/api/v1/auth/refresh", "POST",
                "/api/v1/auth/google/token", "POST",
                "/api/v1/push-tokens", "PUT",
                "/api/v1/events", "POST"
        );
        for (var entry : methods.entrySet()) {
            var response = get(apiPort, entry.getKey());
            assertApiError(response, 405, "METHOD_NOT_ALLOWED");
            assertThat(response.headers().firstValue("Allow")).contains(entry.getValue());
        }
        assertHealth(get(apiPort, HEALTH));
    }

    @Test
    void exposesOnlyAllowedActuatorEndpointsOnTheLoopbackManagementConnector() throws Exception {
        assertThat(managementPort).isNotEqualTo(apiPort);
        assertThat(managementConnector.protocol.getLocalPort()).isEqualTo(managementPort);
        assertThat(managementConnector.protocol.getAddress().getHostAddress()).isEqualTo("127.0.0.1");

        for (String path : Set.of(PROMETHEUS, "/actuator/health", "/actuator/info")) {
            assertApiError(get(apiPort, path), 404, "RESOURCE_NOT_FOUND");
        }
        assertApiError(send(request(apiPort, PROMETHEUS).header("X-Forwarded-For", "127.0.0.1")),
                404, "RESOURCE_NOT_FOUND");
        assertHealth(get(apiPort, HEALTH));
        assertHealth(get(managementPort, "/actuator/health"));
        assertThat(get(managementPort, "/actuator/info").statusCode()).isEqualTo(200);
        assertThat(get(managementPort, HEALTH).statusCode()).isEqualTo(404);

        for (String endpoint : Set.of("env", "configprops", "heapdump", "threaddump", "beans", "shutdown", "metrics")) {
            assertThat(get(managementPort, "/actuator/" + endpoint).statusCode())
                    .as("Actuator endpoint %s", endpoint).isEqualTo(404);
        }
    }

    @Test
    void scrapesBuiltInMetricsWithoutRequestIdentifiersAndPreservesApiSecurity() throws Exception {
        assertHealth(get(apiPort, HEALTH));

        long userId = 831995501L;
        long firstPetId = 831995502L;
        long secondPetId = 831995503L;
        String firstPet = "/api/v1/pets/" + firstPetId + "/routines";
        String secondPet = "/api/v1/pets/" + secondPetId + "/routines";
        String unknownOne = "/api/v1/absent-metrics-probe-one";
        String unknownTwo = "/api/v1/absent-metrics-probe-two";
        String query = "?email=metrics-probe%40example.test&nickname=metrics-probe-name";
        String token = tokenPort.issueAccessToken(userId, Instant.now()).value();
        String authorization = "Bearer " + token;

        assertApiError(get(apiPort, firstPet), 401, "INVALID_TOKEN");
        assertApiError(send(request(apiPort, firstPet).header("Authorization", "Bearer invalid-metrics-probe-token")),
                401, "INVALID_TOKEN");
        assertApiError(send(request(apiPort, "/api/v1/auth/refresh")
                .header("Origin", "https://metrics-probe-origin.example.test")
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString("{\"token\":\"metrics-probe-body-token\"}"))),
                403, "ORIGIN_NOT_ALLOWED");

        for (String path : Set.of(firstPet, secondPet)) {
            var response = send(request(apiPort, path + query).header("Authorization", authorization));
            assertThat(response.statusCode()).isEqualTo(200);
            JsonNode body = objectMapper.readTree(response.body());
            assertThat(body.path("resultType").asText()).isEqualTo("SUCCESS");
            assertThat(body.at("/success/data").isArray()).isTrue();
        }
        verify(routineQueryService).get(userId, firstPetId);
        verify(routineQueryService).get(userId, secondPetId);

        given(routineQueryService.get(userId, 831995504L)).willThrow(new BusinessException(PetErrorCode.PET_NOT_FOUND));
        assertApiError(send(request(apiPort, "/api/v1/pets/831995504/routines")
                .header("Authorization", authorization)), 404, "PET_NOT_FOUND");
        given(routineQueryService.get(userId, 831995505L)).willThrow(new IllegalStateException("metrics-probe-exception"));
        assertApiError(send(request(apiPort, "/api/v1/pets/831995505/routines")
                .header("Authorization", authorization)), 500, "INTERNAL_SERVER_ERROR");
        assertApiError(get(apiPort, unknownOne + query), 404, "RESOURCE_NOT_FOUND");
        assertApiError(get(apiPort, unknownTwo), 404, "RESOURCE_NOT_FOUND");

        var scrape = send(request(managementPort, PROMETHEUS).header("Accept", "text/plain;version=0.0.4"));
        assertThat(scrape.statusCode()).isEqualTo(200);
        assertThat(scrape.headers().firstValue("Content-Type").orElseThrow()).startsWith("text/plain;version=0.0.4");
        assertThat(scrape.body()).contains(
                "jvm_memory_used_bytes{", "jvm_memory_max_bytes{", "jvm_threads_live_threads ",
                "jvm_gc_memory_allocated_bytes_total ", "process_cpu_usage ", "process_uptime_seconds ",
                "process_start_time_seconds ", "application_started_time_seconds{",
                "hikaricp_connections_active{", "hikaricp_connections_idle{", "hikaricp_connections_pending{",
                "hikaricp_connections_max{", "hikaricp_connections_timeout_total{",
                "# TYPE http_server_requests_seconds histogram"
        ).doesNotContain(
                firstPet, secondPet, unknownOne, unknownTwo, Long.toString(userId), token,
                "831995504", "831995505", "metrics-probe%40example.test", "metrics-probe@example.test",
                "metrics-probe-name", "invalid-metrics-probe-token", "metrics-probe-origin.example.test",
                "metrics-probe-body-token", "metrics-probe-exception", "hikaricp_connections_acquire_seconds_bucket"
        );

        var samples = scrape.body().lines().filter(line -> line.startsWith("http_server_requests_seconds_")).toList();
        assertThat(samples).anySatisfy(line -> assertThat(line)
                .startsWith("http_server_requests_seconds_count{").contains("method=\"GET\"", "status=\"200\"",
                        "uri=\"" + PET_ROUTINE_TEMPLATE + "\"").endsWith(" 2"));
        assertThat(samples).anySatisfy(line -> assertThat(line)
                .startsWith("http_server_requests_seconds_sum{").contains("uri=\"" + HEALTH + "\""));
        assertThat(samples).anySatisfy(line -> assertThat(line)
                .startsWith("http_server_requests_seconds_count{").contains("method=\"GET\"", "status=\"500\"",
                        "uri=\"" + PET_ROUTINE_TEMPLATE + "\"").endsWith(" 1"));
        assertThat(samples.stream().filter(line -> line.startsWith("http_server_requests_seconds_bucket{")
                        && line.contains("status=\"200\"") && line.contains("uri=\"" + PET_ROUTINE_TEMPLATE + "\""))
                .map(line -> line.split("le=\"", 2)[1].split("\"", 2)[0]).toList())
                .containsExactlyInAnyOrderElementsOf(HTTP_BUCKETS);
        assertThat(samples.stream().filter(line -> line.startsWith("http_server_requests_seconds_count{")
                        && line.contains("status=\"404\"") && !line.contains("uri=\"" + PET_ROUTINE_TEMPLATE + "\"")))
                .hasSize(1);
    }

    private void assertHealth(HttpResponse<String> response) throws Exception {
        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(objectMapper.readTree(response.body())).isEqualTo(objectMapper.readTree("{\"status\":\"UP\"}"));
    }

    private void assertApiError(HttpResponse<String> response, int status, String code) throws Exception {
        assertThat(response.statusCode()).isEqualTo(status);
        assertThat(objectMapper.readTree(response.body()).at("/error/code").asText()).isEqualTo(code);
    }

    private HttpResponse<String> get(int port, String path) throws Exception {
        return send(request(port, path));
    }

    private HttpRequest.Builder request(int port, String path) {
        return HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path)).timeout(Duration.ofSeconds(5));
    }

    private HttpResponse<String> send(HttpRequest.Builder request) throws Exception {
        return http.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class ConnectorConfiguration {

        @Bean
        ManagementConnector managementConnector() {
            return new ManagementConnector();
        }
    }

    static class ManagementConnector implements ApplicationListener<ServletWebServerInitializedEvent> {

        private AbstractProtocol<?> protocol;

        @Override
        public void onApplicationEvent(ServletWebServerInitializedEvent event) {
            if ("management".equals(event.getApplicationContext().getServerNamespace())) {
                TomcatWebServer server = (TomcatWebServer) event.getWebServer();
                protocol = (AbstractProtocol<?>) server.getTomcat().getConnector().getProtocolHandler();
            }
        }
    }
}
