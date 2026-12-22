package io.saasforge.notification.adapter.metadata;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.MybatisSqlSessionFactoryBuilder;
import io.saasforge.metadatachange.adapter.persistence.mybatis.MetadataResourceHeadMapper;
import io.saasforge.metadatachange.adapter.persistence.mybatis.MetadataRevisionMapper;
import io.saasforge.metadatachange.adapter.persistence.mybatis.MybatisMetadataRevisionRepository;
import io.saasforge.metadatachange.application.MetadataChangeService;
import io.saasforge.metadatachange.core.MetadataResourceRegistry;
import io.saasforge.metadatachange.core.MetadataSnapshotCodec;
import io.saasforge.metadatarelease.adapter.publication.mybatis.MetadataPublicationHeadMapper;
import io.saasforge.metadatarelease.adapter.publication.mybatis.MybatisMetadataPublicationHeadRepository;
import io.saasforge.notification.application.MessageEventRulePublicationCoordinator;
import io.saasforge.notification.application.NotificationRuleCatalog;
import io.saasforge.notification.adapter.persistence.mybatis.MessageEventRuleMapper;
import io.saasforge.notification.adapter.persistence.mybatis.MybatisPlusNotificationRepository;
import io.saasforge.notification.domain.MessageEventRule;
import io.saasforge.notification.domain.MessageEventRuleStatus;
import io.saasforge.notification.domain.MessageTriggerKey;
import io.saasforge.security.AppContext;
import io.saasforge.security.PermissionDecision;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityActor;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Set;
import org.apache.ibatis.datasource.pooled.PooledDataSource;
import org.apache.ibatis.mapping.Environment;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mybatis.spring.SqlSessionTemplate;
import org.mybatis.spring.transaction.SpringManagedTransactionFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

@Testcontainers
class MessageEventRulePublicationPostgresTest {
    @Container static final PostgreSQLContainer DB = new PostgreSQLContainer("postgres:16-alpine");
    static io.saasforge.notification.adapter.persistence.mybatis.NotificationMqRuleReferenceMapper mqReferences;
    static final Clock CLOCK = Clock.fixed(Instant.parse("2026-10-02T11:00:00Z"), ZoneOffset.UTC);
    static JdbcTemplate jdbc;
    static TransactionTemplate tx;
    static MybatisPlusNotificationRepository repository;
    static MessageEventRulePublicationCoordinator publication;
    static io.saasforge.metadatachange.port.MetadataRevisionRepository history;
    static io.saasforge.metadatarelease.port.publication.MetadataPublicationHeadRepository heads;
    static MessageEventRuleMetadataSchema schema;
    static javax.sql.DataSource dataSource;

