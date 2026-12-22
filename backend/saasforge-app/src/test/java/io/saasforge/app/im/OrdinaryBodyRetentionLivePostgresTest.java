package io.saasforge.app.im;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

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
import io.saasforge.agent.port.metadata.AgentAliasRepository;
import io.saasforge.agent.port.metadata.AgentDefinitionRepository;
import io.saasforge.agent.port.metadata.AgentReleaseRepository;
import io.saasforge.app.SaaSForgeApplication;
import io.saasforge.authsession.application.CreateRefreshSessionCommand;
import io.saasforge.authsession.application.RefreshSessionService;
import io.saasforge.authsession.domain.RefreshClientType;
import io.saasforge.iam.application.IamAuthenticationService;
import io.saasforge.im.core.ImChannelType;
import io.saasforge.im.core.ImContent;
import io.saasforge.im.core.ImDispatch;
import io.saasforge.im.core.ImScope;
import io.saasforge.im.core.ImVisibility;
import io.saasforge.im.port.ImDispatchRepository;
import io.saasforge.security.AppContext;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.support.TransactionOperations;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@SpringBootTest(classes=SaaSForgeApplication.class,webEnvironment=SpringBootTest.WebEnvironment.RANDOM_PORT,properties={
        "server.address=127.0.0.1",
        "saasforge.auth.token-secret=im-production-flow-fixture-signing-secret",
        "saasforge.redis.enabled=false", "saasforge.messaging.enabled=false", "saasforge.ocr.enabled=false",
        "saasforge.sandbox.enabled=false",
            "saasforge.ai.enabled=true",
        "saasforge.ai.provider=fixture", "saasforge.ai.protocol=openai-compatible",
            "saasforge.ai.openai-compatible.base-url=http://127.0.0.1:1",
        ImManagedAiFixtureConfiguration.PROVIDER, ImManagedAiFixtureConfiguration.AGENT_PROVIDER,
        ImManagedAiFixtureConfiguration.KEYRING, ImManagedAiFixtureConfiguration.ACTIVE_KEYRING,
        "saasforge.ai.model-profiles.fixture.model=fixture-model",
        "saasforge.ai.model-profiles.fixture.max-input-tokens=8000",
        "saasforge.ai.model-profiles.fixture.max-output-tokens=2000",
        "saasforge.agent.platform-hard-policy.execution-enabled=true",
})
@Import({ImStreamingFlowTest.ExternalBoundaries.class, ImManagedAiFixtureConfiguration.class})
@Testcontainers
@org.springframework.test.annotation.DirtiesContext(classMode = org.springframework.test.annotation.DirtiesContext.ClassMode.AFTER_CLASS)
class OrdinaryBodyRetentionLivePostgresTest {
    @Container static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:16-alpine");
    static final AtomicLong IDS = new AtomicLong(96500000L);
    static final tools.jackson.databind.json.JsonMapper JSON = new tools.jackson.databind.json.JsonMapper();
    static final List<Map<String, Object>> EVIDENCE = new java.util.concurrent.CopyOnWriteArrayList<>();
    @Autowired ApplicationContext beans;
    @Autowired JdbcTemplate jdbc;
    @Autowired io.saasforge.app.im.web.ImApiService api;
    @Autowired io.saasforge.asynctask.core.AsyncJobWorker worker;
    @Autowired io.saasforge.app.im.stream.ImEventService events;
    @Autowired ImStreamingFlowTest.HttpFixture providerHttp;
    @Autowired io.saasforge.agent.port.context.AgentSessionSourcePolicy sourcePolicy;
    @Autowired io.saasforge.agent.port.session.AgentSessionLeaseRepository leases;
    @Autowired io.saasforge.agent.port.payload.AgentPayloadCodec payloadCodec;
    @org.springframework.boot.test.web.server.LocalServerPort int port;
    @org.springframework.test.context.bean.override.mockito.MockitoBean io.saasforge.file.port.ObjectStoragePort storage;
    @org.springframework.test.context.bean.override.mockito.MockitoSpyBean
    io.saasforge.agent.application.runtime.AgentRunResultAcceptanceService acceptance;
    volatile java.util.concurrent.CountDownLatch acceptanceGate = new java.util.concurrent.CountDownLatch(1);
    SecurityContext actor;
    Long definitionId;
    final ImScope scope = new ImScope(960101L, 960201L);

