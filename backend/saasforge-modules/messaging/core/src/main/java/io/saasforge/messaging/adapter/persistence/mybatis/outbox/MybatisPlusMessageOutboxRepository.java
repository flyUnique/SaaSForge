package io.saasforge.messaging.adapter.persistence.mybatis.outbox;

import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import io.saasforge.messaging.core.MessageOutboxMessage;
import io.saasforge.messaging.core.MessageOutboxStatus;
import io.saasforge.messaging.port.MessageOutboxRepository;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

public final class MybatisPlusMessageOutboxRepository implements MessageOutboxRepository {

    private final MessageOutboxMapper mapper;
    private final Clock clock;

    public MybatisPlusMessageOutboxRepository(MessageOutboxMapper mapper, Clock clock) {
        this.mapper = Objects.requireNonNull(mapper, "mapper must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
    }

    @Override
    public Long insert(MessageOutboxMessage message) {
        MessageOutboxEntity entity = toEntity(Objects.requireNonNull(message, "message must not be null"));
        mapper.insert(entity);
        return Objects.requireNonNull(entity.getOutboxId(), "outboxId must not be null");
    }

    @Override
    public List<MessageOutboxMessage> claimRunnable(Instant now, Instant staleBefore, int limit) {
        if (limit < 1) {
            return List.of();
        }
        return mapper.claimRunnable(
                        Objects.requireNonNull(now, "now must not be null"),
                        Objects.requireNonNull(staleBefore, "staleBefore must not be null"),
                        limit
                )
                .stream()
                .map(MybatisPlusMessageOutboxRepository::toMessage)
                .toList();
    }

    @Override
    public Optional<MessageOutboxMessage> claimById(Long outboxId, Instant now, Instant staleBefore) {
        MessageOutboxEntity entity = mapper.claimById(
                Objects.requireNonNull(outboxId, "outboxId must not be null"),
                Objects.requireNonNull(now, "now must not be null"),
                Objects.requireNonNull(staleBefore, "staleBefore must not be null")
        );
        return Optional.ofNullable(entity).map(MybatisPlusMessageOutboxRepository::toMessage);
    }

    @Override
    public boolean markSent(Long outboxId, long expectedVersionNo, Instant sentAt) {
        Instant effectiveSentAt = Objects.requireNonNull(sentAt, "sentAt must not be null");
        LambdaUpdateWrapper<MessageOutboxEntity> update = update(outboxId, expectedVersionNo)
                .eq(MessageOutboxEntity::getStatus, MessageOutboxStatus.SENDING.name())
                .set(MessageOutboxEntity::getStatus, MessageOutboxStatus.SENT.name())
                .set(MessageOutboxEntity::getSentAt, effectiveSentAt)
                .set(MessageOutboxEntity::getLastError, null)
                .set(MessageOutboxEntity::getUpdatedAt, effectiveSentAt)
                .setSql("version_no = version_no + 1");
        return mapper.update(null, update) == 1;
    }

    @Override
    public boolean markRetry(Long outboxId, long expectedVersionNo, String lastError, Instant nextRunAt) {
        Instant effectiveNextRunAt = Objects.requireNonNull(nextRunAt, "nextRunAt must not be null");
        LambdaUpdateWrapper<MessageOutboxEntity> update = update(outboxId, expectedVersionNo)
                .eq(MessageOutboxEntity::getStatus, MessageOutboxStatus.SENDING.name())
                .set(MessageOutboxEntity::getStatus, MessageOutboxStatus.RETRY.name())
                .set(MessageOutboxEntity::getLastError, lastError)
                .set(MessageOutboxEntity::getNextRunAt, effectiveNextRunAt)
                .set(MessageOutboxEntity::getUpdatedAt, clock.instant())
                .setSql("attempts = attempts + 1, version_no = version_no + 1");
        return mapper.update(null, update) == 1;
    }

    @Override
    public boolean markFailed(Long outboxId, long expectedVersionNo, String lastError) {
        LambdaUpdateWrapper<MessageOutboxEntity> update = update(outboxId, expectedVersionNo)
                .eq(MessageOutboxEntity::getStatus, MessageOutboxStatus.SENDING.name())
                .set(MessageOutboxEntity::getStatus, MessageOutboxStatus.FAILED.name())
                .set(MessageOutboxEntity::getLastError, lastError)
                .set(MessageOutboxEntity::getUpdatedAt, clock.instant())
                .setSql("attempts = attempts + 1, version_no = version_no + 1");
        return mapper.update(null, update) == 1;
    }

    private LambdaUpdateWrapper<MessageOutboxEntity> update(Long outboxId, long expectedVersionNo) {
        return Wrappers.lambdaUpdate(MessageOutboxEntity.class)
                .eq(MessageOutboxEntity::getOutboxId, Objects.requireNonNull(outboxId, "outboxId must not be null"))
                .eq(MessageOutboxEntity::getVersionNo, expectedVersionNo);
    }

    private static MessageOutboxEntity toEntity(MessageOutboxMessage message) {
        MessageOutboxEntity entity = new MessageOutboxEntity();
        entity.setOutboxId(message.outboxId());
        entity.setTenantId(message.tenantId());
        entity.setSourceAppId(message.sourceAppId());
        entity.setExecutionScope(message.executionScope().name());
        entity.setMessageId(message.messageId());
        entity.setMessageKey(message.messageKey());
        entity.setChannelCode(message.channelCode());
        entity.setBrokerType(message.brokerType().name());
        entity.setDestinationPayload(message.destinationPayload());
        entity.setHeadersPayload(message.headersPayload());
        entity.setPayload(message.payload());
        entity.setStatus(message.status().name());
        entity.setAttempts(message.attempts());
        entity.setMaxAttempts(message.maxAttempts());
        entity.setNextRunAt(message.nextRunAt());
        entity.setSentAt(message.sentAt());
        entity.setLastError(message.lastError());
        entity.setTraceId(message.traceId());
        entity.setVersionNo(message.versionNo());
        entity.setCreatedAt(message.createdAt());
        entity.setUpdatedAt(message.updatedAt());
        entity.setProtocolVersion(2);
        if (message.target()!=null) {
            entity.setConnectionId(message.target().connectionId()); entity.setConnectionRevisionId(message.target().connectionRevisionId());
            entity.setBindingRevisionId(message.target().bindingRevisionId()); entity.setBindingScope(message.target().bindingOwner().scope().name());
            entity.setBindingAppId(message.target().bindingOwner().appId());
        }
        return entity;
    }

    private static MessageOutboxMessage toMessage(MessageOutboxEntity entity) {
        return new MessageOutboxMessage(io.saasforge.security.ExecutionScope.valueOf(entity.getExecutionScope()),
                entity.getOutboxId(),
                entity.getTenantId(),
                entity.getSourceAppId(),
                entity.getMessageId(),
                entity.getMessageKey(),
                entity.getChannelCode(),
                io.saasforge.messaging.core.MessageBrokerType.valueOf(entity.getBrokerType()),
                entity.getDestinationPayload(),
                entity.getHeadersPayload(),
                entity.getPayload(),
                MessageOutboxStatus.valueOf(entity.getStatus()),
                entity.getAttempts(),
                entity.getMaxAttempts(),
                entity.getNextRunAt(),
                entity.getSentAt(),
                entity.getLastError(),
                entity.getTraceId(),
                entity.getVersionNo(),
                entity.getCreatedAt(),
                entity.getUpdatedAt(),
                entity.getConnectionId()==null?null:new io.saasforge.messaging.core.MessageTargetReference(
                        new io.saasforge.metadata.MetadataOwner(io.saasforge.metadata.MetadataScope.valueOf(entity.getBindingScope()),entity.getBindingAppId(),null),
                        entity.getBindingRevisionId(),entity.getConnectionId(),entity.getConnectionRevisionId()));
    }
}