    @BeforeAll static void setup() throws Exception {
        var ds = new PooledDataSource("org.postgresql.Driver", DB.getJdbcUrl(), DB.getUsername(), DB.getPassword());
        dataSource = ds;
        jdbc = new JdbcTemplate(ds);
        io.saasforge.testsupport.PlatformSchemaFixture.initialize(ds);
        for (long app : List.of(2L, 3L)) for (long tenant : List.of(9L, 10L)) io.saasforge.testsupport.PlatformSchemaFixture.seedScope(ds, app, tenant);
        var config = new MybatisConfiguration(); config.setMapUnderscoreToCamelCase(true);
        config.setEnvironment(new Environment("test", new SpringManagedTransactionFactory(), ds));
        for (var mapper : List.of(io.saasforge.notification.adapter.persistence.mybatis.MessageTemplateMapper.class,
                MessageEventRuleMapper.class, io.saasforge.notification.adapter.persistence.mybatis.MessageRequestMapper.class,
                io.saasforge.notification.adapter.persistence.mybatis.NotificationMqRuleReferenceMapper.class, MetadataResourceHeadMapper.class, MetadataRevisionMapper.class, MetadataPublicationHeadMapper.class)) config.addMapper(mapper);
        var session = new SqlSessionTemplate(new MybatisSqlSessionFactoryBuilder().build(config));
        mqReferences = session.getMapper(io.saasforge.notification.adapter.persistence.mybatis.NotificationMqRuleReferenceMapper.class);
        repository = new MybatisPlusNotificationRepository( session.getMapper(io.saasforge.notification.adapter.persistence.mybatis.MessageTemplateMapper.class), session.getMapper(MessageEventRuleMapper.class),
                session.getMapper(io.saasforge.notification.adapter.persistence.mybatis.MessageRequestMapper.class), mock(io.saasforge.notification.adapter.persistence.mybatis.MessageDeliveryMapper.class),
                mock(io.saasforge.notification.adapter.persistence.mybatis.InboxMessageMapper.class), mock(io.saasforge.notification.adapter.persistence.mybatis.MessageChannelAccountMapper.class));
        history = new MybatisMetadataRevisionRepository(session.getMapper(MetadataResourceHeadMapper.class), session.getMapper(MetadataRevisionMapper.class), io.saasforge.metadatachange.port.MetadataSnapshotCache.direct());
        heads = new MybatisMetadataPublicationHeadRepository(session.getMapper(MetadataPublicationHeadMapper.class));
        schema = new MessageEventRuleMetadataSchema(new MetadataSnapshotCodec());
        var access = new MessageEventRuleMetadataAccessPolicy((c, r) -> c.hasPermission(r.permissionCode()) ? PermissionDecision.allowed() : PermissionDecision.denied("DENIED", "Denied"));
        var registry = new MetadataResourceRegistry(List.of(schema), List.of(access));
        publication = new MessageEventRulePublicationCoordinator(repository, heads, history, new MetadataChangeService(history, registry, CLOCK), schema, access,
                CLOCK);
        tx = new TransactionTemplate(new DataSourceTransactionManager(ds));
    }
    @BeforeEach void reset() {
        jdbc.execute("truncate audit_log, metadata_publication_action, metadata_publication_head, metadata_resource_revision, metadata_resource_head, message_event_rule, message_request");
    }

    @Test void admissionLocksOnePublishedProjectionAndConcurrentPublicationOnlyChangesLaterSelections() throws Exception {
        var context = context(2L,9L);
        var draft = tx.execute(state -> publication.create(context,rule(711L,2L,9L,"Initial").withMqBindingCode("kafka-jobs")));
        var first = publication.head(context,draft);
        var active = tx.execute(state -> publication.publish(context,draft.id(),draft.tenantId(),first.draftRevisionId(),first.draftRevisionId().toString(),row -> {}));
        tx.executeWithoutResult(state -> publication.update(context,active.withMqBindingCode("rocket-jobs"),publication.head(context,active).versionNo()));
        var next = publication.head(context,active);
        try (var executor = java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor()) {
            var future = new java.util.concurrent.atomic.AtomicReference<java.util.concurrent.Future<MessageEventRule>>();
            var selection = tx.execute(state -> {
                var admitted = publication.runtimeSelection(context,active);
                future.set(executor.submit(() -> tx.execute(other -> publication.publish(context,active.id(),active.tenantId(),next.draftRevisionId(),next.draftRevisionId().toString(),row -> {}))));
                org.awaitility.Awaitility.await().atMost(java.time.Duration.ofSeconds(10)).until(() -> jdbc.queryForObject(
                        "select count(*) from pg_stat_activity where wait_event_type='Lock' and query like '%message_event_rule%'",Long.class)>0);
                assertThat(future.get().isDone()).isFalse();
                assertThat(admitted.rule().mqBindingCode()).isEqualTo("kafka-jobs");
                assertThat(admitted.revisionId()).isEqualTo(first.draftRevisionId());
                return admitted;
            });
            assertThat(future.get().get(10,java.util.concurrent.TimeUnit.SECONDS).mqBindingCode()).isEqualTo("rocket-jobs");
            assertThat(selection.rule().mqBindingCode()).isEqualTo("kafka-jobs");
            assertThatThrownBy(() -> tx.execute(state -> publication.runtimeSelection(context,active))).hasMessageContaining("changed");
        }
    }

