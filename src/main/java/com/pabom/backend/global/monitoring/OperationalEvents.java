package com.pabom.backend.global.monitoring;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonPropertyOrder;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.json.JsonMapper;
import com.pabom.backend.auth.domain.error.AuthErrorCode;
import com.pabom.backend.file.domain.error.FileErrorCode;
import com.pabom.backend.global.error.BaseErrorCode;
import com.pabom.backend.global.error.BusinessException;
import com.pabom.backend.notification.domain.error.NotificationErrorCode;
import com.pabom.backend.notification.infrastructure.expo.ExpoPushClient.InvalidResponseException;
import jakarta.servlet.DispatcherType;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.sql.SQLException;
import java.sql.SQLNonTransientConnectionException;
import java.sql.SQLRecoverableException;
import java.sql.SQLTransientConnectionException;
import java.time.Instant;
import java.util.HashSet;
import java.util.Set;
import org.hibernate.exception.JDBCConnectionException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.web.client.RestClientResponseException;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerMapping;
import software.amazon.awssdk.core.exception.SdkException;

public final class OperationalEvents {

    public static final String LOGGER_NAME = "pabom.monitoring";
    static final String HTTP_FAILURE = OperationalEvents.class.getName() + ".HTTP_FAILURE";

    private static final Logger LOGGER = LoggerFactory.getLogger(LOGGER_NAME);
    private static final ObjectMapper JSON = JsonMapper.builder()
            .propertyNamingStrategy(PropertyNamingStrategies.SNAKE_CASE)
            .build();
    private static final ThreadLocal<Set<JobEvent>> JOB_EVENTS = new ThreadLocal<>();
    private static final String SCHEMA = "pabom.monitoring.v1";
    private static final Set<String> HTTP_METHODS =
            Set.of("GET", "HEAD", "POST", "PUT", "PATCH", "DELETE", "OPTIONS", "CONNECT", "TRACE");

    private OperationalEvents() {
    }

    public static void describeHttpFailure(HttpServletRequest request, BaseErrorCode code, Throwable failure) {
        if (code.getStatus().is5xxServerError() || isUpstreamClientError(code, failure)) {
            request.setAttribute(HTTP_FAILURE, new HttpFailure(code, failure, null, Operation.HTTP_REQUEST));
        }
    }

    public static void describeDbHealthFailure(HttpServletRequest request) {
        request.setAttribute(HTTP_FAILURE, new HttpFailure(null, null, Area.DB, Operation.DB_HEALTH));
    }

    static boolean httpCompleted(HttpServletRequest request, int status, Throwable dispatchFailure) {
        try {
            HttpFailure failure = (HttpFailure) request.getAttribute(HTTP_FAILURE);
            boolean serverError = status >= 500 && status < 600;
            if (!serverError && (status < 400 || status >= 500 || failure == null
                    || !isUpstreamClientError(failure.code(), failure.cause()))) {
                return false;
            }
            if (failure == null) {
                failure = new HttpFailure(null, dispatchFailure, null, Operation.HTTP_REQUEST);
            }
            Area area = failure.area() == null
                    ? areaOf(failure.code(), failure.cause(), Area.HTTP) : failure.area();
            write(serverError ? EventType.HTTP_5XX : EventType.UPSTREAM_FAILURE,
                    area, failure.operation(), failure.code(), failure.cause(), request, status);
            return true;
        } catch (RuntimeException ignored) {
            // Observability must not affect servlet responses.
            return false;
        }
    }

    public static void runScheduled(Operation operation, Runnable task) {
        JOB_EVENTS.set(new HashSet<>());
        try {
            task.run();
        } catch (RuntimeException | Error failure) {
            taskFailed(operation, failure);
            throw failure;
        } finally {
            JOB_EVENTS.remove();
        }
    }

    public static void taskFailed(Operation operation, Throwable failure) {
        BaseErrorCode code = failure instanceof BusinessException business ? business.errorCode() : null;
        if (code == null || code.getStatus().is5xxServerError() || isUpstreamClientError(code, failure)) {
            write(EventType.TASK_FAILURE, areaOf(code, failure, Area.SCHEDULER), operation, code, failure, null, null);
        }
    }

    public static void dependencyFailed(Area area, Operation operation, Throwable failure) {
        write(EventType.UPSTREAM_FAILURE, area, operation, null, failure, null, null);
    }

    public static void retriesExhausted(Area area, Operation operation, Throwable failure) {
        write(EventType.RETRIES_EXHAUSTED, area, operation, null, failure, null, null);
    }

    public static void startupFailed(Throwable failure) {
        write(EventType.STARTUP_FAILED, areaOf(null, failure, Area.APPLICATION),
                Operation.STARTUP, null, failure, null, null);
    }

    static void applicationReady() {
        write(EventType.APPLICATION_READY, Area.APPLICATION, Operation.STARTUP, null, null, null, null);
    }

    static void shutdownStarted() {
        write(EventType.SHUTDOWN_STARTED, Area.APPLICATION, Operation.SHUTDOWN, null, null, null, null);
    }

