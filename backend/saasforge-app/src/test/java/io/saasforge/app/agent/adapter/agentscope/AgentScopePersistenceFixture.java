package io.saasforge.app.agent.adapter.agentscope;

import java.util.Set;
import io.saasforge.ai.port.AiProviderCapability;
import io.saasforge.agent.core.policy.AgentTimingPolicy;
import io.saasforge.agent.core.policy.AgentRetentionPolicy;
import io.saasforge.agent.core.definition.AgentReleaseContent;
import io.saasforge.agent.core.definition.AgentExecutionMode;
import io.saasforge.agent.core.capability.AgentCapabilityRiskLevel;
import io.saasforge.agent.core.approval.AgentApprovalMode;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.agent.adapter.agentscope.state.AgentScopeStateCodec;
import io.saasforge.agent.adapter.agentscope.state.AgentScopeStoreOptions;
import io.saasforge.agent.adapter.agentscope.state.ScopedAgentStateStore;
import io.saasforge.agent.adapter.agentscope.workspace.ScopedWorkspaceStore;
import io.saasforge.agent.adapter.payload.JsonAgentPayloadCodec;
import io.saasforge.agent.adapter.persistence.mybatis.session.AgentScopeStateMapper;
import io.saasforge.agent.adapter.persistence.mybatis.session.AgentScopeWorkspaceMapper;
import io.saasforge.agent.core.run.AgentRun;
import io.saasforge.agent.core.run.AgentRunIdentitySnapshot;
import io.saasforge.agent.core.scope.AgentRuntimeScope;
import io.saasforge.agent.core.session.AgentSessionKey;
import io.saasforge.agent.core.session.AgentSessionLease;
import io.saasforge.agent.core.thread.AgentDataClassification;
import io.saasforge.agent.core.thread.AgentMessage;
import io.saasforge.agent.core.thread.AgentMessageRole;
import io.saasforge.agent.core.thread.AgentThread;
import io.saasforge.agent.port.payload.AgentPayloadCodec;
import io.saasforge.agent.port.runtime.AgentMessageRepository;
import io.saasforge.agent.port.runtime.AgentRunRepository;
import io.saasforge.agent.port.runtime.AgentThreadRepository;
import io.saasforge.agent.port.session.AgentSessionLeaseRepository;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.PrincipalType;
import io.agentscope.core.message.Msg;
import io.agentscope.core.message.MsgRole;
import io.agentscope.core.message.TextBlock;
import io.agentscope.core.state.AgentState;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.postgresql.PostgreSQLContainer;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.NONE,
        classes = {
            io.saasforge.app.SaaSForgeApplication.class,
            AgentScopePersistenceFixture.PayloadConfig.class
        })
abstract class AgentScopePersistenceFixture {
    private static final PostgreSQLContainer POSTGRES =
            new PostgreSQLContainer("postgres:16-alpine");

    static {
        POSTGRES.start();
    }

