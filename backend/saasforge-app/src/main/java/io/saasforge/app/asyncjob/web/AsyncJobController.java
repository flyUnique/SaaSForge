package io.saasforge.app.asyncjob.web;

import io.saasforge.reporting.application.export.ReportExportAttempt;
import io.saasforge.app.workflow.http.WorkflowHttpJobHandler;
import com.fasterxml.jackson.annotation.JsonInclude;

import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;
import io.saasforge.fileparsing.application.delivery.FileParseDeliveryJobPayload;
import io.saasforge.app.web.exception.ResourceNotFoundException;
import io.saasforge.app.web.page.PageRequest;
import io.saasforge.app.web.page.PageResult;
import io.saasforge.app.web.response.WebResponse;
import io.saasforge.app.web.security.AllowAuthenticationMethods;
import io.saasforge.app.web.security.AllowAsyncJobWriteback;
import io.saasforge.app.web.security.RequirePermission;
import io.saasforge.app.web.security.RequirePrincipal;
import io.saasforge.app.web.support.SensitiveReferenceFields;
import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobControlService;
import io.saasforge.notification.port.NotificationHttpRepository;
import io.saasforge.asynctask.core.AsyncJobPageQuery;
import io.saasforge.asynctask.core.AsyncJobProgressService;
import io.saasforge.asynctask.core.AsyncJobRequester;
import io.saasforge.asynctask.core.AsyncJobService;
import io.saasforge.asynctask.core.AsyncJobStatus;
import io.saasforge.asynctask.core.AsyncJobSummary;
import io.saasforge.asynctask.core.AsyncJobStep;
import io.saasforge.asynctask.core.AsyncJobStepStatus;
import io.saasforge.asynctask.core.AsyncJobTriggerMode;
import io.saasforge.asynctask.core.AsyncJobWritebackContext;
import io.saasforge.asynctask.core.AsyncJobWritebackContextHolder;
import io.saasforge.asynctask.core.AsyncJobWritebackException;
import io.saasforge.asynctask.core.AsyncJobWritebackFailure;
import io.saasforge.asynctask.core.AsyncJobWritebackOperation;
import io.saasforge.asynctask.core.SubmitAsyncJobCommand;
import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.asynctask.port.AsyncJobWritebackUseCase;
import io.saasforge.dataexchange.application.export.DataExchangeExportApplicationService;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.ExecutionScope;
import io.saasforge.security.TenantIds;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.SecurityContextHolder;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpHeaders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

@RestController
@RequestMapping("/api/v1/async-jobs")
@RequirePrincipal(PrincipalType.SYS_USER)
@AllowAuthenticationMethods({AuthenticationMethod.BEARER, AuthenticationMethod.API_KEY})
public class AsyncJobController {

    private static final Set<String> PROTECTED_DISPLAY_PAYLOAD_KEYS = Set.of(
            "templateId",
            "versionId",
            "versionNo",
            "documentTemplateId",
            "documentMappingId",
            "inputHash",
            "contractId",
            "contractInstanceId",
            "instanceId"
    );
    private static final Set<String> PROTECTED_DISPLAY_RESULT_KEYS = Set.of(
            "previewId",
            "fileCode",
            "pdfChecksum",
            "pageCount",
            "inputHash",
            "contractId",
            "contractInstanceId",
            "instanceId",
            "generatedFileCode",
            "signedFileCode"
    );
    // Once camel/snake boundaries are lost, only explicit normalized aliases are safe to classify.
    private static final Set<String> SENSITIVE_RESPONSE_KEYS = Set.of(
            "providerid",
            "providerfileid",
            "providerurl",
            "provideruri",
            "providerkey",
            "providertoken",
            "providerpath",
            "providerfileurl",
            "providerdownloadurl",
            "provideruploadurl",
            "providerdocumenturi",
            "provideraccesstoken",
            "externalproviderfileid",
            "downloadurl",
            "filedownloadurl",
            "externaldownloadtoken",
            "uploadurl",
            "fileuploadurl",
            "signurl",
            "signingurl",
            "signedurl",
            "customersignurl",
            "storagekey",
            "storageurl",
            "storageuri",
            "storagetoken",
            "storagepath",
            "archivestoragekey",
            "storageobjectpath",
            "objectkey",
            "objecturl",
            "objecturi",
            "objecttoken",
            "objectpath",
            "objectaccesstoken",
            "presignedurl",
            "presigneduri",
            "presignedtoken",
            "presignedkey",
            "presignedpath",
            "presigneddownloadpath"
    );
    private final AsyncJobRepository repository;
    private final AsyncJobService jobService;
    private final AsyncJobProgressService progressService;
    private final ObjectProvider<AsyncJobWritebackUseCase> writebackUseCase;
    private final ObjectProvider<AsyncJobControlService> controlService;
    private final ObjectMapper objectMapper;
    private final Clock clock;
    private final ObjectProvider<NotificationHttpRepository> notificationHttp;

