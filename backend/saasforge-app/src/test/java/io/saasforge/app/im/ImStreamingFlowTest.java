package io.saasforge.app.im;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

import tools.jackson.databind.ObjectMapper;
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
import io.saasforge.app.im.agent.ImAgentBridge;
import io.saasforge.asynctask.port.AsyncJobTrigger;
import io.saasforge.authsession.application.CreateRefreshSessionCommand;
import io.saasforge.authsession.application.RefreshSessionService;
import io.saasforge.authsession.domain.RefreshClientType;
import io.saasforge.iam.application.IamAuthenticationService;
import io.saasforge.im.core.ImChannelType;
import io.saasforge.im.core.ImContent;
import io.saasforge.im.core.ImDispatch;
import io.saasforge.im.core.ImException;
import io.saasforge.im.core.ImScope;
import io.saasforge.im.core.ImVisibility;
import io.saasforge.im.port.ImDispatchRepository;
import io.saasforge.im.port.ImIdentityPort;
import io.saasforge.security.AppContext;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;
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

@SpringBootTest(classes=SaaSForgeApplication.class,webEnvironment=SpringBootTest.WebEnvironment.RANDOM_PORT,properties={
        "server.address=127.0.0.1",
        "saasforge.auth.token-secret=im-production-flow-fixture-signing-secret",
        "saasforge.im.approved-origins[0]=https://93.184.216.34:443",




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
@org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
@Import({ImStreamingFlowTest.ExternalBoundaries.class, ImManagedAiFixtureConfiguration.class})
@Testcontainers
@org.springframework.test.annotation.DirtiesContext(classMode = org.springframework.test.annotation.DirtiesContext.ClassMode.AFTER_CLASS)
class ImStreamingFlowTest {
    // JUnit lifecycle methods run before Testcontainers' afterAll callback stops the class database.
    @org.junit.jupiter.api.AfterAll
    static void closeApplicationBeforeDatabase(@Autowired org.springframework.context.ConfigurableApplicationContext context) {
        assertThat(POSTGRES.isRunning()).isTrue();
        var acceptor = ImUnattendedRecoveryTest.acceptor(context);
        var pool = context.getBean(com.zaxxer.hikari.HikariDataSource.class);
        new org.springframework.test.context.TestContextManager(ImStreamingFlowTest.class).getTestContext()
                .markApplicationContextDirty(org.springframework.test.annotation.DirtiesContext.HierarchyMode.EXHAUSTIVE);
        assertThat(context.isActive()).isFalse();
        assertThat(acceptor.isAlive()).isFalse();
        assertThat(pool.isClosed()).isTrue();
    }

    @Container static final PostgreSQLContainer POSTGRES=new PostgreSQLContainer("postgres:16-alpine");
    static final AtomicLong IDS=new AtomicLong(96000000L);
    @Autowired ApplicationContext beans;
    @Autowired org.springframework.test.web.servlet.MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired io.saasforge.app.im.web.ImApiService api;
    @Autowired io.saasforge.asynctask.core.AsyncJobWorker worker;
    @org.springframework.test.context.bean.override.mockito.MockitoBean io.saasforge.file.port.ObjectStoragePort storage;
    SecurityContext actor;
    Long definitionId;
    final ImScope scope=new ImScope(960101L,960201L);
    @DynamicPropertySource static void database(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url",POSTGRES::getJdbcUrl); registry.add("spring.datasource.username",POSTGRES::getUsername);
        registry.add("spring.datasource.password",POSTGRES::getPassword);
    }
    @org.springframework.test.context.bean.override.mockito.MockitoSpyBean
    io.saasforge.agent.port.execution.AgentExecutionPort nativeExecution;
    final java.util.concurrent.atomic.AtomicReference<RuntimeException> nativeFailure = new java.util.concurrent.atomic.AtomicReference<>();
    @org.springframework.test.context.bean.override.mockito.MockitoSpyBean
    io.saasforge.agent.application.runtime.AgentRunResultAcceptanceService nativeAcceptance;
    @org.springframework.test.context.bean.override.mockito.MockitoSpyBean
    io.saasforge.app.im.stream.ImNativeOutputObserver nativeOutput;
    volatile java.util.concurrent.CountDownLatch acceptanceGate = new java.util.concurrent.CountDownLatch(0);

    @BeforeEach void setup() {
        // The test profile disables scheduled-task bootstrap. This class owns manual worker and
        // reconciliation boundaries; ImUnattendedRecoveryTest covers the real timer path.
        actor=seedActor(scope,IDS.incrementAndGet()); definitionId=seedRoute(actor);
        nativeFailure.set(null);
        org.mockito.Mockito.doAnswer(call -> {
            try { return call.callRealMethod(); }
            catch (RuntimeException failure) { nativeFailure.set(failure); throw failure; }
        }).when(nativeExecution).execute(org.mockito.ArgumentMatchers.any());
        acceptanceGate = new java.util.concurrent.CountDownLatch(0);
        org.mockito.Mockito.doAnswer(call -> {
            assertThat(org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
            assertThat(acceptanceGate.await(10, java.util.concurrent.TimeUnit.SECONDS)).isTrue();
            return call.callRealMethod();
        }).when(nativeAcceptance).accept(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.anyString());
    }
    @Test void nativeOutputAndImProjectionRollbackTogetherBeforeCanonicalAcceptance() {
        providerHttp.mode = "normal";
        providerHttp.gate = new java.util.concurrent.CountDownLatch(0);
        var conversation = nativeConversation();
        var dispatch = submitted(conversation.id());
        org.mockito.Mockito.doAnswer(call -> {
            call.callRealMethod();
            throw new IllegalStateException("fixture projection failure");
        }).when(nativeOutput).persisted(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any());
        assertThat(worker.runById(runJob(dispatch))).isTrue();
        assertThat(jdbc.queryForObject("select status from agent_run where id=?", String.class, dispatch.runId())).isEqualTo("FAILED");
        assertThat(jdbc.queryForObject("select count(*) from im_stream_attempt where run_id=?", Integer.class, dispatch.runId())).isZero();
        assertThat(jdbc.queryForObject("select count(*) from im_event where run_id=? and kind like 'STREAM_%'", Integer.class, dispatch.runId())).isZero();
        assertThat(jdbc.queryForObject("select count(*) from agent_run_event where run_id=? and event_type='ANSWER_DELTA'", Integer.class, dispatch.runId())).isZero();
        assertThat(jdbc.queryForObject("select count(*) from agent_run_result where run_id=?", Integer.class, dispatch.runId())).isZero();
    }

    @Test void defaultPinnedTransportIsActuallyInjectedIntoTheProductionDeliveryAdapter() {
        var transports = beans.getBeansOfType(io.saasforge.app.im.channel.ImHttpTransport.class);
        assertThat(transports).hasSize(1);
        var transport = transports.values().iterator().next();
        assertThat(transport).isInstanceOf(io.saasforge.app.im.channel.PinnedImHttpTransport.class);
        assertThat(org.springframework.test.util.ReflectionTestUtils.getField(
                beans.getBean(io.saasforge.app.im.channel.SignedImDeliveryAdapter.class),"transport")).isSameAs(transport);
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings={"permission","data-scope","session","membership"})
    void identityWithdrawalSuppressesAlreadyPersistedProvisionalReplay(String withdrawal) throws Exception {
        var conversation=nativeConversation();
        long role = grantRuntimeAuthority();
        providerHttp.mode="normal";providerHttp.gate=new java.util.concurrent.CountDownLatch(0);
        acceptanceGate = new java.util.concurrent.CountDownLatch(1);
        var dispatch=submitted(conversation.id());
        var identity=events.capture(actor,conversation.id());
        try(var executor=java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor()) {
            var run=executor.submit(()->worker.runById(runJob(dispatch)));
            try {
                // Check the durable receipt before rebuilding current IAM authority on replay.
                org.awaitility.Awaitility.await().atMost(Duration.ofSeconds(5)).untilAsserted(()->{
                    assertThat(nativeFailure.get()).isNull();
                    assertThat(jdbc.queryForObject("select exists(select 1 from im_event where tenant_id=? and source_app_id=? and conversation_id=? and run_id=? and kind='STREAM_DELTA' and body is not null)",
                            Boolean.class,scope.tenantId(),scope.sourceAppId(),conversation.id(),dispatch.runId())).isTrue();
                });
                assertThat(events.replay(identity,conversation.id(),0,100).items()).anyMatch(e->e.text()!=null);
                switch(withdrawal) {
                    case "permission", "data-scope" -> revokeReadAuthority(role, withdrawal);
                    case "session" -> beans.getBean(RefreshSessionService.class).revokeByPrincipal(scope.tenantId(),PrincipalType.SYS_USER,actor.actor().actorId(),RefreshClientType.ADMIN_WEB,"im-flow-960201-web","fixture logout");
                    case "membership" -> jdbc.update("update im_participant set active=false where conversation_id=? and principal_id=?",conversation.id(),actor.actor().actorId());
                }
                String denial = switch (withdrawal) {
                    case "session" -> "IM_IDENTITY_UNAVAILABLE";
                    case "membership" -> "IM_MEMBERSHIP_REQUIRED";
                    default -> "IM_PERMISSION_DENIED";
                };
                assertThatThrownBy(()->events.replay(identity,conversation.id(),0,100))
                        .isInstanceOf(ImException.class).hasMessage(denial);
                assertThatThrownBy(()->api.messages(actor,conversation.id(),0,20))
                        .isInstanceOf(ImException.class).hasMessage(denial);
            } finally { acceptanceGate.countDown(); }
            assertThat(run.get(6,java.util.concurrent.TimeUnit.SECONDS)).isTrue();
        }
        assertThat(jdbc.queryForObject("select status from agent_run where id=?",String.class,dispatch.runId()))
                .isEqualTo(withdrawal.equals("session") ? "FAILED" : "SUCCEEDED");
        if (withdrawal.equals("session")) {
            assertThat(jdbc.queryForObject("select count(*) from agent_run_result where run_id=?",Integer.class,dispatch.runId())).isZero();
        } else {
            recordTerminalDispatch(dispatch);
            assertThat(jdbc.queryForObject("select count(*) from im_message where run_id=? and draft=true and visibility='RECIPIENT'",Integer.class,dispatch.runId())).isEqualTo(1);
            assertThat(jdbc.queryForObject("select state from im_delivery where dispatch_id=?",String.class,dispatch.id())).isEqualTo("HELD");
            Long delivery = jdbc.queryForObject("select id from im_delivery where dispatch_id=?",Long.class,dispatch.id());
            beans.getBean(io.saasforge.im.application.ImDeliveryService.class).tick(scope,delivery);
            assertThat(jdbc.queryForObject("select attempts from im_delivery where id=?",Integer.class,delivery)).isZero();
        }
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings={"permission","data-scope","send-permission"})
    void queuedTextDeliveryRechecksCurrentReadAuthority(String withdrawal) {
        providerHttp.mode="normal";providerHttp.gate=new java.util.concurrent.CountDownLatch(0);
        var conversation=nativeConversation();long role=grantRuntimeAuthority();
        var dispatch=submitted(conversation.id());assertThat(worker.runById(runJob(dispatch))).isTrue();
        assertThat(jdbc.queryForObject("select status from agent_run where id=?",String.class,dispatch.runId())).isEqualTo("SUCCEEDED");
        recordTerminalDispatch(dispatch);
        assertThat(jdbc.queryForObject("select draft from im_message where run_id=?",Boolean.class,dispatch.runId())).isFalse();
        Long delivery=jdbc.queryForObject("select id from im_delivery where dispatch_id=?",Long.class,dispatch.id());
        assertThat(jdbc.queryForObject("select state from im_delivery where id=?",String.class,delivery)).isEqualTo("PENDING");
        revokeReadAuthority(role,withdrawal);
        beans.getBean(io.saasforge.im.application.ImDeliveryService.class).tick(scope,delivery);
        boolean readable=withdrawal.equals("send-permission");
        assertThat(jdbc.queryForObject("select state from im_delivery where id=?",String.class,delivery))
                .isEqualTo(readable ? "ACCEPTED" : "REJECTED");
        assertThat(jdbc.queryForObject("select receipt from im_delivery where id=?",String.class,delivery))
                .matches(receipt -> readable ? receipt != null && receipt.startsWith("native:") : receipt == null);
        if (!readable) {
            assertThat(jdbc.queryForObject("select failure_code from im_delivery where id=?",String.class,delivery))
                    .isEqualTo("IM_DELIVERY_AUTHORIZATION_DENIED");
            assertThatThrownBy(()->api.messages(actor,conversation.id(),0,20))
                    .isInstanceOf(ImException.class).hasMessage("IM_PERMISSION_DENIED");
        } else {
            assertThat(api.messages(actor,conversation.id(),0,20)).anyMatch(message -> dispatch.runId().equals(message.runId()));
        }
    }

    private void recordTerminalDispatch(ImDispatch dispatch) {
        org.awaitility.Awaitility.await().atMost(Duration.ofSeconds(10)).untilAsserted(()->{
            worker.runById(job("DISPATCH",dispatch.id()));
            assertThat(jdbc.queryForObject("select count(*) from im_message where run_id=?",Integer.class,dispatch.runId())).isEqualTo(1);
        });
    }

    private void revokeReadAuthority(long role,String withdrawal) {
        if (withdrawal.equals("data-scope")) {
            jdbc.update("delete from sys_role_data_scope where role_id=? and data_scope_id in (select id from sys_data_scope where resource_code='im')",role);
        } else {
            String permission=withdrawal.equals("send-permission") ? "im:message:send" : "im:conversation:read";
            jdbc.update("delete from sys_role_permission where role_id=? and permission_id in (select id from sys_permission where permission_code=?)",role,permission);
        }
    }
    @Test void bufferedSseWritesAuthorizedDeltaAtActualServletWrite() throws Exception {
        providerHttp.mode="normal";providerHttp.gate=new java.util.concurrent.CountDownLatch(0);
        var conversation=nativeConversation();var dispatch=submitted(conversation.id());
        try(var executor=java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor()) {
            var run=executor.submit(()->worker.runById(runJob(dispatch)));
            try {
                org.awaitility.Awaitility.await().atMost(Duration.ofSeconds(5)).untilAsserted(()->assertThat(events.replay(actor,conversation.id(),0,100).items()).anyMatch(e->e.text()!=null));
                // The native buffered provider has finished; pause only at the servlet write boundary.
                providerHttp.gate.countDown();run.get(6,java.util.concurrent.TimeUnit.SECONDS);
                assertThat(jdbc.queryForObject("select status from im_stream_attempt where run_id=?",String.class,dispatch.runId())).isEqualTo("VALIDATED");
                assertThat(jdbc.queryForObject("select count(*) from im_message where run_id=? and role='BOT'",Integer.class,dispatch.runId())).isZero();
                var delta=events.replay(actor,conversation.id(),0,100).items().stream().filter(e->e.text()!=null).findFirst().orElseThrow();
                var request=mock(jakarta.servlet.http.HttpServletRequest.class);var response=mock(jakarta.servlet.http.HttpServletResponse.class);
                var async=mock(jakarta.servlet.AsyncContext.class);var output=new HeldOutput(delta.cursor());
                org.mockito.Mockito.when(request.startAsync()).thenReturn(async);org.mockito.Mockito.when(response.getOutputStream()).thenReturn(output);
                try(var sse=new io.saasforge.app.im.stream.ImSseService(events,beans.getBean(ObjectMapper.class),beans.getBean(io.saasforge.app.im.stream.ImSseService.ReplayReads.class).operations())) {
                    sse.connect(actor,conversation.id(),delta.cursor()-1,request,response);
                    assertThat(output.blocked.await(3,java.util.concurrent.TimeUnit.SECONDS)).isTrue();
                    output.ready=true;output.listener.onWritePossible();
                    // Wait for this exact queued event to finish its actual servlet flush, not merely
                    // for onWritePossible to return. The future publishes an immutable synchronized snapshot.
                    String frame=output.completedFrame.get(3,java.util.concurrent.TimeUnit.SECONDS);
                    assertThat(frame).startsWith("id: "+delta.cursor()+"\nevent: STREAM_DELTA\n");
                    var sent=beans.getBean(ObjectMapper.class).readTree(frame.lines()
                            .filter(line->line.startsWith("data: ")).findFirst().orElseThrow().substring(6));
                    assertThat(sent.path("text").asText()).contains("Hello 你😀");
                }
            } finally { providerHttp.gate.countDown(); }
            run.get(6,java.util.concurrent.TimeUnit.SECONDS);
        }
    }
    static final class HeldOutput extends jakarta.servlet.ServletOutputStream {
        private final java.io.ByteArrayOutputStream bytes=new java.io.ByteArrayOutputStream();
        final java.util.concurrent.CountDownLatch blocked=new java.util.concurrent.CountDownLatch(1);
        final java.util.concurrent.CompletableFuture<String> completedFrame=new java.util.concurrent.CompletableFuture<>();
        private final long cursor;
        volatile boolean ready;volatile jakarta.servlet.WriteListener listener;
        HeldOutput(long cursor) { this.cursor=cursor; }
        public boolean isReady() { if(!ready) { blocked.countDown(); }return ready; }
        public void setWriteListener(jakarta.servlet.WriteListener listener) {this.listener=listener;}
        public synchronized void write(int b) { bytes.write(b); }
        @Override public synchronized void flush() {
            String snapshot=bytes.toString(java.nio.charset.StandardCharsets.UTF_8);
            if(snapshot.startsWith("id: "+cursor+"\n") && snapshot.endsWith("\n\n")) { completedFrame.complete(snapshot); }
        }
    }
    @Test void ordinaryImRunUsesOnlyRuntimePermissions() {
        var conversation=nativeConversation();grantRuntimeAuthority();
        providerHttp.mode="normal";providerHttp.gate=new java.util.concurrent.CountDownLatch(0);
        var dispatch=submitted(conversation.id());assertThat(worker.runById(runJob(dispatch))).isTrue();
        assertThat(beans.getBean(ImAgentBridge.class).status(scope,dispatch.runId()).output()).isEqualTo(ImContent.text("Hello 你😀 final"));
    }
    @Test void realLiveSseSuppressesWithdrawnImMembership() throws Exception {
        providerHttp.mode="normal";providerHttp.gate=new java.util.concurrent.CountDownLatch(0); acceptanceGate=new java.util.concurrent.CountDownLatch(1);
        var conversation=nativeConversation();var dispatch=submitted(conversation.id());
        var token=beans.getBean(io.saasforge.app.auth.token.AuthTokenService.class).issueToken(actor).accessToken();
        var identity=events.capture(actor,conversation.id());long cursor=events.replay(identity,conversation.id(),0,100).nextCursor();
        try(var executor=java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor();var client=java.net.http.HttpClient.newHttpClient()) {
            var response=client.send(java.net.http.HttpRequest.newBuilder(java.net.URI.create("http://127.0.0.1:"+httpPort+"/api/v1/im/conversations/"+conversation.id()+"/stream"))
                    .header("Authorization","Bearer "+token).header("Last-Event-ID",String.valueOf(cursor)).build(),java.net.http.HttpResponse.BodyHandlers.ofInputStream());
            assertThat(response.statusCode()).isEqualTo(200);var run=executor.submit(()->worker.runById(runJob(dispatch)));
            try {
                var reader=new java.io.BufferedReader(new java.io.InputStreamReader(response.body(),java.nio.charset.StandardCharsets.UTF_8));
                var first=executor.submit(()->{for(String line;(line=reader.readLine())!=null;){if(line.contains("Hello 你😀")){return line;}}return "";});
                assertThat(first.get(5,java.util.concurrent.TimeUnit.SECONDS)).contains("STREAM_DELTA").doesNotContain("toolArguments");
                jdbc.update("update im_participant set active=false where conversation_id=? and principal_id=?",conversation.id(),actor.actor().actorId());
                assertThatThrownBy(()->events.replay(identity,conversation.id(),0,100)).hasMessage("IM_MEMBERSHIP_REQUIRED");
                assertThatThrownBy(()->api.messages(actor,conversation.id(),0,20)).hasMessage("IM_MEMBERSHIP_REQUIRED");
                acceptanceGate.countDown();run.get(6,java.util.concurrent.TimeUnit.SECONDS);
                var rest=executor.submit(()->{var text=new StringBuilder();for(String line;(line=reader.readLine())!=null;){text.append(line);if(line.contains("STREAM_ABORTED")||line.contains("RUN_TERMINAL")){break;}}return text.toString();});
                assertThat(rest.get(5,java.util.concurrent.TimeUnit.SECONDS)).doesNotContain(" final","toolArguments");
            } finally { acceptanceGate.countDown();response.body().close(); }
        }
    }
    @Test void delayedCanonicalImRecordingHoldsOutputAfterSessionRevocation() {
        providerHttp.mode="normal";providerHttp.gate=new java.util.concurrent.CountDownLatch(0);
        var conversation=nativeConversation();var dispatch=submitted(conversation.id());assertThat(worker.runById(runJob(dispatch))).isTrue();
        assertThat(jdbc.queryForObject("select status from agent_run where id=?",String.class,dispatch.runId())).isEqualTo("SUCCEEDED");
        assertThat(jdbc.queryForObject("select count(*) from im_message where run_id=?",Integer.class,dispatch.runId())).isZero();
        beans.getBean(RefreshSessionService.class).revokeByPrincipal(scope.tenantId(),PrincipalType.SYS_USER,actor.actor().actorId(),RefreshClientType.ADMIN_WEB,"im-flow-960201-web","fixture logout");
        var result=beans.getBean(ImAgentBridge.class).status(scope,dispatch.runId());
        assertThat(result.state()).isEqualTo(io.saasforge.im.core.ImAgentState.SUCCEEDED);
        assertThat(result.output()).isEqualTo(ImContent.text("Hello 你😀 final"));
        org.awaitility.Awaitility.await().atMost(Duration.ofSeconds(10)).untilAsserted(()->{
            worker.runById(job("DISPATCH",dispatch.id()));
            assertThat(jdbc.queryForObject("select count(*) from im_message where run_id=? and draft=true and visibility='RECIPIENT'",Integer.class,dispatch.runId())).isEqualTo(1);
        });
        assertThat(jdbc.queryForObject("select state from im_delivery where dispatch_id=?",String.class,dispatch.id())).isEqualTo("HELD");
        assertThat(jdbc.queryForObject("select attempts from im_delivery where dispatch_id=?",Integer.class,dispatch.id())).isZero();
    }
    @Test void persistsIndependentConversationEventCursorForStateOnlyChanges() {
        var conversation=nativeConversation();
        assertThat(jdbc.queryForObject("select count(*) from im_event where tenant_id=? and source_app_id=? and conversation_id=?",Integer.class,
                scope.tenantId(),scope.sourceAppId(),conversation.id())).isPositive();
    }
    @Test void cursorIsCreatedWithConversationAndMissingScopedCursorRejectsAppend() throws Exception {
        var conversation=nativeConversation();
        assertThat(jdbc.queryForObject("select cursor from im_event_cursor where tenant_id=? and source_app_id=? and conversation_id=?",Long.class,
                scope.tenantId(),scope.sourceAppId(),conversation.id())).isEqualTo(1L);
        assertThat(jdbc.queryForList("select confrelid::regclass::text from pg_constraint where conrelid in ('im_event'::regclass,'im_stream_attempt'::regclass) and contype='f'",String.class))
                .isEmpty();
        assertThatThrownBy(()->jdbc.queryForObject("select im_append_event(?,?,?,'MODE',?,null,'BOT',now())",Long.class,
                scope.tenantId(),scope.sourceAppId()+1,conversation.id(),conversation.id())).hasMessageContaining("IM_EVENT_CURSOR_MISSING");
        assertThatThrownBy(()->jdbc.queryForObject("select im_append_event(?,?,?,'MODE',?,null,'BOT',now())",Long.class,
                scope.tenantId()+1,scope.sourceAppId(),conversation.id(),conversation.id())).hasMessageContaining("IM_EVENT_CURSOR_MISSING");
        assertThat(jdbc.queryForObject("select cursor from im_event_cursor where tenant_id=? and source_app_id=? and conversation_id=?",Long.class,
                scope.tenantId(),scope.sourceAppId(),conversation.id())).isEqualTo(1L);
        // A missing technical sequence is rejected instead of being recreated during append.
        jdbc.update("delete from im_event where conversation_id=?",conversation.id());
        jdbc.update("delete from im_event_cursor where conversation_id=?",conversation.id());
        assertThatThrownBy(()->jdbc.queryForObject("select im_append_event(?,?,?,'MODE',?,null,'BOT',now())",Long.class,
                scope.tenantId(),scope.sourceAppId(),conversation.id(),conversation.id())).hasMessageContaining("IM_EVENT_CURSOR_MISSING");
        assertThat(jdbc.queryForObject("select count(*) from im_event_cursor where conversation_id=?",
                Long.class, conversation.id())).isZero();
    }
    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings={"STREAM","CANCEL","FAIL"})
    void eventProducersDoNotInvertConversationAndCursorLocks(String producer) throws Exception {
        providerHttp.mode="normal";providerHttp.gate=new java.util.concurrent.CountDownLatch(1);
        var conversation=nativeConversation();var dispatch=submitted(conversation.id());int calls=providerHttp.calls.get();
        var appended=new java.util.concurrent.CountDownLatch(1);var releaseProducer=new java.util.concurrent.CountDownLatch(1);
        var updated=new java.util.concurrent.CountDownLatch(1);var releasePoll=new java.util.concurrent.CountDownLatch(1);
        var producerPid=new java.util.concurrent.atomic.AtomicInteger();
        if(producer.equals("STREAM")) {
            org.mockito.Mockito.doAnswer(call->{
                jdbc.execute("set local statement_timeout='5s'");producerPid.set(jdbc.queryForObject("select pg_backend_pid()",Integer.class));
                call.callRealMethod();appended.countDown();awaitLatch(releaseProducer);return null;
            }).when(nativeOutput).persisted(org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.any());
        }
        try(var executor=java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor();
                var poll=beans.getBean(javax.sql.DataSource.class).getConnection()) {
            var model=executor.submit(()->worker.runById(runJob(dispatch)));
            try {
                org.awaitility.Awaitility.await().atMost(Duration.ofSeconds(4)).until(()->providerHttp.calls.get()>calls);
                poll.setAutoCommit(false);int pollPid;
                try(var statement=poll.createStatement()) {
                    statement.execute("set local statement_timeout='5s'");
                    try(var result=statement.executeQuery("select pg_backend_pid()")) { result.next();pollPid=result.getInt(1); }
                    try(var result=statement.executeQuery("select id from im_conversation where id="+conversation.id()+" for update")) { assertThat(result.next()).isTrue(); }
                }
                java.util.concurrent.Future<?> produced;
                if(producer.equals("STREAM")) { providerHttp.gate.countDown();produced=model; }
                else {
                    produced=executor.submit(()->beans.getBean(io.saasforge.im.autoconfigure.ImTransactions.class).operations().execute(tx->{
                        jdbc.execute("set local statement_timeout='5s'");producerPid.set(jdbc.queryForObject("select pg_backend_pid()",Integer.class));
                        var runtimeScope=new io.saasforge.agent.core.scope.AgentRuntimeScope(scope.tenantId(),scope.sourceAppId());
                        if(producer.equals("CANCEL")) nativeHost.cancel(runtimeScope,dispatch.runId(),"FIXTURE_CANCEL");
                        else nativeHost.fail(runtimeScope,dispatch.runId(),"FIXTURE_FAILED");
                        appended.countDown();awaitLatch(releaseProducer);return null;
                    }));
                }
                // Native output and terminal facts must append without taking the conversation lock.
                assertThat(appended.await(4,java.util.concurrent.TimeUnit.SECONDS))
                        .as("failure=%s status=%s producerPid=%s blocked=%s",nativeFailure.get(),
                                jdbc.queryForMap("select status,terminal_reason_code from agent_run where id=?",dispatch.runId()),
                                producerPid.get(),jdbc.queryForList("select pid,wait_event,left(query,180) as query from pg_stat_activity where datname=current_database() and wait_event_type='Lock'"))
                        .isTrue();
                var recorded=executor.submit(()->{
                    try(var statement=poll.createStatement()) { statement.executeUpdate("update im_dispatch set state=state where id="+dispatch.id()); }
                    updated.countDown();awaitLatch(releasePoll);poll.commit();return true;
                });
                org.awaitility.Awaitility.await().atMost(Duration.ofSeconds(4)).until(()->blockedBy(pollPid,producerPid.get()));
                releaseProducer.countDown();
                assertThat(updated.await(4,java.util.concurrent.TimeUnit.SECONDS)).isTrue();
                releasePoll.countDown();assertThat(recorded.get(6,java.util.concurrent.TimeUnit.SECONDS)).isTrue();
                produced.get(6,java.util.concurrent.TimeUnit.SECONDS);
            } finally { releaseProducer.countDown();releasePoll.countDown();providerHttp.gate.countDown();poll.rollback(); }
            model.get(6,java.util.concurrent.TimeUnit.SECONDS);
            assertThat(jdbc.queryForObject("select status from agent_run where id=?",String.class,dispatch.runId()))
                    .isEqualTo(producer.equals("STREAM")?"SUCCEEDED":producer.equals("CANCEL")?"CANCELLED":"FAILED");
        }
    }
    private boolean blockedBy(int waiting,int blocking) {
        return Boolean.TRUE.equals(jdbc.queryForObject("select ?=any(pg_blocking_pids(?))",Boolean.class,blocking,waiting));
    }
    private static void awaitLatch(java.util.concurrent.CountDownLatch latch) {
        try { if(!latch.await(6,java.util.concurrent.TimeUnit.SECONDS)) { throw new AssertionError("fixture barrier timed out"); } }
        catch(InterruptedException interrupted) { Thread.currentThread().interrupt();throw new AssertionError(interrupted); }
    }
    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(booleans={false,true})
    void canonicalMessageClosesSuccessfulActiveAttemptAfterProcessCrash(boolean held) throws Exception {
        providerHttp.mode="normal";providerHttp.gate=new java.util.concurrent.CountDownLatch(0);
        var conversation=nativeConversation();var dispatch=submitted(conversation.id());int calls=providerHttp.calls.get();
        var runtimeScope=new io.saasforge.agent.core.scope.AgentRuntimeScope(scope.tenantId(),scope.sourceAppId());
        assertThat(worker.runById(runJob(dispatch))).isTrue();
        var command=new io.saasforge.agent.port.execution.AgentExecutionCommand(runtimeScope,dispatch.runId(),runJob(dispatch),2);
        nativeExecution.execute(command);
        assertThat(jdbc.queryForObject("select status from agent_run where id=?",String.class,dispatch.runId())).isEqualTo("SUCCEEDED");
        assertThat(jdbc.queryForObject("select count(*) from im_message where run_id=?",Integer.class,dispatch.runId())).isZero();
        SecurityContext reader=actor;
        if(held) {
            reader=seedActor(scope,960390L);api.member(actor,conversation.id(),new io.saasforge.app.im.web.ImRequests.Member("960390",true,true));
            var waiting=api.mode(reader,conversation.id(),new io.saasforge.app.im.web.ImRequests.Mode(io.saasforge.im.core.ImMode.WAIT_HUMAN,String.valueOf(api.conversation(actor,conversation.id()).version())));
            api.mode(reader,conversation.id(),new io.saasforge.app.im.web.ImRequests.Mode(io.saasforge.im.core.ImMode.HUMAN,String.valueOf(waiting.version())));
        }
        org.awaitility.Awaitility.await().atMost(Duration.ofSeconds(10)).untilAsserted(()->{
            worker.runById(job("DISPATCH",dispatch.id()));
            assertThat(jdbc.queryForObject("select count(*) from im_message where run_id=? and role='BOT'",Integer.class,dispatch.runId())).isEqualTo(1);
        });
        var replay=events.replay(reader,conversation.id(),0,100);
        assertThat(replay.items()).filteredOn(e->"STREAM_DELTA".equals(e.kind())).isNotEmpty()
                .allSatisfy(e->{assertThat(e.text()).isNull();assertThat(e.lifecycle()).isEqualTo("CANONICAL");});
        if(held) { assertThat(api.messages(actor,conversation.id(),0,100)).hasSize(1);assertThat(api.messages(reader,conversation.id(),0,100)).hasSize(2); }
        var lifecycle=beans.getBean("imStreamLifecycleReconciliation",io.saasforge.asynctask.port.AsyncJobReconciliationContributor.class);
        assertThat(((java.util.List<?>)org.springframework.test.util.ReflectionTestUtils.getField(beans.getBean(io.saasforge.asynctask.core.AsyncJobScheduler.class),"contributors")).contains(lifecycle)).isTrue();
        assertThat(jdbc.queryForObject("select status from im_stream_attempt where run_id=?",String.class,dispatch.runId())).isEqualTo("VALIDATED");
        lifecycle.reconcile(0);
        assertThat(jdbc.queryForObject("select status from im_stream_attempt where run_id=?",String.class,dispatch.runId())).isEqualTo("VALIDATED");
        lifecycle.reconcile(100);lifecycle.reconcile(100);
        assertThat(jdbc.queryForObject("select status from im_stream_attempt where run_id=?",String.class,dispatch.runId())).isEqualTo("CANONICAL");
        nativeExecution.execute(command);beans.getBean(io.saasforge.agent.adapter.persistence.runtime.AgentModelUsageReconciliation.class).reconcile(100);
        assertThat(providerHttp.calls.get()).isEqualTo(calls+1);
        assertThat(jdbc.queryForObject("select count(*) from agent_usage_ledger where run_id=? and budget_unit='INPUT_TOKEN'",Integer.class,dispatch.runId())).isEqualTo(1);
    }
    @org.springframework.boot.test.web.server.LocalServerPort int httpPort;
    @Test void explicitCancelClosesSilentProviderAndRetainsUnknownTokenBudget() throws Exception {
        providerHttp.mode="silent"; providerHttp.gate=new java.util.concurrent.CountDownLatch(1);
        var conversation=nativeConversation();var dispatch=submitted(conversation.id()); int before=providerHttp.calls.get();
        try(var executor=java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor()) {
            var run=executor.submit(()->worker.runById(runJob(dispatch)));
            try {
                org.awaitility.Awaitility.await().atMost(Duration.ofSeconds(4)).until(()->{assertThat(nativeFailure.get()).isNull();return providerHttp.calls.get()>before;});
                api.cancel(actor,conversation.id(),dispatch.id());
                // Real dispatch worker forwards the persisted cancelling user's identity to Agent cancellation.
                beans.getBean(io.saasforge.im.application.ImDispatchService.class).tick(scope,dispatch.id());
                run.get(2,java.util.concurrent.TimeUnit.SECONDS);
                assertThat(jdbc.queryForObject("select status from agent_run where id=?",String.class,dispatch.runId())).isEqualTo("CANCELLED");
                assertThat(jdbc.queryForObject("select status from agent_budget_reservation where run_id=? and budget_unit='INPUT_TOKEN'",String.class,dispatch.runId())).isEqualTo("UNCERTAIN");
                var requestEvent = jdbc.queryForMap("select safe_payload->>'actorType' as actor_type,safe_payload->>'actorId' as actor_id from agent_run_event where source_app_id=? and tenant_id=? and run_id=? and event_type='RUN_CANCEL_REQUESTED'", scope.sourceAppId(), scope.tenantId(), dispatch.runId());
                assertThat(requestEvent).containsEntry("actor_type", "SYS_USER").containsEntry("actor_id", actor.actor().actorId().toString());
                var terminalEvent = jdbc.queryForMap("select safe_payload->>'actorType' as actor_type,safe_payload->>'actorId' as actor_id,safe_payload->>'asyncJobId' as async_job_id from agent_run_event where source_app_id=? and tenant_id=? and run_id=? and event_type='RUN_CANCELLED'", scope.sourceAppId(), scope.tenantId(), dispatch.runId());
                assertThat(terminalEvent).containsEntry("actor_type", "SYSTEM").containsEntry("actor_id", null)
                        .containsEntry("async_job_id", runJob(dispatch).toString());
                assertThat(jdbc.queryForObject("select count(*) from audit_log where source_app_id=? and tenant_id=? and resource_id=? and action in ('agent.run.cancel_requested','agent.run.cancelled')", Integer.class, scope.sourceAppId(), scope.tenantId(), dispatch.runId().toString())).isZero();
                assertThat(events.replay(actor,conversation.id(),0,100).items()).anyMatch(e->"STREAM_ABORTED".equals(e.kind())||"CANCELLED".equals(e.state()));
            } finally { providerHttp.gate.countDown(); }
        }
    }
    @Test void expiredBodiesRemainStoredAndUnreadableAfterSchedulerReconciliation() throws Exception {
        providerHttp.mode="normal";providerHttp.gate=new java.util.concurrent.CountDownLatch(0);
        acceptanceGate=new java.util.concurrent.CountDownLatch(1);
        var conversation=nativeConversation();var dispatch=submitted(conversation.id());
        try(var executor=java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor()) {
            var run=executor.submit(()->worker.runById(runJob(dispatch)));
            try {
                org.awaitility.Awaitility.await().atMost(Duration.ofSeconds(4)).untilAsserted(()->assertThat(events.replay(actor,conversation.id(),0,100).items()).anyMatch(e->e.text()!=null));
                jdbc.update("update im_event set body_expires_at=? where run_id=? and body is not null",java.sql.Timestamp.from(Instant.now().minusSeconds(1)),dispatch.runId());
                assertThat(events.replay(actor,conversation.id(),0,100).items()).noneMatch(e->e.text()!=null);
                assertThat(jdbc.queryForObject("select count(*) from im_event where run_id=? and body is not null",Integer.class,dispatch.runId())).isPositive();
                beans.getBean(io.saasforge.agent.application.runtime.AgentRunHostService.class).fail(
                        new io.saasforge.agent.core.scope.AgentRuntimeScope(scope.tenantId(),scope.sourceAppId()),
                        dispatch.runId(), "FIXTURE_STREAM_FAILED");
                assertThat(jdbc.queryForObject("select count(*) from agent_message where run_id=? and role='ASSISTANT'",Integer.class,dispatch.runId())).isZero();
                assertThat(beans.containsBean("imStreamRetentionReconciliation")).isFalse();
                var contributors = beans.getBeansOfType(
                        io.saasforge.asynctask.port.AsyncJobReconciliationContributor.class).values();
                for (var contributor : contributors) contributor.reconcile(100);
                assertThat(jdbc.queryForObject("select count(*) from im_event where run_id=? and body is not null",Integer.class,dispatch.runId())).isPositive();
                assertThat(events.replay(actor,conversation.id(),0,100).items()).noneMatch(e->e.text()!=null);
            } finally { acceptanceGate.countDown(); }
            run.get(5,java.util.concurrent.TimeUnit.SECONDS);
        }
    }
    @Test void realSseReplaysLastEventIdAndDisconnectDoesNotCancelProvider() throws Exception {
        providerHttp.mode="normal";providerHttp.gate=new java.util.concurrent.CountDownLatch(0); acceptanceGate=new java.util.concurrent.CountDownLatch(1);
        var conversation=nativeConversation();var dispatch=submitted(conversation.id());
        var token=beans.getBean(io.saasforge.app.auth.token.AuthTokenService.class).issueToken(actor).accessToken();
        var identity=events.capture(actor,conversation.id());
        long cursor=events.replay(identity,conversation.id(),0,100).nextCursor();
        try(var executor=java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor();var client=java.net.http.HttpClient.newHttpClient()) {
            var response=client.send(java.net.http.HttpRequest.newBuilder(java.net.URI.create("http://127.0.0.1:"+httpPort+"/api/v1/im/conversations/"+conversation.id()+"/stream"))
                    .header("Authorization","Bearer "+token).header("Last-Event-ID",String.valueOf(cursor)).build(),java.net.http.HttpResponse.BodyHandlers.ofInputStream());
            assertThat(response.statusCode()).isEqualTo(200);
            var run=executor.submit(()->worker.runById(runJob(dispatch)));
            try {
                var reader=new java.io.BufferedReader(new java.io.InputStreamReader(response.body(),java.nio.charset.StandardCharsets.UTF_8));
                var received=executor.submit(()->{StringBuilder text=new StringBuilder();for(String line;(line=reader.readLine())!=null;){text.append(line);if(line.contains("Hello")){return text.toString();}}return text.toString();});
                assertThat(received.get(5,java.util.concurrent.TimeUnit.SECONDS)).contains("STREAM_DELTA","Hello").doesNotContain("secret");
                response.body().close();
                assertThat(run.isDone()).isFalse();
                assertThat(jdbc.queryForObject("select status from agent_run where id=?",String.class,dispatch.runId())).isEqualTo("RUNNING");
            } finally { acceptanceGate.countDown(); response.body().close(); }
            run.get(5,java.util.concurrent.TimeUnit.SECONDS);
        }
    }
    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(booleans={false,true})
    void aggregateEvidenceBeforeDoneSurvivesExpiredInvocationAndReconcilesOnceAfterTerminalRun(boolean settleBeforeCrash) throws Exception {
        providerHttp.mode="normal";providerHttp.gate=new java.util.concurrent.CountDownLatch(0);
        var settlementGate=new java.util.concurrent.CountDownLatch(1);
        var first=new java.util.concurrent.atomic.AtomicBoolean(true);
        org.mockito.Mockito.doAnswer(call->{if(first.compareAndSet(true,false)) awaitLatch(settlementGate);return call.callRealMethod();})
                .when(nativeGovernance).reconcileModelTurn(org.mockito.ArgumentMatchers.any());
        var conversation=nativeConversation();var dispatch=submitted(conversation.id());
        try(var executor=java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor()) {
            var run=executor.submit(()->worker.runById(runJob(dispatch)));
            try {
                org.awaitility.Awaitility.await().atMost(Duration.ofSeconds(5)).ignoreExceptions().untilAsserted(()->assertThat(jdbc.queryForObject(
                        "select result_summary_payload::text from ai_invocation where source_app_id=? and tenant_id=? and biz_id=?",String.class,
                        scope.sourceAppId(),scope.tenantId(),dispatch.runId().toString())).contains("12"));
                var recovery=beans.getBean(io.saasforge.agent.adapter.persistence.runtime.AgentModelUsageReconciliation.class);
                if(settleBeforeCrash) {
                    assertThat(jdbc.queryForObject("select status from agent_run where id=?",String.class,dispatch.runId())).isEqualTo("RUNNING");
                    recovery.reconcile(100);
                    assertThat(jdbc.queryForObject("select count(*) from agent_usage_ledger where run_id=? and budget_unit='INPUT_TOKEN'",Integer.class,dispatch.runId())).isEqualTo(1);
                }
                var lifecycle=beans.getBean(io.saasforge.ai.application.AiInvocationLifecycleService.class);
                var repo=beans.getBean(io.saasforge.ai.port.AiInvocationRepository.class);
                Long invocationId=jdbc.queryForObject("select id from ai_invocation where source_app_id=? and tenant_id=? and biz_id=?",Long.class,
                        scope.sourceAppId(),scope.tenantId(),dispatch.runId().toString());
                var invocation=repo.findByIdForUpdate(scope.sourceAppId(),scope.tenantId(),invocationId).orElseThrow();
                var request=lifecycle.revealRequest(invocation);
                jdbc.update("update ai_invocation set lease_expires_at=? where id=?",java.sql.Timestamp.from(Instant.now().minusSeconds(1)),invocationId);
                var claim=lifecycle.claimOrReplay(new io.saasforge.ai.application.AiInvocationLifecycleCommands.CreateOrClaim(scope.sourceAppId(),scope.tenantId(),
                        invocation.invocationType(),invocation.useCaseCode(),invocation.bizType(),invocation.bizId(),invocation.templateVersion(),invocation.providerCode(),invocation.modelName(),invocation.idempotencyKey(),request,Duration.ofSeconds(1),false));
                assertThat(claim).isInstanceOf(io.saasforge.ai.application.AiInvocationClaimResult.TerminalFailure.class);
                assertThat(((io.saasforge.ai.application.AiInvocationClaimResult.TerminalFailure)claim).resultSummaryPayload()).contains("12");
                nativeHost.fail(new io.saasforge.agent.core.scope.AgentRuntimeScope(scope.tenantId(),scope.sourceAppId()),dispatch.runId(),"FIXTURE_CRASH");
                assertThat(jdbc.queryForObject("select count(*) from im_stream_attempt where run_id=?",Integer.class,dispatch.runId())).isZero();
                recovery.reconcile(100); recovery.reconcile(100);
                assertThat(jdbc.queryForObject("select count(*) from agent_usage_ledger where run_id=? and budget_unit='INPUT_TOKEN'",Integer.class,dispatch.runId())).isEqualTo(1);
                assertThat(jdbc.queryForObject("select consumed_amount from agent_budget_reservation where run_id=? and budget_unit='INPUT_TOKEN'",java.math.BigDecimal.class,dispatch.runId())).isEqualByComparingTo("12");
                assertThatThrownBy(()->lifecycle.recordStreamUsage(scope.sourceAppId(),scope.tenantId(),invocationId,invocation.attemptCount()+1,
                        new io.saasforge.ai.port.AiUsageEvidence(999,999))).isInstanceOf(IllegalStateException.class);
                assertThat(jdbc.queryForObject("select result_summary_payload::text from ai_invocation where id=?",String.class,invocationId)).doesNotContain("999");
            } finally { settlementGate.countDown(); }
            run.get(5,java.util.concurrent.TimeUnit.SECONDS);
        }
    }
    @Test void lateOldAttemptCannotReplaceCurrentMeasuredEvidenceIncludingKnownZero() {
        var lifecycle=beans.getBean(io.saasforge.ai.application.AiInvocationLifecycleService.class);
        var command=new io.saasforge.ai.application.AiInvocationLifecycleCommands.CreateOrClaim(scope.sourceAppId(),scope.tenantId(),
                io.saasforge.ai.core.AiInvocationType.AGENT_MODEL_TURN,null,"IM_LIFECYCLE_FIXTURE",Long.toString(IDS.incrementAndGet()),null,
                "fixture","fixture-model","ownership-"+IDS.incrementAndGet(),new tools.jackson.databind.json.JsonMapper().createObjectNode().put("input","fixture"),Duration.ofSeconds(30));
        var first=(io.saasforge.ai.application.AiInvocationClaimResult.Claimed)lifecycle.claimOrReplay(command);
        lifecycle.retryableFailure(new io.saasforge.ai.application.AiInvocationLifecycleCommands.Fail(scope.sourceAppId(),scope.tenantId(),
                first.invocationId(),first.attemptNo(),"FIXTURE_RETRY","{}",Duration.ZERO));
        var current=(io.saasforge.ai.application.AiInvocationClaimResult.Claimed)lifecycle.claimOrReplay(command);
        assertThat(current.attemptNo()).isEqualTo(first.attemptNo()+1);
        lifecycle.recordStreamUsage(scope.sourceAppId(),scope.tenantId(),current.invocationId(),current.attemptNo(),new io.saasforge.ai.port.AiUsageEvidence(0,0));
        assertThatThrownBy(()->lifecycle.recordStreamUsage(scope.sourceAppId(),scope.tenantId(),first.invocationId(),first.attemptNo(),new io.saasforge.ai.port.AiUsageEvidence(999,999)))
                .isInstanceOf(IllegalStateException.class);
        assertThat(jdbc.queryForObject("select result_summary_payload::text from ai_invocation where id=?",String.class,current.invocationId()))
                .contains("\"promptTokens\": 0","\"usageAttemptNo\": 2").doesNotContain("999");
    }
    @Test void currentHumanAssignmentControlsProvisionalVisibilityAfterTransfer() throws Exception {
        providerHttp.mode="normal";providerHttp.gate=new java.util.concurrent.CountDownLatch(0); acceptanceGate=new java.util.concurrent.CountDownLatch(1);
        var conversation=nativeConversation();var dispatch=submitted(conversation.id());
        var handler=seedActor(scope,960390L);var next=seedActor(scope,960391L);
        api.member(actor,conversation.id(),new io.saasforge.app.im.web.ImRequests.Member("960390",true,true));
        api.member(actor,conversation.id(),new io.saasforge.app.im.web.ImRequests.Member("960391",true,true));
        var identity=events.capture(handler,conversation.id());
        try(var executor=java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor()) {
            var run=executor.submit(()->worker.runById(runJob(dispatch)));
            try {
                org.awaitility.Awaitility.await().atMost(Duration.ofSeconds(4)).untilAsserted(()->assertThat(events.replay(actor,conversation.id(),0,100).items()).anyMatch(e->e.text()!=null));
                assertThat(events.replay(identity,conversation.id(),0,100).items()).noneMatch(e->e.text()!=null);
                var waiting=api.mode(handler,conversation.id(),new io.saasforge.app.im.web.ImRequests.Mode(io.saasforge.im.core.ImMode.WAIT_HUMAN,String.valueOf(api.conversation(actor,conversation.id()).version())));
                var human=api.mode(handler,conversation.id(),new io.saasforge.app.im.web.ImRequests.Mode(io.saasforge.im.core.ImMode.HUMAN,String.valueOf(waiting.version())));
                assertThat(events.replay(identity,conversation.id(),0,100).items()).anyMatch(e->e.text()!=null);
                assertThat(events.replay(actor,conversation.id(),0,100).items()).noneMatch(e->e.text()!=null);
                api.transfer(handler,conversation.id(),new io.saasforge.app.im.web.ImRequests.Transfer("960391",String.valueOf(human.version())));
                assertThat(events.replay(identity,conversation.id(),0,100).items()).noneMatch(e->e.text()!=null);
                assertThat(events.replay(next,conversation.id(),0,100).items()).anyMatch(e->e.text()!=null);
            } finally { acceptanceGate.countDown(); }
            run.get(5,java.util.concurrent.TimeUnit.SECONDS);
        }
    }
    @Test void readOnlyMemberCanReplayButDataScopeWithdrawalAndLogoutRevokeCapturedIdentity() {
        var conversation=nativeConversation();var reader=seedActor(scope,960392L);Long role=IDS.incrementAndGet(),data=IDS.incrementAndGet();
        api.member(actor,conversation.id(),new io.saasforge.app.im.web.ImRequests.Member("960392",true,false));
        jdbc.update("insert into sys_role(id,tenant_id,role_code,role_name,user_type,status,created_at,updated_at) values (?,?,'IM_READER_FIXTURE','IM reader','INTERNAL','ACTIVE',now(),now())",role,scope.tenantId());
        jdbc.update("delete from sys_user_role where tenant_id=? and user_id=?",scope.tenantId(),960392L);
        jdbc.update("insert into sys_user_role(id,tenant_id,user_id,role_id,created_at) values (?,?,?,?,now())",IDS.incrementAndGet(),scope.tenantId(),960392L,role);
        jdbc.update("insert into sys_data_scope(id,tenant_id,resource_code,scope_type,description,created_at,updated_at) values (?,?,'im','ALL','Fixture read',now(),now()) on conflict do nothing",data,scope.tenantId());
        data=jdbc.queryForObject("select id from sys_data_scope where tenant_id=? and resource_code='im' and scope_type='ALL'",Long.class,scope.tenantId());
        jdbc.update("insert into sys_role_data_scope(id,tenant_id,role_id,data_scope_id,created_at) values (?,?,?,?,now())",IDS.incrementAndGet(),scope.tenantId(),role,data);
        Long permission=jdbc.queryForObject("select id from sys_permission where metadata_scope='APP' and app_id=? and permission_code='im:conversation:read'",Long.class,scope.sourceAppId());
        jdbc.update("insert into sys_role_permission(id,tenant_id,role_id,permission_id,created_at) values (?,?,?,?,now())",IDS.incrementAndGet(),scope.tenantId(),role,permission);
        var identity=events.capture(reader,conversation.id());
        assertThat(beans.getBean(ImIdentityPort.class).validate(identity).hasPermission("im:message:send")).isFalse();
        assertThat(events.replay(identity,conversation.id(),0,100).items()).isNotEmpty();
        jdbc.update("delete from sys_role_data_scope where role_id=?",role);
        assertThatThrownBy(()->events.replay(identity,conversation.id(),0,100)).isInstanceOf(ImException.class).hasMessage("IM_PERMISSION_DENIED");
        beans.getBean(RefreshSessionService.class).revokeByPrincipal(scope.tenantId(),PrincipalType.SYS_USER,960392L,RefreshClientType.ADMIN_WEB,"im-flow-960201-web","fixture logout");
        assertThatThrownBy(()->events.replay(identity,conversation.id(),0,100)).isInstanceOf(ImException.class).hasMessage("IM_IDENTITY_UNAVAILABLE");
    }
    @Test void openApiDefinesCursorAndInvocationAsStrings() throws Exception {
        var response=mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/v3/api-docs"))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isOk()).andReturn();
        var doc=new tools.jackson.databind.json.JsonMapper().readTree(response.getResponse().getContentAsByteArray());
        assertThat(doc.path("components").path("schemas").path("ImStreamEvent").path("properties").path("cursor").path("type").asText()).isEqualTo("string");
        assertThat(doc.path("components").path("schemas").path("ImStreamEvent").path("properties").path("invocationId").path("type").asText()).isEqualTo("string");
        for (String field : List.of("id", "runId", "messageId", "sourceReference")) {
            assertThat(doc.path("components").path("schemas").path("AgentOutputReference").path("properties").path(field).path("type").asText()).isEqualTo("string");
        }
    }
    @Test void duplicateReorderedAndTerminalCallbacksCannotChangeDurableAttempt() throws Exception {
        var observed=new java.util.concurrent.atomic.AtomicReference<io.saasforge.agent.core.session.AgentScopeInvocation>();
        var output=new java.util.concurrent.atomic.AtomicReference<io.saasforge.agent.core.run.AgentOutputEvent>();
        var expiry=new java.util.concurrent.atomic.AtomicReference<Instant>();
        org.mockito.Mockito.doAnswer(call->{observed.set(call.getArgument(0));output.set(call.getArgument(1));expiry.set(call.getArgument(2));return call.callRealMethod();})
                .when(nativeOutput).persisted(org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.any());
        providerHttp.mode="normal";providerHttp.gate=new java.util.concurrent.CountDownLatch(0);
        var conversation=nativeConversation();var dispatch=submitted(conversation.id());
        assertThat(worker.runById(runJob(dispatch))).isTrue();
        int before=jdbc.queryForObject("select count(*) from im_event where run_id=?",Integer.class,dispatch.runId());
        var tx=beans.getBean(io.saasforge.im.autoconfigure.ImTransactions.class).operations();
        assertThatThrownBy(()->tx.execute(t->{nativeOutput.persisted(observed.get(),output.get(),expiry.get());return null;}))
                .isInstanceOf(ImException.class).hasMessage("IM_OUTPUT_ATTEMPT_CONFLICT");
        var original=output.get();
        var reordered=new io.saasforge.agent.core.run.AgentOutputEvent(original.runId(),original.observationId(),original.attemptId(),2,original.kind(),"secret reordered");
        assertThatThrownBy(()->tx.execute(t->{nativeOutput.persisted(observed.get(),reordered,expiry.get());return null;}))
                .isInstanceOf(ImException.class).hasMessage("IM_OUTPUT_IDENTITY_INVALID");
        assertThat(jdbc.queryForObject("select count(*) from im_event where run_id=?",Integer.class,dispatch.runId())).isEqualTo(before);
    }

    @org.springframework.test.context.bean.override.mockito.MockitoSpyBean
    io.saasforge.agent.port.runtime.AgentRuntimeGovernancePort nativeGovernance;
    @Autowired io.saasforge.agent.application.runtime.AgentRunHostService nativeHost;
    @Autowired HttpFixture providerHttp;
    @Autowired io.saasforge.app.im.stream.ImEventService events;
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
    @Test
    void agUiRunReturnsPersistedReplyAndReplaysWithoutSubmittingAnotherInput() throws Exception {
        providerHttp.mode = "normal";
        providerHttp.gate = new java.util.concurrent.CountDownLatch(0);
        var conversation = nativeConversation();
        grantRuntimeAuthority();
        String runId = "ag-ui-fixture-" + IDS.incrementAndGet();
        var json = beans.getBean(ObjectMapper.class);
        String token = beans.getBean(io.saasforge.app.auth.token.AuthTokenService.class).issueToken(actor).accessToken();
        String thread = "http://127.0.0.1:" + httpPort + "/api/v1/im/conversations/" + conversation.id() + "/ag-ui";
        String input = json.writeValueAsString(Map.of(
                "threadId", conversation.id().toString(), "runId", runId, "protocolVersion", "1.0",
                "messages", List.of(Map.of("id", runId, "role", "user", "content", "AG-UI question")),
                "tools", List.of(), "context", List.of()));
        var request = HttpRequest.newBuilder(URI.create(thread + "/runs"))
                .header("Authorization", "Bearer " + token).header("Content-Type", "application/json")
                .header("Accept", "text/event-stream").timeout(Duration.ofSeconds(20))
                .POST(HttpRequest.BodyPublishers.ofString(input)).build();
        int before = providerHttp.calls.get();

        try (var client = HttpClient.newHttpClient()) {
            var response = client.sendAsync(request, HttpResponse.BodyHandlers.ofString());
            org.awaitility.Awaitility.await().atMost(Duration.ofSeconds(8)).untilAsserted(() ->
                    assertThat(api.dispatches(actor, conversation.id(), 0, 20)).hasSize(1));
            Long id = api.dispatches(actor, conversation.id(), 0, 20).getFirst().id();
            assertThat(worker.runById(job("DISPATCH", id))).isTrue();
            var dispatch = beans.getBean(ImDispatchRepository.class).findDispatch(scope, id);
            assertThat(worker.runById(runJob(dispatch))).isTrue();
            recordTerminalDispatch(dispatch);
            var received = response.get(10, java.util.concurrent.TimeUnit.SECONDS);
            assertThat(received.statusCode()).isEqualTo(200);
            assertThat(received.headers().firstValue("Content-Type")).hasValueSatisfying(type ->
                    assertThat(type).startsWith("text/event-stream"));
            var events = received.body().lines().filter(line -> line.startsWith("data: "))
                    .map(line -> json.readTree(line.substring(6))).toList();
            assertThat(events.getFirst().path("type").asText()).isEqualTo("RUN_STARTED");
            assertThat(events.getFirst().path("runId").asText()).isEqualTo(runId);
            assertThat(events).anySatisfy(event -> {
                assertThat(event.path("type").asText()).isEqualTo("TEXT_MESSAGE_CONTENT");
                assertThat(event.path("delta").asText()).isEqualTo("Hello 你😀 final");
            });
            assertThat(events.getLast().path("type").asText()).isEqualTo("RUN_FINISHED");
            assertThat(events.getLast().path("runId").asText()).isEqualTo(runId);
            for (int i = 0; i < 21; i++) {
                api.send(actor, conversation.id(), new io.saasforge.app.im.web.ImRequests.Send(
                        runId + "-later-" + i, ImContent.text("later input " + i), ImVisibility.RECIPIENT, null));
            }
            var replay = client.send(request, HttpResponse.BodyHandlers.ofString());
            assertThat(replay.statusCode()).isEqualTo(200);
            assertThat(replay.body()).contains("\"replayed\":true", "RUN_FINISHED", "Hello 你😀 final")
                    .doesNotContain("later input");
            assertThat(api.messages(actor, conversation.id(), 0, 100)).hasSize(23);
            assertThat(providerHttp.calls.get()).isEqualTo(before + 1);
        }
    }

    @Test void actualPublishedStringRouteStreamsBeforeCanonicalAndReplaysWithoutModelCall() throws Exception {
        providerHttp.mode="normal"; providerHttp.gate=new java.util.concurrent.CountDownLatch(0); acceptanceGate=new java.util.concurrent.CountDownLatch(1);
        var conversation=nativeConversation(); var dispatch=submitted(conversation.id());
        int before=providerHttp.calls.get();
        try(var executor=java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor()) {
            var running=executor.submit(()->worker.runById(runJob(dispatch)));
            try {
                org.awaitility.Awaitility.await().atMost(Duration.ofSeconds(5)).untilAsserted(()->{
                    assertThat(events.replay(actor,conversation.id(),0,100).items()).anyMatch(e->"Hello 你😀 final".equals(e.text()));
                    assertThat(api.messages(actor,conversation.id(),0,20)).hasSize(1);
                });
                var provisional=events.replay(actor,conversation.id(),0,100).items().stream().filter(e->e.text()!=null).findFirst().orElseThrow();
                assertThat(provisional.invocationId()).isNotNull(); assertThat(provisional.ttftMillis()).isNull();
                assertThat(jdbc.queryForObject("select body from im_event where tenant_id=? and source_app_id=? and conversation_id=? and cursor=?",String.class,
                        scope.tenantId(),scope.sourceAppId(),conversation.id(),provisional.cursor())).contains("Hello");
            } finally { acceptanceGate.countDown(); }
            assertThat(running.get(5,java.util.concurrent.TimeUnit.SECONDS)).isTrue();
        }
        assertThat(jdbc.queryForObject("select status from agent_run where id=?",String.class,dispatch.runId())).isEqualTo("SUCCEEDED");
        var terminal=events.replay(actor,conversation.id(),0,100);
        assertThat(terminal.items()).anyMatch(e->"RUN_TERMINAL".equals(e.kind())&&"SUCCEEDED".equals(e.state()));
        assertThat(api.messages(actor,conversation.id(),0,20)).hasSize(1);
        org.awaitility.Awaitility.await().atMost(Duration.ofSeconds(10)).untilAsserted(()->{
            worker.runById(job("DISPATCH",dispatch.id()));
            assertThat(api.messages(actor,conversation.id(),0,20)).hasSize(2);
        });
        assertThat(api.messages(actor,conversation.id(),0,20).getLast().content()).isEqualTo(ImContent.text("Hello 你😀 final"));
        assertThat(events.replay(actor,conversation.id(),terminal.nextCursor(),100).items()).anyMatch(e->"MESSAGE".equals(e.kind()));
        events.replay(actor,conversation.id(),0,100); worker.runById(runJob(dispatch));
        assertThat(providerHttp.calls.get()).isEqualTo(before+1);
        assertThat(jdbc.queryForObject("select sum(amount) from agent_usage_ledger where run_id=? and budget_unit='INPUT_TOKEN'",java.math.BigDecimal.class,dispatch.runId())).isEqualByComparingTo("12");
    }
    @Test void authoritativeUsageSurvivesBadSchemaAndUnknownUsageKeepsRunBudgetHeld() throws Exception {
        for(String mode:List.of("bad-schema","unknown","bad-schema-zero")) {
            providerHttp.mode=mode;providerHttp.gate=new java.util.concurrent.CountDownLatch(0);
            var conversation=nativeConversation();var dispatch=submitted(conversation.id());int before=providerHttp.calls.get();
            worker.runById(runJob(dispatch));
            assertThat(jdbc.queryForObject("select status from agent_run where id=?",String.class,dispatch.runId())).isEqualTo("FAILED");
            String summary=jdbc.queryForObject("select result_summary_payload from ai_invocation where biz_id=? and source_app_id=?",String.class,dispatch.runId().toString(),scope.sourceAppId());
            assertThat(summary).contains("streamAccounting").doesNotContain("private");
            if(mode.equals("unknown")) {
                assertThat(jdbc.queryForObject("select status from agent_budget_reservation where run_id=? and budget_unit='INPUT_TOKEN'",String.class,dispatch.runId())).isEqualTo("UNCERTAIN");
                assertThat(jdbc.queryForObject("select count(*) from agent_usage_ledger where run_id=? and budget_unit='INPUT_TOKEN'",Integer.class,dispatch.runId())).isZero();
            } else {
                String expected=mode.equals("bad-schema-zero")?"0":"12";
                assertThat(jdbc.queryForObject("select status from agent_budget_reservation where run_id=? and budget_unit='INPUT_TOKEN'",String.class,dispatch.runId())).isEqualTo("SETTLED");
                assertThat(jdbc.queryForObject("select consumed_amount from agent_budget_reservation where run_id=? and budget_unit='INPUT_TOKEN'",java.math.BigDecimal.class,dispatch.runId())).isEqualByComparingTo(expected);
                assertThat(jdbc.queryForObject("""
                        select result_summary_payload::jsonb #>> '{streamAccounting,usage,promptTokens}'
                        from ai_invocation where biz_id=? and source_app_id=?
                        """, String.class, dispatch.runId().toString(), scope.sourceAppId())).isEqualTo(expected);
            }
            assertThat(jdbc.queryForObject("select consumed_amount from agent_budget_reservation where run_id=? and budget_unit='MODEL_TURN'",java.math.BigDecimal.class,dispatch.runId())).isEqualByComparingTo("1");
            assertThat(events.replay(actor,conversation.id(),0,100).items()).noneMatch(e->e.text()!=null);
            worker.runById(runJob(dispatch)); assertThat(providerHttp.calls.get()).isEqualTo(before+1);
        }
    }
    @Test void messageReplayCarriesCanonicalSequenceForWindowFiltering() {
        var conversation = nativeConversation();
        var input = api.send(actor, conversation.id(), new io.saasforge.app.im.web.ImRequests.Send(
                "window-" + IDS.incrementAndGet(), ImContent.text("history window"), ImVisibility.RECIPIENT, null));
        assertThat(events.replay(actor, conversation.id(), 0, 100).items())
                .filteredOn(event -> "MODE".equals(event.kind())).isNotEmpty()
                .allSatisfy(event -> assertThat(event.authority()).isEqualTo("BOT:null"));
        assertThat(events.replay(actor, conversation.id(), 0, 100).items())
                .anySatisfy(event -> {
                    assertThat(event.kind()).isEqualTo("MESSAGE");
                    assertThat(event.referenceId()).isEqualTo(input.messageId());
                    assertThat(event.sequence()).isEqualTo(input.sequenceNo());
                });
        var handler = seedActor(scope, IDS.incrementAndGet());
        api.member(actor, conversation.id(), new io.saasforge.app.im.web.ImRequests.Member(
                handler.actor().actorId().toString(), true, true));
        var waiting = api.mode(handler, conversation.id(), new io.saasforge.app.im.web.ImRequests.Mode(
                io.saasforge.im.core.ImMode.WAIT_HUMAN, String.valueOf(api.conversation(actor, conversation.id()).version())));
        api.mode(handler, conversation.id(), new io.saasforge.app.im.web.ImRequests.Mode(
                io.saasforge.im.core.ImMode.HUMAN, String.valueOf(waiting.version())));
        // Every historical MODE frame projects the same current handler, while preserving its historical state.
        assertThat(events.replay(handler, conversation.id(), 0, 100).items())
                .filteredOn(event -> "MODE".equals(event.kind())).isNotEmpty()
                .allSatisfy(event -> assertThat(event.authority()).isEqualTo("HUMAN:" + handler.actor().actorId()));
    }
    @Test void liveSessionAndMembershipAreRevalidatedOnEveryAuthorizedReplay() {
        var conversation=nativeConversation(); var identity=events.capture(actor,conversation.id());
        assertThat(events.replay(identity,conversation.id(),0,1).items()).hasSize(1);
        var outsider=seedActor(new ImScope(970101L,970201L),970399L);
        assertThatThrownBy(()->events.replay(outsider,conversation.id(),0,20)).isInstanceOf(ImException.class);
        jdbc.update("update im_participant set active=false where tenant_id=? and source_app_id=? and conversation_id=? and principal_id=?",
                scope.tenantId(),scope.sourceAppId(),conversation.id(),actor.actor().actorId());
        assertThatThrownBy(()->events.replay(identity,conversation.id(),0,20)).isInstanceOf(ImException.class).hasMessage("IM_MEMBERSHIP_REQUIRED");
    }
    static final class HttpFixture implements AutoCloseable {
        final com.sun.net.httpserver.HttpServer server;
        final java.util.concurrent.atomic.AtomicInteger calls=new java.util.concurrent.atomic.AtomicInteger();
        volatile String mode="normal";
        volatile java.util.concurrent.CountDownLatch gate=new java.util.concurrent.CountDownLatch(0);
        HttpFixture() throws java.io.IOException {
            server=com.sun.net.httpserver.HttpServer.create(new java.net.InetSocketAddress("127.0.0.1",0),0);
            server.setExecutor(java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor());
            var chat = server.createContext("/chat/completions",exchange->{
                calls.incrementAndGet();
                try {
                    var request=new tools.jackson.databind.json.JsonMapper().readTree(exchange.getRequestBody().readAllBytes());
                    if (!request.path("stream").asBoolean()) {
                        var json = new tools.jackson.databind.json.JsonMapper();
                        if (!gate.await(8,java.util.concurrent.TimeUnit.SECONDS)) return;
                        String text = "Hello 你😀 final";
                        var value = (mode.startsWith("bad-schema") || mode.equals("unknown")) ? java.util.Map.of("private", "secret") : (Object) text;
                        var response = new java.util.HashMap<String,Object>(java.util.Map.of("id", "fixture", "model", "fixture-model",
                                "choices", List.of(java.util.Map.of("index", 0, "finish_reason", "stop",
                                        "message", java.util.Map.of("role", "assistant", "content",
                                                json.writeValueAsString(java.util.Map.of("output", value))))),
                                "usage", java.util.Map.of("prompt_tokens", mode.equals("bad-schema-zero") ? 0 : 12, "completion_tokens", 4)));
                        if (mode.equals("unknown")) response.remove("usage");
                        byte[] bytes = json.writeValueAsBytes(response);
                        exchange.getResponseHeaders().add("Content-Type", "application/json");
                        exchange.sendResponseHeaders(200,bytes.length);
                        exchange.getResponseBody().write(bytes);
                        return;
                    }
                    assertThat(request.path("stream").asBoolean()).isTrue();
                    exchange.getResponseHeaders().add("Content-Type","text/event-stream");exchange.sendResponseHeaders(200,0);
                    if(mode.equals("silent") && !gate.await(8,java.util.concurrent.TimeUnit.SECONDS)) { return; }
                    String first=mode.equals("bad-schema")?"{\"outcome\":\"FINAL\",\"assistant\":{\"private\":\"secret\"}":"{\"outcome\":\"FINAL\",\"assistant\":\"Hello 你😀";
                    write(exchange,delta(first));
                    if(!mode.equals("after-usage") && !gate.await(8,java.util.concurrent.TimeUnit.SECONDS)) { return; }
                    write(exchange,delta(mode.equals("bad-schema")?"}":" final\"}"));
                    write(exchange,"data: {\"id\":\"fixture\",\"choices\":[{\"index\":0,\"delta\":{},\"finish_reason\":\"stop\"}]}\n\n");
                    if(!mode.equals("unknown")) {
                        String measured=mode.equals("runtime-after-zero")?"0":"12";
                        write(exchange,"data: {\"id\":\"fixture\",\"choices\":[],\"usage\":{\"prompt_tokens\":"+measured+",\"completion_tokens\":4}}\n\n");
                    }
                    if(mode.equals("after-usage") && !gate.await(8,java.util.concurrent.TimeUnit.SECONDS)) { return; }
                    if(!mode.equals("incomplete-known")) { write(exchange,"data: [DONE]\n\n"); }
                } catch(Exception ended) { /* client cancellation */ } finally { exchange.close(); }
            });server.createContext("/v1/chat/completions", chat.getHandler());server.start();
        }
        private static String delta(String text) throws java.io.IOException {
            return "data: {\"id\":\"fixture\",\"choices\":[{\"index\":0,\"delta\":{\"content\":"+new tools.jackson.databind.json.JsonMapper().writeValueAsString(text)+"}}]}\n\n";
        }
        private static void write(com.sun.net.httpserver.HttpExchange exchange,String text) throws java.io.IOException {
            byte[] bytes=text.getBytes(java.nio.charset.StandardCharsets.UTF_8);
            for(byte b:bytes) { exchange.getResponseBody().write(b); } exchange.getResponseBody().flush();
        }
        @Override public void close() { gate.countDown();server.stop(0); }
    }
    private io.saasforge.im.core.ImConversation nativeConversation() {
        var channel=api.createChannel(actor,new io.saasforge.app.im.web.ImRequests.CreateChannel(ImChannelType.NATIVE,definitionId.toString(),"main",null,null,true, null));
        return api.createConversation(actor,new io.saasforge.app.im.web.ImRequests.CreateConversation(channel.id().toString()));
    }
    private Long job(String kind,Long id) {
        return jdbc.queryForObject("select current_job_id from im_work_job where tenant_id=? and source_app_id=? and work_kind=? and work_id=?",Long.class,
                scope.tenantId(),scope.sourceAppId(),kind,id);
    }
    private long grantRuntimeAuthority() {
        long role=IDS.incrementAndGet();
        jdbc.update("insert into sys_role(id,tenant_id,role_code,role_name,user_type,status,created_at,updated_at) values (?,?,?,'Runtime IM user','INTERNAL','ACTIVE',now(),now())",role,scope.tenantId(),"IM_RUNTIME_"+role);
        jdbc.update("delete from sys_user_role where user_id=?",actor.actor().actorId());
        jdbc.update("insert into sys_user_role(id,tenant_id,user_id,role_id,created_at) values (?,?,?,?,now())",IDS.incrementAndGet(),scope.tenantId(),actor.actor().actorId(),role);
        for(Long permission:jdbc.queryForList("select id from sys_permission where metadata_scope='GLOBAL' or app_id=?",Long.class,scope.sourceAppId())) {
            jdbc.update("insert into sys_role_permission(id,tenant_id,role_id,permission_id,created_at) values (?,?,?,?,now())",IDS.incrementAndGet(),scope.tenantId(),role,permission);
        }
        for(String resource:List.of("im","agent","ai")) {
            long data=IDS.incrementAndGet();jdbc.update("insert into sys_data_scope(id,tenant_id,resource_code,scope_type,description,created_at,updated_at) values (?,?,?,'ALL','Fixture scope',now(),now()) on conflict do nothing",data,scope.tenantId(),resource);
            data=jdbc.queryForObject("select id from sys_data_scope where tenant_id=? and resource_code=? and scope_type='ALL'",Long.class,scope.tenantId(),resource);
            jdbc.update("insert into sys_role_data_scope(id,tenant_id,role_id,data_scope_id,created_at) values (?,?,?,?,now())",IDS.incrementAndGet(),scope.tenantId(),role,data);
        }
        var identity=beans.getBean(ImIdentityPort.class).capture(actor);actor=beans.getBean(ImIdentityPort.class).validate(identity);
        return role;
    }
    private SecurityContext seedActor(ImScope target,Long user) {
        String appCode="im-flow-"+target.sourceAppId(),tenantCode="im-flow-"+target.tenantId();
        jdbc.update("insert into sys_app(id,app_code,app_name,app_type,status,config_payload,created_at,updated_at,version_no) values (?,?,?,'BUSINESS','ACTIVE','{}',now(),now(),0) on conflict do nothing",target.sourceAppId(),appCode,"IM Flow");
        jdbc.update("insert into sys_tenant(id,tenant_code,tenant_name,tenant_type,status,isolation_mode,created_at,updated_at) values (?,?,?,'ORGANIZATION','ACTIVE','SHARED_SCHEMA',now(),now()) on conflict do nothing",target.tenantId(),tenantCode,"IM Flow");
        jdbc.update("insert into sys_tenant_app(id,tenant_id,app_id,status,config_payload,enabled_at,created_at,updated_at,version_no) values (?,?,?,'ACTIVE','{}',now(),now(),now(),0) on conflict do nothing",IDS.incrementAndGet(),target.tenantId(),target.sourceAppId());
        jdbc.update("insert into sys_user(id,user_type,username,password_hash,display_name,status,mfa_enabled,created_at,updated_at,created_by_type,created_by_id,created_execution_reference,updated_by_type,updated_by_id,updated_execution_reference,version_no) values (?,'INTERNAL',?,'fixture-only',?,'ACTIVE',false,now(),now(),'SYSTEM',null,'test:ImStreamingFlowTest','SYSTEM',null,'test:ImStreamingFlowTest',0) on conflict do nothing",user,"im-user-"+user,"IM User");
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
    @TestConfiguration(proxyBeanMethods=false) static class ExternalBoundaries {
        @Bean HttpFixture httpFixture() throws java.io.IOException { return new HttpFixture(); }
        @Bean io.saasforge.ai.port.AiModelProvider fixtureProvider(HttpFixture fixture, io.saasforge.ai.autoconfigure.AiProperties properties) {
            properties.getOpenaiCompatible().setBaseUrl("http://127.0.0.1:"+fixture.server.getAddress().getPort());
            var actual = io.saasforge.ai.adapter.provider.openaicompatible.OpenAiCompatibleModelProvider.forLocalFunction("fixture",
                    java.net.http.HttpClient.newHttpClient(),new tools.jackson.databind.json.JsonMapper(),java.net.URI.create("http://127.0.0.1:"+fixture.server.getAddress().getPort()),"fixture-only");
            return new io.saasforge.ai.port.AiModelProvider() {
                public String providerCode() { return actual.providerCode(); }
                public java.util.Set<io.saasforge.ai.port.AiProviderCapability> capabilities() { return actual.capabilities(); }
                public io.saasforge.ai.port.AiModelResponse generate(io.saasforge.ai.port.AiModelRequest request) { return actual.generate(request); }
                public io.saasforge.ai.port.AiModelResponse stream(io.saasforge.ai.port.AiModelRequest request,
                        io.saasforge.ai.port.AiModelStreamListener listener,java.util.function.BooleanSupplier cancelled) {
                    var result=actual.stream(request,listener,cancelled);
                    if(fixture.mode.equals("runtime-conflicting-usage")) { listener.usage(new io.saasforge.ai.port.AiUsageEvidence(999,999)); }
                    if(fixture.mode.startsWith("runtime-")) { throw new IllegalStateException("fixture private failure"); }
                    return result;
                }
            };
        }
        @Bean("asyncJobTrigger") AsyncJobTrigger controlledTrigger() {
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
    }
}
