package io.saasforge.notification.adapter.persistence.mybatis;

import org.apache.ibatis.mapping.Environment;
import org.apache.ibatis.session.Configuration;
import org.apache.ibatis.session.SqlSessionFactory;
import org.apache.ibatis.session.SqlSessionFactoryBuilder;
import org.apache.ibatis.transaction.jdbc.JdbcTransactionFactory;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.postgresql.ds.PGSimpleDataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import java.sql.Connection;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

/** Real SQL protocol checks on a dedicated technical fixture; no application/Broker state is rewritten. */
@Testcontainers
class NotificationDeliveryAdmissionPostgresTest {

    @Container
    private static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:18-alpine");
    private static final Instant NOW = Instant.parse("2026-11-05T08:00:00Z");
    private PGSimpleDataSource source;
    private JdbcTemplate jdbc;
    private SqlSessionFactory sessions;

    @BeforeEach
    void initializeOwnedTables() {
        source = new PGSimpleDataSource();
        source.setURL(POSTGRES.getJdbcUrl());
        source.setUser(POSTGRES.getUsername());
        source.setPassword(POSTGRES.getPassword());
        jdbc = new JdbcTemplate(source);
        jdbc.execute("drop table if exists inbox_message,message_delivery,message_request");
        jdbc.execute("create table message_request(id bigint primary key,tenant_id bigint,source_app_id bigint,variable_snapshot jsonb default '{}')");
        jdbc.execute("""
                create table message_delivery(id bigint primary key,channel text default 'EMAIL',tenant_id bigint,request_id bigint,status text,
                  subject_snapshot text,body_snapshot text,channel_payload_snapshot jsonb,next_retry_at timestamptz,attempts int,
                  provider_code text,channel_account_id bigint,provider_message_id text,provider_status text,provider_error_code text,
                  provider_error_message text,sent_at timestamptz,delivered_at timestamptz,failed_at timestamptz,
                  updated_at timestamptz,version_no bigint,smtp_data_version bigint,wrapped_sms_effect_version bigint,
                  dingtalk_effect_version bigint,dingtalk_effect_at timestamptz,
                  dingtalk_effect_reference text,dingtalk_policy_revision bigint)
                """);
        jdbc.execute("""
                create table inbox_message(id bigint primary key,tenant_id bigint,delivery_id bigint,recipient_type text,
                  recipient_id text,title text,content text,content_format text,biz_type text,biz_id text,action_payload jsonb,
                  status text,read_at timestamptz,archived_at timestamptz,created_at timestamptz,updated_at timestamptz,
                  unique(tenant_id,delivery_id))
                """);
        jdbc.update("insert into message_request values (101,7,11),(102,7,22)");
        jdbc.update("insert into message_delivery(id,tenant_id,request_id,status,body_snapshot,channel_payload_snapshot,version_no)"
                + " values (201,7,101,'SENDING','Body','{}',1),(202,7,102,'SENDING','Body','{}',1)");
        var configuration = new Configuration(new Environment("admission-test", new JdbcTransactionFactory(), source));
        configuration.addMapper(MessageDeliveryMapper.class);
        configuration.addMapper(MessageRequestMapper.class);
        configuration.addMapper(InboxMessageMapper.class);
        sessions = new SqlSessionFactoryBuilder().build(configuration);
    }

    @Test
    void deliveryCasSeparatesAppsTenantsVersionsAndSecretTransitions() {
        try (var session = sessions.openSession(true)) {
            var mapper = session.getMapper(MessageDeliveryMapper.class);
            assertThat(mapper.findDeliveryRecoveryCandidates(0L, 10))
                    .containsExactly(new io.saasforge.notification.domain.NotificationDeliveryRecoveryReference(7L, 11L, 201L),
                            new io.saasforge.notification.domain.NotificationDeliveryRecoveryReference(7L, 22L, 202L));
            assertThat(mapper.findDeliveryRecoveryCandidates(201L, 1)).hasSize(1)
                    .first().extracting(value -> value.sourceAppId()).isEqualTo(22L);
            var next = result("SENT");
            assertThat(mapper.compareAndSetDelivery(22L, 1L, next)).isZero();
            next.tenantId = 8L;
            assertThat(mapper.compareAndSetDelivery(11L, 1L, next)).isZero();
            next.tenantId = 7L;
            assertThat(mapper.compareAndSetDelivery(11L, 0L, next)).isZero();
            assertThat(mapper.compareAndSetDelivery(11L, 1L, next)).isOne();
            assertThat(mapper.compareAndSetDelivery(11L, 1L, result("RETRYING"))).isZero();
            assertThat(jdbc.queryForObject("select status from message_delivery where id=201", String.class)).isEqualTo("SENT");
            jdbc.update("update message_delivery set channel_payload_snapshot='{\"notificationSecret\":{}}' where id=202");
            next.id = 202L;
            next.requestId = 102L;
            assertThat(mapper.compareAndSetDelivery(22L, 1L, next)).isZero();
        }
    }

