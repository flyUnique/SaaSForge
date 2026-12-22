package io.saasforge.app.im;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.agent.application.AgentRunSubmissionService;
import io.saasforge.agent.application.runtime.AgentRunCancellationService;
import io.saasforge.agent.application.thread.AgentThreadService;
import io.saasforge.agent.core.approval.AgentApprovalMode;
import io.saasforge.agent.core.capability.AgentCapabilityRiskLevel;
import io.saasforge.agent.core.definition.AgentAlias;
import io.saasforge.agent.core.definition.AgentAliasStatus;
import io.saasforge.agent.core.definition.AgentDefinition;
import io.saasforge.agent.core.definition.AgentExecutionMode;
import io.saasforge.agent.core.definition.AgentRelease;
import io.saasforge.agent.core.definition.AgentReleaseContent;
import io.saasforge.agent.core.policy.AgentRetentionPolicy;
import io.saasforge.agent.core.policy.AgentTimingPolicy;
import io.saasforge.metadata.MetadataOwner;
import io.saasforge.agent.core.thread.AgentDataClassification;
import io.saasforge.agent.port.payload.AgentPayloadCodec;
import io.saasforge.agent.port.metadata.AgentAliasRepository;
import io.saasforge.agent.port.metadata.AgentDefinitionRepository;
import io.saasforge.agent.port.metadata.AgentReleaseRepository;
import io.saasforge.agent.port.runtime.AgentCurrentSecurityContextResolver;
import io.saasforge.agent.port.runtime.AgentMessageRepository;
import io.saasforge.agent.port.runtime.AgentRunRepository;
import io.saasforge.agent.port.runtime.AgentRunResultRepository;
import io.saasforge.agent.port.runtime.AgentThreadRepository;
import io.saasforge.ai.application.GovernedModelTurnService;
import io.saasforge.app.SaaSForgeApplication;
import io.saasforge.app.im.agent.ImAgentBridge;
import io.saasforge.app.im.security.ImApplicationPolicy;
import io.saasforge.app.im.security.ImIdentityAdapter;
import io.saasforge.app.im.security.PersistentImIdentitySnapshotStore;
import io.saasforge.asynctask.port.AsyncJobTrigger;
import io.saasforge.authsession.application.CreateRefreshSessionCommand;
import io.saasforge.authsession.application.RefreshSessionService;
import io.saasforge.authsession.domain.RefreshClientType;
import io.saasforge.iam.application.IamAuthenticationService;
import io.saasforge.im.adapter.json.JsonImContentCodec;
import io.saasforge.im.application.ImAccess;
import io.saasforge.im.application.ImConfigurationService;
import io.saasforge.im.application.ImConversationService;
import io.saasforge.im.application.ImMessageService;
import io.saasforge.im.application.ImSubmissionGuard;
import io.saasforge.im.core.ImChannelType;
import io.saasforge.im.core.ImContent;
import io.saasforge.im.core.ImDispatch;
import io.saasforge.im.core.ImException;
import io.saasforge.im.core.ImExecutionIdentity;
import io.saasforge.im.core.ImScope;
import io.saasforge.im.core.ImVisibility;
import io.saasforge.im.port.ImAgentPort;
import io.saasforge.im.port.ImAttachmentPort;
import io.saasforge.im.port.ImDispatchRepository;
import io.saasforge.im.port.ImIdentityPort;
import io.saasforge.im.port.ImMessageRepository;
import io.saasforge.im.port.ImContentCodec;
import io.saasforge.security.AppContext;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.support.TransactionOperations;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Real IAM/session + Agent Thread/Run/AsyncJob + IM rows. Only automatic execution/model is
 * controlled.
 */
@SpringBootTest(
        classes = SaaSForgeApplication.class,
        webEnvironment = SpringBootTest.WebEnvironment.NONE,
        properties = {
            "saasforge.redis.enabled=false",
            "saasforge.messaging.enabled=false",
            "saasforge.ocr.enabled=false",
            "saasforge.sandbox.enabled=false",
            "saasforge.ai.enabled=false",
            "saasforge.agent.platform-hard-policy.execution-enabled=true",
        })
@Import(ImProductionAgentRegistrationTest.Boundaries.class)
@Testcontainers
@org.springframework.test.annotation.DirtiesContext(
        classMode = org.springframework.test.annotation.DirtiesContext.ClassMode.AFTER_CLASS)