    static final AtomicLong IDS = new AtomicLong(980000000L);
    static final Duration TTL = Duration.ofMinutes(2);
    static final String HASH = "ab".repeat(32);
    @Autowired JdbcTemplate jdbc;
    @Autowired AgentSessionLeaseRepository leases;
    @Autowired AgentScopeStateMapper states;
    @Autowired AgentScopeWorkspaceMapper workspaces;
    @Autowired AgentThreadRepository threads;
    @Autowired AgentMessageRepository messages;
    @Autowired AgentRunRepository runs;
    @Autowired AgentPayloadCodec payloadCodec;
    @Autowired io.saasforge.asynctask.port.AsyncJobRepository jobs;

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
    }

    AgentRuntimeScope scope(Long appId, Long tenantId) {
        jdbc.update(
                """
insert into sys_app(id,app_code,app_name,app_type,status,config_payload,created_at,updated_at,version_no)
values (?, ?, 'Scope Test','BUSINESS','ACTIVE','{}'::jsonb,now(),now(),0) on conflict(id) do nothing
""",
                appId,
                "scope-" + appId);
        jdbc.update(
                """
insert into sys_tenant(id,tenant_code,tenant_name,tenant_type,status,isolation_mode,created_at,updated_at)
values (?, ?, 'Scope Test','ORGANIZATION','ACTIVE','SHARED_SCHEMA',now(),now()) on conflict(id) do nothing
""",
                tenantId,
                "scope-" + tenantId);
        return new AgentRuntimeScope(tenantId, appId);
    }

    static AgentReleaseContent fixtureContent(int maxTurns, long maxMillis) {
        return io.saasforge.app.testsupport.AgentReleaseFixtures.content(maxTurns, maxMillis);
    }

    AgentSessionLease session() {
        return session(scope(IDS.incrementAndGet(), IDS.incrementAndGet()));
    }

    AgentSessionLease session(AgentRuntimeScope scope) {
        return session(scope, fixtureContent(8, 600000));
    }

    AgentSessionLease session(AgentRuntimeScope scope, io.saasforge.agent.core.definition.AgentReleaseContent content) {
        return session(scope, content,
                io.saasforge.metadata.MetadataOwner.app(scope.sourceAppId()), List.of());
    }

    AgentSessionLease session(AgentRuntimeScope scope, AgentReleaseContent content,
            io.saasforge.metadata.MetadataOwner owner,
            List<io.saasforge.agent.core.definition.AgentReleaseCapabilityBinding> bindings) {
        long definition = IDS.incrementAndGet(), release = IDS.incrementAndGet();
        long thread = IDS.incrementAndGet(),
                message = IDS.incrementAndGet(),
                run = IDS.incrementAndGet();
        Instant now = Instant.now();
        var nativeRelease = io.saasforge.agent.core.definition.AgentRelease.stage(release,
                owner, definition, 1,
                content, bindings, List.of(), "release-" + release, HASH, 9001L, now);
        var entity = new io.saasforge.agent.adapter.persistence.mybatis.metadata.AgentMetadataEntityConverter().toReleaseEntity(nativeRelease);
        String payload = (String) org.springframework.test.util.ReflectionTestUtils.getField(entity, "contentPayload");
        String contentHash = nativeRelease.contentHash();
        jdbc.update("""
                insert into agent_definition(id,app_id,tenant_id,agent_code,agent_name,status,last_release_no,
                    created_by,created_at,updated_at,version_no)
                values (?,?,?,?,'Test','ACTIVE',1,9001,now(),now(),0)
                """, definition, owner.appId(), owner.tenantId(), "scope-" + definition);
        jdbc.update("""
                insert into agent_release(id,app_id,tenant_id,definition_id,release_no,idempotency_key,request_hash,
                    status,content_payload,content_hash,validated_at,created_by,created_at,updated_at,version_no)
                values (?,?,?,?,1,?,?,'STAGED',?::jsonb,?,now(),9001,now(),now(),0)
                """, release, owner.appId(), owner.tenantId(), definition, "release-" + release, HASH, payload, contentHash);
        for (int index = 0; index < bindings.size(); index++) {
            jdbc.update("""
                    insert into agent_release_capability(id,app_id,tenant_id,agent_release_id,capability_version_id,
                        sort_no,created_at,updated_at) values (?,?,?,?,?,?,now(),now())
                    """, IDS.incrementAndGet(), owner.appId(), owner.tenantId(), release,
                    bindings.get(index).capabilityVersionId(), index);
        }
        org.assertj.core.api.Assertions.assertThat(jdbc.update("""
                update agent_release set status='ACTIVE',published_by=9001,published_at=now(),
                    updated_at=now(),version_no=version_no+1 where id=? and status='STAGED'
                """, release)).isEqualTo(1);
        threads.insert(
                AgentThread.create(
                        thread,
                        scope,
                        definition,
                        release,
                        PrincipalType.SYS_USER,
                        9001L,
                        AuthenticationMethod.BEARER,
                        "thread-" + thread,
                        HASH,
                        now));
        messages.insert(
                AgentMessage.create(
                        message,
                        scope,
                        thread,
                        null,
                        1,
                        AgentMessageRole.USER,
                        AgentDataClassification.CONFIDENTIAL,
                        payloadCodec.encode(
                                io.saasforge.agent.core.payload.AgentPayloadContexts
                                        .messageContent(scope, message),
                                tools.jackson.databind.node.JsonNodeFactory.instance
                                        .objectNode()
                                        .put("text", "Question")),
                        payloadCodec.fingerprint(
                                io.saasforge.agent.core.payload.AgentPayloadContexts
                                        .messageContent(scope, message),
                                tools.jackson.databind.node.JsonNodeFactory.instance
                                        .objectNode()
                                        .put("text", "Question")),
                        "safe",
                        now.plusSeconds(600),
                        PrincipalType.SYS_USER,
                        9001L,
                        now));
        threads.advanceMessageSequence(scope, thread, 0, 0, now).orElseThrow();
        long job = IDS.incrementAndGet();
        jobs.insert(
                io.saasforge.asynctask.core.AsyncJob.create(
                        scope.tenantId(),
                        scope.sourceAppId(),
                        job,
                        new io.saasforge.asynctask.core.AsyncJobRequester(
                                PrincipalType.SYS_USER, 9001L),
                        io.saasforge.agent.core.run.AgentRunJobConstants.JOB_TYPE,
                        "AGENT_RUN",
                        Long.toString(run),
                        java.util.Map.of(),
                        1,
                        "job-" + job,
                        io.saasforge.asynctask.core.AsyncJobTriggerMode.SCHEDULED,
                        0,
                        Duration.ofMinutes(10),
                        "test",
                        now));
        runs.insert(
                AgentRun.queue(
                        run,
                        scope,
                        thread,
                        release,
                        message,
                        job,
                        "run-" + run,
                        HASH,
                        new AgentRunIdentitySnapshot(
                                scope.sourceAppId(),
                                "test",
                                "Test",
                                1,
                                scope.tenantId(),
                                PrincipalType.SYS_USER,
                                9001L,
                                AuthenticationMethod.BEARER,
                                9002L,
                                "test-trace",
                                HASH,
                                HASH,
                                HASH,
                                HASH),
                        now,
                        now.plusSeconds(600)));
        return leases.claim(
                        new AgentSessionKey(scope, PrincipalType.SYS_USER, 9001L, thread, release),
                        run,
                        job,
                        TTL)
                .orElseThrow();
    }

    AgentScopeStoreOptions options() {
        return new AgentScopeStoreOptions(
                Clock.systemUTC(),
                IDS::incrementAndGet,
                Instant.now().plusSeconds(600),
                65536,
                131072,
                100);
    }

    ScopedAgentStateStore store(AgentSessionLease lease) {
        return new ScopedAgentStateStore(
                lease, states, new AgentScopeStateCodec(payloadCodec), leases, options());
    }

    ScopedWorkspaceStore workspace(AgentSessionLease lease) {
        return new ScopedWorkspaceStore(
                lease, workspaces, new AgentScopeStateCodec(payloadCodec), leases, options());
    }

    static AgentState state(String text) {
        return AgentState.builder()
                .context(
                        List.of(
                                Msg.builder()
                                        .role(MsgRole.USER)
                                        .content(TextBlock.builder().text(text).build())
                                        .build()))
                .build();
    }

    static String text(AgentState state) {
        return state.getContext().getFirst().getTextContent();
    }

    void expire(AgentSessionLease lease) {
        jdbc.update(
                "update agent_scope_session set lease_until = clock_timestamp() - interval '1"
                        + " second' where id = ?",
                lease.sessionId());
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class PayloadConfig {
        @Bean
        @Primary
        AgentPayloadCodec testScopePayloadCodec() {
            return new JsonAgentPayloadCodec(new tools.jackson.databind.json.JsonMapper(), 262144);
        }
    }
}
