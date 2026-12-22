package io.saasforge.messaging.adapter.persistence.mybatis.consume;

import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import io.saasforge.messaging.core.MessageConsumeStatus;
import io.saasforge.messaging.core.MessageConsumeStartResult;
import io.saasforge.messaging.core.MessageEnvelope;
import io.saasforge.messaging.core.MessageException;
import io.saasforge.messaging.core.MessageReceiveContext;
import io.saasforge.messaging.core.MessageTransportHeaders;
import io.saasforge.messaging.port.MessageConsumeLogRepository;
import org.springframework.dao.DuplicateKeyException;
import tools.jackson.databind.json.JsonMapper;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Objects;

public final class MybatisPlusMessageConsumeLogRepository implements MessageConsumeLogRepository {

    private static final Duration DEFAULT_PROCESSING_LEASE = Duration.ofMinutes(5);
    private static final JsonMapper JSON = new JsonMapper();

    private final MessageConsumeLogMapper mapper;
    private final Clock clock;
    private final Duration processingLease;

    public MybatisPlusMessageConsumeLogRepository(MessageConsumeLogMapper mapper, Clock clock) {
        this(mapper, clock, DEFAULT_PROCESSING_LEASE);
    }

    public MybatisPlusMessageConsumeLogRepository(
            MessageConsumeLogMapper mapper,
            Clock clock,
            Duration processingLease
    ) {
        this.mapper = Objects.requireNonNull(mapper, "mapper must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
        this.processingLease = requirePositive(processingLease, "processingLease");
    }

    @Override
    public boolean hasSucceeded(MessageEnvelope envelope, MessageReceiveContext source) {
        var existing = findReceipt(envelope, source);
        if (existing == null) return false;
        requireExactReceipt(existing, envelope);
        return MessageConsumeStatus.SUCCEEDED.name().equals(existing.getStatus());
    }

    @Override
    public MessageConsumeStartResult tryStart(MessageEnvelope envelope, MessageReceiveContext source) {
        MessageEnvelope effectiveEnvelope = Objects.requireNonNull(envelope, "envelope must not be null");
        String effectiveConsumerCode = Objects.requireNonNull(source,"actual receive context required").consumerCode();
        Instant now = clock.instant();
        try {
            mapper.insert(newProcessingLog(effectiveEnvelope, source, now));
            return MessageConsumeStartResult.started(0L);
        } catch (DuplicateKeyException ex) {
            var existing = findReceipt(effectiveEnvelope, source);
            if (existing == null) throw ex;
            requireExactReceipt(existing, effectiveEnvelope);
            if (MessageConsumeStatus.PROCESSING.name().equals(existing.getStatus())) {
                return restartStaleProcessing(existing, effectiveEnvelope, effectiveConsumerCode, source.connectionId(), now);
            }
            if (MessageConsumeStatus.SUCCEEDED.name().equals(existing.getStatus())) {
                return MessageConsumeStartResult.alreadySucceeded(existing.getVersionNo());
            }
            boolean restarted = mapper.update(null, Wrappers.lambdaUpdate(MessageConsumeLogEntity.class)
                    .eq(MessageConsumeLogEntity::getConsumerCode, effectiveConsumerCode)
                    .eq(MessageConsumeLogEntity::getExecutionScope, effectiveEnvelope.executionScope().name())
                    .eq(MessageConsumeLogEntity::getTenantId, effectiveEnvelope.tenantId())
                    .eq(effectiveEnvelope.sourceAppId() != null, MessageConsumeLogEntity::getSourceAppId, effectiveEnvelope.sourceAppId())
                    .isNull(effectiveEnvelope.sourceAppId() == null, MessageConsumeLogEntity::getSourceAppId)
                    .eq(MessageConsumeLogEntity::getMessageId, effectiveEnvelope.messageId())
                    .eq(MessageConsumeLogEntity::getConnectionId, source.connectionId())
                    .eq(MessageConsumeLogEntity::getStatus, MessageConsumeStatus.FAILED.name())
                    .eq(MessageConsumeLogEntity::getVersionNo, existing.getVersionNo())
                    .set(MessageConsumeLogEntity::getStatus, MessageConsumeStatus.PROCESSING.name())
                    .set(MessageConsumeLogEntity::getAttempts, existing.getAttempts() + 1)
                    .set(MessageConsumeLogEntity::getLastConsumedAt, now)
                    .set(MessageConsumeLogEntity::getLastError, null)
                    .set(MessageConsumeLogEntity::getUpdatedAt, now)
                    .setSql("version_no = version_no + 1")) == 1;
            return restarted
                    ? MessageConsumeStartResult.started(existing.getVersionNo() + 1)
                    : MessageConsumeStartResult.alreadyProcessing(existing.getVersionNo());
        }
    }

    private MessageConsumeLogEntity findReceipt(MessageEnvelope envelope, MessageReceiveContext source) {
        return mapper.selectOne(Wrappers.lambdaQuery(MessageConsumeLogEntity.class)
                .eq(MessageConsumeLogEntity::getConsumerCode, source.consumerCode())
                .eq(MessageConsumeLogEntity::getExecutionScope, envelope.executionScope().name())
                .eq(MessageConsumeLogEntity::getTenantId, envelope.tenantId())
                .eq(envelope.sourceAppId() != null, MessageConsumeLogEntity::getSourceAppId, envelope.sourceAppId())
                .isNull(envelope.sourceAppId() == null, MessageConsumeLogEntity::getSourceAppId)
                .eq(MessageConsumeLogEntity::getMessageId, envelope.messageId())
                .eq(MessageConsumeLogEntity::getConnectionId, source.connectionId()));
    }

    private void requireExactReceipt(MessageConsumeLogEntity receipt, MessageEnvelope envelope) {
        if (!Integer.valueOf(2).equals(receipt.getProtocolVersion())
                || !envelope.messageKey().equals(receipt.getMessageKey())
                || !envelope.traceId().equals(receipt.getTraceId())
                || !envelope.channelCode().equals(receipt.getChannelCode())
                || !envelope.brokerType().name().equals(receipt.getBrokerType())
                || !envelope.target().bindingRevisionId().equals(receipt.getBindingRevisionId())
                || !envelope.target().connectionRevisionId().equals(receipt.getPublishedConnectionRevisionId())
                || !matchesOriginalWire(receipt,envelope)) {
            throw new MessageException("MESSAGE_CONSUME_RECEIPT_MISMATCH");
        }
    }

    private boolean matchesOriginalWire(MessageConsumeLogEntity receipt, MessageEnvelope envelope) {
        if (receipt.getFrameDigest() != null) return receipt.getFrameDigest().equals(MessageTransportHeaders.frameDigest(envelope));
        // PostgreSQL stores historical wire timestamps at microsecond precision. Never infer a missing digest from a replay.
        var storedPrecision = envelope.createdAt().plusNanos(500).truncatedTo(ChronoUnit.MICROS);
        return storedPrecision.equals(receipt.getCreatedAt())
                && !mapper.hasConflictingOriginalOutbox(envelope,
                        JSON.writeValueAsString(MessageTransportHeaders.publisherHeaderIdentity(envelope.brokerType(), envelope.headers())),
                        JSON.writeValueAsString(MessageTransportHeaders.mutableProtocolHeaders(envelope.brokerType())));
    }

    private MessageConsumeStartResult restartStaleProcessing(
            MessageConsumeLogEntity existing,
            MessageEnvelope envelope,
            String consumerCode,
            Long connectionId,
            Instant now
    ) {
        Instant staleBefore = now.minus(processingLease);
        if (existing.getLastConsumedAt() == null || !existing.getLastConsumedAt().isBefore(staleBefore)) {
            return MessageConsumeStartResult.alreadyProcessing(existing.getVersionNo());
        }
        boolean restarted = mapper.update(null, Wrappers.lambdaUpdate(MessageConsumeLogEntity.class)
                .eq(MessageConsumeLogEntity::getConsumerCode, consumerCode)
                .eq(MessageConsumeLogEntity::getExecutionScope, envelope.executionScope().name())
                .eq(MessageConsumeLogEntity::getTenantId, envelope.tenantId())
                .eq(envelope.sourceAppId() != null, MessageConsumeLogEntity::getSourceAppId, envelope.sourceAppId())
                .isNull(envelope.sourceAppId() == null, MessageConsumeLogEntity::getSourceAppId)
                .eq(MessageConsumeLogEntity::getMessageId, envelope.messageId())
                .eq(MessageConsumeLogEntity::getConnectionId, connectionId)
                .eq(MessageConsumeLogEntity::getStatus, MessageConsumeStatus.PROCESSING.name())
                .eq(MessageConsumeLogEntity::getVersionNo, existing.getVersionNo())
                .lt(MessageConsumeLogEntity::getLastConsumedAt, staleBefore)
                .set(MessageConsumeLogEntity::getStatus, MessageConsumeStatus.PROCESSING.name())
                .set(MessageConsumeLogEntity::getAttempts, existing.getAttempts() + 1)
                .set(MessageConsumeLogEntity::getLastConsumedAt, now)
                .set(MessageConsumeLogEntity::getLastError, null)
                .set(MessageConsumeLogEntity::getUpdatedAt, now)
                .setSql("version_no = version_no + 1")) == 1;
        return restarted
                ? MessageConsumeStartResult.started(existing.getVersionNo() + 1)
                : MessageConsumeStartResult.alreadyProcessing(existing.getVersionNo());
    }

    @Override
    public boolean markSucceeded(io.saasforge.security.ExecutionScope executionScope, Long tenantId, Long sourceAppId, Long connectionId, String consumerCode, String messageId, long expectedVersionNo, Instant now) {
        return updateStatus(executionScope, tenantId, sourceAppId, connectionId, consumerCode, messageId, expectedVersionNo, MessageConsumeStatus.SUCCEEDED, null, now);
    }

    @Override
    public boolean markFailed(io.saasforge.security.ExecutionScope executionScope, Long tenantId, Long sourceAppId, Long connectionId, String consumerCode, String messageId, long expectedVersionNo, String lastError, Instant now) {
        return updateStatus(executionScope, tenantId, sourceAppId, connectionId, consumerCode, messageId, expectedVersionNo, MessageConsumeStatus.FAILED, lastError, now);
    }

    private boolean updateStatus(
            io.saasforge.security.ExecutionScope executionScope,
            Long tenantId,
            Long sourceAppId,
            Long connectionId,
            String consumerCode,
            String messageId,
            long expectedVersionNo,
            MessageConsumeStatus status,
            String lastError,
            Instant now
    ) {
        Objects.requireNonNull(executionScope, "executionScope must not be null").validate(tenantId, sourceAppId);
        Instant effectiveNow = Objects.requireNonNull(now, "now must not be null");
        LambdaUpdateWrapper<MessageConsumeLogEntity> update = Wrappers.lambdaUpdate(MessageConsumeLogEntity.class)
                .eq(MessageConsumeLogEntity::getConsumerCode, requireText(consumerCode, "consumerCode"))
                .eq(MessageConsumeLogEntity::getExecutionScope, executionScope.name())
                .eq(MessageConsumeLogEntity::getTenantId, tenantId)
                .eq(sourceAppId != null, MessageConsumeLogEntity::getSourceAppId, sourceAppId)
                .isNull(sourceAppId == null, MessageConsumeLogEntity::getSourceAppId)
                .eq(MessageConsumeLogEntity::getMessageId, requireText(messageId, "messageId"))
                .eq(MessageConsumeLogEntity::getConnectionId, io.saasforge.messaging.core.config.MessagingConfigValues.id(connectionId))
                .eq(MessageConsumeLogEntity::getVersionNo, expectedVersionNo)
                .eq(MessageConsumeLogEntity::getStatus, MessageConsumeStatus.PROCESSING.name())
                .set(MessageConsumeLogEntity::getStatus, status.name())
                .set(MessageConsumeLogEntity::getLastError, lastError)
                .set(MessageConsumeLogEntity::getLastConsumedAt, effectiveNow)
                .set(MessageConsumeLogEntity::getUpdatedAt, effectiveNow)
                .setSql("version_no = version_no + 1");
        return mapper.update(null, update) == 1;
    }

    private static MessageConsumeLogEntity newProcessingLog(MessageEnvelope envelope, MessageReceiveContext source, Instant now) {
        MessageConsumeLogEntity entity = new MessageConsumeLogEntity();
        entity.setTenantId(envelope.tenantId());
        entity.setExecutionScope(envelope.executionScope().name());
        entity.setSourceAppId(envelope.sourceAppId());
        entity.setMessageId(envelope.messageId());
        entity.setMessageKey(envelope.messageKey());
        entity.setChannelCode(envelope.channelCode());
        entity.setProtocolVersion(2);
        entity.setFrameDigest(MessageTransportHeaders.frameDigest(envelope));
        entity.setBindingRevisionId(envelope.target().bindingRevisionId());
        entity.setPublishedConnectionRevisionId(envelope.target().connectionRevisionId());
        entity.setConsumerCode(source.consumerCode());
        entity.setConnectionId(source.connectionId());entity.setConnectionRevisionId(source.connectionRevisionId());
        entity.setSubscriptionId(source.subscriptionId());entity.setSubscriptionRevisionId(source.subscriptionRevisionId());
        entity.setBrokerType(envelope.brokerType().name());
        entity.setStatus(MessageConsumeStatus.PROCESSING.name());
        entity.setAttempts(1);
        entity.setFirstConsumedAt(now);
        entity.setLastConsumedAt(now);
        entity.setTraceId(envelope.traceId());
        entity.setVersionNo(0);
        entity.setCreatedAt(envelope.createdAt());
        entity.setUpdatedAt(now);
        return entity;
    }

    private static String requireText(String value, String name) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(name + " must not be blank");
        }
        return value;
    }

    private static Duration requirePositive(Duration value, String name) {
        Duration effectiveValue = Objects.requireNonNull(value, name + " must not be null");
        if (effectiveValue.isZero() || effectiveValue.isNegative()) {
            throw new IllegalArgumentException(name + " must be positive");
        }
        return effectiveValue;
    }
}