    @org.springframework.beans.factory.annotation.Autowired
    public AsyncJobController(
            AsyncJobRepository repository,
            AsyncJobService jobService,
            AsyncJobProgressService progressService,
            ObjectProvider<AsyncJobWritebackUseCase> writebackUseCase,
            ObjectProvider<AsyncJobControlService> controlService,
            ObjectMapper objectMapper,
            Clock clock,
            ObjectProvider<NotificationHttpRepository> notificationHttp
    ) {
        this.notificationHttp=notificationHttp;
        this.repository = repository;
        this.jobService = jobService;
        this.progressService = progressService;
        this.writebackUseCase = writebackUseCase;
        this.controlService = controlService;
        this.objectMapper = objectMapper;
        this.clock = clock;
    }

    @PostMapping
    @RequirePermission(
            permissionCode = "async-task:job:create",
            resourceCode = "async-task:job",
            scope = DataScopeType.ALL
    )
    public WebResponse<AsyncJobResponse> create(@RequestBody CreateAsyncJobRequest request) {
        SecurityContext context = SecurityContextHolder.requireContext();
        rejectProtectedType(request.jobType());
        if (FileParseDeliveryJobPayload.JOB_TYPE.equals(request.jobType())
                || request.idempotencyKey() != null && (request.idempotencyKey().startsWith(FileParseDeliveryJobPayload.IDEMPOTENCY_PREFIX)
                    || request.idempotencyKey().startsWith(ReportExportAttempt.IDEMPOTENCY_PREFIX))) {
            throw new ResourceNotFoundException("async job not found");
        }
        AsyncJob job = jobService.submit(
                request.toCommand(context.tenantId(), context.appId()),
                new AsyncJobRequester(
                        context.actor().actorType(),
                        context.actor().actorId()
                ),context
        );
        return WebResponse.success(AsyncJobResponse.from(job, objectMapper));
    }

    @GetMapping("/{jobId}")
    @RequirePermission(
            permissionCode = "async-task:job:read",
            resourceCode = "async-task:job",
            scope = DataScopeType.ALL
    )
    public WebResponse<AsyncJobResponse> getById(@PathVariable Long jobId) {
        SecurityContext context = SecurityContextHolder.requireContext();
        AsyncJob job = requireVisibleJob(context, jobId);
        return WebResponse.success(AsyncJobResponse.from(job, objectMapper));
    }

    @GetMapping
    @RequirePermission(
            permissionCode = "async-task:job:read",
            resourceCode = "async-task:job",
            scope = DataScopeType.ALL
    )
    public WebResponse<PageResult<AsyncJobListItem>> page(
            @RequestParam(required = false) String jobType,
            @RequestParam(required = false) String bizType,
            @RequestParam(required = false) String bizId,
            @RequestParam(required = false) AsyncJobStatus status,
            @RequestParam(required = false) PrincipalType requestedByType,
            @RequestParam(required = false) Long requestedById,
            @RequestParam(required = false) Instant createdFrom,
            @RequestParam(required = false) Instant createdTo,
            @RequestParam(required = false) Integer pageNo,
            @RequestParam(required = false) Integer pageSize
    ) {
        SecurityContext context = SecurityContextHolder.requireContext();
        PageRequest pageRequest = PageRequest.of(pageNo, pageSize);
        var page = controlService.getObject().pageVisibleSummaries(new AsyncJobPageQuery(
                context.tenantId(),
                context.appId(),
                Set.of(),
                jobType,
                bizType,
                bizId,
                status,
                requestedByType,
                requestedById,
                createdFrom,
                createdTo,
                pageRequest.pageNo(),
                pageRequest.pageSize()
        ));
        var actions = new AsyncJobListActions(context, page.items(), notificationHttp);
        return WebResponse.success(PageResult.of(
                page.items().stream().map(job -> AsyncJobListItem.from(job, actions)).toList(),
                page.total(),
                pageRequest
        ));
    }