    @org.springframework.context.annotation.Configuration(proxyBeanMethods = false)
    @org.springframework.transaction.annotation.EnableTransactionManagement
    static class SelectionTransactions { }

    @Test void staleSelectionReleasesItsAttemptedLockBeforeReselecting() {
        var context = context(2L, 9L);
        var draft = tx.execute(state -> publication.create(context, rule(712L, 2L, 9L, "Before").withMqBindingCode("kafka-jobs")));
        var head = publication.head(context, draft);
        var observed = tx.execute(state -> publication.publish(context, draft.id(), draft.tenantId(), head.draftRevisionId(), head.draftRevisionId().toString(), row -> {}));
        tx.executeWithoutResult(state -> publication.update(context, observed.withMqBindingCode("rocket-jobs"), publication.head(context, observed).versionNo()));
        var next = publication.head(context, observed);
        var current = tx.execute(state -> publication.publish(context, observed.id(), observed.tenantId(), next.draftRevisionId(), next.draftRevisionId().toString(), row -> {}));
        try (var beans = new org.springframework.context.annotation.AnnotationConfigApplicationContext();
                var workers = java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor()) {
            beans.register(SelectionTransactions.class);
            beans.registerBean(org.springframework.transaction.PlatformTransactionManager.class, () -> new DataSourceTransactionManager(dataSource));
            beans.registerBean(MessageEventRulePublicationCoordinator.class, () -> publication);
            beans.refresh();
            var proxied = beans.getBean(MessageEventRulePublicationCoordinator.class);
            tx.executeWithoutResult(state -> {
                assertThatThrownBy(() -> proxied.runtimeSelection(context, observed)).hasMessageContaining("changed");
                var competing = workers.submit(() -> tx.execute(other -> repository.lockExactEventRule(current.appId(), current.tenantId(), current.id()).orElseThrow()));
                assertThat(competing).succeedsWithin(Duration.ofSeconds(3)).satisfies(row -> assertThat(row.mqBindingCode()).isEqualTo("rocket-jobs"));
                var admitted = proxied.runtimeSelection(context, current);
                assertThat(admitted.revisionId()).isEqualTo(next.draftRevisionId());
                assertThat(admitted.rule().mqBindingCode()).isEqualTo("rocket-jobs");
            });
        }
    }

    @ParameterizedTest @ValueSource(longs = {2, 3})
    void mqSelectionIsOwnedPublishedAndDoesNotRewritePreviousContent(long app) {
        var context = context(app, 9L);
        var draft = tx.execute(s -> publication.create(context, rule(701L, app, 9L, "MQ rule").withMqBindingCode("notice-kafka-a-jobs")));
        var head = publication.head(context, draft);
        var active = tx.execute(s -> publication.publish(context, draft.id(), draft.tenantId(), head.draftRevisionId(), head.draftRevisionId().toString(), row -> {}));
        assertThat(mqReferences.hasPublishedReference(app,"notice-kafka-a-jobs")).isTrue();
        assertThat(mqReferences.hasPublishedReference(app == 2L ? 3L : 2L,"notice-kafka-a-jobs")).isFalse();
        var previous = jdbc.queryForMap("select * from metadata_resource_revision where id=?", head.draftRevisionId());
        var changed = active.withMqBindingCode("notice-rocket-a-jobs");
        tx.executeWithoutResult(s -> publication.update(context, changed, publication.head(context, active).versionNo()));
        assertThat(repository.findEnabledEventRules(app, 9L, active.triggerKey())).singleElement()
                .satisfies(row -> assertThat(row.mqBindingCode()).isEqualTo("notice-kafka-a-jobs"));
        assertThat(publication.editable(context, active).mqBindingCode()).isEqualTo("notice-rocket-a-jobs");
        var next = publication.head(context, active);
        tx.executeWithoutResult(s -> publication.publish(context, active.id(), active.tenantId(), next.draftRevisionId(), next.draftRevisionId().toString(), row -> {}));
        assertThat(repository.findExactEventRule(app, 9L, active.id()).orElseThrow().mqBindingCode()).isEqualTo("notice-rocket-a-jobs");
        assertThat(repository.findExactEventRule(app == 2L ? 3L : 2L, 9L, active.id())).isEmpty();
        assertThat(jdbc.queryForMap("select * from metadata_resource_revision where id=?", head.draftRevisionId())).isEqualTo(previous);
        assertThat(mqReferences.hasPublishedReference(app,"notice-kafka-a-jobs")).isFalse();
        assertThat(mqReferences.hasPublishedReference(app,"notice-rocket-a-jobs")).isTrue();
        tx.executeWithoutResult(state -> publication.setEnabled(context,io.saasforge.metadata.MetadataScope.TENANT,active.id(),false,row -> {}));
        assertThat(mqReferences.hasPublishedReference(app,"notice-rocket-a-jobs")).isFalse();
    }

