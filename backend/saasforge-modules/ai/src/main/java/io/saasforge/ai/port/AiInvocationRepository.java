package io.saasforge.ai.port;

import io.saasforge.ai.core.AiInvocation;
import io.saasforge.ai.core.AiInvocationStatus;
import io.saasforge.ai.core.AiInvocationType;

import java.util.List;
import java.util.Optional;

public interface AiInvocationRepository {

    void insert(AiInvocation invocation);

    Optional<AiInvocation> findById(Long sourceAppId, Long tenantId, Long invocationId);

    Optional<AiInvocation> findByIdForUpdate(Long sourceAppId, Long tenantId, Long invocationId);

    Optional<AiInvocation> findByIdempotencyKey(
            Long sourceAppId,
            Long tenantId,
            AiInvocationType invocationType,
            String useCaseCode,
            String bizType,
            String bizId,
            String idempotencyKey);

    Optional<AiInvocation> findByAsyncJobId(Long sourceAppId, Long tenantId, Long asyncJobId);

    List<AiInvocation> findByBusinessReference(
            Long sourceAppId,
            Long tenantId,
            AiInvocationType invocationType,
            String bizType,
            String bizId,
            List<AiInvocationStatus> statuses,
            int limit
    );

    List<AiInvocation> findByUseCaseAndBizIdPrefix(
            Long sourceAppId,
            Long tenantId,
            AiInvocationType invocationType,
            String useCaseCode,
            String bizType,
            String bizIdPrefix,
            List<AiInvocationStatus> statuses,
            int limit);

    List<AiInvocation> findPage(Long sourceAppId, Long tenantId, int offset, int limit);

    long countByScope(Long sourceAppId, Long tenantId);

    List<AiInvocation> findPage(Long sourceAppId, Long tenantId,
            AiInvocationSearchCriteria criteria, int offset, int limit);

    long countByScope(Long sourceAppId, Long tenantId, AiInvocationSearchCriteria criteria);

    boolean updateIfVersionMatches(AiInvocation invocation, long expectedVersionNo);

}
