package io.saasforge.messaging.adapter.persistence.mybatis.outbox;

import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import io.saasforge.messaging.core.MessageBrokerType;
import io.saasforge.messaging.core.MessageOutboxMessage;
import io.saasforge.messaging.core.MessageOutboxStatus;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.apache.ibatis.session.Configuration;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@SuppressWarnings({"rawtypes", "unchecked"})
class MybatisPlusMessageOutboxRepositoryTest {

    @BeforeAll
    static void initializeTableMetadata() {
        TableInfoHelper.initTableInfo(
                new MapperBuilderAssistant(new Configuration(), "message-outbox-repository-test"),
                MessageOutboxEntity.class
        );
    }

    @Test
    void insertReturnsAssignedOutboxId() {
        MessageOutboxMapper mapper = mock(MessageOutboxMapper.class);
        when(mapper.insert(any(MessageOutboxEntity.class))).thenAnswer(invocation -> {
            MessageOutboxEntity entity = invocation.getArgument(0);
            entity.setOutboxId(9001L);
            return 1;
        });
        MybatisPlusMessageOutboxRepository repository = repository(mapper, Instant.parse("2026-07-23T00:00:00Z"));

        Long outboxId = repository.insert(message());

        assertThat(outboxId).isEqualTo(9001L);
        ArgumentCaptor<MessageOutboxEntity> entityCaptor = ArgumentCaptor.forClass(MessageOutboxEntity.class);
        verify(mapper).insert(entityCaptor.capture());
        assertThat(entityCaptor.getValue().getPayload()).contains("\"jobId\":\"9001\"");
    }

    @Test
    void claimRunnableDelegatesToMapper() {
        MessageOutboxMapper mapper = mock(MessageOutboxMapper.class);
        Instant now = Instant.parse("2026-07-23T01:00:00Z");
        Instant staleBefore = Instant.parse("2026-07-23T00:55:00Z");
        when(mapper.claimRunnable(now, staleBefore, 10)).thenReturn(List.of());
        MybatisPlusMessageOutboxRepository repository = repository(mapper, Instant.parse("2026-07-23T00:00:00Z"));

        assertThat(repository.claimRunnable(now, staleBefore, 10)).isEmpty();
        verify(mapper).claimRunnable(now, staleBefore, 10);
    }

    @Test
    void claimByIdReturnsEmptyWhenMapperMisses() {
        MessageOutboxMapper mapper = mock(MessageOutboxMapper.class);
        Instant now = Instant.parse("2026-07-23T01:00:00Z");
        Instant staleBefore = Instant.parse("2026-07-23T00:55:00Z");
        when(mapper.claimById(9001L, now, staleBefore)).thenReturn(null);
        MybatisPlusMessageOutboxRepository repository = repository(mapper, Instant.parse("2026-07-23T00:00:00Z"));

        Optional<MessageOutboxMessage> claimed = repository.claimById(9001L, now, staleBefore);

        assertThat(claimed).isEmpty();
        verify(mapper).claimById(eq(9001L), eq(now), eq(staleBefore));
    }

    @Test
    void updatesOutboxOnlyWhenVersionAndSendingStatusMatch() {
        MessageOutboxMapper mapper = mock(MessageOutboxMapper.class);
        when(mapper.update(any(), any(LambdaUpdateWrapper.class))).thenReturn(1);
        MybatisPlusMessageOutboxRepository repository = repository(mapper, Instant.parse("2026-07-23T00:00:00Z"));

        boolean updated = repository.markRetry(
                9001L,
                7,
                "broker unavailable",
                Instant.parse("2026-07-23T01:00:00Z")
        );

        assertThat(updated).isTrue();
        ArgumentCaptor<LambdaUpdateWrapper<MessageOutboxEntity>> wrapperCaptor = ArgumentCaptor.forClass(LambdaUpdateWrapper.class);
        verify(mapper).update(any(), wrapperCaptor.capture());
        assertThat(wrapperCaptor.getValue().getSqlSegment())
                .contains("outbox_id")
                .contains("version_no")
                .contains("status");
    }

    @Test
    void returnsFalseWhenOutboxVersionDoesNotMatch() {
        MessageOutboxMapper mapper = mock(MessageOutboxMapper.class);
        when(mapper.update(any(), any(LambdaUpdateWrapper.class))).thenReturn(0);
        MybatisPlusMessageOutboxRepository repository = repository(mapper, Instant.parse("2026-07-23T00:00:00Z"));

        boolean updated = repository.markRetry(
                9001L,
                7,
                "broker unavailable",
                Instant.parse("2026-07-23T01:00:00Z")
        );

        assertThat(updated).isFalse();
    }