    @ParameterizedTest @ValueSource(longs = {2, 3})
    void insertAdmissionKeepsRoutingProofAndCannotChangeItLater(long app) {
        var request = request(app);
        assertThat(Boolean.TRUE.equals(tx.execute(s -> repository.saveRequestIfAbsent(request)))).isTrue();
        var stored = repository.findRequestById(9L, app, request.id()).orElseThrow();
        assertThat(stored.ruleRevisionId()).isEqualTo(401L);
        assertThat(stored.mqBindingCode()).isEqualTo("notice-rocket-a-jobs");
        assertThat(repository.findRequestById(9L, app == 2L ? 3L : 2L, request.id())).isEmpty();
        tx.executeWithoutResult(s -> repository.saveRequest(stored.complete(CLOCK.instant())));
        assertThatThrownBy(() -> jdbc.update("update message_request set mq_binding_code='notice-kafka-a-jobs' where id=?", request.id()))
                .hasMessageContaining("NOTIFICATION_ROUTING_SOURCE_IMMUTABLE");
        assertThat(repository.findRequestById(9L, app, request.id()).orElseThrow().createdById()).isNull();
    }

    @Test
    void databaseRejectsRevisionProofWithoutItsRuleIdentity() {
        var request = request(2L);
        tx.executeWithoutResult(s -> repository.saveRequest(request));
        assertThatThrownBy(() -> jdbc.update("""
                insert into message_request
                select (jsonb_populate_record(null::message_request, to_jsonb(r) ||
                    jsonb_build_object('id', 992, 'idempotency_key', 'invalid-proof', 'rule_id', null))).*
                from message_request r where id=?
                """, request.id())).isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
    }