    @PostMapping("/{jobId}/retry")
    @RequirePermission(
            permissionCode = "async-task:job:retry",
            resourceCode = "async-task:job",
            scope = DataScopeType.ALL
    )
    public WebResponse<AsyncJobResponse> retry(@PathVariable Long jobId) {
        SecurityContext context = SecurityContextHolder.requireContext();
        requireOrdinaryJob(context, jobId);
        return WebResponse.success(AsyncJobResponse.from(
                controlService.getObject().retry(context.tenantId(), context.appId(), jobId), objectMapper));
    }

    @PostMapping("/{jobId}/cancel")
    @RequirePermission(
            permissionCode = "async-task:job:cancel",
            resourceCode = "async-task:job",
            scope = DataScopeType.ALL
    )
    public WebResponse<AsyncJobResponse> cancel(@PathVariable Long jobId) {
        SecurityContext context = SecurityContextHolder.requireContext();
        requireOrdinaryJob(context, jobId);
        return WebResponse.success(AsyncJobResponse.from(
                controlService.getObject().cancel(context.tenantId(), context.appId(), jobId), objectMapper));
    }

    @PatchMapping("/{jobId}/progress")
    @AllowAsyncJobWriteback(AsyncJobWritebackOperation.PROGRESS)
    @RequirePermission(
            permissionCode = "async-task:job:update-progress",
            resourceCode = "async-task:job",
            scope = DataScopeType.ALL
    )
    public WebResponse<?> updateProgress(
            @PathVariable Long jobId,
            @RequestBody UpdateProgressRequest request
    ) {
        AsyncJob job = AsyncJobWritebackContextHolder.getContext()
                .map(context -> {
                    requireWritebackJob(context, jobId, AsyncJobWritebackOperation.PROGRESS);
                    return requireWritebackUseCase().updateProgress(
                            context, request.progressPercent(), request.progressDescription());
                })
                .orElseGet(() -> {
                    SecurityContext context = SecurityContextHolder.requireContext();
                    requireOrdinaryJob(context, jobId);
                    return progressService.updateProgress(
                            context.tenantId(), context.appId(), jobId, request.progressPercent(), request.progressDescription());
                });
        return writebackResponse(job);
    }

    @PutMapping("/{jobId}/result")
    @AllowAsyncJobWriteback(AsyncJobWritebackOperation.RESULT)
    @RequirePermission(
            permissionCode = "async-task:job:update-result",
            resourceCode = "async-task:job",
            scope = DataScopeType.ALL
    )
    public WebResponse<?> updateResult(
            @PathVariable Long jobId,
            @RequestBody UpdateResultRequest request,
            HttpServletRequest httpRequest
    ) {
        AsyncJob job = AsyncJobWritebackContextHolder.getContext()
                .map(context -> {
                    requireWritebackJob(context, jobId, AsyncJobWritebackOperation.RESULT);
                    String authorization = httpRequest.getHeader(HttpHeaders.AUTHORIZATION);
                    if (authorization == null || !authorization.startsWith("Bearer ")) {
                        throw new AsyncJobWritebackException(AsyncJobWritebackFailure.UNAUTHORIZED, "authenticated result writeback required");
                    }
                    return requireWritebackUseCase().writeAuthenticatedResult(authorization.substring("Bearer ".length()).trim(),
                            jobId, request.resultPayload());
                })
                .orElseGet(() -> {
                    SecurityContext context = SecurityContextHolder.requireContext();
                    requireOrdinaryJob(context, jobId);
                    return progressService.updateResultPayload(context.tenantId(), context.appId(), jobId, request.resultPayload());
                });
        return writebackResponse(job);
    }