    @DynamicPropertySource static void database(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
    }

    @org.junit.jupiter.api.AfterAll
    static void closeBeforeDatabase(@Autowired org.springframework.context.ConfigurableApplicationContext context) throws Exception {
        java.nio.file.Files.writeString(java.nio.file.Path.of("/tmp/saasforge-ordinary-body-live-result.json"),
                JSON.writeValueAsString(Map.of("suite", "OrdinaryBodyRetentionLivePostgresTest", "evidence", EVIDENCE,
                        "database", "dedicated Testcontainers PostgreSQL 16", "application", "SaaSForgeApplication RANDOM_PORT",
                        "externalBoundary", "controlled local HTTP model; mocked object storage; workers manually advanced")));
        new org.springframework.test.context.TestContextManager(OrdinaryBodyRetentionLivePostgresTest.class).getTestContext()
                .markApplicationContextDirty(org.springframework.test.annotation.DirtiesContext.HierarchyMode.EXHAUSTIVE);
        assertThat(context.isActive()).isFalse();
    }

    @Test
    void ordinaryBodiesRemainStoredWhileExpiryAndSourceRevocationDenyReads() throws Exception {
        actor = seedActor(scope, IDS.incrementAndGet());
        var stranger = seedActor(scope, IDS.incrementAndGet());
        var otherApp = seedActor(new ImScope(scope.tenantId(), 970201L), actor.actor().actorId());
        var otherTenant = seedActor(new ImScope(970101L, scope.sourceAppId()), actor.actor().actorId());
        definitionId = seedRoute(actor);
        providerHttp.mode = "normal";
        org.mockito.Mockito.doAnswer(call -> {
            assertThat(acceptanceGate.await(90, java.util.concurrent.TimeUnit.SECONDS)).isTrue();
            return call.callRealMethod();
        }).when(acceptance).accept(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.anyString());
        var conversation = nativeConversation();
        var dispatch = submitted(conversation.id());
        try (var executor = java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor()) {
            var run = executor.submit(() -> worker.runById(runJob(dispatch)));
            try {
                org.awaitility.Awaitility.await().atMost(Duration.ofSeconds(15)).untilAsserted(() ->
                        assertThat(events.replay(actor, conversation.id(), 0, 100).items()).anyMatch(e -> e.text() != null));
                String eventPath = "/api/v1/im/conversations/" + conversation.id() + "/events?limit=100";
                assertThat(request(actor, "GET", eventPath, null, 200).toString()).contains("Hello 你😀");
                for (var outsider : List.of(stranger, otherApp, otherTenant)) {
                    requestDenied(outsider, eventPath);
                }
                var lease = currentLease(dispatch.runId());
                var options = new io.saasforge.agent.adapter.agentscope.state.AgentScopeStoreOptions(
                        java.time.Clock.systemUTC(), IDS::incrementAndGet, Instant.now().plusSeconds(600), 65536, 131072, 100);
                var codec = new io.saasforge.agent.adapter.agentscope.state.AgentScopeStateCodec(payloadCodec);
                var stateStore = new io.saasforge.agent.adapter.agentscope.state.ScopedAgentStateStore(lease,
                        beans.getBean(io.saasforge.agent.adapter.persistence.mybatis.session.AgentScopeStateMapper.class), codec, leases, options);
                var workspace = new io.saasforge.agent.adapter.agentscope.workspace.ScopedWorkspaceStore(lease,
                        beans.getBean(io.saasforge.agent.adapter.persistence.mybatis.session.AgentScopeWorkspaceMapper.class), codec, leases, options);
                stateStore.save(lease.key().userKey(), lease.key().sessionKey(), "retention-proof",
                        io.agentscope.core.state.AgentState.builder().context(List.of(io.agentscope.core.message.Msg.builder()
                                .role(io.agentscope.core.message.MsgRole.USER).content(io.agentscope.core.message.TextBlock.builder()
                                        .text("private-source-marker state").build()).build())).build());
                workspace.put(List.of("workspace"), "retention-proof", Map.of("text", "private-source-marker workspace"));
                assertThat(stateStore.get(lease.key().userKey(), lease.key().sessionKey(), "retention-proof", io.agentscope.core.state.AgentState.class)).isPresent();
                assertThat(workspace.get(List.of("workspace"), "retention-proof")).isNotNull();
                sourcePolicy.requireReadable(actor, lease.key());
                for (var outsider : List.of(stranger, otherApp, otherTenant)) {
                    assertThatThrownBy(() -> sourcePolicy.requireReadable(outsider, lease.key())).hasMessage("AGENT_SCOPE_SESSION_MISMATCH");
                }
                var before = derivedBodies(dispatch.runId(), lease.sessionId());
                jdbc.update("update im_event set body_expires_at=now()-interval '1 second' where run_id=? and body is not null", dispatch.runId());
                var expiredEvents = request(actor, "GET", eventPath, null, 200);
                var deltas = new java.util.ArrayList<tools.jackson.databind.JsonNode>();
                expiredEvents.path("items").forEach(e -> { if (e.path("kind").asText().equals("STREAM_DELTA")) deltas.add(e); });
                assertThat(deltas).isNotEmpty().allSatisfy(e -> {
                    assertThat(e.path("text").isNull()).isTrue();
                    assertThat(e.path("lifecycle").asText()).isEqualTo("EXPIRED");
                });
                assertThat(events.replay(actor, conversation.id(), 0, 100).items()).noneMatch(e -> e.text() != null);
                assertThat(derivedBodies(dispatch.runId(), lease.sessionId())).isEqualTo(before);
                // Persist an expired external dependency to exercise conservative session revocation.
                beans.getBean(io.saasforge.agent.adapter.persistence.mybatis.session.AgentSessionSourceMapper.class)
                        .append(IDS.incrementAndGet(), lease, new io.saasforge.agent.core.context.AgentSourceReference(
                                "EXTERNAL_FIXTURE", IDS.incrementAndGet(), "revision-1", Instant.now().minusSeconds(1)));
                assertThatThrownBy(() -> sourcePolicy.requireAccessible(actor, lease.key())).isInstanceOf(RuntimeException.class);
                assertThat(jdbc.queryForMap("select invalidated_at is not null as invalidated, fence, active_run_id, async_job_id, lease_until from agent_scope_session where id=?", lease.sessionId()))
                        .containsEntry("invalidated", true).containsEntry("fence", lease.fence() + 1)
                        .containsEntry("active_run_id", null).containsEntry("async_job_id", null).containsEntry("lease_until", null);
                assertThatThrownBy(() -> leases.requireActive(lease)).isInstanceOf(RuntimeException.class);
                assertThatThrownBy(() -> stateStore.get(lease.key().userKey(), lease.key().sessionKey(), "retention-proof", io.agentscope.core.state.AgentState.class)).isInstanceOf(RuntimeException.class);
                assertThatThrownBy(() -> workspace.get(List.of("workspace"), "retention-proof")).isInstanceOf(RuntimeException.class);
                assertThat(derivedBodies(dispatch.runId(), lease.sessionId())).isEqualTo(before);
                EVIDENCE.add(Map.of("case", "im-expiry-and-session-source-revocation", "beforeAfterHashes", before,
                        "session", "invalidated; fence incremented; active_run/job/lease cleared", "readAccess", "denied"));
                assertThat(beans.containsBean("imStreamRetentionReconciliation")).isFalse();
                acceptanceGate.countDown();
                assertThat(run.get(20, java.util.concurrent.TimeUnit.SECONDS)).isTrue();
                for (var contributor : beans.getBeansOfType(io.saasforge.asynctask.port.AsyncJobReconciliationContributor.class).values()) {
                    contributor.reconcile(100);
                }
                assertThat(derivedBodies(dispatch.runId(), lease.sessionId())).isEqualTo(before);
                var catalog = beans.getBean(io.saasforge.retention.application.RetentionTargetCatalog.class).listTargets();
                assertThat(catalog).extracting(io.saasforge.retention.core.RetentionTargetView::targetCode)
                        .doesNotContain("im-event", "agent-scope-session");
                Long cleanupJob = io.saasforge.app.retention.RetentionJobFixture.running(jdbc, java.time.Clock.systemUTC(),
                        io.saasforge.security.ExecutionScope.PLATFORM, null);
                var cleanup = beans.getBean(io.saasforge.retention.application.RetentionCleanupCoordinator.class).run(
                        new io.saasforge.retention.core.RetentionRunRequest(false, Set.of()),
                        io.saasforge.security.ExecutionScope.PLATFORM, null, cleanupJob);
                assertThat(cleanup.failedTargetCount()).isZero();
                assertThat(derivedBodies(dispatch.runId(), lease.sessionId())).isEqualTo(before);
                EVIDENCE.add(Map.of("case", "reconciliation-and-nightly-cleanup-owner", "ordinaryBodiesUnchanged", true,
                        "retiredPurgeBeansAbsent", true, "cleanupFailedTargets", cleanup.failedTargetCount(),
                        "targets", catalog.stream().map(io.saasforge.retention.core.RetentionTargetView::targetCode).toList()));
            } finally {
                acceptanceGate.countDown();
            }
        }
    }