    private static void write(EventType type, Area area, Operation operation, BaseErrorCode code,
            Throwable failure, HttpServletRequest request, Integer status) {
        try {
            boolean info = type == EventType.APPLICATION_READY || type == EventType.SHUTDOWN_STARTED;
            if (info ? !LOGGER.isInfoEnabled() : !LOGGER.isErrorEnabled()) {
                return;
            }
            Set<JobEvent> jobEvents = request == null ? JOB_EVENTS.get() : null;
            if (jobEvents != null && !jobEvents.add(new JobEvent(type, area, operation))) {
                return;
            }
            Event event = new Event(SCHEMA, Instant.now().toString(), info ? "INFO" : "ERROR", type, area,
                    operation, code == null ? null : code.getCode(), exceptionClass(failure),
                    request == null ? null : httpMethod(request), status, request == null ? null : uriTemplate(request));
            String line = JSON.writeValueAsString(event);
            if (info) {
                LOGGER.info(line);
            } else {
                LOGGER.error(line);
            }
        } catch (Exception ignored) {
            // A failed serialization or appender never replaces the original behavior.
        }
    }

    private static String httpMethod(HttpServletRequest request) {
        String method = request.getMethod();
        return method != null && HTTP_METHODS.contains(method) ? method : "UNKNOWN";
    }

    private static String uriTemplate(HttpServletRequest request) {
        if (request.getDispatcherType() != DispatcherType.ERROR
                && request.getAttribute(HandlerMapping.BEST_MATCHING_HANDLER_ATTRIBUTE) instanceof HandlerMethod
                && request.getAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE) instanceof String pattern
                && pattern.length() <= 256 && pattern.matches("/[a-zA-Z0-9_./{}*-]*")) {
            return pattern;
        }
        return "UNKNOWN";
    }

    private static String exceptionClass(Throwable failure) {
        if (failure == null) {
            return null;
        }
        Throwable reported = failure instanceof BusinessException && failure.getCause() != null
                ? failure.getCause() : failure;
        String name = reported.getClass().getSimpleName();
        return name.matches("[a-zA-Z0-9_$]{1,120}") ? name : "UNKNOWN";
    }

    private static Area areaOf(BaseErrorCode code, Throwable failure, Area fallback) {
        if (code == AuthErrorCode.KAKAO_UNAVAILABLE || code == AuthErrorCode.KAKAO_CODE_INVALID
                || (code == AuthErrorCode.INVALID_SOCIAL_TOKEN && isUpstreamClientError(code, failure))) {
            return Area.KAKAO_OAUTH;
        }
        if (code == AuthErrorCode.GOOGLE_UNAVAILABLE || code == AuthErrorCode.GOOGLE_CODE_INVALID) {
            return Area.GOOGLE_OAUTH;
        }
        if (code == FileErrorCode.FILE_UPLOAD_FAILED && failure != null && !(failure.getCause() instanceof IOException)) {
            return Area.S3;
        }
        if (code == NotificationErrorCode.PUSH_NOT_CONFIGURED) {
            return Area.EXPO;
        }
        for (int depth = 0; failure != null && depth < 16; depth++, failure = failure.getCause()) {
            if (isDbConnectionFailure(failure)) {
                return Area.DB;
            }
            if (failure instanceof SdkException) {
                return Area.S3;
            }
            if (failure instanceof InvalidResponseException) {
                return Area.EXPO;
            }
        }
        return fallback;
    }

    private static boolean isDbConnectionFailure(Throwable failure) {
        return failure instanceof DataAccessResourceFailureException
                || failure instanceof JDBCConnectionException
                || failure instanceof SQLTransientConnectionException
                || failure instanceof SQLNonTransientConnectionException
                || failure instanceof SQLRecoverableException
                || (failure instanceof SQLException sql && sql.getSQLState() != null && sql.getSQLState().startsWith("08"));
    }

    private static boolean isUpstreamClientError(BaseErrorCode code, Throwable failure) {
        boolean exchange = code == AuthErrorCode.KAKAO_CODE_INVALID || code == AuthErrorCode.GOOGLE_CODE_INVALID;
        if ((exchange || code == AuthErrorCode.INVALID_SOCIAL_TOKEN)
                && failure != null && failure.getCause() instanceof RestClientResponseException upstream) {
            int status = upstream.getStatusCode().value();
            return status == 429 || (exchange && (status == 401 || status == 403));
        }
        return false;
    }

    public enum Area { APPLICATION, HTTP, DB, S3, KAKAO_OAUTH, GOOGLE_OAUTH, EXPO, SCHEDULER }

    public enum Operation {
        STARTUP, SHUTDOWN, HTTP_REQUEST, DB_HEALTH, EXPO_SEND, EXPO_RECEIPTS,
        FILE_CLEANUP, FILE_CLEANUP_RETRY, UPLOAD_RECOVERY, UPLOAD_ROLLBACK, PET_CLEANUP, WITHDRAWAL_CLEANUP,
        HANDOVER_EXPIRATION, CARE_REMINDER, CARE_REMINDER_PREPARATION
    }

    private enum EventType {
        APPLICATION_READY, SHUTDOWN_STARTED, STARTUP_FAILED, HTTP_5XX, UPSTREAM_FAILURE,
        TASK_FAILURE, RETRIES_EXHAUSTED
    }

    private record HttpFailure(BaseErrorCode code, Throwable cause, Area area, Operation operation) {
    }

    private record JobEvent(EventType type, Area area, Operation operation) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    @JsonPropertyOrder("schema")
    private record Event(String schema, String timestamp, String level, EventType event, Area area,
            Operation operation, String errorCode, String exceptionClass,
            String httpMethod, Integer httpStatus, String uriTemplate) {
    }
}