    @PutMapping("/{jobId}/steps/{stepName}/result")
    @AllowAsyncJobWriteback(AsyncJobWritebackOperation.STEP_RESULT)
    @RequirePermission(
            permissionCode = "async-task:job:update-step-result",
            resourceCode = "async-task:job",
            scope = DataScopeType.ALL
    )
    public WebResponse<?> updateStepResult(
            @PathVariable Long jobId,
            @PathVariable String stepName,
            @RequestBody UpdateStepResultRequest request
    ) {
        AsyncJob job = AsyncJobWritebackContextHolder.getContext()
                .map(context -> {
                    requireWritebackJob(context, jobId, AsyncJobWritebackOperation.STEP_RESULT);
                    return requireWritebackUseCase().updateStepResult(
                            context, stepName, request.status(), request.resultPayload(), request.errorMessage());
                })
                .orElseGet(() -> {
                    SecurityContext context = SecurityContextHolder.requireContext();
                    requireOrdinaryJob(context, jobId);
                    return progressService.updateStepResult(
                            context.tenantId(), context.appId(), jobId, stepName, request.status(),
                            request.resultPayload(), request.errorMessage());
                });
        return writebackResponse(job);
    }

    public record CreateAsyncJobRequest(
            String jobType,
            String bizType,
            String bizId,
            Map<String, Object> payload,
            Integer maxAttempts,
            String idempotencyKey,
            AsyncJobTriggerMode triggerMode,
            Integer priority,
            Long timeoutSeconds,
            String triggerReference
    ) {
        public CreateAsyncJobRequest {
            jobType = requireText(jobType, "jobType");
            bizType = requireText(bizType, "bizType");
            bizId = requireText(bizId, "bizId");
            payload = Map.copyOf(Objects.requireNonNull(payload, "payload must not be null"));
            if (maxAttempts == null || maxAttempts < 1) {
                throw new IllegalArgumentException("maxAttempts must be at least 1");
            }
            if (priority == null) {
                priority = 0;
            }
            if (priority < 0) {
                throw new IllegalArgumentException("priority must not be negative");
            }
            if (timeoutSeconds != null && timeoutSeconds < 1) {
                throw new IllegalArgumentException("timeoutSeconds must be positive");
            }
        }

        private SubmitAsyncJobCommand toCommand(Long tenantId, Long sourceAppId) {
            Duration timeout = timeoutSeconds == null ? null : Duration.ofSeconds(timeoutSeconds);
            return new SubmitAsyncJobCommand(
                    tenantId,
                    sourceAppId,
                    jobType,
                    bizType,
                    bizId,
                    payload,
                    maxAttempts,
                    idempotencyKey,
                    triggerMode,
                    priority,
                    timeout
            ).withTriggerReference(triggerReference);
        }
    }

    public record UpdateProgressRequest(
            int progressPercent,
            String progressDescription
    ) {
        public UpdateProgressRequest {
            if (progressDescription == null) {
                throw new IllegalArgumentException("progressDescription must not be null");
            }
        }
    }

    public record UpdateResultRequest(
            Map<String, Object> resultPayload
    ) {
        public UpdateResultRequest {
            if (resultPayload == null) {
                throw new IllegalArgumentException("resultPayload must not be null");
            }
        }
    }

    public record UpdateStepResultRequest(
            AsyncJobStepStatus status,
            Map<String, Object> resultPayload,
            String errorMessage
    ) {
        public UpdateStepResultRequest {
            if (status == null) {
                throw new IllegalArgumentException("status must not be null");
            }
            if (resultPayload == null) {
                throw new IllegalArgumentException("resultPayload must not be null");
            }
        }
    }

