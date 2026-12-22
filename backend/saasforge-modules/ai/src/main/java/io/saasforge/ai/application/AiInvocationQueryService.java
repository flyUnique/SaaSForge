package io.saasforge.ai.application;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.ai.core.AiInvocation;
import io.saasforge.ai.core.AiInvocationPayloadContext;
import io.saasforge.ai.port.AiInvocationRepository;
import io.saasforge.ai.port.AiInvocationDebugRepository;
import io.saasforge.ai.port.AiInvocationPayloadCodec;
import io.saasforge.error.ApplicationException;
import io.saasforge.error.ErrorType;
import io.saasforge.security.SecurityContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Clock;
import java.util.List;
import java.util.Objects;

public class AiInvocationQueryService {

    private static final Logger log = LoggerFactory.getLogger(AiInvocationQueryService.class);
    private static final String SENSITIVE_READ_PERMISSION = "ai:invocation:read-sensitive";

    private final AiInvocationRepository repository;
    private final AiInvocationPayloadCodec payloadCodec;
    private final ObjectMapper objectMapper;
    private final Clock clock;
    private final AiInvocationDebugRepository debugRepository;

    public AiInvocationQueryService(
            AiInvocationRepository repository,
            AiInvocationPayloadCodec payloadCodec,
            ObjectMapper objectMapper,
            Clock clock,
            AiInvocationDebugRepository debugRepository
    ) {
        this.repository = Objects.requireNonNull(repository, "repository must not be null");
        this.payloadCodec = payloadCodec;
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
        this.debugRepository = Objects.requireNonNull(debugRepository, "debugRepository must not be null");
    }

    public AiInvocationPage list(AiInvocationQuery query) {
        Objects.requireNonNull(query, "query must not be null");
        Long appId = query.context().appId();
        Long tenantId = query.context().tenantId();
        List<AiInvocation> page = query.criteria().empty()
                ? repository.findPage(appId, tenantId, query.offset(), query.pageSize())
                : repository.findPage(appId, tenantId, query.criteria(), query.offset(), query.pageSize());
        List<AiInvocationView> items = page.stream()
                .map(value -> toView(value, null, null))
                .toList();
        long total = query.criteria().empty()
                ? repository.countByScope(appId, tenantId)
                : repository.countByScope(appId, tenantId, query.criteria());
        log.info("aiInvocationsListed sourceAppId={} tenantId={} pageNo={} pageSize={} returnedCount={} total={}",
                appId, tenantId, query.pageNo(), query.pageSize(), items.size(), total);
        return new AiInvocationPage(
                items,
                total,
                query.pageNo(),
                query.pageSize()
        );
    }

    public AiInvocationDebugView getDebug(SecurityContext context, Long invocationId) {
        Objects.requireNonNull(context, "context must not be null");
        Objects.requireNonNull(invocationId, "invocationId must not be null");
        AiInvocation invocation = repository.findById(context.appId(), context.tenantId(), invocationId)
                .orElseThrow(() -> new IllegalArgumentException("AI invocation not found"));
        String snapshot = debugRepository.findSnapshot(context.appId(), context.tenantId(), invocationId)
                .map(value -> value.snapshotPayload())
                .orElse(null);
        List<AiInvocationAttemptView> attempts = debugRepository
                .findAttempts(context.appId(), context.tenantId(), invocationId)
                .stream()
                .map(value -> new AiInvocationAttemptView(
                        value.id(), value.attemptNo(), value.status().name(), value.providerRequestId(),
                        value.safeErrorCode(), value.summaryPayload(), value.startedAt(), value.finishedAt(),
                        value.durationMillis()
                ))
                .toList();
        return new AiInvocationDebugView(toView(invocation, null, null), snapshot, attempts);
    }

