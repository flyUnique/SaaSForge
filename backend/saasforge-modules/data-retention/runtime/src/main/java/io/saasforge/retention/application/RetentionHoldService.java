package io.saasforge.retention.application;

import io.saasforge.security.SecurityContext;
import io.saasforge.retention.core.RetentionResourceScope;

import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.util.Objects;
import java.util.function.Supplier;

public class RetentionHoldService {

    private final RetentionHoldRepository repository;
    private final Supplier<Long> idGenerator;
    private final Clock clock;
    private final RetentionPolicyRegistry policies;
    private final RetentionExecutionLock executionLock;

    public RetentionHoldService(
            RetentionHoldRepository repository,
            Supplier<Long> idGenerator,
            Clock clock,
            RetentionPolicyRegistry policies,
            RetentionExecutionLock executionLock
    ) {
        this.repository = Objects.requireNonNull(repository, "repository must not be null");
        this.idGenerator = Objects.requireNonNull(idGenerator, "idGenerator must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
        this.policies = Objects.requireNonNull(policies, "policies must not be null");
        this.executionLock = Objects.requireNonNull(executionLock, "executionLock must not be null");
    }

    @Transactional
    public RetentionHold create(SecurityContext context, CreateRetentionHoldCommand command) {
        DataRetentionAccess.requireHoldManagement(context);
        Objects.requireNonNull(command, "command must not be null");
        if (!context.appId().equals(command.appId())) {
            throw new IllegalArgumentException("hold command must use the trusted app context");
        }
        var target = policies.target(command.targetCode());
        if (!target.holdsSupported()) throw new DataRetentionException(io.saasforge.error.ErrorType.BAD_REQUEST,
                "DATA_RETENTION_HOLD_UNSUPPORTED", "This target has fixed secret deadlines; its audit facts remain retained");
        executionLock.lockResource(command.tenantId(),
                target.resourceScope() == RetentionResourceScope.APP ? command.appId() : null,
                target.targetCode());
        Instant now = clock.instant();
        if (command.holdUntil() != null && !command.holdUntil().isAfter(now)) {
            throw DataRetentionException.invalidHoldUntil();
        }
        RetentionHold hold = new RetentionHold(
                idGenerator.get(),
                command.appId(),
                command.tenantId(),
                command.targetCode(),
                command.resourceId(),
                sanitizeReason(command.reason()),
                RetentionHoldStatus.ACTIVE,
                command.holdUntil(),
                context.actor().actorId(),
                now,
                null,
                null,
                0L
        );
        return repository.insert(hold);
    }

    @Transactional
    public RetentionHold release(SecurityContext context, Long holdId) {
        DataRetentionAccess.requireHoldManagement(context);
        RetentionHold existing = repository.findById(context.appId(), holdId)
                .orElseThrow(DataRetentionException::holdNotFound);
        if (existing.status() == RetentionHoldStatus.RELEASED) {
            return existing;
        }
        Long appId = context.appId();
        Long tenantId = existing.tenantId();
        Long releasedBy = context.actor().actorId();
        Instant now = clock.instant();
        repository.release(appId, tenantId, holdId, releasedBy, now);
        RetentionHold result = repository.findById(appId, tenantId, holdId)
                .orElseThrow(DataRetentionException::holdNotFound);
        return result;
    }

    @Transactional(readOnly = true)
    public RetentionHoldPage page(SecurityContext context, RetentionHoldPageQuery query) {
        DataRetentionAccess.requireRead(context);
        Objects.requireNonNull(query, "query must not be null");
        if (!context.appId().equals(query.appId())) {
            throw new IllegalArgumentException("hold query must use the trusted app context");
        }
        return repository.page(query);
    }

    private static String sanitizeReason(String reason) {
        if (reason == null) {
            return null;
        }
        return reason.replaceAll("[\\p{Cntrl}&&[^\\r\\n\\t]]", "").strip();
    }
}