    private static String requireText(String value, String fieldName) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(fieldName + " must not be blank");
        }
        return value;
    }

    private AsyncJob requireVisibleJob(SecurityContext context, Long jobId) {
        return repository.findById(context.tenantId(), context.appId(), jobId)
                .or(() -> TenantIds.DEFAULT_PLATFORM_TENANT_ID.equals(context.tenantId())
                        ? repository.findPlatformById(jobId) : java.util.Optional.empty())
                .orElseThrow(() -> new ResourceNotFoundException("async job not found: " + jobId));
    }

    private AsyncJob requireOrdinaryJob(SecurityContext context, Long jobId) {
        AsyncJob job = requireVisibleJob(context, jobId);
        if (job.executionScope() != ExecutionScope.APP || AsyncJobListActions.isDedicatedType(job.jobType()) || isHttpNotification(job)) {
            throw new ResourceNotFoundException("async job not found: " + jobId);
        }
        return job;
    }

    private AsyncJob requireWritebackJob(
            AsyncJobWritebackContext context,
            Long jobId,
            AsyncJobWritebackOperation operation
    ) {
        if (!context.jobId().equals(jobId) || !context.allowedOperations().contains(operation)) {
            throw new AsyncJobWritebackException(
                    AsyncJobWritebackFailure.FORBIDDEN, "async job writeback scope mismatch");
        }
        var job = repository.findById(context.tenantId(), context.sourceAppId(), jobId)
                .orElseThrow(() -> new AsyncJobWritebackException(
                        AsyncJobWritebackFailure.FORBIDDEN, "async job writeback scope mismatch"));
        if (io.saasforge.app.credential.oauth.OAuthNativeJobScheduler.JOB_TYPE.equals(job.jobType())
                || io.saasforge.httpclient.adapter.asynctask.HttpCallbackAsyncJobHandler.JOB_TYPE.equals(job.jobType())
                || WorkflowHttpJobHandler.JOB_TYPE.equals(job.jobType()) || isHttpNotification(job)) {
            throw new AsyncJobWritebackException(AsyncJobWritebackFailure.FORBIDDEN, "private native job has no remote writeback");
        }
        return job;
    }

    private boolean isHttpNotification(AsyncJob job) {
        if (!"notification.send-delivery".equals(job.jobType())) return false;
        if (job.idempotencyKey()!=null && job.idempotencyKey().matches("notification:delivery:[1-9][0-9]*:http:[1-9][0-9]*")) return true;
        var owner=notificationHttp.getIfAvailable();
        if (owner==null) return true; // Cannot authorize mutation when ownership facts are unavailable.
        try {
            Long deliveryId=io.saasforge.common.json.LongValueContract.positiveString(job.payload().get("deliveryId"),"deliveryId");
            return owner.findDelivery(job.sourceAppId(),job.tenantId(),deliveryId).isPresent();
        } catch (IllegalArgumentException invalid) { return true; }
    }

    private static void rejectProtectedType(String jobType) {
        if (AsyncJobListActions.isDedicatedType(jobType) || "notification.send-delivery".equals(jobType)
                || DataExchangeExportApplicationService.JOB_TYPE.equals(jobType) || ReportExportAttempt.JOB_TYPE.equals(jobType)) {
            throw new ResourceNotFoundException("async job not found");
        }
    }

    private AsyncJobWritebackUseCase requireWritebackUseCase() {
        AsyncJobWritebackUseCase useCase = writebackUseCase.getIfAvailable();
        if (useCase == null) {
            throw new AsyncJobWritebackException(
                    AsyncJobWritebackFailure.HANDLER_NOT_FOUND,
                    "async job writeback service is unavailable"
            );
        }
        return useCase;
    }

    private WebResponse<?> writebackResponse(AsyncJob job) {
        if (AsyncJobWritebackContextHolder.getContext().isPresent()) {
            return WebResponse.success(AsyncJobWritebackResponse.from(job));
        }
        return WebResponse.success(AsyncJobResponse.from(job, objectMapper));
    }

    public enum ReadOnlyReason {
        PLATFORM, DEDICATED, PERMISSION, CANCELLATION_REQUESTED, FINISHED
    }

    public record AsyncJobListItem(
            Long tenantId, ExecutionScope executionScope, @JsonInclude(JsonInclude.Include.ALWAYS) Long sourceAppId,
            Long jobId, String jobType, String bizType, String bizId, AsyncJobStatus status,
            int maxAttempts, int attempts, int progressPercent, String progressDescription, String lastError,
            Instant nextRunAt, Instant cancellationRequestedAt, Instant createdAt, Instant updatedAt,
            long versionNo, boolean canRetry, boolean canCancel, ReadOnlyReason readOnlyReason
    ) {
        private static AsyncJobListItem from(AsyncJobSummary job, AsyncJobListActions actions) {
            ReadOnlyReason reason = reasonFor(job, actions);
            return new AsyncJobListItem(job.tenantId(), job.executionScope(), job.sourceAppId(), job.jobId(),
                    job.jobType(), job.bizType(), job.bizId(), job.status(), job.maxAttempts(), job.attempts(),
                    job.progressPercent(), job.progressDescription(), safeErrorCode(job.lastError()), job.nextRunAt(),
                    job.cancellationRequestedAt(), job.createdAt(), job.updatedAt(), job.versionNo(),
                    reason == null && job.status().canRetry(), reason == null && job.status().canCancel(), reason);
        }

        private static ReadOnlyReason reasonFor(AsyncJobSummary job, AsyncJobListActions actions) {
            if (job.executionScope() == ExecutionScope.PLATFORM) return ReadOnlyReason.PLATFORM;
            if (!job.status().canRetry() && !job.status().canCancel()) return ReadOnlyReason.FINISHED;
            if (job.status().canCancel() && job.cancellationRequestedAt() != null) {
                return ReadOnlyReason.CANCELLATION_REQUESTED;
            }
            if (job.status().canRetry() && !actions.retryAllowed() || job.status().canCancel() && !actions.cancelAllowed()) {
                return ReadOnlyReason.PERMISSION;
            }
            return actions.ordinary(job) ? null : ReadOnlyReason.DEDICATED;
        }
    }

    public record AsyncJobResponse(
            Long tenantId,
            ExecutionScope executionScope,
            @JsonInclude(JsonInclude.Include.ALWAYS) Long sourceAppId,
            Long jobId,
            String jobType,
            String bizType,
            String bizId,
            Map<String, Object> payload,
            int maxAttempts,
            String idempotencyKey,
            AsyncJobTriggerMode triggerMode,
            int priority,
            AsyncJobStatus status,
            int attempts,
            int retryAttempts,
            int progressPercent,
            String progressDescription,
            Map<String, Object> resultPayload,
            String lastError,
            Instant nextRunAt,
            Instant timeoutAt,
            Instant startedAt,
            Instant cancellationRequestedAt,
            Instant finishedAt,
            Instant createdAt,
            Instant updatedAt,
            long versionNo,
            List<AsyncJobStep> steps
    ) {
        private static AsyncJobResponse from(AsyncJob job, ObjectMapper objectMapper) {
            boolean protectedDisplay = AsyncJobListActions.isProtectedType(job.jobType());
            return new AsyncJobResponse(
                    job.tenantId(),
                    job.executionScope(),
                    job.sourceAppId(),
                    job.jobId(),
                    job.jobType(),
                    job.bizType(),
                    job.bizId(),
                    protectedDisplay
                            ? protectedDisplayPayload(job.payload(), objectMapper)
                            : sanitizeMap(job.payload(), objectMapper),
                    job.maxAttempts(),
                    job.idempotencyKey(),
                    job.triggerMode(),
                    job.priority(),
                    job.status(),
                    job.attempts(),
                    job.retryAttempts(),
                    job.progressPercent(),
                    job.progressDescription(),
                    protectedDisplay
                            ? protectedDisplayResult(job.resultPayload(), objectMapper)
                            : sanitizeMap(job.resultPayload(), objectMapper),
                    safeErrorCode(job.lastError()),
                    job.nextRunAt(),
                    job.timeoutAt(),
                    job.startedAt(),
                    job.cancellationRequestedAt(),
                    job.finishedAt(),
                    job.createdAt(),
                    job.updatedAt(),
                    job.versionNo(),
                    protectedDisplay
                            ? protectedDisplaySteps(job.steps())
                            : sanitizeSteps(job.steps(), objectMapper)
            );
        }
    }

    private static Map<String, Object> protectedDisplayPayload(
            Map<String, Object> source,
            ObjectMapper objectMapper
    ) {
        JsonNode node = objectMapper.valueToTree(source);
        if (!node.isObject()) {
            return Map.of();
        }
        LinkedHashMap<String, Object> result = new LinkedHashMap<>();
        copyDisplayValues(node, result, PROTECTED_DISPLAY_PAYLOAD_KEYS, objectMapper);

        JsonNode sampleData = node.get("sampleData");
        if (sampleData != null && sampleData.isObject()) {
            List<String> sampleDataKeys = new ArrayList<>();
            sampleData.propertyNames().iterator().forEachRemaining(sampleDataKeys::add);
            sampleDataKeys.sort(String::compareTo);
            result.put("sampleDataKeys", List.copyOf(sampleDataKeys));
        }
        JsonNode signFields = node.get("signFields");
        if (signFields != null && signFields.isArray()) {
            result.put("signFieldCount", signFields.size());
        }
        return Map.copyOf(result);
    }

    private static Map<String, Object> protectedDisplayResult(
            Map<String, Object> source,
            ObjectMapper objectMapper
    ) {
        JsonNode node = sanitizeJson(objectMapper.valueToTree(source), objectMapper);
        if (!node.isObject()) {
            return Map.of();
        }
        LinkedHashMap<String, Object> result = new LinkedHashMap<>();
        copyDisplayValues(node, result, PROTECTED_DISPLAY_RESULT_KEYS, objectMapper);
        return Map.copyOf(result);
    }

    private static void copyDisplayValues(
            JsonNode source,
            Map<String, Object> target,
            Set<String> keys,
            ObjectMapper objectMapper
    ) {
        keys.forEach(key -> {
            JsonNode value = source.get(key);
            if (value != null && !value.isNull() && value.isValueNode()) {
                target.put(key, objectMapper.convertValue(value, Object.class));
            }
        });
    }

    private static List<AsyncJobStep> protectedDisplaySteps(List<AsyncJobStep> steps) {
        return steps.stream()
                .map(step -> new AsyncJobStep(
                        step.stepName(),
                        step.status(),
                        Map.of(),
                        safeErrorCode(step.errorMessage())
                ))
                .toList();
    }

    public record AsyncJobWritebackResponse(
            Long jobId,
            AsyncJobStatus status,
            int progressPercent,
            String progressDescription
    ) {
        private static AsyncJobWritebackResponse from(AsyncJob job) {
            return new AsyncJobWritebackResponse(
                    job.jobId(), job.status(), job.progressPercent(), job.progressDescription());
        }
    }

    private static List<AsyncJobStep> sanitizeSteps(List<AsyncJobStep> steps, ObjectMapper objectMapper) {
        return steps.stream()
                .map(step -> new AsyncJobStep(
                        step.stepName(),
                        step.status(),
                        sanitizeMap(step.resultPayload(), objectMapper),
                        safeErrorCode(step.errorMessage())
                ))
                .toList();
    }

    private static Map<String, Object> sanitizeMap(Map<String, Object> source, ObjectMapper objectMapper) {
        JsonNode sanitized = sanitizeJson(objectMapper.valueToTree(source), objectMapper);
        return Map.copyOf(objectMapper.convertValue(
                sanitized, new TypeReference<Map<String, Object>>() { }
        ));
    }

    private static JsonNode sanitizeJson(JsonNode value, ObjectMapper objectMapper) {
        if (value.isObject()) {
            ObjectNode sanitized = objectMapper.createObjectNode();
            value.properties().iterator().forEachRemaining(entry -> {
                if (!SensitiveReferenceFields.isSensitiveResponseField(entry.getKey(), SENSITIVE_RESPONSE_KEYS)
                        && !entry.getValue().isNull()) {
                    sanitized.set(entry.getKey(), sanitizeJson(entry.getValue(), objectMapper));
                }
            });
            return sanitized;
        }
        if (value.isArray()) {
            ArrayNode sanitized = objectMapper.createArrayNode();
            value.forEach(item -> {
                if (!item.isNull()) {
                    sanitized.add(sanitizeJson(item, objectMapper));
                }
            });
            return sanitized;
        }
        return value.deepCopy();
    }

    private static String safeErrorCode(String value) {
        return value != null && value.matches("[A-Z][A-Z0-9_]{2,127}") ? value : null;
    }
}