class ImProductionAgentRegistrationTest {
    // JUnit lifecycle methods run before Testcontainers' afterAll callback stops the class
    // database.
    @org.junit.jupiter.api.AfterAll
    static void closeApplicationBeforeDatabase(
            @Autowired org.springframework.context.ConfigurableApplicationContext context) {
        assertThat(POSTGRES.isRunning()).isTrue();
        new org.springframework.test.context.TestContextManager(
                        ImProductionAgentRegistrationTest.class)
                .getTestContext()
                .markApplicationContextDirty(
                        org.springframework.test.annotation.DirtiesContext.HierarchyMode
                                .EXHAUSTIVE);
        assertThat(context.isActive()).isFalse();
    }

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:16-alpine");

    static final AtomicLong IDS = new AtomicLong(95000000L);
    @Autowired ApplicationContext beans;
    @Autowired JdbcTemplate jdbc;
    @Autowired ImConfigurationService configurations;
    @Autowired ImConversationService conversations;
    @Autowired ImMessageService messages;
    @Autowired ImIdentityPort identities;
    SecurityContext actor;
    ImAgentBridge bridge;
    Long definitionId;
    final ImScope scope = new ImScope(950101L, 950201L);

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
    }

    @BeforeEach
    void setup() {
        jdbc.update(
                "insert into sys_app(id, app_code, app_name, app_type, status, config_payload,"
                        + " created_at, updated_at, version_no) values (950201,'im-test','IM"
                        + " Test','BUSINESS','ACTIVE','{}',now(),now(),0) on conflict do nothing");
        jdbc.update(
                "insert into"
                    + " sys_tenant(id,tenant_code,tenant_name,tenant_type,status,isolation_mode,created_at,updated_at)"
                    + " values (950101,'im-test','IM"
                    + " Test','ORGANIZATION','ACTIVE','SHARED_SCHEMA',now(),now()) on conflict"
                    + " do nothing");
        jdbc.update(
                "insert into"
                    + " sys_tenant_app(id,tenant_id,app_id,status,config_payload,enabled_at,created_at,updated_at,version_no)"
                    + " values (950202,950101,950201,'ACTIVE','{}',now(),now(),now(),0) on conflict"
                    + " do nothing");
        jdbc.update(
                "insert into"
                    + " sys_user(id,user_type,username,password_hash,display_name,status,mfa_enabled,created_at,updated_at,"
                    + "created_by_type,created_by_id,created_execution_reference,updated_by_type,updated_by_id,updated_execution_reference,version_no)"
                    + " values (950301,'INTERNAL','im-test','test-only','IM"
                    + " Test','ACTIVE',false,now(),now(),'SYSTEM',null,'test:ImProductionAgentRegistrationTest',"
                    + "'SYSTEM',null,'test:ImProductionAgentRegistrationTest',0) on conflict do nothing");
        jdbc.update(
                "insert into sys_user_tenant(id,user_id,tenant_id,status,created_at,updated_at)"
                    + " values (950302,950301,950101,'ACTIVE',now(),now()) on conflict do nothing");
        jdbc.update(
                "insert into"
                    + " sys_role(id,tenant_id,role_code,role_name,user_type,status,created_at,updated_at)"
                    + " values (950303,950101,'SUPER_ADMIN','Test"
                    + " authority','INTERNAL','ACTIVE',now(),now()) on conflict do nothing");
        jdbc.update(
                "insert into sys_user_role(id,tenant_id,user_id,role_id,created_at) values"
                        + " (950304,950101,950301,950303,now()) on conflict do nothing");
        jdbc.update(
                "insert into sys_app_client(id,app_id,client_code,client_name,client_type,status)"
                    + " values (950305,950201,'im-test','IM Test','ADMIN_WEB','ACTIVE') on conflict"
                    + " do nothing");
        SecurityContext current =
                beans.getBean(IamAuthenticationService.class)
                        .createSecurityContext(
                                950301L, 950101L, new AppContext(950201L, "im-test", "IM Test", 0));
        var issued =
                beans.getBean(RefreshSessionService.class)
                        .create(
                                new CreateRefreshSessionCommand(
                                        current, RefreshClientType.ADMIN_WEB, "im-test", io.saasforge.authsession.domain.SessionAuthenticationOrigin.nativeAuthentication()));
        actor = issued.context().withSessionId(issued.sessionId());
        var metadata = MetadataOwner.tenant(actor.appId(), actor.tenantId());
        var now = Instant.now();
        definitionId = IDS.incrementAndGet();
        Long releaseId = IDS.incrementAndGet();
        beans.getBean(AgentDefinitionRepository.class)
                .insert(
                        AgentDefinition.create(
                                definitionId,
                                metadata,
                                "im-" + definitionId,
                                "IM Test",
                                null,
                                950301L,
                                now));
        var release =
                AgentRelease.stage(
                                releaseId,
                                metadata,
                                definitionId,
                                1,
                                content(),
                                List.of(),
                                "release-" + releaseId,
                                "a".repeat(64),
                                950301L,
                                now)
                        .activate(950301L, now);
        beans.getBean("agentTransactionOperations", TransactionOperations.class)
                .executeWithoutResult(
                        tx -> {
                            beans.getBean(AgentReleaseRepository.class).insert(release);
                            beans.getBean(AgentAliasRepository.class)
                                    .insert(
                                            new AgentAlias(
                                                    IDS.incrementAndGet(),
                                                    metadata,
                                                    definitionId,
                                                    "main",
                                                    releaseId,
                                                    AgentAliasStatus.ACTIVE,
                                                    950301L,
                                                    now,
                                                    950301L,
                                                    now,
                                                    0));
                        });
        bridge =
                new ImAgentBridge(
                        identities,
                        beans.getBean(ImApplicationPolicy.class),
                        beans.getBean(ImSubmissionGuard.class),
                        beans.getBean("agentTransactionOperations", TransactionOperations.class),
                        beans.getBean(AgentThreadService.class),
                        beans.getBean(AgentRunSubmissionService.class),
                        beans.getBean(AgentRunCancellationService.class),
                        beans.getBean(AgentThreadRepository.class),
                        beans.getBean(AgentRunRepository.class),
                        beans.getBean(AgentRunResultRepository.class),
                        beans.getBean(AgentMessageRepository.class),
                        beans.getBean(ImMessageRepository.class),
                        beans.getBean(AgentPayloadCodec.class),
                        beans.getBean(ImAccess.class),
                        (s, id) -> null,
                        Clock.systemUTC());
    }

    @Test
    void realRegistrationCommitsThreadRunAsyncJobAndImAssociationTogetherAndRecoversLostResponse() {
        var request = claimedInput();
        var registered = bridge.submit(request);
        var dispatch =
                beans.getBean(ImDispatchRepository.class).findDispatch(scope, request.dispatchId());
        assertThat(dispatch.runId()).isEqualTo(registered.runId());
        assertThat(dispatch.threadId()).isEqualTo(registered.threadId());
        assertThat(
                        jdbc.queryForObject(
                                "select count(*) from async_job j join agent_run r on"
                                    + " r.async_job_id=j.job_id where r.id=? and j.tenant_id=? and"
                                    + " j.source_app_id=?",
                                Long.class,
                                registered.runId(),
                                scope.tenantId(),
                                scope.sourceAppId()))
                .isEqualTo(1L);
        assertThat(bridge.findByExecutionKey(scope, request.executionKey()).orElseThrow().runId())
                .isEqualTo(registered.runId());
        conversations.cancelInput(actor, request.conversationId(), request.dispatchId());
        assertThat(
                        beans.getBean(ImDispatchRepository.class)
                                .findDispatch(scope, request.dispatchId())
                                .runId())
                .isEqualTo(registered.runId());
        assertThatThrownBy(() -> bridge.submit(request)).isInstanceOf(ImException.class);
        assertThat(
                        jdbc.queryForObject(
                                "select count(*) from agent_run where idempotency_key=? and"
                                        + " tenant_id=? and source_app_id=?",
                                Long.class,
                                request.executionKey(),
                                scope.tenantId(),
                                scope.sourceAppId()))
                .isEqualTo(1L);
    }

    @Test
    void cancellationCommittedBeforeDelayedBridgeEntryPreventsEveryAgentRegistrationRow() {
        var request = claimedInput();
        conversations.cancelInput(actor, request.conversationId(), request.dispatchId());
        assertThatThrownBy(() -> bridge.submit(request))
                .isInstanceOf(ImException.class)
                .hasMessage("IM_SUBMISSION_CLAIM_STALE");
        assertThat(
                        jdbc.queryForObject(
                                "select count(*) from agent_run where idempotency_key=?",
                                Long.class,
                                request.executionKey()))
                .isZero();
        assertThat(
                        jdbc.queryForObject(
                                "select count(*) from agent_thread where idempotency_key=?",
                                Long.class,
                                "im-thread:" + request.conversationId() + ":" + request.senderId()))
                .isZero();
    }

    @Test
    void realSessionRevocationPreventsRegistrationAndDoesNotEraseCommittedLookupAuthority() {
        var request = claimedInput();
        var registered = bridge.submit(request);
        jdbc.update(
                "update auth_refresh_session set status='REVOKED' where id=?", actor.sessionId());
        assertThatThrownBy(() -> identities.validate(request.identity()))
                .isInstanceOf(ImException.class);
        assertThat(bridge.findByExecutionKey(scope, request.executionKey()).orElseThrow().runId())
                .isEqualTo(registered.runId());
    }

    @Test
    void
            acceptanceSchedulesDurableScopedWorkAndRecoveryReplacesTerminalGenerationWithoutResubmission() {
        var input = claimedInput();
        var work = beans.getBean(io.saasforge.app.im.jobs.ImDurableWorkScheduler.class);
        Long first =
                jdbc.queryForObject(
                        "select current_job_id from im_work_job where tenant_id=? and"
                                + " source_app_id=? and work_kind='DISPATCH' and work_id=?",
                        Long.class,
                        scope.tenantId(),
                        scope.sourceAppId(),
                        input.dispatchId());
        assertThat(first).isPositive();
        var run = bridge.submit(input);
        jdbc.update("update async_job set status='FAILED' where job_id=?", first);
        jdbc.update(
                "update im_dispatch set"
                    + " claim_until=null,claim_token=null,next_attempt_at=now()-interval '1 second'"
                    + " where id=?",
                input.dispatchId());
        work.reconcile(100);
        Long second =
                jdbc.queryForObject(
                        "select current_job_id from im_work_job where tenant_id=? and"
                                + " source_app_id=? and work_id=?",
                        Long.class,
                        scope.tenantId(),
                        scope.sourceAppId(),
                        input.dispatchId());
        assertThat(second).isNotEqualTo(first);
        assertThat(bridge.findByExecutionKey(scope, input.executionKey()).orElseThrow().runId())
                .isEqualTo(run.runId());
        assertThat(
                        jdbc.queryForObject(
                                "select count(*) from agent_run where idempotency_key=?",
                                Long.class,
                                input.executionKey()))
                .isEqualTo(1L);
    }

    private ImAgentPort.Submission claimedInput() {
        var channel =
                configurations.create(
                        actor,
                        new ImConfigurationService.CreateChannel(
                                ImChannelType.NATIVE, definitionId, "main", null, true, null));
        var conversation =
                conversations.create(actor, channel.id(), "native-" + IDS.incrementAndGet());
        var accepted =
                messages.receive(
                        actor,
                        new ImMessageService.Receive(
                                conversation.id(),
                                "input-" + IDS.incrementAndGet(),
                                ImContent.text("private input"),
                                ImVisibility.RECIPIENT,
                                null));
        jdbc.update(
                "update im_dispatch set"
                        + " state='CLAIMED',claim_token='test-claim',claim_until=now()+interval '60"
                        + " seconds',version=version+1 where id=?",
                accepted.dispatchId());
        jdbc.update(
                "update im_conversation set active_dispatch_id=? where id=?",
                accepted.dispatchId(),
                conversation.id());
        ImDispatch d =
                beans.getBean(ImDispatchRepository.class)
                        .findDispatch(scope, accepted.dispatchId());
        return new ImAgentPort.Submission(
                scope,
                conversation.id(),
                accepted.messageId(),
                actor.actor().actorId(),
                new ImExecutionIdentity(
                        d.identityReference(), scope, d.requestedBy(), d.sessionId()),
                definitionId,
                "main",
                null,
                "im:" + accepted.messageId(),
                ImContent.text("private input"),
                d.id(),
                d.claimToken(),
                d.version());
    }

    private static AgentReleaseContent content() {
        return new AgentReleaseContent(
                AgentExecutionMode.AGENT_LOOP,
                "fixture",
                Set.of("STRUCTURED_OUTPUT"),
                "Answer safely.",
                AgentDataClassification.INTERNAL,
                AgentDataClassification.INTERNAL,
                new tools.jackson.databind.json.JsonMapper().createObjectNode().put("type", "object"),
                new AgentRetentionPolicy(
                        Duration.ofDays(7),
                        Duration.ofDays(3),
                        Duration.ofDays(3),
                        Duration.ofDays(1)),
                new AgentTimingPolicy(Duration.ofMinutes(2)),
                Set.of("admin-web"),
                Set.of(PrincipalType.SYS_USER),
                Set.of(AuthenticationMethod.BEARER),
                3,
                3,
                1,
                60000,
                8000,
                2000,
                32000,
                AgentCapabilityRiskLevel.READ_ONLY,
                AgentApprovalMode.NONE);
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class Boundaries {
        @Bean
        io.saasforge.app.im.jobs.ImDurableWorkScheduler imWorkScheduler(
                JdbcTemplate jdbc,
                io.saasforge.asynctask.core.AsyncJobService jobs,
                io.saasforge.asynctask.port.AsyncJobRepository jobRows,
                io.saasforge.im.port.ImConversationRepository conversations,
                ImDispatchRepository dispatches,
                io.saasforge.im.port.ImDeliveryRepository deliveries,
                @org.springframework.beans.factory.annotation.Qualifier("imTransactions")
                        io.saasforge.im.autoconfigure.ImTransactions tx) {
            return new io.saasforge.app.im.jobs.ImDurableWorkScheduler(
                    jdbc,
                    jobs,
                    jobRows,
                    conversations,
                    dispatches,
                    deliveries,
                    tx.operations(),
                    IDS::incrementAndGet,
                    Clock.systemUTC());
        }

        @Bean
        GovernedModelTurnService model() {
            return mock(GovernedModelTurnService.class);
        }

        @Bean("asyncJobTrigger")
        AsyncJobTrigger controlledTrigger() {
            return new AsyncJobTrigger() {
                @Override public boolean supports(io.saasforge.asynctask.core.AsyncJobTriggerMode mode) {
                    return mode == io.saasforge.asynctask.core.AsyncJobTriggerMode.THREAD
                            || mode == io.saasforge.asynctask.core.AsyncJobTriggerMode.SCHEDULED;
                }
                @Override public void trigger(io.saasforge.asynctask.core.AsyncJob job) {
                    // The fixture advances accepted workers explicitly to test their transaction boundaries.
                }
            };
        }

        @Bean
        ImApplicationPolicy policy() {
            return new ImApplicationPolicy(new ImScope(950101L, 950201L)::equals);
        }

        @Bean
        ImIdentityPort identities(
                JdbcTemplate jdbc,
                ObjectMapper json,
                AgentCurrentSecurityContextResolver resolver) {
            return new ImIdentityAdapter(
                    new PersistentImIdentitySnapshotStore(
                            jdbc, json, IDS::incrementAndGet, Clock.systemUTC()),
                    resolver,
                    (c, ch, s, p) -> {
                        throw new ImException("TEST_NATIVE_ONLY");
                    });
        }

        @Bean
        ImAttachmentPort attachments() {
            return new ImAttachmentPort() {
                @Override
                public void authorize(io.saasforge.security.SecurityContext context,
                        io.saasforge.im.core.ImScope scope, Long conversationId,
                        io.saasforge.im.core.ImContent content) {
                    assertThat(content.parts())
                            .allMatch(part -> part.kind() == io.saasforge.im.core.ImMessageKind.TEXT);
                }

                @Override
                public void recordReferences(io.saasforge.security.SecurityContext context,
                        io.saasforge.im.core.ImScope scope, Long conversationId, Long messageId,
                        io.saasforge.im.core.ImContent content) {
                    // This fixture only admits text; there are no file references to associate.
                    authorize(context, scope, conversationId, content);
                }
            };
        }

        @Bean
        ImContentCodec payloads(ObjectMapper json) {
            return new JsonImContentCodec(json);
        }
    }
}
