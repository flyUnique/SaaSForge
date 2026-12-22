package io.saasforge.app.web.exception;

import io.saasforge.app.web.response.WebResponse;
import io.saasforge.app.web.support.RequestBodyTooLargeException;
import io.saasforge.bi.application.common.BiRuntimeException;
import io.saasforge.dataexchange.application.port.SqlQueryExecutionException;
import io.saasforge.error.ApplicationException;
import io.saasforge.error.ErrorType;
import io.saasforge.asynctask.core.AsyncJobWritebackException;
import io.saasforge.fileparsing.adapter.capability.FileParseInputRejectedException;
import io.saasforge.reporting.application.common.ReportingErrorCode;
import io.saasforge.reporting.application.common.ReportingRuntimeException;
import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.servlet.HandlerMapping;
import org.springframework.web.servlet.resource.NoResourceFoundException;

import java.util.LinkedHashMap;
import java.util.Map;

@RestControllerAdvice
public class GlobalExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    @ExceptionHandler(ApplicationException.class)
    public ResponseEntity<WebResponse<Void>> handleApplicationException(ApplicationException ex) {
        return failure(statusOf(ex.errorType()), ex.errorCode(), ex.getMessage(), ex.details());
    }

    @ExceptionHandler(AsyncJobWritebackException.class)
    public ResponseEntity<WebResponse<Void>> handleAsyncJobWritebackException(AsyncJobWritebackException ex) {
        HttpStatus status = switch (ex.failure()) {
            case UNAUTHORIZED -> HttpStatus.UNAUTHORIZED;
            case FORBIDDEN -> HttpStatus.FORBIDDEN;
            case DIGEST_CONFLICT, STATE_CONFLICT -> HttpStatus.CONFLICT;
            case GONE -> HttpStatus.GONE;
            case CALLBACK_NOT_READY -> HttpStatus.valueOf(425);
            case HANDLER_NOT_FOUND -> HttpStatus.INTERNAL_SERVER_ERROR;
        };
        return failure(status, "ASYNC_JOB_WRITEBACK_" + ex.failure().name(), ex.getMessage());
    }

    @ExceptionHandler(BiRuntimeException.class)
    public ResponseEntity<WebResponse<Void>> handleBiRuntimeException(BiRuntimeException ex) {
        return failure(biStatusOf(ex.code()), ex.code(), ex.getMessage());
    }

    @ExceptionHandler(SqlQueryExecutionException.class)
    public ResponseEntity<WebResponse<Void>> handleExchangeSqlException(SqlQueryExecutionException ex) {
        if ("EXCHANGE_SQL_VALIDATION_FAILED".equals(ex.getMessage())) {
            return failure(HttpStatus.BAD_REQUEST, ex.getMessage(),
                    "SQL 未通过安全校验，请检查数据源允许的表、函数和租户隔离条件");
        }
        log.error("Exchange SQL execution failed", ex);
        return failure(HttpStatus.INTERNAL_SERVER_ERROR, "EXCHANGE_QUERY_EXECUTION_FAILED", "数据查询失败");
    }

    @ExceptionHandler(ReportingRuntimeException.class)
    public ResponseEntity<WebResponse<Void>> handleReportingRuntimeException(
            ReportingRuntimeException ex
    ) {
        Map<String, Object> details = new LinkedHashMap<>();
        details.putAll(ex.getDetails());
        return failure(
                reportingStatusOf(ex.getErrorCode()),
                ex.getExternalCode(),
                ex.getMessage(),
                details
        );
    }

    @ExceptionHandler(FileParseInputRejectedException.class)
    public ResponseEntity<WebResponse<Void>> handleFileParseInputRejectedException(FileParseInputRejectedException ex) {
        return failure(HttpStatus.BAD_REQUEST, ex.issueCode(), ex.safeMessage());
    }

    @ExceptionHandler({
            IllegalArgumentException.class,
            HttpMessageNotReadableException.class,
            MissingServletRequestParameterException.class,
            MethodArgumentTypeMismatchException.class
    })
    public ResponseEntity<WebResponse<Void>> handleBadRequest(
            Exception ex,
            HttpServletRequest request
    ) {
        BiRuntimeException biRuntimeException = biCause(ex);
        if (biRuntimeException != null) {
            return handleBiRuntimeException(biRuntimeException);
        }
        ReportingRuntimeException reportingRuntimeException = reportingCause(ex);
        if (reportingRuntimeException != null) {
            return handleReportingRuntimeException(reportingRuntimeException);
        }
        if (isReportingRequest(request)) {
            return failure(
                    HttpStatus.BAD_REQUEST,
                    ReportingErrorCode.INVALID_REQUEST.externalCode(),
                    ReportingErrorCode.INVALID_REQUEST.externalCode()
            );
        }
        return failure(HttpStatus.BAD_REQUEST, "BAD_REQUEST", ex.getMessage());
    }

    @ExceptionHandler(NoResourceFoundException.class)
    public ResponseEntity<WebResponse<Void>> handleNoResourceFound(NoResourceFoundException ex) {
        return failure(HttpStatus.NOT_FOUND, "NOT_FOUND", ex.getMessage());
    }

    @ExceptionHandler(HttpRequestMethodNotSupportedException.class)
    public ResponseEntity<WebResponse<Void>> handleMethodNotSupported(HttpRequestMethodNotSupportedException ex) {
        return failure(HttpStatus.METHOD_NOT_ALLOWED, "METHOD_NOT_ALLOWED", ex.getMessage());
    }

    @ExceptionHandler(HttpMediaTypeNotSupportedException.class)
    public ResponseEntity<WebResponse<Void>> handleMediaTypeNotSupported(HttpMediaTypeNotSupportedException ex) {
        return failure(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "UNSUPPORTED_MEDIA_TYPE", "请求内容类型不受支持");
    }

    @ExceptionHandler(RequestBodyTooLargeException.class)
    public ResponseEntity<WebResponse<Void>> handleRequestBodyTooLarge(RequestBodyTooLargeException ex) {
        return failure(
                HttpStatus.PAYLOAD_TOO_LARGE,
                "PAYLOAD_TOO_LARGE",
                ex.getMessage(),
                Map.of("maxBytes", ex.maxBytes())
        );
    }

    @ExceptionHandler(MaxUploadSizeExceededException.class)
    public ResponseEntity<WebResponse<Void>> handleMaxUploadSizeExceeded(MaxUploadSizeExceededException ex) {
        long maxUploadSize = ex.getMaxUploadSize();
        Map<String, Object> details = maxUploadSize > 0 ? Map.of("maxBytes", maxUploadSize) : Map.of();
        return failure(
                HttpStatus.PAYLOAD_TOO_LARGE,
                "PAYLOAD_TOO_LARGE",
                "upload file exceeds configured size limit",
                details
        );
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<WebResponse<Void>> handleInternalError(Exception ex, HttpServletRequest request) {
        log.error("Unhandled web exception endpoint={}", endpoint(request), ex);
        return failure(HttpStatus.INTERNAL_SERVER_ERROR, "INTERNAL_ERROR", "internal server error");
    }

    private ResponseEntity<WebResponse<Void>> failure(HttpStatus status, String code, String message) {
        return failure(status, code, message, Map.of());
    }

    private ResponseEntity<WebResponse<Void>> failure(
            HttpStatus status,
            String code,
            String message,
            Map<String, Object> details
    ) {
        // The WebResponse error envelope also applies before an SSE handshake succeeds.
        return ResponseEntity.status(status)
                .contentType(MediaType.APPLICATION_JSON)
                .body(WebResponse.failure(code, message, details));
    }

    private HttpStatus statusOf(ErrorType errorType) {
        return switch (errorType) {
            case BAD_REQUEST -> HttpStatus.BAD_REQUEST;
            case UNAUTHORIZED -> HttpStatus.UNAUTHORIZED;
            case FORBIDDEN -> HttpStatus.FORBIDDEN;
            case NOT_FOUND -> HttpStatus.NOT_FOUND;
            case CONFLICT -> HttpStatus.CONFLICT;
            case BUSINESS -> HttpStatus.UNPROCESSABLE_ENTITY;
            case INTERNAL -> HttpStatus.INTERNAL_SERVER_ERROR;
        };
    }

    private HttpStatus biStatusOf(String code) {
        return switch (code) {
            case "BI_INVALID_REQUEST", "BI_CONTEXT_INVALID", "BI_FILTER_INVALID",
                    "BI_DATASET_PARAMETER_MISSING", "BI_DASHBOARD_CODE_INVALID",
                    "BI_EXPORT_WIDGET_INVALID", "BI_DASHBOARD_REVISION_REQUIRED",
                    "BI_DASHBOARD_REVISION_INVALID" -> HttpStatus.BAD_REQUEST;
            case "BI_CONTROL_PLANE_DENIED", "BI_PERMISSION_DENIED" -> HttpStatus.FORBIDDEN;
            case "BI_RESOURCE_NOT_FOUND" -> HttpStatus.NOT_FOUND;
            case "BI_VALIDATION_FAILED" -> HttpStatus.UNPROCESSABLE_ENTITY;
            case "BI_SERVICE_UNAVAILABLE" -> HttpStatus.SERVICE_UNAVAILABLE;
            case "BI_VERSION_CONFLICT", "BI_CONFLICT", "BI_DEPENDENCY_CHANGED", "BI_DEPENDENCY_UNAVAILABLE",
                    "BI_SCHEMA_CHANGED", "BI_CONFIGURATION_INVALID",
                    "BI_DRAFT_ALREADY_EXISTS", "BI_NO_PUBLISHED_VERSION",
                    "BI_SEMANTIC_DATASET_CHANGED", "BI_CHART_DATASET_CHANGED",
                    "BI_CHART_DEPENDENCY_CHANGED", "BI_DASHBOARD_DEPENDENCY_CHANGED",
                    "BI_QUERY_CATALOG_INVALID", "BI_DASHBOARD_REVISION_CHANGED" ->
                    HttpStatus.CONFLICT;
            default -> HttpStatus.INTERNAL_SERVER_ERROR;
        };
    }

    private HttpStatus reportingStatusOf(ReportingErrorCode code) {
        return switch (code) {
            case INVALID_REQUEST, SCHEMA_VERSION_UNSUPPORTED -> HttpStatus.BAD_REQUEST;
            case FORBIDDEN, SECURITY_CONTEXT_CHANGE -> HttpStatus.FORBIDDEN;
            case NOT_FOUND -> HttpStatus.NOT_FOUND;
            case STATE_CONFLICT, OPTIMISTIC_LOCK, IDEMPOTENCY_CONFLICT,
                    EXECUTION_CANCELLED -> HttpStatus.CONFLICT;
            case VALIDATION_FAILURE, DEPENDENCY_CHANGED, LIMIT_EXCEEDED,
                    PREVIEW_TIMEOUT, LOOKUP_DUPLICATE_KEY, EXPORT_UNSUPPORTED ->
                    HttpStatus.UNPROCESSABLE_ENTITY;
            case SERVICE_UNAVAILABLE, EXECUTION_NOT_READY, RELEASE_UNAVAILABLE -> HttpStatus.SERVICE_UNAVAILABLE;
            case SNAPSHOT_CORRUPT, INTERNAL_FAILURE -> HttpStatus.INTERNAL_SERVER_ERROR;
        };
    }

    private BiRuntimeException biCause(Throwable throwable) {
        Throwable current = throwable;
        while (current != null) {
            if (current instanceof BiRuntimeException biRuntimeException) {
                return biRuntimeException;
            }
            current = current.getCause();
        }
        return null;
    }

    private ReportingRuntimeException reportingCause(Throwable throwable) {
        Throwable current = throwable;
        while (current != null) {
            if (current instanceof ReportingRuntimeException reportingRuntimeException) {
                return reportingRuntimeException;
            }
            current = current.getCause();
        }
        return null;
    }

    private String endpoint(HttpServletRequest request) {
        String method = request.getMethod() == null ? "UNKNOWN" : request.getMethod();
        Object pattern = request.getAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE);
        String path = pattern instanceof String matchedPattern && !matchedPattern.isBlank()
                ? matchedPattern
                : request.getRequestURI();
        return method + " " + path;
    }

    private boolean isReportingRequest(HttpServletRequest request) {
        String path = request.getRequestURI();
        return isPathFamily(path, "/api/v1/reports")
                || isPathFamily(path, "/api/v1/report-executions")
                || isPathFamily(path, "/api/v1/report-snapshots");
    }

    private boolean isPathFamily(String path, String root) {
        return path.equals(root) || path.startsWith(root + "/");
    }
}