    @Test
    void dingTalkFencePreventsOrdinaryReplayAndKeepsTheOriginalOutcomeEligible() {
        jdbc.update("""
                update message_delivery set channel='DINGTALK',dingtalk_effect_version=1,dingtalk_effect_at=?
                where id=201
                """, java.sql.Timestamp.from(NOW));
        try (var session = sessions.openSession(true)) {
            var mapper = session.getMapper(MessageDeliveryMapper.class);
            assertThat(mapper.dingTalkEffectAdmittedAt(7L, 11L, 201L)).isEqualTo(NOW);
            assertThat(mapper.dingTalkEffectAdmittedAt(7L, 22L, 201L)).isNull();
            assertThat(mapper.compareAndSetDelivery(11L, 1L, result("RETRYING"))).isZero();
            assertThat(mapper.compareAndSetDelivery(11L, 1L, result("SENT"))).isOne();
        }
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(booleans = {false, true})
    void onlyOwnedDingTalkRejectionCanConsumeTheCurrentFence(boolean secret) {
        String payload = secret ? "{\"notificationSecret\":{\"fixture\":true}}" : "{}";
        jdbc.update("""
                update message_delivery set channel='DINGTALK',dingtalk_effect_version=1,dingtalk_effect_at=?,
                    dingtalk_effect_reference='owned-attempt',dingtalk_policy_revision=3,channel_payload_snapshot=?::jsonb
                where id=201
                """, java.sql.Timestamp.from(NOW), payload);
        try (var session = sessions.openSession(true)) {
            var mapper = session.getMapper(MessageDeliveryMapper.class);
            var retry = result("RETRYING");
            retry.channelPayloadSnapshot = payload;
            assertThat(mapper.compareAndSetDingTalkRetryOutcome(22L, 1L, retry, secret)).isZero();
            assertThat(mapper.compareAndSetDingTalkRetryOutcome(11L, 0L, retry, secret)).isZero();
            assertThat(mapper.compareAndSetDingTalkRetryOutcome(11L, 1L, retry, !secret)).isZero();
            assertThat(mapper.compareAndSetDingTalkRetryOutcome(11L, 1L, result("SENT"), secret)).isZero();
            assertThat(mapper.dingTalkEffectAdmittedAt(7L, 11L, 201L)).isEqualTo(NOW);
            assertThat(mapper.compareAndSetDingTalkRetryOutcome(11L, 1L, retry, secret)).isOne();
            assertThat(mapper.compareAndSetDingTalkRetryOutcome(11L, 1L, retry, secret)).isZero();
            assertThat(mapper.dingTalkEffectAdmittedAt(7L, 11L, 201L)).isNull();
        }
    }

    @Test
    void inboxAdmissionIsScopedVersionedAndPreservesAnExistingReadReceipt() {
        try (var session = sessions.openSession(true)) {
            var mapper = session.getMapper(InboxMessageMapper.class);
            assertThat(mapper.insertIfAbsent(22L, 101L, 1L, inbox(501L, 201L))).isZero();
            var otherTenant = inbox(501L, 201L);
            otherTenant.tenantId = 8L;
            assertThat(mapper.insertIfAbsent(11L, 101L, 1L, otherTenant)).isZero();
            assertThat(mapper.insertIfAbsent(11L, 101L, 0L, inbox(501L, 201L))).isZero();
            assertThat(mapper.insertIfAbsent(11L, 101L, 1L, inbox(501L, 201L))).isOne();
            jdbc.update("update inbox_message set status='READ',read_at=now() where id=501");
            assertThat(mapper.insertIfAbsent(11L, 101L, 1L, inbox(502L, 201L))).isZero();
            assertThat(jdbc.queryForObject("select status from inbox_message where delivery_id=201", String.class)).isEqualTo("READ");
            assertThat(mapper.insertIfAbsent(22L, 102L, 1L, inbox(503L, 202L))).isOne();
            assertThat(jdbc.queryForObject("select count(*) from inbox_message", Integer.class)).isEqualTo(2);
            session.getMapper(MessageDeliveryMapper.class).compareAndSetDelivery(11L, 1L, result("SENT"));
            assertThat(mapper.insertIfAbsent(11L, 101L, 1L, inbox(504L, 201L))).isZero();
        }
    }

    @Test
    void deletionThatOwnsTheRootLockPreventsALaterInboxInsertion() throws Exception {
        try (var executor = Executors.newVirtualThreadPerTaskExecutor(); Connection deleting = source.getConnection()) {
            deleting.setAutoCommit(false);
            lockRoot(deleting);
            var insertion = executor.submit(() -> {
                try (var session = sessions.openSession(true)) {
                    session.getConnection().setClientInfo("ApplicationName", "notification-admission-waiter");
                    return session.getMapper(InboxMessageMapper.class).insertIfAbsent(11L, 101L, 1L, inbox(501L, 201L));
                }
            });
            awaitBlocked("notification-admission-waiter");
            deleteOwnedRequest(deleting);
            deleting.commit();
            assertThat(insertion.get(10, TimeUnit.SECONDS)).isZero();
            assertNoOrphanInbox();
        }
    }

    @Test
    void inboxRootLockMakesDeletionWaitAndThenDeleteTheCommittedEffect() throws Exception {
        try (var executor = Executors.newVirtualThreadPerTaskExecutor(); var admitting = sessions.openSession(false)) {
            assertThat(admitting.getMapper(InboxMessageMapper.class)
                    .insertIfAbsent(11L, 101L, 1L, inbox(501L, 201L))).isOne();
            var deletion = executor.submit(() -> {
                try (Connection deleting = source.getConnection()) {
                    deleting.setAutoCommit(false);
                    deleting.setClientInfo("ApplicationName", "notification-deletion-waiter");
                    lockRoot(deleting);
                    deleteOwnedRequest(deleting);
                    deleting.commit();
                }
                return true;
            });
            awaitBlocked("notification-deletion-waiter");
            admitting.commit();
            assertThat(deletion.get(10, TimeUnit.SECONDS)).isTrue();
            assertNoOrphanInbox();
        }
    }

    @Test
    void scopedRecoveryRootLockSerializesRootFirstCleanupBeforeChildChanges() throws Exception {
        try (var executor = Executors.newSingleThreadExecutor(); var recovery = sessions.openSession(false)) {
            var requests = recovery.getMapper(MessageRequestMapper.class);
            assertThat(requests.lockRequestForDeliveryRecovery(7L, 22L, 101L)).isNull();
            assertThat(requests.lockRequestForDeliveryRecovery(8L, 11L, 101L)).isNull();
            assertThat(requests.lockRequestForDeliveryRecovery(7L, 11L, 101L)).isEqualTo(101L);
            assertThat(recovery.getMapper(MessageDeliveryMapper.class).compareAndSetDelivery(11L, 1L, result("SENT"))).isOne();
            var cleanup = executor.submit(() -> {
                try (Connection connection = source.getConnection()) {
                    connection.setAutoCommit(false);
                    connection.setClientInfo("ApplicationName", "notification-root-cleanup-waiter");
                    lockRoot(connection);
                    try (var statement = connection.createStatement();
                            var rows = statement.executeQuery("select status from message_delivery where id=201")) {
                        rows.next();
                        String status = rows.getString(1);
                        connection.commit();
                        return status;
                    }
                }
            });
            awaitBlocked("notification-root-cleanup-waiter");
            recovery.commit();
            assertThat(cleanup.get(10, TimeUnit.SECONDS)).isEqualTo("SENT");
        }
    }

    private void awaitBlocked(String application) {
        await().atMost(Duration.ofSeconds(10)).untilAsserted(() -> assertThat(jdbc.queryForObject(
                "select count(*) from pg_stat_activity where application_name=? and wait_event_type='Lock'",
                Integer.class, application)).isPositive());
    }

    private void lockRoot(Connection connection) throws Exception {
        try (var statement = connection.createStatement(); var row = statement.executeQuery(
                "select id from message_request where tenant_id=7 and source_app_id=11 and id=101 for update")) {
            assertThat(row.next()).isTrue();
        }
    }

    private void deleteOwnedRequest(Connection connection) throws Exception {
        try (var statement = connection.createStatement()) {
            statement.executeUpdate("delete from inbox_message where tenant_id=7 and delivery_id=201");
            statement.executeUpdate("delete from message_delivery where tenant_id=7 and request_id=101");
            statement.executeUpdate("delete from message_request where tenant_id=7 and source_app_id=11 and id=101");
        }
    }

    private void assertNoOrphanInbox() {
        assertThat(jdbc.queryForObject("select count(*) from inbox_message where tenant_id=7 and delivery_id=201", Integer.class)).isZero();
        assertThat(jdbc.queryForObject("select count(*) from message_request where id=101", Integer.class)).isZero();
    }

    private MessageDeliveryEntity result(String status) {
        var next = new MessageDeliveryEntity();
        next.id = 201L; next.tenantId = 7L; next.requestId = 101L; next.status = status;
        next.bodySnapshot = "Body"; next.channelPayloadSnapshot = "{}"; next.attempts = 1;
        next.providerMessageId = "accepted-current"; next.updatedAt = NOW; next.versionNo = 2L;
        return next;
    }

    private InboxMessageEntity inbox(Long id, Long deliveryId) {
        var next = new InboxMessageEntity();
        next.id = id; next.tenantId = 7L; next.deliveryId = deliveryId;
        next.recipientType = "CUSTOMER"; next.recipientId = "fixture-recipient";
        next.title = "Title"; next.content = "Body"; next.contentFormat = "PLAIN_TEXT";
        next.bizType = "technical"; next.bizId = "admission-test"; next.actionPayload = "{}";
        next.status = "UNREAD"; next.createdAt = NOW; next.updatedAt = NOW;
        return next;
    }
}
