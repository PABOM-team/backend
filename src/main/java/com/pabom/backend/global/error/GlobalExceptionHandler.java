package com.pabom.backend.global.error;

import com.pabom.backend.auth.domain.error.AuthErrorCode;
import com.pabom.backend.file.domain.error.FileErrorCode;
import com.pabom.backend.global.monitoring.OperationalEvents;
import com.pabom.backend.global.response.ApiResponseBody;
import com.pabom.backend.global.response.ApiResponseBody.ErrorBody;
import jakarta.servlet.http.HttpServletRequest;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.ResponseEntity;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.multipart.support.MissingServletRequestPartException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.servlet.resource.NoResourceFoundException;

@RestControllerAdvice
@Slf4j
public class GlobalExceptionHandler {

    @ExceptionHandler(BusinessException.class)
    public ResponseEntity<ApiResponseBody<Void>> handleBusinessException(
            BusinessException exception,
            HttpServletRequest request
    ) {
        BaseErrorCode errorCode = exception.errorCode();
        OperationalEvents.describeHttpFailure(request, errorCode, exception);
        log.warn(
                "HTTP error response. status={} code={} method={} uri={}",
                errorCode.getStatus().value(),
                errorCode.getCode(),
                request.getMethod(),
                logPath(request)
        );
        ErrorBody error = new ErrorBody(errorCode.getCode(), exception.getMessage(), exception.details());
        return ResponseEntity.status(errorCode.getStatus())
                .body(ApiResponseBody.fail(error, request));
    }

    @ExceptionHandler(MissingServletRequestParameterException.class)
    public ResponseEntity<ApiResponseBody<Void>> handleMissingParameter(
            MissingServletRequestParameterException exception,
            HttpServletRequest request
    ) {
        BaseErrorCode errorCode = AuthErrorCode.VALIDATION_FAILED;
        ErrorBody error = new ErrorBody(
                errorCode.getCode(),
                errorCode.getMessage(),
                new FieldErrorDetail(exception.getParameterName(), "필수 요청 파라미터입니다.")
        );
        return ResponseEntity.status(errorCode.getStatus())
                .body(ApiResponseBody.fail(error, request));
    }

    @ExceptionHandler(MissingServletRequestPartException.class)
    public ResponseEntity<ApiResponseBody<Void>> handleMissingPart(
            MissingServletRequestPartException exception,
            HttpServletRequest request
    ) {
        BaseErrorCode errorCode = AuthErrorCode.VALIDATION_FAILED;
        ErrorBody error = new ErrorBody(
                errorCode.getCode(),
                errorCode.getMessage(),
                new FieldErrorDetail(exception.getRequestPartName(), "필수 요청 값입니다.")
        );
        return ResponseEntity.status(errorCode.getStatus())
                .body(ApiResponseBody.fail(error, request));
    }

    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    public ResponseEntity<ApiResponseBody<Void>> handleTypeMismatch(
            MethodArgumentTypeMismatchException exception,
            HttpServletRequest request
    ) {
        BaseErrorCode errorCode = AuthErrorCode.VALIDATION_FAILED;
        ErrorBody error = new ErrorBody(
                errorCode.getCode(),
                errorCode.getMessage(),
                new FieldErrorDetail(exception.getName(), "올바른 형식의 값이 아닙니다.")
        );
        return ResponseEntity.status(errorCode.getStatus())
                .body(ApiResponseBody.fail(error, request));
    }

    @ExceptionHandler(MaxUploadSizeExceededException.class)
    public ResponseEntity<ApiResponseBody<Void>> handleMaxUploadSize(
            MaxUploadSizeExceededException exception,
            HttpServletRequest request
    ) {
        BaseErrorCode errorCode = FileErrorCode.FILE_TOO_LARGE;
        ErrorBody error = new ErrorBody(errorCode.getCode(), errorCode.getMessage(), null);
        return ResponseEntity.status(errorCode.getStatus())
                .body(ApiResponseBody.fail(error, request));
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<ApiResponseBody<Void>> handleValidation(
            MethodArgumentNotValidException exception,
            HttpServletRequest request
    ) {
        BaseErrorCode errorCode = AuthErrorCode.VALIDATION_FAILED;
        Object details = exception.getBindingResult().getFieldErrors().stream()
                .findFirst()
                .map(fieldError -> new FieldErrorDetail(
                        fieldError.getField(),
                        fieldError.getDefaultMessage()
                ))
                .orElse(null);
        ErrorBody error = new ErrorBody(errorCode.getCode(), errorCode.getMessage(), details);
        return ResponseEntity.status(errorCode.getStatus())
                .body(ApiResponseBody.fail(error, request));
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<ApiResponseBody<Void>> handleUnreadableBody(
            HttpMessageNotReadableException exception,
            HttpServletRequest request
    ) {
        BaseErrorCode errorCode = AuthErrorCode.VALIDATION_FAILED;
        ErrorBody error = new ErrorBody(errorCode.getCode(), errorCode.getMessage(), null);
        return ResponseEntity.status(errorCode.getStatus())
                .body(ApiResponseBody.fail(error, request));
    }

    @ExceptionHandler(HttpRequestMethodNotSupportedException.class)
    public ResponseEntity<ApiResponseBody<Void>> handleMethodNotSupported(
            HttpRequestMethodNotSupportedException exception,
            HttpServletRequest request
    ) {
        BaseErrorCode errorCode = GlobalErrorCode.METHOD_NOT_ALLOWED;
        ErrorBody error = new ErrorBody(errorCode.getCode(), errorCode.getMessage(), null);
        return ResponseEntity.status(errorCode.getStatus())
                .headers(exception.getHeaders())
                .body(ApiResponseBody.fail(error, request));
    }

    @ExceptionHandler(NoResourceFoundException.class)
    public ResponseEntity<ApiResponseBody<Void>> handleNoResourceFound(HttpServletRequest request) {
        BaseErrorCode errorCode = GlobalErrorCode.RESOURCE_NOT_FOUND;
        ErrorBody error = new ErrorBody(errorCode.getCode(), errorCode.getMessage(), null);
        return ResponseEntity.status(errorCode.getStatus())
                .body(ApiResponseBody.fail(error, request));
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<ApiResponseBody<Void>> handleException(
            Exception exception,
            HttpServletRequest request
    ) {
        if (isHandoverRequest(request)) {
            log.error("Unhandled handover exception. uri={} type={}", logPath(request),
                    exception.getClass().getSimpleName());
        } else {
            log.error("Unhandled exception occurred. uri={}", request.getRequestURI(), exception);
        }
        BaseErrorCode errorCode = GlobalErrorCode.INTERNAL_SERVER_ERROR;
        OperationalEvents.describeHttpFailure(request, errorCode, exception);
        ErrorBody error = new ErrorBody(errorCode.getCode(), errorCode.getMessage(), null);
        return ResponseEntity.status(errorCode.getStatus())
                .body(ApiResponseBody.fail(error, request));
    }

    private boolean isHandoverRequest(HttpServletRequest request) {
        String path = request.getRequestURI().substring(request.getContextPath().length());
        return path.equals("/api/v1/handover-cards") || path.startsWith("/api/v1/handover-cards/");
    }

    private String logPath(HttpServletRequest request) {
        return isHandoverRequest(request) ? "/api/v1/handover-cards" : request.getRequestURI();
    }

    public record FieldErrorDetail(String field, String message) {
    }
}