    private io.saasforge.agent.core.session.AgentSessionLease currentLease(Long runId) {
        return jdbc.queryForObject("select * from agent_scope_session where active_run_id=?", (r, n) ->
                new io.saasforge.agent.core.session.AgentSessionLease(r.getLong("id"),
                        new io.saasforge.agent.core.session.AgentSessionKey(
                                new io.saasforge.agent.core.scope.AgentRuntimeScope(r.getLong("tenant_id"), r.getLong("source_app_id")),
                                PrincipalType.valueOf(r.getString("requested_by_type")), r.getLong("requested_by_id"), r.getLong("thread_id"), r.getLong("agent_release_id")),
                        runId, r.getLong("async_job_id"), r.getLong("fence"), r.getTimestamp("lease_until").toInstant()), runId);
    }

    private Map<String, Object> derivedBodies(Long runId, Long sessionId) throws Exception {
        return Map.of("state", hashRows("select id, payload, digest from agent_scope_session_state where session_id=? order by id", sessionId),
                "workspace", hashRows("select id, payload, digest from agent_scope_workspace_entry where session_id=? order by id", sessionId),
                "outputs", hashRows("select id, safe_payload from agent_run_event where run_id=? and event_type='ANSWER_DELTA' order by id", runId),
                "imEvents", hashRows("select cursor, body from im_event where run_id=? and body is not null order by cursor", runId));
    }

