package io.saasforge.agent.core.thread;

import io.saasforge.agent.core.scope.AgentRuntimeScope;
import io.saasforge.agent.core.run.AgentExecutionPurpose;
import io.saasforge.agent.core.support.AgentContracts;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.PrincipalType;

import java.time.Instant;
import java.util.Objects;

public record AgentThread(
        Long id,
        AgentRuntimeScope scope,
        Long agentDefinitionId,
        Long agentReleaseId,
        AgentExecutionPurpose executionPurpose,
        PrincipalType creatorPrincipalType,
        Long creatorPrincipalId,
        AuthenticationMethod authenticationMethod,
        String idempotencyKey,
        String requestHash,
        int lastMessageSequence,
        Instant createdAt,
        long versionNo
) {
    public AgentThread(
            Long id,
            AgentRuntimeScope scope,
            Long agentDefinitionId,
            Long agentReleaseId,
            PrincipalType creatorPrincipalType,
            Long creatorPrincipalId,
            AuthenticationMethod authenticationMethod,
            String idempotencyKey,
            String requestHash,
            int lastMessageSequence,
            Instant createdAt,
            long versionNo
    ) {
        this(
                id, scope, agentDefinitionId, agentReleaseId, AgentExecutionPurpose.PRODUCTION,
                creatorPrincipalType, creatorPrincipalId, authenticationMethod, idempotencyKey, requestHash,
                lastMessageSequence, createdAt, versionNo
        );
    }

    public AgentThread {
        id = AgentContracts.requirePositiveId(id, "id");
        Objects.requireNonNull(scope, "scope must not be null");
        agentDefinitionId = AgentContracts.requirePositiveId(agentDefinitionId, "agentDefinitionId");
        agentReleaseId = AgentContracts.requirePositiveId(agentReleaseId, "agentReleaseId");
        Objects.requireNonNull(executionPurpose, "executionPurpose must not be null");
        Objects.requireNonNull(creatorPrincipalType, "creatorPrincipalType must not be null");
        creatorPrincipalId = AgentContracts.requirePositiveId(creatorPrincipalId, "creatorPrincipalId");
        Objects.requireNonNull(authenticationMethod, "authenticationMethod must not be null");
        idempotencyKey = AgentContracts.requireNonBlank(idempotencyKey, "idempotencyKey");
        requestHash = AgentContracts.requireNonBlank(requestHash, "requestHash");
        lastMessageSequence = AgentContracts.requireNonNegative(lastMessageSequence, "lastMessageSequence");
        createdAt = AgentContracts.requireInstant(createdAt, "createdAt");
        versionNo = AgentContracts.requireNonNegative(versionNo, "versionNo");
    }

    public static AgentThread create(
            Long id,
            AgentRuntimeScope scope,
            Long agentDefinitionId,
            Long agentReleaseId,
            PrincipalType creatorPrincipalType,
            Long creatorPrincipalId,
            AuthenticationMethod authenticationMethod,
            String idempotencyKey,
            String requestHash,
            Instant createdAt
    ) {
        return create(
                id, scope, agentDefinitionId, agentReleaseId, creatorPrincipalType, creatorPrincipalId,
                authenticationMethod, idempotencyKey, requestHash, AgentExecutionPurpose.PRODUCTION, createdAt
        );
    }

    public static AgentThread create(
            Long id,
            AgentRuntimeScope scope,
            Long agentDefinitionId,
            Long agentReleaseId,
            PrincipalType creatorPrincipalType,
            Long creatorPrincipalId,
            AuthenticationMethod authenticationMethod,
            String idempotencyKey,
            String requestHash,
            AgentExecutionPurpose executionPurpose,
            Instant createdAt
    ) {
        return new AgentThread(
                id,
                scope,
                agentDefinitionId,
                agentReleaseId,
                executionPurpose,
                creatorPrincipalType,
                creatorPrincipalId,
                authenticationMethod,
                idempotencyKey,
                requestHash,
                0,
                createdAt,
                0L
        );
    }

    public AgentMessageSequenceAllocation allocateNextMessageSequence(long expectedVersionNo) {
        if (versionNo != expectedVersionNo) {
            throw new IllegalStateException("thread version mismatch");
        }
        return new AgentMessageSequenceAllocation(id, lastMessageSequence + 1, versionNo + 1L);
    }
}