    @Test
    void marksSentWithSentTimestampAndClearsFailure() {
        MessageOutboxMapper mapper = mock(MessageOutboxMapper.class);
        when(mapper.update(any(), any(LambdaUpdateWrapper.class))).thenReturn(1);
        Instant sentAt = Instant.parse("2026-07-23T01:00:00Z");
        MybatisPlusMessageOutboxRepository repository = repository(mapper, Instant.parse("2026-07-23T00:00:00Z"));

        boolean updated = repository.markSent(9001L, 7, sentAt);

        assertThat(updated).isTrue();
        LambdaUpdateWrapper<MessageOutboxEntity> update = capturedUpdate(mapper);
        assertThat(setValue(update, "status")).isEqualTo(MessageOutboxStatus.SENT.name());
        assertThat(setValue(update, "sent_at")).isEqualTo(sentAt);
        assertThat(setValue(update, "updated_at")).isEqualTo(sentAt);
        assertThat(update.getSqlSet()).contains("last_error");
        assertThat(update.getSqlSegment()).contains("status");
    }

    @Test
    void marksRetryAndFailureWithRepositoryClockTimestamp() {
        MessageOutboxMapper mapper = mock(MessageOutboxMapper.class);
        when(mapper.update(any(), any(LambdaUpdateWrapper.class))).thenReturn(1);
        Instant now = Instant.parse("2026-07-23T00:00:00Z");
        MybatisPlusMessageOutboxRepository repository = repository(mapper, now);

        repository.markRetry(9001L, 7, "broker unavailable", Instant.parse("2030-01-01T00:00:00Z"));
        LambdaUpdateWrapper<MessageOutboxEntity> retry = capturedUpdate(mapper);
        assertThat(setValue(retry, "status")).isEqualTo(MessageOutboxStatus.RETRY.name());
        assertThat(setValue(retry, "updated_at")).isEqualTo(now);

        repository.markFailed(9001L, 8, "retry exhausted");
        LambdaUpdateWrapper<MessageOutboxEntity> failed = capturedUpdate(mapper);
        assertThat(setValue(failed, "status")).isEqualTo(MessageOutboxStatus.FAILED.name());
        assertThat(setValue(failed, "updated_at")).isEqualTo(now);
        assertThat(failed.getSqlSet()).contains("attempts = attempts + 1");
        assertThat(failed.getSqlSet()).doesNotContain("CURRENT_TIMESTAMP");
    }

    @SuppressWarnings({"rawtypes", "unchecked"})
    private static LambdaUpdateWrapper<MessageOutboxEntity> capturedUpdate(MessageOutboxMapper mapper) {
        ArgumentCaptor<LambdaUpdateWrapper<MessageOutboxEntity>> wrapperCaptor = ArgumentCaptor.forClass(LambdaUpdateWrapper.class);
        verify(mapper, atLeastOnce()).update(any(), wrapperCaptor.capture());
        return wrapperCaptor.getAllValues().getLast();
    }

    private static MybatisPlusMessageOutboxRepository repository(MessageOutboxMapper mapper, Instant now) {
        return new MybatisPlusMessageOutboxRepository(mapper, Clock.fixed(now, ZoneOffset.UTC));
    }

    private static Object setValue(LambdaUpdateWrapper<MessageOutboxEntity> update, String column) {
        String assignment = List.of(update.getSqlSet().split(",")).stream()
                .filter(value -> value.contains(column))
                .findFirst()
                .orElseThrow();
        Matcher matcher = Pattern.compile("(MPGENVAL\\d+)").matcher(assignment);
        assertThat(matcher.find()).isTrue();
        return update.getParamNameValuePairs().get(matcher.group(1));
    }

    private static MessageOutboxMessage message() {
        Instant now = Instant.parse("2026-07-23T00:00:00Z");
        return new MessageOutboxMessage(io.saasforge.security.ExecutionScope.APP,
                null,
                2L,
                1L,
                "msg-9001",
                "async-job:9001",
                "async-job",
                MessageBrokerType.ROCKETMQ,
                "{\"topic\":\"async-job\"}",
                "{\"eventType\":\"async.job\"}",
                "{\"jobId\":\"9001\"}",
                MessageOutboxStatus.PENDING,
                0,
                3,
                now,
                null,
                null,
                "trace-1",
                0,
                now,
                now,
                io.saasforge.messaging.core.MessagingTestTargets.reference(io.saasforge.security.ExecutionScope.APP,1L));
    }
}