    public AiInvocationView get(SecurityContext context, Long invocationId, boolean includeSensitiveResult) {
        Objects.requireNonNull(context, "context must not be null");
        Objects.requireNonNull(invocationId, "invocationId must not be null");
        AiInvocation invocation = repository.findById(context.appId(), context.tenantId(), invocationId)
                .orElseThrow(() -> new IllegalArgumentException("AI invocation not found"));
        String result = null;
        String request = null;
        if (includeSensitiveResult) {
            if (!context.hasPermission(SENSITIVE_READ_PERMISSION)) {
                throw new ApplicationException(ErrorType.FORBIDDEN, "AI_INVOCATION_SENSITIVE_READ_FORBIDDEN", "AI invocation sensitive payload access is forbidden");
            }
            if (payloadCodec == null) {
                throw new ApplicationException(ErrorType.BUSINESS, "AI_FEATURE_UNAVAILABLE", "AI feature is not configured");
            }
            if (!isExpired(invocation)) {
                result = revealResponse(invocation);
                if (requestStatus(invocation) == AiInvocationRequestStatus.AVAILABLE) {
                    request = writePayload(payloadCodec.decode(
                            new AiInvocationPayloadContext(invocation.sourceAppId(), invocation.tenantId(), invocation.id(),
                                    invocation.invocationType(), AiInvocationPayloadContext.Purpose.REQUEST),
                            invocation.requestPayload()));
                }
            }
            log.info("aiInvocationSensitiveResultRead sourceAppId={} tenantId={} invocationId={} principalType={} principalId={} hasRetainedResult={}",
                    invocation.sourceAppId(), invocation.tenantId(), invocation.id(), context.actor().actorType(),
                    context.actor().actorId(), invocation.hasRetainedResult());
        }
        AiInvocationView view = toView(invocation, result, request);
        log.info("aiInvocationViewed sourceAppId={} tenantId={} invocationId={} includeSensitiveResult={} principalType={} principalId={} useCaseCode={} bizType={} bizId={}",
                context.appId(), context.tenantId(), invocationId, includeSensitiveResult, context.actor().actorType(),
                context.actor().actorId(), invocation.useCaseCode(), invocation.bizType(), invocation.bizId());
        return view;
    }

    private String revealResponse(AiInvocation invocation) {
        if (!invocation.hasRetainedResult()) {
            return null;
        }
        JsonNode plaintext = payloadCodec.decode(new AiInvocationPayloadContext(
                invocation.sourceAppId(),
                invocation.tenantId(),
                invocation.id(),
                invocation.invocationType(),
                AiInvocationPayloadContext.Purpose.RESPONSE
        ), invocation.responsePayload());
        return writePayload(plaintext);
    }

    private String writePayload(JsonNode plaintext) {
        try {
            return objectMapper.writeValueAsString(plaintext);
        } catch (JacksonException ex) {
            throw new IllegalArgumentException("AI invocation payload cannot be serialized");
        }
    }

    private boolean isExpired(AiInvocation invocation) {
        return !invocation.retentionExpiresAt().isAfter(clock.instant());
    }

    private AiInvocationRequestStatus requestStatus(AiInvocation invocation) {
        if (isExpired(invocation)) {
            return AiInvocationRequestStatus.EXPIRED;
        }
        if (invocation.requestRedactedAt() != null) {
            return AiInvocationRequestStatus.REDACTED;
        }
        if (!invocation.hasRetainedRequest()) {
            return AiInvocationRequestStatus.UNAVAILABLE;
        }
        return AiInvocationRequestStatus.AVAILABLE;
    }

    private AiInvocationView toView(AiInvocation invocation, String result, String request) {
        return new AiInvocationView(
                invocation.id(), invocation.invocationType().name(), invocation.useCaseCode(), invocation.bizType(), invocation.bizId(),
                invocation.templateVersion(), invocation.providerCode(), invocation.modelName(), invocation.asyncJobId(),
                invocation.providerRequestId(), invocation.providerErrorCode(), invocation.resultSummaryPayload(), result, request, requestStatus(invocation),
                invocation.status().name(), invocation.attemptCount(), invocation.leaseExpiresAt(), invocation.nextAttemptAt(),
                invocation.lastAttemptAt(), invocation.retentionExpiresAt(), invocation.createdAt(), invocation.completedAt(),
                invocation.updatedAt()
        );
    }
}