    private static io.saasforge.notification.domain.MessageRequest request(long app) {
        return io.saasforge.notification.domain.MessageRequest.create(991L, 9L, app,
                io.saasforge.notification.domain.MessageRequestSource.EVENT, "event-991", "fixture.ready", 701L,
                io.saasforge.notification.domain.MessageType.TRANSACTIONAL, "fixture", "1", "routing-admission", "{}", null,
                "trace-991", "SYSTEM", null, "event:event-991", CLOCK.instant()).withRoutingSource(401L, "notice-rocket-a-jobs");
    }
    @Test void draftsDoNotChangeRoutingAndPublicationUsesExactDraft() {
        var context = context(2L, 9L);
        var first = tx.execute(s -> publication.create(context, rule(100L, 2L, 9L, "First")));
        assertThat(first.status()).isEqualTo(MessageEventRuleStatus.DRAFT);
        assertThat(repository.findEnabledEventRules(2L, 9L, first.triggerKey())).isEmpty();
        var head = publication.head(context, first);
        var active = tx.execute(s -> publication.publish(context, first.id(), first.tenantId(), head.draftRevisionId(), head.draftRevisionId().toString(), draft -> { }));
        var edited = active.update("Second", active.triggerKey(), 0, "{}", "[]", "[]", "[]", "{}", null, null, 42L, CLOCK.instant());
        tx.execute(s -> publication.update(context, edited, publication.head(context, active).versionNo()));
        assertThat(repository.findEnabledEventRules(2L, 9L, active.triggerKey())).singleElement().satisfies(rule -> assertThat(rule.ruleName()).isEqualTo("First"));
        assertThat(publication.editable(context, active).ruleName()).isEqualTo("Second");
        assertThatThrownBy(() -> tx.execute(s -> publication.publish(context, first.id(), first.tenantId(), head.draftRevisionId(), head.draftRevisionId().toString(), draft -> { })))
                .isInstanceOf(io.saasforge.error.ApplicationException.class);
    }
    @Test void publicationValidationOrActionFailureLeavesRuntimeAndDraftUnchanged() {
        var context = context(2L, 9L);
        var draft = tx.execute(s -> publication.create(context, rule(100L, 2L, 9L, "First")));
        var head = publication.head(context, draft);
        assertThatThrownBy(() -> tx.execute(s -> publication.publish(context, draft.id(), draft.tenantId(), head.draftRevisionId(), head.draftRevisionId().toString(), row -> { throw new IllegalArgumentException("invalid binding"); })))
                .hasMessage("invalid binding");
        jdbc.execute("alter table metadata_publication_action add constraint reject_rule_publish check (published_by <> 42)");
        try {
            assertThatThrownBy(() -> tx.execute(s -> publication.publish(context, draft.id(), draft.tenantId(), head.draftRevisionId(), head.draftRevisionId().toString(), row -> { }))).isInstanceOf(RuntimeException.class);
            assertThat(repository.findEventRuleById(2L, 9L, draft.id()).orElseThrow().status()).isEqualTo(MessageEventRuleStatus.DRAFT);
            assertThat(publication.head(context, draft).draftRevisionId()).isEqualTo(head.draftRevisionId());
        } finally { jdbc.execute("alter table metadata_publication_action drop constraint reject_rule_publish"); }
    }
    @Test void appTenantBoundariesAndDraftCompareAndSetAreEnforced() {
        var context = context(2L, 9L);
        var first = tx.execute(s -> publication.create(context, rule(100L, 2L, 9L, "First")));
        tx.execute(s -> publication.create(context(3L, 9L), rule(101L, 3L, 9L, "Other App")));
        tx.execute(s -> publication.create(context(2L, 10L), rule(102L, 2L, 10L, "Other Tenant")));
        var head = publication.head(context, first);
        assertThatThrownBy(() -> tx.execute(s -> publication.update(context, first, 0))).isInstanceOf(io.saasforge.error.ApplicationException.class);
        assertThatThrownBy(() -> tx.execute(s -> publication.publish(context(3L, 9L), first.id(), first.tenantId(), head.draftRevisionId(), head.draftRevisionId().toString(), row -> { }))).isInstanceOf(io.saasforge.error.ApplicationException.class);
        assertThatThrownBy(() -> tx.execute(s -> publication.publish(context(2L, 10L), first.id(), first.tenantId(), head.draftRevisionId(), head.draftRevisionId().toString(), row -> { }))).isInstanceOf(io.saasforge.error.ApplicationException.class);
    }
    @Test void nativeStatusActionsKeepPendingDraftAndRejectMismatchedIdentity() {
        var context = context(2L, 9L);
        var draft = tx.execute(s -> publication.create(context, rule(100L, 2L, 9L, "Published")));
        var head = publication.head(context, draft);
        var active = tx.execute(s -> publication.publish(context, draft.id(), draft.tenantId(), head.draftRevisionId(), head.draftRevisionId().toString(), row -> { }));
        tx.execute(s -> publication.update(context, active.update("Pending", active.triggerKey(), 0, "{}", "[]", "[]", "[]", "{}", null, null, 42L, CLOCK.instant()), publication.head(context, active).versionNo()));
        var pending = publication.head(context, active).draftRevisionId();
        tx.execute(s -> publication.setEnabled(context, io.saasforge.metadata.MetadataScope.TENANT, active.id(), false, row -> { }));
        assertThat(repository.findExactEventRule(2L, 9L, 100L).orElseThrow().ruleName()).isEqualTo("Published");
        assertThat(publication.head(context, active).draftRevisionId()).isEqualTo(pending);
        assertThat(jdbc.queryForObject("select count(*) from audit_log where resource_type='MESSAGE_EVENT_RULE' and resource_id='100' and actor_id=42", Long.class)).isZero();
        var disabled = repository.findExactEventRule(2L, 9L, 100L).orElseThrow();
        assertThatThrownBy(() -> tx.executeWithoutResult(s -> repository.verifyEventRuleStatusTransition(active, disabled, head.draftRevisionId(), context(3L, 9L), CLOCK.instant())))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> tx.executeWithoutResult(s -> repository.verifyEventRuleStatusTransition(active, disabled, pending, context, CLOCK.instant())))
                .isInstanceOf(IllegalArgumentException.class);
        var wrongOwner = rule(100L, 2L, 10L, "Other tenant");
        assertThatThrownBy(() -> tx.executeWithoutResult(s -> repository.verifyEventRuleStatusTransition(wrongOwner, disabled, head.draftRevisionId(), context, CLOCK.instant())))
                .isInstanceOf(IllegalArgumentException.class);
        tx.execute(s -> publication.publish(context, active.id(), active.tenantId(), pending, pending.toString(), row -> { }));
        tx.execute(s -> publication.setEnabled(context, io.saasforge.metadata.MetadataScope.TENANT, active.id(), true, row -> { }));
        var enabled = repository.findExactEventRule(2L, 9L, active.id()).orElseThrow();
        assertThat(enabled.status()).isEqualTo(MessageEventRuleStatus.ENABLED);
        assertThat(publication.head(context, enabled).publishedRevisionId()).isEqualTo(pending);
        assertThat(jdbc.queryForObject("select count(*) from audit_log", Long.class)).isZero();
    }
    @Test void publicationClearsNullableTriggerAndBusinessFilters() {
        var context = context(2L, 9L);
        var original = MessageEventRule.enabled(100L, 2L, 9L, "same", "Action", MessageTriggerKey.action("action", io.saasforge.event.action.ActionOutcome.SUCCEEDED, 1), 0,
                "{}", "[]", "[]", "[]", "{}", "{}", "record", "one", 42L, CLOCK.instant());
        var draft = tx.execute(s -> publication.create(context, original));
        var first = publication.head(context, draft);
        var active = tx.execute(s -> publication.publish(context, 100L, 9L, first.draftRevisionId(), first.draftRevisionId().toString(), row -> { }));
        tx.execute(s -> publication.update(context, active.update("Event", MessageTriggerKey.event("event", 1), 0, "{}", "[]", "[]", "[]", "{}", null, null, 42L, CLOCK.instant()), publication.head(context, active).versionNo()));
        var second = publication.head(context, active);
        tx.execute(s -> publication.publish(context, 100L, 9L, second.draftRevisionId(), second.draftRevisionId().toString(), row -> { }));
        var changed = repository.findExactEventRule(2L, 9L, 100L).orElseThrow();
        assertThat(changed.triggerOutcome()).isNull();
        assertThat(changed.bizType()).isNull();
        assertThat(changed.bizId()).isNull();
    }
    @Test void editorPaginationFiltersDraftFieldsBeforePagingAndKeepsScopeBoundaries() {
        var context = context(2L, 9L);
        for (long id = 100; id < 105; id++) {
            final long key = id;
            var rule = MessageEventRule.enabled(key, 2L, 9L, "rule_" + key, "Original", MessageTriggerKey.event("event", 1), 0,
                    "{}", "[]", "[]", "[]", "{}", "{}", null, null, 42L, CLOCK.instant());
            var draft = tx.execute(s -> publication.create(context, rule));
            tx.execute(s -> publication.update(context, draft.update("Needle " + key, draft.triggerKey(), 0, "{}", "[]", "[]", "[]", "{}", null, null, 42L, CLOCK.instant()), 1));
        }
        tx.execute(s -> publication.create(context(3L, 9L), rule(200L, 3L, 9L, "Needle Other App")));
        tx.execute(s -> publication.create(context(2L, 10L), rule(201L, 2L, 10L, "Needle Other Tenant")));
        var first = publication.list(new io.saasforge.notification.application.ListMessageEventRulesQuery(context, io.saasforge.metadata.MetadataScope.TENANT, "Needle", MessageEventRuleStatus.DRAFT, 1, 2));
        var second = publication.list(new io.saasforge.notification.application.ListMessageEventRulesQuery(context, io.saasforge.metadata.MetadataScope.TENANT, "Needle", MessageEventRuleStatus.DRAFT, 2, 2));
        var last = publication.list(new io.saasforge.notification.application.ListMessageEventRulesQuery(context, io.saasforge.metadata.MetadataScope.TENANT, "Needle", MessageEventRuleStatus.DRAFT, 3, 2));
        assertThat(first.total()).isEqualTo(5);
        assertThat(first.items()).extracting(MessageEventRule::id).containsExactly(104L, 103L);
        assertThat(second.items()).extracting(MessageEventRule::id).containsExactly(102L, 101L);
        assertThat(last.items()).extracting(MessageEventRule::id).containsExactly(100L);
        assertThat(publication.list(new io.saasforge.notification.application.ListMessageEventRulesQuery(context, io.saasforge.metadata.MetadataScope.TENANT, "Original", null, 1, 20)).total()).isZero();
    }
    @ParameterizedTest @ValueSource(longs = {2L, 3L})
    void independentCatalogReadersObserveCommittedStatusAndNeverPublishRolledBackSelection(long app) {
        long otherApp = app == 2L ? 3L : 2L;
        var active = publish(app * 100, app, 9L);
        var otherTenant = publish(app * 100 + 1, app, 10L);
        var other = publish(otherApp * 100, otherApp, 9L);
        var firstReader = new NotificationRuleCatalog(repository);
        var secondReader = new NotificationRuleCatalog(repository);
        assertThat(firstReader.find(app, 9L, active.triggerKey())).extracting(MessageEventRule::id).containsExactly(active.id());
        assertThat(secondReader.find(app, 9L, active.triggerKey())).extracting(MessageEventRule::id).containsExactly(active.id());

        tx.executeWithoutResult(status -> {
            publication.setEnabled(context(app, 9L), io.saasforge.metadata.MetadataScope.TENANT, active.id(), false, row -> { });
            assertThat(firstReader.find(app, 9L, active.triggerKey())).isEmpty();
            // A different thread acquires a separate database connection and sees only committed rows.
            assertThat(java.util.concurrent.CompletableFuture.supplyAsync(() -> secondReader.find(app, 9L, active.triggerKey()))
                    .orTimeout(10, java.util.concurrent.TimeUnit.SECONDS).join())
                    .extracting(MessageEventRule::id).containsExactly(active.id());
            status.setRollbackOnly();
        });
        assertThat(firstReader.find(app, 9L, active.triggerKey())).extracting(MessageEventRule::id).containsExactly(active.id());
        assertThat(secondReader.find(app, 9L, active.triggerKey())).extracting(MessageEventRule::id).containsExactly(active.id());
        assertThat(jdbc.queryForObject("select count(*) from audit_log where resource_type='MESSAGE_EVENT_RULE' and resource_id=?::text", Long.class, active.id())).isZero();

        tx.executeWithoutResult(status -> publication.setEnabled(context(app, 9L), io.saasforge.metadata.MetadataScope.TENANT, active.id(), false, row -> { }));
        assertThat(firstReader.find(app, 9L, active.triggerKey())).isEmpty();
        assertThat(secondReader.find(app, 9L, active.triggerKey())).isEmpty();
        assertThat(secondReader.find(app, 10L, active.triggerKey())).extracting(MessageEventRule::id).containsExactly(otherTenant.id());
        assertThat(secondReader.find(otherApp, 9L, active.triggerKey())).extracting(MessageEventRule::id).containsExactly(other.id());
        assertThat(jdbc.queryForObject("select count(*) from audit_log where resource_type='MESSAGE_EVENT_RULE' and resource_id=?::text", Long.class, active.id())).isZero();

        tx.executeWithoutResult(status -> publication.setEnabled(context(app, 9L), io.saasforge.metadata.MetadataScope.TENANT, active.id(), true, row -> { }));
        assertThat(firstReader.find(app, 9L, active.triggerKey())).extracting(MessageEventRule::id).containsExactly(active.id());
        assertThat(secondReader.find(app, 9L, active.triggerKey())).extracting(MessageEventRule::id).containsExactly(active.id());
    }

    @ParameterizedTest @ValueSource(longs = {2, 3})
    void appOwnerStatusKeepsItsTrustedMaintenanceActorWithoutCentralWrites(long app) {
        var original = context(app, 9L);
        var draft = tx.execute(status -> publication.create(original, rule(501L, app, null, "App rule")));
        var head = publication.head(original, draft);
        var active = tx.execute(status -> publication.publish(original, draft.id(), null, head.draftRevisionId(), head.draftRevisionId().toString(), row -> {}));
        tx.executeWithoutResult(status -> publication.setEnabled(original, io.saasforge.metadata.MetadataScope.APP, active.id(), false, row -> {}));
        var before = repository.findExactEventRule(app, null, active.id()).orElseThrow();
        assertThat(before.status()).isEqualTo(MessageEventRuleStatus.DISABLED);
        assertThat(before.updatedBy()).isEqualTo(42L);
        jdbc.execute("alter table audit_log add constraint test_status_no_central_write check(false) not valid");
        try {
            tx.executeWithoutResult(status -> publication.setEnabled(original,
                    io.saasforge.metadata.MetadataScope.APP, active.id(), true, row -> {}));
            var enabled = repository.findExactEventRule(app, null, active.id()).orElseThrow();
            assertThat(enabled.status()).isEqualTo(MessageEventRuleStatus.ENABLED);
            assertThat(enabled.versionNo()).isEqualTo(before.versionNo() + 1);
            assertThat(enabled.updatedBy()).isEqualTo(42L);
            assertThat(enabled.createdBy()).isEqualTo(before.createdBy());
            assertThat(publication.head(original, enabled).publishedRevisionId()).isEqualTo(head.draftRevisionId());
            assertThat(jdbc.queryForObject("select count(*) from audit_log", Long.class)).isZero();
        } finally { jdbc.execute("alter table audit_log drop constraint test_status_no_central_write"); }
    }

    private static MessageEventRule publish(long id, long app, long tenant) {
        var draft = tx.execute(status -> publication.create(context(app, tenant), rule(id, app, tenant, "Published")));
        var head = publication.head(context(app, tenant), draft);
        return tx.execute(status -> publication.publish(context(app, tenant), id, tenant,
                head.draftRevisionId(), head.draftRevisionId().toString(), row -> { }));
    }

    private static MessageEventRule rule(Long id, Long app, Long tenant, String name) {
        return MessageEventRule.enabled(id, app, tenant, "same", name, MessageTriggerKey.event("event", 1), 0, "{}", "[]", "[]", "[]", "{}", "{}", null, null, 42L, CLOCK.instant());
    }
    private static SecurityContext context(Long app, Long tenant) {
        return new SecurityContext(new TenantContext(tenant, "test", "PLATFORM", "Test", 1), new AppContext(app, "test", "Test", 1),
                new SecurityActor(PrincipalType.SYS_USER, 42L, "Editor", "INTERNAL"), Set.of(), Set.of("notification:message:read", "notification:message:manage"), List.of(), "test").withSessionId(99L);
    }
}