    private Map<String, Object> hashRows(String sql, Long id) throws Exception {
        var rows = jdbc.queryForList(sql, id);
        assertThat(rows).as(sql).isNotEmpty();
        var stableRows = rows.stream().map(row -> {
            var values = new java.util.LinkedHashMap<String, String>();
            row.forEach((key, value) -> values.put(key, value == null ? null : value.toString()));
            return values;
        }).toList();
        byte[] bytes = JSON.writeValueAsBytes(stableRows);
        return Map.of("rows", rows.size(), "sha256", java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(bytes)));
    }

    private tools.jackson.databind.JsonNode request(SecurityContext c, String method, String path, Object body, int expected) throws Exception {
        var response = http(c, method, path, body);
        assertThat(response.statusCode()).as("%s %s: %s", method, path, response.body()).isEqualTo(expected);
        return JSON.readTree(response.body()).path("data");
    }

    private void requestDenied(SecurityContext c, String path) throws Exception {
        int status = http(c, "GET", path, null).statusCode();
        assertThat(status).isIn(403, 404);
    }

    private java.net.http.HttpResponse<String> http(SecurityContext c, String method, String path, Object body) throws Exception {
        var token = beans.getBean(io.saasforge.app.auth.token.AuthTokenService.class).issueToken(c).accessToken();
        var builder = java.net.http.HttpRequest.newBuilder(java.net.URI.create("http://127.0.0.1:" + port + path))
                .timeout(Duration.ofSeconds(10)).header("Authorization", "Bearer " + token);
        if (body != null) builder.header("Content-Type", "application/json");
        builder.method(method, body == null ? java.net.http.HttpRequest.BodyPublishers.noBody() : java.net.http.HttpRequest.BodyPublishers.ofByteArray(JSON.writeValueAsBytes(body)));
        var response = java.net.http.HttpClient.newHttpClient().send(builder.build(), java.net.http.HttpResponse.BodyHandlers.ofString());
        EVIDENCE.add(Map.of("http", method + " " + path, "status", response.statusCode(), "noStore", response.headers().firstValue("Cache-Control").orElse("")));
        return response;
    }
    private SecurityContext seedActor(ImScope target,Long user) {
        String appCode="im-flow-"+target.sourceAppId(),tenantCode="im-flow-"+target.tenantId();
        jdbc.update("insert into sys_app(id,app_code,app_name,app_type,status,config_payload,created_at,updated_at,version_no) values (?,?,?,'BUSINESS','ACTIVE','{}',now(),now(),0) on conflict do nothing",target.sourceAppId(),appCode,"IM Flow");
        jdbc.update("insert into sys_tenant(id,tenant_code,tenant_name,tenant_type,status,isolation_mode,created_at,updated_at) values (?,?,?,'ORGANIZATION','ACTIVE','SHARED_SCHEMA',now(),now()) on conflict do nothing",target.tenantId(),tenantCode,"IM Flow");
        jdbc.update("insert into sys_tenant_app(id,tenant_id,app_id,status,config_payload,enabled_at,created_at,updated_at,version_no) values (?,?,?,'ACTIVE','{}',now(),now(),now(),0) on conflict do nothing",IDS.incrementAndGet(),target.tenantId(),target.sourceAppId());
        jdbc.update("insert into sys_user(id,user_type,username,password_hash,display_name,status,mfa_enabled,created_at,updated_at,created_by_type,created_by_id,created_execution_reference,updated_by_type,updated_by_id,updated_execution_reference,version_no) values (?,'INTERNAL',?,'fixture-only',?,'ACTIVE',false,now(),now(),'SYSTEM',null,'test:OrdinaryBodyRetentionLivePostgresTest','SYSTEM',null,'test:OrdinaryBodyRetentionLivePostgresTest',0) on conflict do nothing",user,"im-user-"+user,"IM User");
        jdbc.update("insert into sys_user_tenant(id,user_id,tenant_id,status,created_at,updated_at) values (?,?,?,'ACTIVE',now(),now()) on conflict do nothing",IDS.incrementAndGet(),user,target.tenantId());
        jdbc.update("insert into sys_role(id,tenant_id,role_code,role_name,user_type,status,created_at,updated_at) values (?,?,'SUPER_ADMIN','Fixture authority','INTERNAL','ACTIVE',now(),now()) on conflict do nothing",target.tenantId()+1000,target.tenantId());
        jdbc.update("insert into sys_user_role(id,tenant_id,user_id,role_id,created_at) values (?,?,?,?,now()) on conflict do nothing",IDS.incrementAndGet(),target.tenantId(),user,target.tenantId()+1000);
        jdbc.update("insert into sys_app_client(id,app_id,client_code,client_name,client_type,status) values (?,?,?,'IM Flow','ADMIN_WEB','ACTIVE') on conflict do nothing",target.sourceAppId()+1000,target.sourceAppId(),appCode+"-web");
        seedImPermissions(target);
        var current=beans.getBean(IamAuthenticationService.class).createSecurityContext(user,target.tenantId(),new AppContext(target.sourceAppId(),appCode,"IM Flow",0));
        var issued=beans.getBean(RefreshSessionService.class).create(new CreateRefreshSessionCommand(current,RefreshClientType.ADMIN_WEB,appCode+"-web", io.saasforge.authsession.domain.SessionAuthenticationOrigin.nativeAuthentication()));
        return issued.context().withSessionId(issued.sessionId());
    }
    private void seedImPermissions(ImScope target) {
        for (String code : List.of("im:conversation:read", "im:message:send", "im:message:cancel",
                "im:channel:manage", "im:member:manage", "im:conversation:handle", "im:feedback:read",
                "im:feedback:write", "im:diagnostic:read", "im:action:decide", "im:action:read",
                "im:binding:manage", "im:delivery:manage")) {
            var identity = io.saasforge.security.PermissionCode.parse(code);
            jdbc.update("""
                    insert into sys_permission(id,metadata_scope,app_id,tenant_id,permission_code,
                        permission_name,permission_type,resource_code,action_code,status,api_key_enabled,
                        api_key_risk_level,created_at,updated_at,created_by_type,created_by_id,created_execution_reference,updated_by_type,updated_by_id,updated_execution_reference,version_no)
                    values (?,'APP',?,null,?,?,'API',?,?,'ACTIVE',false,'FORBIDDEN',now(),now(),'SYSTEM',null,'fixture:ImStreamingFlowTest','SYSTEM',null,'fixture:ImStreamingFlowTest',0)
                    on conflict do nothing
                    """, IDS.incrementAndGet(), target.sourceAppId(), code, code, identity.resourceCode(), identity.action());
        }
    }
    private Long seedRoute(SecurityContext context) { return seedRoute(context,List.of()); }
    private Long seedRoute(SecurityContext context,List<io.saasforge.agent.core.definition.AgentReleaseCapabilityBinding> bindings) {
        var metadata=MetadataOwner.tenant(context.appId(),context.tenantId()); var now=Instant.now();
        Long definition=IDS.incrementAndGet(),release=IDS.incrementAndGet();
        beans.getBean(AgentDefinitionRepository.class).insert(AgentDefinition.create(definition,metadata,"im-"+definition,"IM Flow",null,context.actor().actorId(),now));
        beans.getBean("agentTransactionOperations",TransactionOperations.class).executeWithoutResult(tx->{
            beans.getBean(AgentReleaseRepository.class).insert(AgentRelease.stage(release,metadata,definition,1,content(),bindings,"release-"+release,"a".repeat(64),context.actor().actorId(),now));
            beans.getBean(io.saasforge.agent.application.definition.AgentDefinitionService.class).publish(context,
                    new io.saasforge.agent.application.definition.AgentDefinitionCommands.PublishRelease(
                            io.saasforge.metadata.MetadataScope.TENANT,definition,release,0));
            beans.getBean(AgentAliasRepository.class).insert(new AgentAlias(IDS.incrementAndGet(),metadata,definition,"main",release,AgentAliasStatus.ACTIVE,
                    context.actor().actorId(),now,context.actor().actorId(),now,0));
        });
        return definition;
    }
    private static AgentReleaseContent content() {
        return new AgentReleaseContent(AgentExecutionMode.AGENT_LOOP, "fixture", Set.of("STRUCTURED_OUTPUT"), "Answer safely.",
                AgentDataClassification.INTERNAL, AgentDataClassification.INTERNAL, new tools.jackson.databind.json.JsonMapper().createObjectNode().put("type", "string"),
                new AgentRetentionPolicy(Duration.ofDays(7),Duration.ofDays(3),Duration.ofDays(3),Duration.ofDays(1)),
                new AgentTimingPolicy(Duration.ofSeconds(30)), Set.of("admin-web"), Set.of(PrincipalType.SYS_USER), Set.of(AuthenticationMethod.BEARER),
                3,3,1,60000,8000,2000,32000,AgentCapabilityRiskLevel.READ_ONLY,AgentApprovalMode.NONE,
                java.util.Map.of(), io.saasforge.agent.core.definition.AgentConversationExperience.empty());
    }
    private io.saasforge.im.core.ImConversation nativeConversation() {
        var channel=api.createChannel(actor,new io.saasforge.app.im.web.ImRequests.CreateChannel(ImChannelType.NATIVE,definitionId.toString(),"main",null,null,true, null));
        return api.createConversation(actor,new io.saasforge.app.im.web.ImRequests.CreateConversation(channel.id().toString()));
    }
    private Long job(String kind,Long id) {
        return jdbc.queryForObject("select current_job_id from im_work_job where tenant_id=? and source_app_id=? and work_kind=? and work_id=?",Long.class,
                scope.tenantId(),scope.sourceAppId(),kind,id);
    }
    private ImDispatch submitted(Long conversation) { return submitted(conversation,ImVisibility.RECIPIENT); }
    private ImDispatch submitted(Long conversation,ImVisibility visibility) {
        return submitted(conversation, visibility, "question");
    }
    private ImDispatch submitted(Long conversation,ImVisibility visibility,String text) {
        var input=api.send(actor,conversation,new io.saasforge.app.im.web.ImRequests.Send("stream-"+IDS.incrementAndGet(),ImContent.text(text),visibility,null));
        worker.runById(job("DISPATCH",input.dispatchId()));
        return beans.getBean(ImDispatchRepository.class).findDispatch(scope,input.dispatchId());
    }
    private Long runJob(ImDispatch dispatch) { return jdbc.queryForObject("select async_job_id from agent_run where id=?",Long.class,dispatch.runId()); }
}
