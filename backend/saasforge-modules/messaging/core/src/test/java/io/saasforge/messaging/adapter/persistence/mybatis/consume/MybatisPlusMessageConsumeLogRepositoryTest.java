package io.saasforge.messaging.adapter.persistence.mybatis.consume;

import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import io.saasforge.messaging.core.MessageBrokerType;
import io.saasforge.messaging.core.MessageConsumeStatus;
import io.saasforge.messaging.core.MessageConsumeStartResult;
import io.saasforge.messaging.core.MessageEnvelope;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.apache.ibatis.session.Configuration;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class MybatisPlusMessageConsumeLogRepositoryTest {

    private static final Instant CONSUMED_AT = Instant.parse("2026-07-23T01:00:00Z");
    private static final Clock CLOCK = Clock.fixed(CONSUMED_AT, ZoneOffset.UTC);

    @BeforeAll
    static void initializeTableMetadata() {
        TableInfoHelper.initTableInfo(
                new MapperBuilderAssistant(new Configuration(), "message-consume-log-repository-test"),
                MessageConsumeLogEntity.class
        );
    }

    @Test
    void reportsAlreadySucceededWhenDuplicateMessageWasAlreadyConsumedSuccessfully() {
        MessageConsumeLogMapper mapper = mock(MessageConsumeLogMapper.class);
        when(mapper.insert(any(MessageConsumeLogEntity.class)))
                .thenThrow(new org.springframework.dao.DuplicateKeyException("duplicate"));
        when(mapper.selectOne(any())).thenReturn(succeededEntity());
        MybatisPlusMessageConsumeLogRepository repository = new MybatisPlusMessageConsumeLogRepository(mapper, CLOCK);

        MessageConsumeStartResult result = repository.tryStart(envelope(),io.saasforge.messaging.core.MessagingTestTargets.source(envelope(),"async-job"));

        assertThat(result.status()).isEqualTo(MessageConsumeStartResult.Status.ALREADY_SUCCEEDED);
    }

    @Test
    void reportsAlreadyProcessingWhenDuplicateMessageIsInProgress() {
        MessageConsumeLogMapper mapper = mock(MessageConsumeLogMapper.class);
        when(mapper.insert(any(MessageConsumeLogEntity.class)))
                .thenThrow(new org.springframework.dao.DuplicateKeyException("duplicate"));
        when(mapper.selectOne(any())).thenReturn(processingEntity());
        MybatisPlusMessageConsumeLogRepository repository = new MybatisPlusMessageConsumeLogRepository(
                mapper, CLOCK, Duration.ofMinutes(5)
        );

        MessageConsumeStartResult result = repository.tryStart(envelope(),io.saasforge.messaging.core.MessagingTestTargets.source(envelope(),"async-job"));

        assertThat(result.status()).isEqualTo(MessageConsumeStartResult.Status.ALREADY_PROCESSING);
    }

    @Test
    void restartsStaleProcessingDuplicateAfterProcessingLeaseExpires() {
        MessageConsumeLogMapper mapper = mock(MessageConsumeLogMapper.class);
        when(mapper.insert(any(MessageConsumeLogEntity.class)))
                .thenThrow(new org.springframework.dao.DuplicateKeyException("duplicate"));
        MessageConsumeLogEntity existing = processingEntity();
        existing.setAttempts(2);
        existing.setLastConsumedAt(CONSUMED_AT.minus(Duration.ofMinutes(5)).minusSeconds(1));
        when(mapper.selectOne(any())).thenReturn(existing);
        when(mapper.update(any(), any())).thenReturn(1);
        MybatisPlusMessageConsumeLogRepository repository = new MybatisPlusMessageConsumeLogRepository(
                mapper, CLOCK, Duration.ofMinutes(5)
        );

        MessageConsumeStartResult result = repository.tryStart(envelope(),io.saasforge.messaging.core.MessagingTestTargets.source(envelope(),"async-job"));

        assertThat(result.status()).isEqualTo(MessageConsumeStartResult.Status.STARTED);
        assertThat(result.versionNo()).isEqualTo(existing.getVersionNo() + 1);
        ArgumentCaptor<com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<MessageConsumeLogEntity>> updateCaptor =
                ArgumentCaptor.forClass(com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper.class);
        verify(mapper).update(any(), updateCaptor.capture());
        String sqlSegment = updateCaptor.getValue().getSqlSegment();
        assertThat(updateCaptor.getValue().getParamNameValuePairs().values())
                .contains(MessageConsumeStatus.PROCESSING.name(), 3, CONSUMED_AT, CONSUMED_AT.minus(Duration.ofMinutes(5)));
        assertThat(updateCaptor.getValue().getSqlSet())
                .contains("status", "attempts", "last_consumed_at", "last_error", "updated_at", "version_no = version_no + 1");
        assertThat(sqlSegment).contains("status", "last_consumed_at");
    }

    @Test
    void startsNewMessageAsProcessing() {
        MessageConsumeLogMapper mapper = mock(MessageConsumeLogMapper.class);
        MybatisPlusMessageConsumeLogRepository repository = new MybatisPlusMessageConsumeLogRepository(mapper, CLOCK);

        MessageConsumeStartResult result = repository.tryStart(envelope(),io.saasforge.messaging.core.MessagingTestTargets.source(envelope(),"async-job"));

        assertThat(result.status()).isEqualTo(MessageConsumeStartResult.Status.STARTED);
        assertThat(result.versionNo()).isZero();
        ArgumentCaptor<MessageConsumeLogEntity> entityCaptor = ArgumentCaptor.forClass(MessageConsumeLogEntity.class);
        verify(mapper).insert(entityCaptor.capture());
        MessageConsumeLogEntity inserted = entityCaptor.getValue();
        assertThat(inserted.getStatus()).isEqualTo(MessageConsumeStatus.PROCESSING.name());
        assertThat(inserted.getAttempts()).isEqualTo(1);
        assertThat(inserted.getFirstConsumedAt()).isEqualTo(CONSUMED_AT);
        assertThat(inserted.getLastConsumedAt()).isEqualTo(CONSUMED_AT);
        assertThat(inserted.getUpdatedAt()).isEqualTo(CONSUMED_AT);
    }

    @Test
    void restartsFailedDuplicateMessage() {
        MessageConsumeLogMapper mapper = mock(MessageConsumeLogMapper.class);
        when(mapper.insert(any(MessageConsumeLogEntity.class)))
                .thenThrow(new org.springframework.dao.DuplicateKeyException("duplicate"));
        when(mapper.selectOne(any())).thenReturn(failedEntity());
        when(mapper.update(any(), any())).thenReturn(1);
        MybatisPlusMessageConsumeLogRepository repository = new MybatisPlusMessageConsumeLogRepository(mapper, CLOCK);

        MessageConsumeStartResult result = repository.tryStart(envelope(),io.saasforge.messaging.core.MessagingTestTargets.source(envelope(),"async-job"));

        assertThat(result.status()).isEqualTo(MessageConsumeStartResult.Status.STARTED);
        assertThat(result.versionNo()).isEqualTo(failedEntity().getVersionNo() + 1);
        ArgumentCaptor<com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<MessageConsumeLogEntity>> updateCaptor =
                ArgumentCaptor.forClass(com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper.class);
        verify(mapper).update(any(), updateCaptor.capture());
        String sqlSegment = updateCaptor.getValue().getSqlSegment();
        assertThat(updateCaptor.getValue().getParamNameValuePairs().values())
                .contains(MessageConsumeStatus.FAILED.name(), MessageConsumeStatus.PROCESSING.name(), 2, CONSUMED_AT);
        assertThat(sqlSegment).contains("consumer_code", "message_id", "status");
    }

    @Test
    void marksSucceededWithCompletionTimestamp() {
        MessageConsumeLogMapper mapper = mock(MessageConsumeLogMapper.class);
        MybatisPlusMessageConsumeLogRepository repository = new MybatisPlusMessageConsumeLogRepository(mapper, CLOCK);
        Instant now = Instant.parse("2026-07-23T01:00:00Z");

        repository.markSucceeded(io.saasforge.security.ExecutionScope.APP,2L,1L,101L,"async-job","msg-9001",7L,now);

        assertStatusUpdate(mapper, MessageConsumeStatus.SUCCEEDED, null, now);
    }

    @Test
    void marksFailedWithFailureDetail() {
        MessageConsumeLogMapper mapper = mock(MessageConsumeLogMapper.class);
        MybatisPlusMessageConsumeLogRepository repository = new MybatisPlusMessageConsumeLogRepository(mapper, CLOCK);
        Instant now = Instant.parse("2026-07-23T01:00:00Z");

        repository.markFailed(io.saasforge.security.ExecutionScope.APP,2L,1L,101L,"async-job","msg-9001",7L,"handler failed",now);

        assertStatusUpdate(mapper, MessageConsumeStatus.FAILED, "handler failed", now);
    }

    @SuppressWarnings({"rawtypes", "unchecked"})
    private static void assertStatusUpdate(
            MessageConsumeLogMapper mapper,
            MessageConsumeStatus expectedStatus,
            String expectedError,
            Instant now
    ) {
        ArgumentCaptor<com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<MessageConsumeLogEntity>> updateCaptor =
                ArgumentCaptor.forClass(com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper.class);
        verify(mapper).update(any(), updateCaptor.capture());
        updateCaptor.getValue().getSqlSegment();
        assertThat(updateCaptor.getValue().getParamNameValuePairs().values())
                .contains("async-job", "msg-9001", 7L, MessageConsumeStatus.PROCESSING.name(), expectedStatus.name(), now);
        if (expectedError != null) {
            assertThat(updateCaptor.getValue().getParamNameValuePairs().values()).contains(expectedError);
        }
        assertThat(updateCaptor.getValue().getSqlSet()).contains("status", "last_error", "last_consumed_at", "updated_at");
    }

    @Test
    void rejectsTerminalUpdateWhenClaimNoLongerMatches() {
        MessageConsumeLogMapper mapper = mock(MessageConsumeLogMapper.class);
        when(mapper.update(any(), any())).thenReturn(0);
        MybatisPlusMessageConsumeLogRepository repository = new MybatisPlusMessageConsumeLogRepository(mapper, CLOCK);

        boolean updated = repository.markSucceeded(io.saasforge.security.ExecutionScope.APP,2L,1L,101L,"async-job","msg-9001",0L,CONSUMED_AT);

        assertThat(updated).isFalse();
    }

    private static MessageEnvelope envelope() {
        return new MessageEnvelope(io.saasforge.security.ExecutionScope.APP,
                "msg-9001",
                "async-job",
                "async-job:9001",
                MessageBrokerType.ROCKETMQ,
                2L,
                1L,
                "trace-1",
                Map.of("eventType", "async.job"),
                "{\"jobId\":\"9001\"}",
                Instant.parse("2026-07-23T00:00:00Z"),
                io.saasforge.messaging.core.MessagingTestTargets.reference(io.saasforge.security.ExecutionScope.APP,1L));
    }

    private static MessageConsumeLogEntity originalReceipt() {
        var envelope = envelope();
        var entity = new MessageConsumeLogEntity();
        entity.setConsumeLogId(9001L);
        entity.setProtocolVersion(2);
        entity.setMessageKey(envelope.messageKey());
        entity.setTraceId(envelope.traceId());
        entity.setChannelCode(envelope.channelCode());
        entity.setBrokerType(envelope.brokerType().name());
        entity.setBindingRevisionId(envelope.target().bindingRevisionId());
        entity.setPublishedConnectionRevisionId(envelope.target().connectionRevisionId());
        entity.setCreatedAt(envelope.createdAt());
        return entity;
    }

    private static MessageConsumeLogEntity succeededEntity() {
        MessageConsumeLogEntity entity = originalReceipt();
        entity.setStatus(MessageConsumeStatus.SUCCEEDED.name());
        return entity;
    }

    private static MessageConsumeLogEntity failedEntity() {
        MessageConsumeLogEntity entity = originalReceipt();
        entity.setStatus(MessageConsumeStatus.FAILED.name());
        entity.setAttempts(1);
        return entity;
    }

    private static MessageConsumeLogEntity processingEntity() {
        MessageConsumeLogEntity entity = originalReceipt();
        entity.setStatus(MessageConsumeStatus.PROCESSING.name());
        entity.setLastConsumedAt(CONSUMED_AT);
        return entity;
    }
}
