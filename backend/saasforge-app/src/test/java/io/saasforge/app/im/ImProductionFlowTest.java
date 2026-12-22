package io.saasforge.app.im;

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
import io.saasforge.agent.port.runtime.AgentThreadRepository;
import io.saasforge.ai.application.GovernedModelTurnService;
import io.saasforge.app.SaaSForgeApplication;
import io.saasforge.app.im.agent.ImAgentBridge;
import io.saasforge.app.im.channel.ImBindingProofVerifier;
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
import io.saasforge.im.autoconfigure.ImClock;
import io.saasforge.im.core.ImActor;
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
import io.saasforge.app.credential.im.ImChannelCredentialAuthority;
import io.saasforge.app.credential.im.ImChannelCredentialSlots;
import io.saasforge.app.credential.im.ImOutboundClaimStore;
import io.saasforge.credential.core.service.CredentialAccessService;
import io.saasforge.credential.core.service.CredentialBindingService;
import io.saasforge.credential.core.service.CredentialMaterialLease;
import io.saasforge.credential.port.CredentialRepository;
import io.saasforge.credential.port.CredentialBindingRepository;
import io.saasforge.credential.port.CredentialUnitOfWork;
import io.saasforge.app.credential.im.ManagedImChannelCredentials;
import io.saasforge.app.im.channel.ImDestinationPolicy;
import io.saasforge.app.im.channel.ImHttpReceipt;
import io.saasforge.app.im.channel.ImHttpTransport;
import io.saasforge.app.im.channel.ImSignedChannelKeys;
import io.saasforge.app.im.channel.ImSignedProtocol;
import io.saasforge.app.im.channel.PinnedImHttpTransport;
import io.saasforge.app.im.channel.SignedImDeliveryAdapter;
import io.saasforge.app.im.web.ImApiService;
import io.saasforge.app.im.provider.ImProviderAdapter;
import io.saasforge.app.im.web.ImIngressService;
import io.saasforge.app.im.web.ImRequestCodec;
import io.saasforge.app.im.web.ImRequests;
import io.saasforge.app.im.web.ImUiQueries;
import io.saasforge.credential.core.model.CredentialMaterial;
import io.saasforge.credential.core.model.CredentialScope;
import io.saasforge.credential.core.model.CredentialStatus;
import io.saasforge.credential.core.service.CreateCredentialCommand;
import io.saasforge.credential.core.service.CredentialManagementService;
import io.saasforge.credential.core.service.RotateCredentialCommand;
import io.saasforge.im.application.ImDeliveryService;
import io.saasforge.im.autoconfigure.ImTransactions;
import io.saasforge.im.core.ImChannel;
import io.saasforge.im.core.ImExternalBinding;
import io.saasforge.im.port.ImChannelCredentials;
import io.saasforge.im.port.ImConfigurationRepository;
import io.saasforge.im.port.ImConversationRepository;
import io.saasforge.im.port.ImDeliveryPort;
import io.saasforge.im.port.ImDeliveryRepository;
import io.saasforge.im.port.ImMessageRepository;
import io.saasforge.im.port.ImVerifiedChannelProof;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

@SpringBootTest(classes=SaaSForgeApplication.class,webEnvironment=SpringBootTest.WebEnvironment.MOCK,properties={
        "saasforge.auth.token-secret=im-production-flow-fixture-signing-secret",
        "saasforge.im.approved-origins[0]=https://93.184.216.34:443",








        "saasforge.credential.keyring.active-version=im-fixture-v1",
        "saasforge.credential.keyring.keys.im-fixture-v1=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
        ImManagedAiFixtureConfiguration.KEYRING,
        "saasforge.redis.enabled=false", "saasforge.messaging.enabled=false", "saasforge.ocr.enabled=false",
        "saasforge.sandbox.enabled=false",
            "saasforge.ai.enabled=true",
        "saasforge.ai.provider=fixture", "saasforge.ai.protocol=openai-compatible",
        ImManagedAiFixtureConfiguration.PROVIDER, ImManagedAiFixtureConfiguration.AGENT_PROVIDER,
        "saasforge.ai.model-profiles.fixture.model=fixture-model",
        "saasforge.ai.model-profiles.fixture.max-input-tokens=8000",
        "saasforge.ai.model-profiles.fixture.max-output-tokens=2000",
        "saasforge.agent.platform-hard-policy.execution-enabled=true",
})
@org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
@Import({ImProductionFlowTest.ExternalBoundaries.class, ImManagedAiFixtureConfiguration.class})
@Testcontainers
@org.springframework.test.annotation.DirtiesContext(classMode = org.springframework.test.annotation.DirtiesContext.ClassMode.AFTER_CLASS)
class ImProductionFlowTest {
    // JUnit lifecycle methods run before Testcontainers' afterAll callback stops the class database.
    @org.junit.jupiter.api.AfterAll
    static void closeApplicationBeforeDatabase(@Autowired org.springframework.context.ConfigurableApplicationContext context) {
        assertThat(POSTGRES.isRunning()).isTrue();
        new org.springframework.test.context.TestContextManager(ImProductionFlowTest.class).getTestContext()
                .markApplicationContextDirty(org.springframework.test.annotation.DirtiesContext.HierarchyMode.EXHAUSTIVE);
        assertThat(context.isActive()).isFalse();
    }

    @Container static final PostgreSQLContainer POSTGRES=new PostgreSQLContainer("postgres:16-alpine");
    static final AtomicLong IDS=new AtomicLong(96000000L);
    static FixtureProvider modelBoundary;
    @Autowired ApplicationContext beans;
    @Autowired org.springframework.test.web.servlet.MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired io.saasforge.app.im.web.ImApiService api;
    @Autowired io.saasforge.asynctask.core.AsyncJobWorker worker;
    @Autowired FixtureProvider model;
    @org.springframework.test.context.bean.override.mockito.MockitoBean io.saasforge.file.port.ObjectStoragePort storage;
    @org.springframework.test.context.bean.override.mockito.MockitoBean ImProviderAdapter.Transport providerTransport;
    SecurityContext actor;
    Long definitionId;
    final ImScope scope=new ImScope(960101L,960201L);
    @DynamicPropertySource static void database(DynamicPropertyRegistry registry) throws java.io.IOException {
        modelBoundary = new FixtureProvider();
        registry.add("saasforge.ai.openai-compatible.base-url",
                () -> "http://127.0.0.1:" + modelBoundary.server.getAddress().getPort());
        registry.add("spring.datasource.url",POSTGRES::getJdbcUrl); registry.add("spring.datasource.username",POSTGRES::getUsername);
        registry.add("spring.datasource.password",POSTGRES::getPassword);
    }
    @BeforeEach void setup() {
        actor=seedActor(scope,960301L); definitionId=seedRoute(actor); model.approval.set(false);
        model.permanentFailure.set(false);
    }
    @org.junit.jupiter.api.AfterEach void cleanupOperationsGrant() {
        jdbc.update("delete from sys_role_permission where role_id in"
                + " (select id from sys_role where role_code like 'IM_OPERATIONS_%')");
        jdbc.update("delete from sys_role_data_scope where role_id in"
                + " (select id from sys_role where role_code like 'IM_OPERATIONS_%')");
        jdbc.update("delete from sys_user_role where role_id in"
                + " (select id from sys_role where role_code like 'IM_OPERATIONS_%')");
        jdbc.update("delete from sys_role where role_code like 'IM_OPERATIONS_%'");
    }
    @Test void newlyRegisteredAppTenantCanUseImAndRevocationOnlyAffectsItsOwnScope() {
        var newlyRegisteredScope = new ImScope(980101L, 980201L);
        var newlyRegisteredActor = seedActor(newlyRegisteredScope, IDS.incrementAndGet());
        var policy = beans.getBean(io.saasforge.app.im.security.ImApplicationPolicy.class);

        assertThat(policy.available(newlyRegisteredActor)).isTrue();
        policy.requireOperationalScope(newlyRegisteredScope);
        assertThat(policy.available(actor)).isTrue();

        jdbc.update("update sys_tenant_app set status='DISABLED',disabled_at=now() where tenant_id=? and app_id=?",
                newlyRegisteredScope.tenantId(), newlyRegisteredScope.sourceAppId());

        assertThat(policy.available(newlyRegisteredActor)).isFalse();
        assertThatThrownBy(() -> policy.requireOperationalScope(newlyRegisteredScope)).isInstanceOf(ImException.class);
        assertThatThrownBy(() -> policy.requireOperationalScope(new ImScope(scope.tenantId(), newlyRegisteredScope.sourceAppId())))
                .isInstanceOf(ImException.class);
        assertThat(policy.available(actor)).isTrue();
        policy.requireOperationalScope(scope);
    }
    @Test void ordinaryMemberLabelsAreScopedPagedAndCurrentWithoutManagerGrants() throws Exception {
        for (var target : List.of(scope, new ImScope(970101L,970201L))) {
            var manager=seedActor(target,IDS.incrementAndGet());
            var channel=api.createChannel(manager,new io.saasforge.app.im.web.ImRequests.CreateChannel(
                    ImChannelType.NATIVE,seedRoute(manager).toString(),"main",null,null,true, null));
            var readerGrant=ordinary(target,9007199254740993L+IDS.incrementAndGet(),Set.of("im:conversation:read","im:message:send","agent:thread:run"));
            var reader=readerGrant.context();
            var second=ordinary(target,IDS.incrementAndGet(),Set.of("im:conversation:read")).context();
            var conversation=api.createConversation(reader,new io.saasforge.app.im.web.ImRequests.CreateConversation(channel.id().toString()));
            api.member(manager,conversation.id(),new io.saasforge.app.im.web.ImRequests.Member(second.actor().actorId().toString(),true,false));
            String path="/api/v1/im/conversations/"+conversation.id()+"/members";
            var first=http(reader,"GET",path+"?limit=1",null);
            assertThat(first).hasSize(1);
            assertThat(first.get(0).path("displayName").asText()).isEqualTo("IM User");
            assertThat(first.get(0).path("principalId").asText()).isEqualTo(reader.actor().actorId().toString());
            assertThat(first.get(0).path("id").isTextual()).isTrue();
            assertThat(first.toString()).doesNotContain("username","password","sessionId","email");
            var next=http(reader,"GET",path+"?after="+first.get(0).path("id").asText()+"&limit=1",null);
            assertThat(next).hasSize(1);
            assertThat(next.get(0).path("principalId").asText()).isEqualTo(second.actor().actorId().toString());
            assertHttpDenied(reader,"/api/v1/im/users");
            assertHttpDenied(reader,"/api/v1/im/member-candidates");
            jdbc.update("update sys_user set display_name='Renamed member',updated_by_type='SYSTEM',updated_by_id=null,updated_execution_reference='test:ImProductionFlowTest',updated_at=now(),version_no=version_no+1 where id=?",second.actor().actorId());
            assertThat(http(reader,"GET",path+"?after="+first.get(0).path("id").asText(),null).get(0).path("displayName").asText()).isEqualTo("Renamed member");
            jdbc.update("update sys_user_tenant set status='DISABLED' where tenant_id=? and user_id=?",target.tenantId(),second.actor().actorId());
            assertThat(http(reader,"GET",path+"?after="+first.get(0).path("id").asText(),null).get(0).path("displayName").isNull()).isTrue();
            var outsider=ordinary(target,IDS.incrementAndGet(),Set.of("im:conversation:read")).context();
            assertHttpDenied(outsider,path);
            var foreign=ordinary(target.equals(scope)?new ImScope(970101L,970201L):scope,IDS.incrementAndGet(),Set.of("im:conversation:read")).context();
            assertHttpDenied(foreign,path);
            jdbc.update("delete from sys_role_data_scope where role_id=?",readerGrant.roleId());
            assertHttpDenied(reader,path);
            api.member(manager,conversation.id(),new io.saasforge.app.im.web.ImRequests.Member(reader.actor().actorId().toString(),false,false));
            assertHttpDenied(reader,path);
        }
    }

    @Test void readProjectionCountsVisibleRowsAcrossPrivateGapsInTwoScopes() throws Exception {
        for (var target : List.of(scope, new ImScope(970101L,970201L))) {
            var manager=seedActor(target,IDS.incrementAndGet());
            var route=seedRoute(manager);
            var channel=api.createChannel(manager,new io.saasforge.app.im.web.ImRequests.CreateChannel(
                    ImChannelType.NATIVE,route.toString(),"main",null,null,true, null));
            var reader=ordinary(target,IDS.incrementAndGet(),Set.of("im:conversation:read","im:message:send","agent:thread:run")).context();
            var stranger=ordinary(target,IDS.incrementAndGet(),Set.of("im:conversation:read","im:message:send","agent:thread:run")).context();
            var conversation=api.createConversation(reader,new io.saasforge.app.im.web.ImRequests.CreateConversation(channel.id().toString()));
            api.member(manager,conversation.id(),new io.saasforge.app.im.web.ImRequests.Member(stranger.actor().actorId().toString(),true,false));
            String path="/api/v1/im/conversations/"+conversation.id();
            var empty=http(reader,"GET",path+"/read-state",null);
            assertThat(empty.path("unreadCount").asText()).isEqualTo("0");
            assertThat(empty.path("latestVisibleSequence").asText()).isEqualTo("0");
            api.send(reader,conversation.id(),new io.saasforge.app.im.web.ImRequests.Send("visible-own",ImContent.text("own"),ImVisibility.RECIPIENT,null));
            api.send(stranger,conversation.id(),new io.saasforge.app.im.web.ImRequests.Send("hidden-gap",ImContent.text("hidden"),ImVisibility.RECIPIENT,null));
            api.send(stranger,conversation.id(),new io.saasforge.app.im.web.ImRequests.Send("visible-public",ImContent.text("public"),ImVisibility.PUBLIC,null));
            var state=http(reader,"GET",path+"/read-state",null);
            assertThat(state.path("conversationId").isTextual()).isTrue();
            assertThat(state.path("readSequence").asText()).isEqualTo("0");
            assertThat(state.path("latestVisibleSequence").asText()).isEqualTo("3");
            assertThat(state.path("unreadCount").asText()).isEqualTo("2");
            http(reader,"POST",path+"/read",Map.of("sequence","1"));
            assertThat(http(reader,"GET",path+"/read-state",null).path("unreadCount").asText()).isEqualTo("1");
            http(reader,"POST",path+"/read",Map.of("sequence","3"));
            assertThat(http(reader,"GET",path+"/read-state",null).path("unreadCount").asText()).isEqualTo("0");
            var other=ordinary(target.equals(scope)?new ImScope(970101L,970201L):scope,IDS.incrementAndGet(),Set.of("im:conversation:read")).context();
            assertHttpDenied(other,path+"/read-state");
            api.member(manager,conversation.id(),new io.saasforge.app.im.web.ImRequests.Member(reader.actor().actorId().toString(),false,false));
            assertHttpDenied(reader,path+"/read-state");
        }
    }

    @Test void handlerHistoryHasActualIdPagesAndAssignmentIsCurrent() throws Exception {
        for (var target : List.of(scope,new ImScope(970101L,970201L))) {
            var manager=seedActor(target,IDS.incrementAndGet());
            var route=seedRoute(manager);
            var channel=api.createChannel(manager,new io.saasforge.app.im.web.ImRequests.CreateChannel(ImChannelType.NATIVE,route.toString(),"main",null,null,true, null));
            var first=ordinary(target,IDS.incrementAndGet(),Set.of("im:conversation:read","im:conversation:handle","im:message:send","agent:thread:run")).context();
            var next=ordinary(target,IDS.incrementAndGet(),Set.of("im:conversation:read","im:conversation:handle")).context();
            var conversation=api.createConversation(first,new io.saasforge.app.im.web.ImRequests.CreateConversation(channel.id().toString()));
            api.member(manager,conversation.id(),new io.saasforge.app.im.web.ImRequests.Member(first.actor().actorId().toString(),true,true));
            api.member(manager,conversation.id(),new io.saasforge.app.im.web.ImRequests.Member(next.actor().actorId().toString(),true,true));
            String path="/api/v1/im/conversations/"+conversation.id();
            api.mode(first,conversation.id(),new io.saasforge.app.im.web.ImRequests.Mode(io.saasforge.im.core.ImMode.WAIT_HUMAN,"0"));
            var human=api.mode(first,conversation.id(),new io.saasforge.app.im.web.ImRequests.Mode(io.saasforge.im.core.ImMode.HUMAN,"1"));
            var one=http(first,"GET",path+"/history?after=0&limit=1",null);
            assertThat(one.size()).isEqualTo(1);
            assertThat(one.get(0).path("action").asText()).isEqualTo("CREATED");
            assertThat(one.get(0).path("id").isTextual()).isTrue();
            assertThat(one.get(0).path("occurredAt").asText()).matches("\\d{4}-\\d{2}-\\d{2} \\d{2}:\\d{2}:\\d{2}");
            var rest=http(first,"GET",path+"/history?after="+one.get(0).path("id").asText()+"&limit=100",null);
            assertThat(rest.size()).isEqualTo(4);
            assertThat(rest.get(2).path("targetId").isNull()).isTrue();
            assertHttpDenied(next,path+"/history");
            api.transfer(first,conversation.id(),new io.saasforge.app.im.web.ImRequests.Transfer(next.actor().actorId().toString(),Long.toString(human.version())));
            assertHttpDenied(first,path+"/history");
            assertThat(http(next,"GET",path+"/history",null).size()).isEqualTo(6);
            api.member(manager,conversation.id(),new io.saasforge.app.im.web.ImRequests.Member(next.actor().actorId().toString(),false,true));
            assertHttpDenied(next,path+"/history");
        }
    }

    @Test void heldOutputAndTransferredWatermarkFollowActualVisibility() throws Exception {
        var conversation=nativeConversation();
        var handler=ordinary(IDS.incrementAndGet(),Set.of("im:conversation:read","im:conversation:handle")).context();
        var next=ordinary(IDS.incrementAndGet(),Set.of("im:conversation:read","im:conversation:handle")).context();
        api.member(actor,conversation.id(),new io.saasforge.app.im.web.ImRequests.Member(handler.actor().actorId().toString(),true,true));
        api.member(actor,conversation.id(),new io.saasforge.app.im.web.ImRequests.Member(next.actor().actorId().toString(),true,true));
        var input=api.send(actor,conversation.id(),new io.saasforge.app.im.web.ImRequests.Send("held-read",ImContent.text("question"),ImVisibility.RECIPIENT,null));
        Long dispatchJob=job("DISPATCH",input.dispatchId());
        worker.runById(dispatchJob);
        var dispatch=beans.getBean(ImDispatchRepository.class).findDispatch(scope,input.dispatchId());
        var current=api.conversation(actor,conversation.id());
        var waiting=api.mode(actor,conversation.id(),new io.saasforge.app.im.web.ImRequests.Mode(io.saasforge.im.core.ImMode.WAIT_HUMAN,Long.toString(current.version())));
        api.mode(handler,conversation.id(),new io.saasforge.app.im.web.ImRequests.Mode(io.saasforge.im.core.ImMode.HUMAN,Long.toString(waiting.version())));
        worker.runById(jdbc.queryForObject("select async_job_id from agent_run where id=?",Long.class,dispatch.runId()));
        org.awaitility.Awaitility.await().atMost(Duration.ofSeconds(10)).untilAsserted(()->{
            worker.runById(dispatchJob);
            assertThat(beans.getBean(ImDispatchRepository.class).findDispatch(scope,input.dispatchId()).state()).isEqualTo(io.saasforge.im.core.ImDispatchState.COMPLETE);
        });
        String path="/api/v1/im/conversations/"+conversation.id();
        assertThat(api.messages(handler,conversation.id(),0,20).getLast().draft()).isTrue();
        assertThat(http(handler,"GET",path+"/read-state",null).path("unreadCount").asText()).isEqualTo("2");
        assertThat(http(actor,"GET",path+"/read-state",null).path("unreadCount").asText()).isEqualTo("1");
        assertThat(http(next,"GET",path+"/read-state",null).path("unreadCount").asText()).isEqualTo("0");
        http(handler,"POST",path+"/read",Map.of("sequence","2"));
        current=api.conversation(handler,conversation.id());
        api.transfer(handler,conversation.id(),new io.saasforge.app.im.web.ImRequests.Transfer(next.actor().actorId().toString(),Long.toString(current.version())));
        var state=http(handler,"GET",path+"/read-state",null);
        assertThat(state.path("readSequence").asText()).isEqualTo("2");
        assertThat(state.path("latestVisibleSequence").asText()).isEqualTo("0");
        assertThat(state.path("unreadCount").asText()).isEqualTo("0");
        assertThat(http(next,"GET",path+"/read-state",null).path("unreadCount").asText()).isEqualTo("2");
        assertHttpDenied(handler,path+"/history");
        current=api.conversation(next,conversation.id());
        api.mode(next,conversation.id(),new io.saasforge.app.im.web.ImRequests.Mode(io.saasforge.im.core.ImMode.BOT,Long.toString(current.version())));
        assertHttpDenied(next,path+"/history");
    }

    private void assertHttpDenied(SecurityContext context,String path) throws Exception {
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get(path)
                .header("Authorization","Bearer "+beans.getBean(io.saasforge.app.auth.token.AuthTokenService.class).issueToken(context).accessToken()))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().is4xxClientError());
    }

    @Test void assembledSseMatchesDurableRestEventWithoutChangingGeneralMapper() throws Exception {
        var conversation = nativeConversation();
        long cursor = 9007199254740993L;
        jdbc.update("insert into im_event(tenant_id,source_app_id,conversation_id,cursor,kind,reference_id,state,occurred_at)"
                + " values (?,?,?,?,'MODE',?,'BOT',?)", scope.tenantId(), scope.sourceAppId(), conversation.id(), cursor,
                conversation.id(), java.sql.Timestamp.from(Instant.parse("2026-09-09T01:02:03Z")));
        var rest = http(actor, "GET", "/api/v1/im/conversations/" + conversation.id() + "/events?after=" + (cursor - 1), null)
                .path("items").get(0);
        var frame = io.saasforge.app.im.stream.ImSseFrameProbe.firstFrame(
                beans.getBean(io.saasforge.app.im.stream.ImSseService.class), actor, conversation.id(), cursor - 1);
        var generalMapper = beans.getBean(ObjectMapper.class);
        var streamed = generalMapper.readTree(frame.substring(frame.indexOf("data: ") + 6).trim());
        assertThat(frame).startsWith("id: 9007199254740993\nevent: MODE\ndata: ");
        assertThat(streamed).isEqualTo(rest);
        assertThat(streamed.path("cursor").asText()).isEqualTo("9007199254740993");
        assertThat(streamed.path("referenceId").isTextual()).isTrue();
        assertThat(streamed.path("runId").isNull()).isTrue();
        assertThat(streamed.path("occurredAt").asText()).isEqualTo("2026-09-09 09:02:03");
        assertThat(beans.getBeansOfType(ObjectMapper.class)).hasSize(1);
        assertThat(generalMapper.writeValueAsString(Map.of("id", cursor))).isEqualTo("{\"id\":9007199254740993}");
    }

    @Test void nativeTelegramUsesVerifiedScopedBindingAndDeliversToTheOriginalAddress() throws Exception {
        assertThat(beans.getBean(io.saasforge.credential.core.service.RegisteredCredentialConsumers.class)
                .requireScoped("IM_PROVIDER_CHANNEL").consumerType()).isEqualTo("IM_PROVIDER_CHANNEL");
        String secret = "telegram-webhook-fixture";
        String externalUser = "67211099";
        String account = "971001";
        String providerPath = "/api/v1/im/provider-channels";
        var catalog = http(actor, "GET", "/api/v1/im/providers", null);
        assertThat(catalog).hasSize(10);
        assertThat(catalog).anySatisfy(provider -> {
            assertThat(provider.path("id").asText()).isEqualTo("wechat");
            assertThat(provider.path("enrollmentMode").asText()).isEqualTo("POLLING");
        });
        var references = providerKeys(actor, Map.of("botToken", account + ":BotFixture", "webhookSecret", secret));
        var selected = new java.util.LinkedHashMap<String, Object>(Map.of(
                "provider", "telegram", "mode", "WEBHOOK", "accountId", account, "definitionId", definitionId.toString(),
                "alias", "main", "settings", Map.of(), "credentialIds", references,
                "allowedGroups", List.of()));
        var source = http(actor, "POST", providerPath, selected);
        assertThat(source.path("id").isTextual()).isTrue();
        assertThat(source.path("runtime").asText()).isEqualTo("WAITING_CALLBACK");
        assertThat(source.toString()).doesNotContain(secret, "BotFixture");
        long channelId = Long.parseLong(source.path("id").asText());
        assertThat(source.path("credentialIds").path("botToken").asText()).isEqualTo(references.get("botToken"));
        assertThat(jdbc.queryForObject("select secret_ciphertext is null from im_provider_channel where channel_id=?",
                Boolean.class, channelId)).isTrue();
        assertThat(jdbc.queryForObject("select count(*) from credential_binding where consumer_type='IM_PROVIDER_CHANNEL'"
                + " and consumer_id=? and status='ACTIVE'", Integer.class, channelId)).isEqualTo(2);
        var restricted = ordinary(scope, IDS.incrementAndGet(), Set.of("im:channel:manage", "credential:record:read",
                "credential:binding:write", "credential:material:use")).context();
        assertThat(http(restricted, "GET", providerPath, null)).anySatisfy(row -> {
            assertThat(row.path("id").asText()).isEqualTo(Long.toString(channelId));
            assertThat(row.path("credentialIds").isEmpty()).isTrue();
        });
        var deniedSelection = new java.util.LinkedHashMap<>(selected);
        deniedSelection.put("accountId", "971002");
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post(providerPath)
                .header("Authorization", "Bearer " + beans.getBean(io.saasforge.app.auth.token.AuthTokenService.class)
                        .issueToken(restricted).accessToken())
                .contentType(org.springframework.http.MediaType.APPLICATION_JSON)
                .content(new tools.jackson.databind.json.JsonMapper().writeValueAsBytes(deniedSelection)))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isForbidden());
        assertThat(jdbc.queryForObject("select count(*) from im_provider_channel where account_id='971002'",
                Integer.class)).isZero();
        var otherScope = new ImScope(970101L, 970201L);
        var otherActor = seedActor(otherScope, IDS.incrementAndGet());
        selected.put("definitionId", seedRoute(otherActor).toString());
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post(providerPath)
                .header("Authorization", "Bearer " + beans.getBean(io.saasforge.app.auth.token.AuthTokenService.class)
                        .issueToken(otherActor).accessToken())
                .contentType(org.springframework.http.MediaType.APPLICATION_JSON)
                .content(new tools.jackson.databind.json.JsonMapper().writeValueAsBytes(selected)))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().is4xxClientError());
        selected.put("credentialIds", providerKeys(otherActor,
                Map.of("botToken", account + ":OtherBotFixture", "webhookSecret", "other-secret")));
        var other = http(otherActor, "POST", providerPath, selected);
        assertThat(http(otherActor, "GET", providerPath, null)).noneSatisfy(row -> assertThat(row.path("id").asText()).isEqualTo(Long.toString(channelId)));
        assertThat(http(actor, "GET", providerPath, null)).noneSatisfy(row -> assertThat(row.path("id")).isEqualTo(other.path("id")));

        var binding = api.proposeBinding(actor, channelId, new ImRequests.ProposeBinding(externalUser, actor.actor().actorId().toString()));
        api.activateBinding(actor, binding.id());
        String payload = """
                {"update_id":981,"message":{"message_id":871,"text":"provider question",
                 "chat":{"id":67211099,"type":"private"},"from":{"id":67211099,"is_bot":false}}}
                """;
        String callback = "/api/v1/im/provider-callbacks/" + source.path("publicKey").asText();
        String foreignCallback = "/api/v1/im/provider-callbacks/" + other.path("publicKey").asText();
        var post = org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post(callback)
                .contentType(org.springframework.http.MediaType.APPLICATION_JSON).content(payload);
        mvc.perform(post).andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isUnauthorized());
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post(foreignCallback)
                .header("X-Telegram-Bot-Api-Secret-Token", secret).contentType(org.springframework.http.MediaType.APPLICATION_JSON).content(payload))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isUnauthorized());
        for (int replay = 0; replay < 2; replay++) {
            mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post(callback)
                    .header("X-Telegram-Bot-Api-Secret-Token", secret).contentType(org.springframework.http.MediaType.APPLICATION_JSON).content(payload))
                    .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isOk());
        }
        var inbox = jdbc.queryForMap("select dispatch_id,message_id from im_inbox where channel_id=?", channelId);
        assertThat(jdbc.queryForObject("select address_ciphertext from im_provider_reply_address where input_message_id=?",
                String.class, inbox.get("message_id"))).doesNotContain(externalUser);
        Long dispatchId = (Long) inbox.get("dispatch_id");
        Long dispatchJob = job("DISPATCH", dispatchId);
        assertThat(worker.runById(dispatchJob)).isTrue();
        var dispatch = beans.getBean(ImDispatchRepository.class).findDispatch(scope, dispatchId);
        assertThat(dispatch.runId()).isNotNull();
        assertThat(worker.runById(jdbc.queryForObject("select async_job_id from agent_run where id=?",
                Long.class, dispatch.runId()))).isTrue();
        org.awaitility.Awaitility.await().atMost(Duration.ofSeconds(10)).untilAsserted(() -> {
            worker.runById(dispatchJob);
            assertThat(beans.getBean(ImDispatchRepository.class).findDispatch(scope, dispatchId).state())
                    .isEqualTo(io.saasforge.im.core.ImDispatchState.COMPLETE);
        });
        byte[] receipt = "{\"ok\":true,\"result\":{\"message_id\":921,\"chat\":{\"id\":67211099}}}".getBytes(java.nio.charset.StandardCharsets.UTF_8);
        var captor = org.mockito.ArgumentCaptor.forClass(byte[].class);
        org.mockito.Mockito.when(providerTransport.exchange(org.mockito.ArgumentMatchers.eq("POST"),
                org.mockito.ArgumentMatchers.any(java.net.URI.class), org.mockito.ArgumentMatchers.anyMap(),
                org.mockito.ArgumentMatchers.any(byte[].class)))
                .thenReturn(new ImProviderAdapter.Transport.Response(200, receipt));
        var delivery = api.deliveries(actor, dispatch.conversationId(), 0, 20).getFirst();
        assertThat(worker.runById(job("DELIVERY", delivery.id()))).isTrue();
        assertThat(api.deliveries(actor, dispatch.conversationId(), 0, 20).getFirst().state()).isEqualTo("ACCEPTED");
        org.mockito.Mockito.verify(providerTransport).exchange(org.mockito.ArgumentMatchers.eq("POST"),
                org.mockito.ArgumentMatchers.any(java.net.URI.class), org.mockito.ArgumentMatchers.anyMap(), captor.capture());
        var reply = new tools.jackson.databind.json.JsonMapper().readTree(captor.getValue());
        assertThat(reply.path("chat_id").asText()).isEqualTo(externalUser);
        assertThat(reply.path("text").asText()).isEqualTo("canonical result");
        assertThat(jdbc.queryForObject("select provider_dispatched_attempt from im_delivery where id=?", Integer.class, delivery.id())).isOne();
        String rotatedSecret = "telegram-rotated-webhook-fixture";
        var credentialOwner = new CredentialScope(actor.appId(), actor.tenantId());
        beans.getBean(CredentialManagementService.class).rotate(actor, new RotateCredentialCommand(credentialOwner,
                Long.parseLong(references.get("webhookSecret")), 0, new CredentialMaterial.ApiKey(rotatedSecret), null));
        for (var supplied : List.of(secret, rotatedSecret)) {
            mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post(callback)
                    .header("X-Telegram-Bot-Api-Secret-Token", supplied).contentType(org.springframework.http.MediaType.APPLICATION_JSON).content(payload))
                    .andExpect(supplied.equals(secret) ? org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isUnauthorized()
                            : org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isOk());
        }
        assertThat(jdbc.queryForObject("select count(*) from credential_use_log where consumer_type='IM_PROVIDER_CHANNEL'"
                + " and consumer_id=? and credential_id=?", Integer.class, channelId,
                Long.parseLong(references.get("webhookSecret")))).isPositive();
        beans.getBean(CredentialManagementService.class).changeStatus(actor, credentialOwner,
                Long.parseLong(references.get("webhookSecret")), 1, CredentialStatus.DISABLED);
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post(callback)
                .header("X-Telegram-Bot-Api-Secret-Token", rotatedSecret)
                .contentType(org.springframework.http.MediaType.APPLICATION_JSON).content(payload))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isServiceUnavailable());
    }

    @org.junit.jupiter.api.Test
    void registersProviderJobsWithTheApplicationWorkerAndRecoveryScheduler() {
        var handlers = beans.getBeansOfType(io.saasforge.asynctask.port.AsyncJobHandler.class);
        var recovery = beans.getBeansOfType(io.saasforge.asynctask.port.AsyncJobReconciliationContributor.class);
        assertThat(handlers).containsKeys("imProviderAttachmentJobs", "dingTalkCardJobs");
        assertThat(handlers.get("imProviderAttachmentJobs").jobType()).isEqualTo("IM_PROVIDER_ATTACHMENT");
        assertThat(handlers.get("dingTalkCardJobs").jobType()).isEqualTo("IM_DINGTALK_CARD");
        assertThat(recovery.get("imProviderAttachmentJobs")).isSameAs(handlers.get("imProviderAttachmentJobs"));
        assertThat(recovery.get("dingTalkCardJobs")).isSameAs(handlers.get("dingTalkCardJobs"));
        assertThat(beans.getBean("imProviderJobExecutionLane", io.saasforge.asynctask.port.AsyncJobExecutionLane.class))
                .isInstanceOf(io.saasforge.asynctask.adapter.trigger.ExecutorAsyncJobExecutionLane.class);
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings = {"READABLE", "UNREADABLE", "REVOKED"})
    void telegramAttachmentAcknowledgesBeforeDownloadAndKeepsLaterMessagesInOrder(String scenario) throws Exception {
        String account = Long.toString(IDS.incrementAndGet());
        String externalUser = "67211100";
        String secret = "telegram-attachment-fixture";
        var source = http(actor, "POST", "/api/v1/im/provider-channels", Map.of(
                "provider", "telegram", "mode", "WEBHOOK", "accountId", account, "definitionId", definitionId.toString(),
                "alias", "main", "settings", Map.of(), "credentialIds",
                providerKeys(actor, Map.of("botToken", account + ":BotFixture", "webhookSecret", secret)),
                "allowedGroups", List.of()));
        long channelId = Long.parseLong(source.path("id").asText());
        var binding = api.proposeBinding(actor, channelId,
                new ImRequests.ProposeBinding(externalUser, actor.actor().actorId().toString()));
        api.activateBinding(actor, binding.id());
        String callback = "/api/v1/im/provider-callbacks/" + source.path("publicKey").asText();
        String document = """
                {"update_id":1900,"message":{"message_id":1870,"document":{"file_id":"doc-fixture","file_name":"brief.txt",
                 "mime_type":"text/plain","file_size":5},"caption":"review this file",
                 "chat":{"id":67211100,"type":"private"},"from":{"id":67211100,"is_bot":false}}}
                """;
        String next = """
                {"update_id":1901,"message":{"message_id":1871,"text":"next question",
                 "chat":{"id":67211100,"type":"private"},"from":{"id":67211100,"is_bot":false}}}
                """;
        var utf8 = java.nio.charset.StandardCharsets.UTF_8;
        byte[] fileBytes = "hello".getBytes(utf8);
        boolean revoked = "REVOKED".equals(scenario);
        boolean readable = !"UNREADABLE".equals(scenario);
        var started = new java.util.concurrent.CountDownLatch(1);
        var release = new java.util.concurrent.CountDownLatch(1);
        org.mockito.Mockito.when(providerTransport.exchange(org.mockito.ArgumentMatchers.eq("POST"),
                org.mockito.ArgumentMatchers.any(java.net.URI.class), org.mockito.ArgumentMatchers.anyMap(),
                org.mockito.ArgumentMatchers.any(byte[].class))).thenReturn(new ImProviderAdapter.Transport.Response(200,
                "{\"ok\":true,\"result\":{\"file_id\":\"doc-fixture\",\"file_path\":\"documents/brief.txt\",\"file_size\":5}}".getBytes(utf8)));
        org.mockito.Mockito.when(providerTransport.download(org.mockito.ArgumentMatchers.any(java.net.URI.class),
                org.mockito.ArgumentMatchers.anyMap(), org.mockito.ArgumentMatchers.anyInt())).thenAnswer(invocation -> {
                    started.countDown();
                    if (!release.await(20, java.util.concurrent.TimeUnit.SECONDS)) { throw new java.io.IOException("fixture timeout"); }
                    if (!readable) { return new ImProviderAdapter.Transport.Response(404, new byte[0]); }
                    return new ImProviderAdapter.Transport.Response(200, Map.of("content-type", "text/plain"), fileBytes);
                });
        org.mockito.Mockito.when(storage.getObjectBounded(org.mockito.ArgumentMatchers.anyString(), org.mockito.ArgumentMatchers.anyInt()))
                .thenAnswer(call -> new io.saasforge.file.port.GetObjectResponse(
                        call.getArgument(0), "text/plain", (long) fileBytes.length,
                        io.saasforge.common.crypto.Sha256Digests.bytes(fileBytes), fileBytes));
        org.mockito.Mockito.when(storage.getObjectBounded(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.anyString(),
                org.mockito.ArgumentMatchers.anyInt())).thenAnswer(call -> new io.saasforge.file.port.GetObjectResponse(
                        call.getArgument(1), "text/plain", (long) fileBytes.length,
                        io.saasforge.common.crypto.Sha256Digests.bytes(fileBytes), fileBytes));
        java.util.concurrent.CompletableFuture<Boolean> running;
        try {
            telegramAttachmentCallback(callback, secret, document);
            assertThat(jdbc.queryForObject("""
                    select count(*) from async_job j join im_provider_attachment_inbox i
                      on i.tenant_id=j.tenant_id and i.source_app_id=j.source_app_id and i.id::text=j.biz_id
                    where i.channel_id=? and j.job_type='IM_PROVIDER_ATTACHMENT'
                      and j.payload=jsonb_build_object('workId', i.id::text)
                    """, Integer.class, channelId)).isOne();
            Long firstWork = jdbc.queryForObject("select id from im_provider_attachment_inbox where channel_id=?", Long.class, channelId);
            Long firstJob = providerJob("IM_PROVIDER_ATTACHMENT", firstWork);
            running = java.util.concurrent.CompletableFuture.supplyAsync(() -> worker.runById(firstJob));
            assertThat(started.await(5, java.util.concurrent.TimeUnit.SECONDS)).isTrue();
            telegramAttachmentCallback(callback, secret, document);
            telegramAttachmentCallback(callback, secret, next);
            telegramAttachmentCallback(callback, secret, next.replace("1871", "1870").replace("next question", "/new"));
            assertThat(jdbc.queryForObject("select count(*) from im_inbox where channel_id=?", Integer.class, channelId)).isZero();
            assertThat(jdbc.queryForObject("""
                    select count(*) from im_provider_attachment_inbox
                    where channel_id=? and completed_at is null and event_ciphertext not like '%brief.txt%'
                    """, Integer.class, channelId)).isEqualTo(2);
            assertThat(providerAttachmentJobs(channelId)).isOne();
            if (revoked) { api.revokeBinding(actor, binding.id()); }
        } finally {
            release.countDown();
        }
        assertThat(running.get(10, java.util.concurrent.TimeUnit.SECONDS)).isTrue();
        Long secondWork = jdbc.queryForObject("select id from im_provider_attachment_inbox where channel_id=? and completed_at is null",
                Long.class, channelId);
        assertThat(worker.runById(providerJob("IM_PROVIDER_ATTACHMENT", secondWork))).isTrue();
        org.awaitility.Awaitility.await().atMost(Duration.ofSeconds(10)).untilAsserted(() -> {
            assertThat(jdbc.queryForObject("""
                    select count(*) from im_provider_attachment_inbox
                    where channel_id=? and completed_at is not null and event_key_version is null
                    """, Integer.class, channelId)).isEqualTo(2);
        });
        assertThat(providerAttachmentJobs(channelId)).isEqualTo(2);
        var history = jdbc.queryForList("""
                select m.content::text from im_message m join im_inbox i
                    on i.tenant_id=m.tenant_id and i.source_app_id=m.source_app_id and i.message_id=m.id
                where i.channel_id=? order by m.sequence_no
                """, String.class, channelId);
        if (revoked) {
            assertThat(history).isEmpty();
            org.mockito.Mockito.verifyNoInteractions(storage);
            return;
        }
        assertThat(history).hasSize(2);
        if (readable) {
            assertThat(history.getFirst()).contains("review this file", "ATTACHMENT", "brief.txt", "IM_PROVIDER_ATTACHMENT");
            Long dispatchId = jdbc.queryForObject("""
                    select i.dispatch_id from im_inbox i join im_message m
                      on m.tenant_id=i.tenant_id and m.source_app_id=i.source_app_id and m.id=i.message_id
                    where i.channel_id=? order by m.sequence_no limit 1
                    """, Long.class, channelId);
            assertThat(worker.runById(job("DISPATCH", dispatchId))).isTrue();
            var run = beans.getBean(ImDispatchRepository.class).findDispatch(scope, dispatchId).runId();
            assertThat(run).isNotNull();
            assertThat(worker.runById(jdbc.queryForObject("select async_job_id from agent_run where id=?", Long.class, run))).isTrue();
            assertThat(modelBoundary.latestRequest.get()).isNotNull();
            assertThat(modelBoundary.latestRequest.get().path("messages").toString()).contains("用户附件 brief.txt", "hello");
        } else {
            assertThat(history.getFirst()).contains("附件无法读取，请重新发送。");
            assertThat(jdbc.queryForObject("""
                    select count(*) from im_provider_attachment_inbox
                    where channel_id=? and failure_code='IM_PROVIDER_ATTACHMENT_INVALID'
                    """, Integer.class, channelId)).isOne();
        }
        assertThat(history.getLast()).contains("next question");
        org.mockito.Mockito.verify(providerTransport).download(org.mockito.ArgumentMatchers.any(java.net.URI.class),
                org.mockito.ArgumentMatchers.anyMap(), org.mockito.ArgumentMatchers.anyInt());
    }

    private void telegramAttachmentCallback(String path, String secret, String payload) throws Exception {
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post(path)
                .header("X-Telegram-Bot-Api-Secret-Token", secret)
                .contentType(org.springframework.http.MediaType.APPLICATION_JSON).content(payload))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isOk());
    }

    private Integer providerAttachmentJobs(long channelId) {
        return jdbc.queryForObject("""
                select count(*) from async_job j join im_provider_attachment_inbox i
                  on i.tenant_id=j.tenant_id and i.source_app_id=j.source_app_id and i.id::text=j.biz_id
                where i.channel_id=? and j.job_type='IM_PROVIDER_ATTACHMENT'
                """, Integer.class, channelId);
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings = {"ACCEPTED", "REJECTED", "CREATE_UNKNOWN", "FINAL_UNKNOWN", "CANCELLED_PREWIRE"})
    void dingTalkCardUsesTheOriginalRunAndKeepsOneReplyAfterProviderReceipt(String scenario) throws Exception {
        var json = new tools.jackson.databind.json.JsonMapper();
        var recipient = "staff-" + IDS.incrementAndGet();
        var requests = new java.util.concurrent.CopyOnWriteArrayList<Map.Entry<String, tools.jackson.databind.JsonNode>>();
        org.mockito.stubbing.Answer<ImProviderAdapter.Transport.Response> receiver = invocation -> {
            java.net.URI uri = invocation.getArgument(1);
            byte[] raw = invocation.getArgument(3);
            String path = uri.getPath();
            var body = json.readTree(raw);
            if (path.startsWith("/v1.0/card/") || path.startsWith("/v1.0/robot/")) {
                requests.add(Map.entry(path, body));
            }
            String response = switch (path) {
                case "/v1.0/oauth2/accessToken" -> "{\"accessToken\":\"fixture-token\",\"expireIn\":7200}";
                case "/v1.0/card/instances/createAndDeliver" -> {
                    if ("CREATE_UNKNOWN".equals(scenario)) { throw new java.io.IOException("fixture create receipt lost"); }
                    boolean success = !"REJECTED".equals(scenario);
                    yield """
                            {"success":true,"result":{"outTrackId":"%s","deliverResults":[
                            {"success":%s,"spaceId":"%s","spaceType":"IM_ROBOT","carrierId":"%s"}]}}
                            """.formatted(body.path("outTrackId").asString(), success, recipient,
                            success ? "fixture-card-carrier" : "");
                }
                case "/v1.0/card/streaming" -> {
                    if ("FINAL_UNKNOWN".equals(scenario) && body.path("isFinalize").asBoolean()) {
                        throw new java.io.IOException("fixture final receipt lost");
                    }
                    yield "{\"success\":true,\"result\":true}";
                }
                case "/v1.0/robot/oToMessages/batchSend" -> "{\"processQueryKey\":\"fixture-text-receipt\"}";
                default -> "{}";
            };
            return new ImProviderAdapter.Transport.Response(200, response.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        };
        org.mockito.Mockito.when(providerTransport.exchange(org.mockito.ArgumentMatchers.anyString(),
                org.mockito.ArgumentMatchers.any(java.net.URI.class), org.mockito.ArgumentMatchers.anyMap(),
                org.mockito.ArgumentMatchers.any(byte[].class))).thenAnswer(receiver);
        org.mockito.Mockito.when(providerTransport.exchange(org.mockito.ArgumentMatchers.anyString(),
                org.mockito.ArgumentMatchers.any(java.net.URI.class), org.mockito.ArgumentMatchers.anyMap(),
                org.mockito.ArgumentMatchers.any(byte[].class), org.mockito.ArgumentMatchers.any(Duration.class))).thenAnswer(receiver);

        var source = http(actor, "POST", "/api/v1/im/provider-channels", Map.of(
                "provider", "dingtalk", "mode", "STREAM", "accountId", "fixture-app-" + recipient,
                "definitionId", definitionId.toString(), "alias", "main",
                "settings", Map.of("corp_id", "fixture-corp", "robot_code", "fixture-robot",
                        "card_template_id", "fixture.schema"),
                "credentialIds", providerKeys(actor, Map.of("app_secret", "fixture-secret")), "allowedGroups", List.of()));
        Long channelId = Long.valueOf(source.path("id").asString());
        var binding = api.proposeBinding(actor, channelId,
                new ImRequests.ProposeBinding(recipient, actor.actor().actorId().toString()));
        api.activateBinding(actor, binding.id());
        var channel = beans.getBean(io.saasforge.im.port.ImConfigurationRepository.class).findChannel(scope, channelId);

        // Feed an authenticated normalized Stream event through the same production intake path.
        Object store = beans.getBean("imProviderStore");
        Class<?> keyType = Class.forName("io.saasforge.app.im.provider.ImProviderStore$Key");
        Object key = org.springframework.test.util.ReflectionTestUtils.invokeMethod(keyType, "of", channel);
        Object connection = org.springframework.test.util.ReflectionTestUtils.invokeMethod(store, "find", key);
        Object providerConfig = org.springframework.test.util.ReflectionTestUtils.invokeMethod(store, "config", connection);
        var inbound = new ImProviderAdapter.Inbound(recipient, "original-private-chat", "fixture-inbound",
                null, "card question", json.createObjectNode().put("kind", "PRIVATE").put("recipient", recipient));
        org.springframework.test.util.ReflectionTestUtils.invokeMethod(beans.getBean("imProviderRuntime"),
                "accept", channel, connection, providerConfig, inbound, null);
        Long dispatchId = jdbc.queryForObject("select dispatch_id from im_inbox where channel_id=?", Long.class, channelId);
        var dispatches = beans.getBean(ImDispatchRepository.class);
        Long dispatchJob = job("DISPATCH", dispatchId);
        assertThat(worker.runById(dispatchJob)).isTrue();
        var dispatch = dispatches.findDispatch(scope, dispatchId);
        assertThat(jdbc.queryForObject("""
                select count(*) from async_job where tenant_id=? and source_app_id=?
                  and job_type='IM_DINGTALK_CARD' and biz_id=?
                  and payload=jsonb_build_object('workId', cast(? as text))
                """, Integer.class, scope.tenantId(), scope.sourceAppId(), dispatchId.toString(), dispatchId)).isOne();
        String expected = switch (scenario) {
            case "ACCEPTED", "FINAL_UNKNOWN" -> "ACTIVE";
            case "REJECTED" -> "FALLBACK";
            default -> "UNKNOWN";
        };
        Long cardJob = providerJob("IM_DINGTALK_CARD", dispatchId);
        boolean cancelled = "CANCELLED_PREWIRE".equals(scenario);
        if (cancelled) {
            assertThat(beans.getBean(io.saasforge.asynctask.core.AsyncJobControlService.class)
                    .cancel(scope.tenantId(), scope.sourceAppId(), cardJob).status().name()).isEqualTo("CANCELLED");
            beans.getBean(io.saasforge.app.im.provider.DingTalkCardJobs.class).reconcile(0);
            beans.getBean(io.saasforge.app.im.provider.DingTalkCardJobs.class).reconcile(100);
            assertThat(worker.runById(cardJob)).isFalse();
            assertThat(requests).isEmpty();
        } else {
            org.awaitility.Awaitility.await().atMost(Duration.ofSeconds(10)).untilAsserted(() -> {
                worker.runById(cardJob);
                assertThat(jdbc.queryForList("select state from im_provider_dingtalk_card where dispatch_id=? and run_id=?",
                        String.class, dispatchId, dispatch.runId())).containsExactly(expected);
            });
            assertThat(requests).hasSize(1);
            var create = requests.getFirst().getValue();
            assertThat(create.path("openSpaceId").asString()).isEqualTo("dtv1.card//IM_ROBOT." + recipient);
            assertThat(create.path("cardTemplateId").asString()).isEqualTo("fixture.schema");
        }

        assertThat(worker.runById(jdbc.queryForObject("select async_job_id from agent_run where id=?",
                Long.class, dispatch.runId()))).isTrue();
        if ("ACTIVE".equals(expected)) {
            org.awaitility.Awaitility.await().atMost(Duration.ofSeconds(10)).untilAsserted(() -> {
                worker.runById(cardJob);
                assertThat(requests).hasSize(2);
                assertThat(requests.getLast().getValue().path("content").asString()).isEqualTo("canonical result");
                assertThat(requests.getLast().getValue().path("isFinalize").asBoolean(true)).isFalse();
            });
        }
        org.awaitility.Awaitility.await().atMost(Duration.ofSeconds(10)).untilAsserted(() -> {
            worker.runById(dispatchJob);
            assertThat(dispatches.findDispatch(scope, dispatchId).state())
                    .isEqualTo(io.saasforge.im.core.ImDispatchState.COMPLETE);
        });
        var delivery = api.deliveries(actor, dispatch.conversationId(), 0, 20).getFirst();
        assertThat(worker.runById(job("DELIVERY", delivery.id()))).isTrue();
        var observed = api.deliveries(actor, dispatch.conversationId(), 0, 20).getFirst();
        assertThat(observed.id()).isEqualTo(delivery.id());
        if (cancelled) {
            assertThat(observed.state()).isEqualTo("ACCEPTED");
            assertThat(requests).extracting(Map.Entry::getKey).containsExactly("/v1.0/robot/oToMessages/batchSend");
            assertThat(providerJob("IM_DINGTALK_CARD", dispatchId)).isEqualTo(cardJob);
        } else if ("CREATE_UNKNOWN".equals(scenario)) {
            assertThat(observed.state()).isEqualTo("UNKNOWN");
            assertThat(requests).hasSize(1);
        } else if ("REJECTED".equals(scenario)) {
            assertThat(observed.state()).isEqualTo("ACCEPTED");
            assertThat(requests).hasSize(2);
            assertThat(requests.getLast().getKey()).isEqualTo("/v1.0/robot/oToMessages/batchSend");
        } else {
            assertThat(observed.state()).isEqualTo("FINAL_UNKNOWN".equals(scenario) ? "UNKNOWN" : "ACCEPTED");
            assertThat(requests).hasSize(3);
            assertThat(requests.getLast().getKey()).isEqualTo("/v1.0/card/streaming");
            var terminal = requests.getLast().getValue();
            assertThat(terminal.path("outTrackId")).isEqualTo(requests.getFirst().getValue().path("outTrackId"));
            assertThat(terminal.path("content").asString()).isEqualTo("canonical result");
            assertThat(terminal.path("isFinalize").asBoolean()).isTrue();
            assertThat(jdbc.queryForObject("select receipt from im_delivery where id=?", String.class, delivery.id()))
                    .isEqualTo("fixture-card-carrier");
        }
        assertThat(worker.runById(job("DELIVERY", delivery.id()))).isFalse();
        http(actor, "POST", "/api/v1/im/channels/" + channelId + "/status",
                Map.of("status", "DISABLED", "version", source.path("version").asString()));
    }

    @Test void aSingleUpstreamPollQueueCannotBelongToTwoSaaSForgeApps() throws Exception {
        final String path = "/api/v1/im/provider-channels";
        var selected = new java.util.LinkedHashMap<String, Object>(Map.of(
                "provider", "telegram", "mode", "POLLING", "accountId", "771201", "definitionId", definitionId.toString(),
                "alias", "main", "settings", Map.of(), "credentialIds", providerKeys(actor, Map.of("botToken", "771201:PollFixture")), "allowedGroups", List.of()));
        var primary = http(actor, "POST", path, selected);
        var other = seedActor(new ImScope(970101L, 970201L), IDS.incrementAndGet());
        selected.put("definitionId", seedRoute(other).toString());
        var token = beans.getBean(io.saasforge.app.auth.token.AuthTokenService.class).issueToken(other).accessToken();
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post(path)
                .header("Authorization", "Bearer " + token).contentType(org.springframework.http.MediaType.APPLICATION_JSON)
                .content(new tools.jackson.databind.json.JsonMapper().writeValueAsBytes(selected)))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isBadRequest())
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$.code").value("IM_PROVIDER_ACCOUNT_IN_USE"));
        http(actor, "POST", "/api/v1/im/channels/" + primary.path("id").asText() + "/status",
                Map.of("status", "DISABLED", "version", primary.path("version").asText()));
        assertThat(http(other, "GET", path, null)).noneSatisfy(row -> assertThat(row.path("accountId").asText()).isEqualTo("771201"));
    }

    @Test void wechatEnrollmentIsResumableByTheOriginalSessionAndClearsGrantMaterialOnCompletion() throws Exception {
        final String enrollments = "/api/v1/im/provider-enrollments";
        final String qr = "https://liteapp.weixin.qq.com/q/fixture";
        var vendorPolls = new AtomicLong();
        org.mockito.Mockito.when(providerTransport.exchange(org.mockito.ArgumentMatchers.anyString(),
                org.mockito.ArgumentMatchers.any(java.net.URI.class), org.mockito.ArgumentMatchers.anyMap(),
                org.mockito.ArgumentMatchers.any(byte[].class), org.mockito.ArgumentMatchers.any(Duration.class)))
                .thenAnswer(invocation -> {
                    java.net.URI uri = invocation.getArgument(1);
                    String response = switch (uri.getPath()) {
                        case "/ilink/bot/get_bot_qrcode" -> "{\"qrcode\":\"vendor-device-fixture\",\"qrcode_img_content\":\"" + qr + "\"}";
                        case "/ilink/bot/get_qrcode_status" -> {
                            if (vendorPolls.getAndIncrement() == 0) { yield "{\"status\":\"need_verifycode\"}"; }
                            assertThat(uri.getRawQuery()).contains("verify_code=629401");
                            yield """
                                    {"status":"confirmed","ilink_bot_id":"fixture-qr-bot","ilink_user_id":"fixture-qr-owner",
                                     "bot_token":"vendor-qr-token-fixture","baseurl":"https://ilinkai.weixin.qq.com"}
                                    """;
                        }
                        default -> "{\"ret\":0,\"msgs\":[]}";
                    };
                    return new ImProviderAdapter.Transport.Response(200, response.getBytes(java.nio.charset.StandardCharsets.UTF_8));
                });
        var started = http(actor, "POST", enrollments,
                Map.of("provider", "wechat", "definitionId", definitionId.toString(), "alias", "main"));
        assertThat(started.path("phase").asText()).isEqualTo("WAIT_SCAN");
        assertThat(started.path("qrContent").asText()).isEqualTo(qr);
        assertThat(started.toString()).doesNotContain("vendor-device-fixture");
        var resumed = http(actor, "GET", enrollments + "?provider=wechat", null);
        assertThat(resumed.path("id")).isEqualTo(started.path("id"));
        assertThat(resumed.path("definitionId").asText()).isEqualTo(definitionId.toString());
        var different = seedRoute(actor);
        var actorToken = beans.getBean(io.saasforge.app.auth.token.AuthTokenService.class).issueToken(actor).accessToken();
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post(enrollments)
                .header("Authorization", "Bearer " + actorToken).contentType(org.springframework.http.MediaType.APPLICATION_JSON)
                .content(new tools.jackson.databind.json.JsonMapper().writeValueAsBytes(Map.of(
                        "provider", "wechat", "definitionId", different.toString(), "alias", "main"))))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isConflict());
        var other = seedActor(new ImScope(970101L, 970201L), IDS.incrementAndGet());
        assertThat(http(other, "GET", enrollments + "?provider=wechat", null).isNull()).isTrue();
        Long id = Long.valueOf(started.path("id").asText());
        var pin = http(actor, "POST", enrollments + "/" + id + "/poll", Map.of());
        assertThat(pin.path("phase").asText()).isEqualTo("WAIT_PIN");
        assertThat(pin.path("qrContent").isNull()).isTrue();
        assertThat(jdbc.queryForObject("select state_ciphertext from im_provider_enrollment where id=?", String.class, id))
                .doesNotContain("vendor-device-fixture");
        jdbc.update("update im_provider_enrollment set poll_after=now()-interval '1 second' where id=?", id);
        var complete = http(actor, "POST", enrollments + "/" + id + "/poll", Map.of("pin", "629401"));
        assertThat(complete.path("phase").asText()).isEqualTo("COMPLETE");
        assertThat(complete.path("channel").path("accountId").asText()).isEqualTo("fixture-qr-bot");
        assertThat(complete.toString()).doesNotContain("vendor-qr-token-fixture", "629401");
        assertThat(jdbc.queryForObject("select state_ciphertext from im_provider_enrollment where id=?", String.class, id)).isNull();
        var retained = http(actor, "POST", enrollments + "/" + id + "/cancel", null);
        assertThat(retained.path("channel").path("id")).isEqualTo(complete.path("channel").path("id"));
        var channel = complete.path("channel");
        http(actor, "POST", "/api/v1/im/channels/" + channel.path("id").asText() + "/status",
                Map.of("status", "DISABLED", "version", channel.path("version").asText()));
    }

    @Test void actualContextReceivesRegistersRunsCanonicalResultAndDeliversWithDurableJobs() throws Exception {
        assertThat(beans.getBean(ImAgentPort.class)).isInstanceOf(ImAgentBridge.class);
        var work=beans.getBean(io.saasforge.app.im.jobs.ImDurableWorkScheduler.class);
        assertThat(org.springframework.test.util.ReflectionTestUtils.getField(beans.getBean(ImMessageService.class),"work")).isSameAs(work);
        assertThat(api.availability(actor).enabled()).isTrue();
        assertThat(beans.getBean(GovernedModelTurnService.class)).isNotNull();
        assertThat(beans.getBean(io.saasforge.agent.adapter.asynctask.AgentRunAsyncJobHandler.class)).isNotNull();
        int callsBefore=model.calls.get();
        var conversation=nativeConversation();
        var input=api.send(actor,conversation.id(),new io.saasforge.app.im.web.ImRequests.Send("input-"+IDS.incrementAndGet(),ImContent.text("question"),ImVisibility.RECIPIENT,null));
        assertThat(jdbc.queryForObject("select content #>> '{parts,0,text}' from im_message"
                + " where tenant_id=? and source_app_id=? and id=?", String.class,
                scope.tenantId(), scope.sourceAppId(), input.messageId())).isEqualTo("question");
        Long dispatchJob=job("DISPATCH",input.dispatchId());
        assertThat(worker.runById(dispatchJob)).isTrue();
        var d=beans.getBean(ImDispatchRepository.class).findDispatch(scope,input.dispatchId());
        assertThat(d.runId()).isNotNull();
        Long agentJob=jdbc.queryForObject("select async_job_id from agent_run where id=?",Long.class,d.runId());
        assertThat(worker.runById(agentJob)).isTrue();
        assertThat(jdbc.queryForObject("select count(*) from im_stream_attempt where run_id=? and status='VALIDATED'",Integer.class,d.runId())).isOne();
        assertThat(beans.getBean(io.saasforge.app.im.stream.ImEventService.class).replay(actor,conversation.id(),0,100).items())
                .allSatisfy(event -> assertThat(event.ttftMillis()).isNull());
        assertThat(jdbc.queryForObject("select status from agent_run where id=?",String.class,d.runId())).isEqualTo("SUCCEEDED");
        org.awaitility.Awaitility.await().atMost(Duration.ofSeconds(10)).pollInterval(Duration.ofMillis(100)).untilAsserted(()->{
            worker.runById(dispatchJob);
            assertThat(beans.getBean(ImDispatchRepository.class).findDispatch(scope,input.dispatchId()).state()).isEqualTo(io.saasforge.im.core.ImDispatchState.COMPLETE);
        });
        var delivery=api.deliveries(actor,conversation.id(),0,20).getFirst();
        assertThat(worker.runById(job("DELIVERY",delivery.id()))).isTrue();
        assertThat(api.deliveries(actor,conversation.id(),0,20).getFirst().state()).isEqualTo("ACCEPTED");
        assertThat(api.messages(actor,conversation.id(),0,20).getLast().content()).isEqualTo(ImContent.text("canonical result"));
        assertThat(model.calls.get()).isEqualTo(callsBefore+1);
        assertThat(jdbc.queryForObject("select count(*) from ai_invocation where tenant_id=? and source_app_id=? and biz_id=? and status='SUCCEEDED'",Integer.class,
                scope.tenantId(),scope.sourceAppId(),d.runId().toString())).isEqualTo(1);
        assertThat(api.routes(actor,0,100)).anyMatch(route->route.definitionId().equals(definitionId));
        assertThat(api.nativeChannels(actor,0,100)).anyMatch(channel->channel.id().equals(conversation.channelId()));
        var bridge = beans.getBean(io.saasforge.app.im.agent.ImAgentBridge.class);
        bridge.authorizeResult(actor, scope, d.runId());
        jdbc.update("update auth_refresh_session set status='REVOKED' where id=?", actor.sessionId());
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> bridge.authorizeResult(actor, scope, d.runId()))
                .hasMessage("IM_AGENT_RESULT_ACCESS_DENIED");
    }
    @Test void nativeChannelCatalogFollowsSelectedTenantAndSharedRouteStateInTwoScopes() throws Exception {
        var queries = beans.getBean(io.saasforge.app.im.web.ImUiQueries.class);
        for (var target : List.of(scope, new ImScope(970101L, 970201L))) {
            var manager = seedActor(target, target.tenantId() + 240L);
            var sender = ordinary(target, target.tenantId() + 241L,
                    Set.of("im:message:send", "agent:thread:run"));
            var other = seedActor(target.equals(scope) ? new ImScope(970101L, 970201L) : scope,
                    target.equals(scope) ? 970345L : 960345L);
            for (var metadata : List.of(MetadataOwner.tenant(target.sourceAppId(), target.tenantId()),
                    MetadataOwner.app(target.sourceAppId()))) {
                Long definition = seedRoute(manager, metadata, List.of());
                var selected = beans.getBean(AgentAliasRepository.class).findVisibleByCode(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(metadata), definition, "main").orElseThrow();
                var channel = api.createChannel(manager, new io.saasforge.app.im.web.ImRequests.CreateChannel(
                        ImChannelType.NATIVE, definition.toString(), "main", null, null, true, null));
                assertThat(api.nativeChannels(sender.context(), channel.id() - 1, 1))
                        .extracting(io.saasforge.app.im.web.ImUiQueries.NativeChannel::id).containsExactly(channel.id());
                assertThat(api.nativeChannels(other, channel.id() - 1, 1))
                        .noneMatch(row -> row.id().equals(channel.id()));
                queries.requireRoute(sender.context(), definition, "main");
                jdbc.update("update agent_alias set status='DISABLED' where id=? and app_id=?", selected.id(), target.sourceAppId());
                assertThat(api.nativeChannels(sender.context(), channel.id() - 1, 1))
                        .noneMatch(row -> row.id().equals(channel.id()));
                assertThatThrownBy(() -> queries.requireRoute(sender.context(), definition, "main"))
                        .isInstanceOf(ImException.class).hasMessage("IM_ROUTE_UNAVAILABLE");
                jdbc.update("update agent_alias set status='ACTIVE' where id=? and app_id=?", selected.id(), target.sourceAppId());
                var releases = beans.getBean(AgentReleaseRepository.class);
                var release = releases.findVisibleById(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(metadata), selected.releaseId()).orElseThrow();
                assertThat(releases.updateStatusIfVersionMatches(release.retire(manager.actor().actorId(), Instant.now()), release.versionNo())).isTrue();
                assertThat(api.nativeChannels(sender.context(), channel.id() - 1, 1))
                        .noneMatch(row -> row.id().equals(channel.id()));
                assertThatThrownBy(() -> queries.requireRoute(sender.context(), definition, "main"))
                        .isInstanceOf(ImException.class).hasMessage("IM_ROUTE_UNAVAILABLE");
                Long nextDefinition = seedRoute(manager, metadata, List.of());
                var next = api.createChannel(manager, new io.saasforge.app.im.web.ImRequests.CreateChannel(
                        ImChannelType.NATIVE, nextDefinition.toString(), "main", null, null, true, null));
                // Filtering must happen before LIMIT, or the first unavailable channel hides this valid next page.
                var page = http(sender.context(), "GET", "/api/v1/im/channels/native?after=" + (channel.id() - 1) + "&limit=1", null);
                assertThat(page).hasSize(1);
                assertThat(page.get(0).path("id").asText()).isEqualTo(next.id().toString());
            }
        }
    }

    @Test void bindingOnlyCatalogIsSafePagedScopedAndProofRemainsRequired() throws Exception {
        for (var target : List.of(scope, new ImScope(970101L, 970201L))) {
            var manager = seedActor(target, IDS.incrementAndGet());
            var binder = ordinary(target, IDS.incrementAndGet(), Set.of("im:binding:manage"));
            Long definition = seedRoute(manager);
            var channel = api.createChannel(manager, ImCredentialFixture.signed(beans, manager, definition));
            String path = "/api/v1/im/binding-channels?after=" + (channel.id() - 1) + "&limit=1";
            var page = http(binder.context(), "GET", path, null);
            assertThat(page).hasSize(1);
            assertThat(page.get(0).path("id").asText()).isEqualTo(channel.id().toString());
            assertThat(page.get(0).size()).isEqualTo(2);
            assertThat(page.get(0).path("name").isTextual()).isTrue();
            assertThat(http(binder.context(), "GET", "/api/v1/im/binding-channels?after=" + channel.id() + "&limit=1", null)).isEmpty();
            for (String denied : List.of("/channels", "/users", "/routes")) {
                mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/api/v1/im" + denied)
                        .header("Authorization", "Bearer " + beans.getBean(io.saasforge.app.auth.token.AuthTokenService.class).issueToken(binder.context()).accessToken()))
                        .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isForbidden());
            }
            var alias = beans.getBean(AgentAliasRepository.class).findVisibleByCode(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(MetadataOwner.tenant(target.sourceAppId(), target.tenantId())), definition, "main").orElseThrow();
            jdbc.update("update agent_alias set status='DISABLED' where id=?", alias.id());
            assertThat(http(binder.context(), "GET", path, null)).isEmpty();
            jdbc.update("update agent_alias set status='ACTIVE' where id=?", alias.id());
            mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/api/v1/im/channels/" + channel.id() + "/bindings/self")
                    .header("Authorization", "Bearer " + beans.getBean(io.saasforge.app.auth.token.AuthTokenService.class).issueToken(binder.context()).accessToken())
                    .contentType(org.springframework.http.MediaType.APPLICATION_JSON).content("{\"externalSubject\":\"binding-only\",\"proof\":\"invalid\"}"))
                    .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().is4xxClientError());
            String timestamp = Long.toString(Instant.now().getEpochSecond());
            String proof = timestamp + ":" + beans.getBean(io.saasforge.app.im.channel.ImSignedProtocol.class).sign(
                    java.util.Base64.getDecoder().decode("MDEyMzQ1Njc4OWFiY2RlZjAxMjM0NTY3ODlhYmNkZWY="), "binding", "POST", channel.publicKey(), timestamp,
                    io.saasforge.app.im.channel.SignedImBindingProofVerifier.claim(binder.context(), "binding-only"));
            var bound = http(binder.context(), "POST", "/api/v1/im/channels/" + channel.id() + "/bindings/self",
                    new io.saasforge.app.im.web.ImRequests.BindSelf("binding-only", proof));
            assertThat(bound.path("status").asText()).isEqualTo("ACTIVE");
            jdbc.update("delete from sys_role_permission where role_id=?", binder.roleId());
            mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get(path)
                    .header("Authorization", "Bearer " + beans.getBean(io.saasforge.app.auth.token.AuthTokenService.class).issueToken(binder.context()).accessToken()))
                    .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isForbidden());
        }
    }

    @Test void bindingCatalogRejectsIllegalShadowingAndFiltersLegalSharedRoutesBeforeLimit() throws Exception {
        for (var target : List.of(scope, new ImScope(970101L, 970201L))) {
            var manager = seedActor(target, IDS.incrementAndGet());
            var binder = ordinary(target, IDS.incrementAndGet(), Set.of("im:binding:manage"));
            var shared = MetadataOwner.app(target.sourceAppId());
            Long definition = seedRoute(manager, shared, List.of());
            var channel = api.createChannel(manager, ImCredentialFixture.signed(beans, manager, definition));
            var selected = beans.getBean(AgentAliasRepository.class).findVisibleByCode(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(shared), definition, "main").orElseThrow();
            var tenant = MetadataOwner.tenant(target.sourceAppId(), target.tenantId());
            Long shadow = IDS.incrementAndGet();
            assertThatThrownBy(() -> beans.getBean(AgentAliasRepository.class).insert(new AgentAlias(shadow, tenant, definition, "main", selected.releaseId(), AgentAliasStatus.DISABLED,
                    manager.actor().actorId(), Instant.now(), manager.actor().actorId(), Instant.now(), 0)))
                    .isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class).hasMessageContaining("agent metadata scope mismatch");
            jdbc.update("update agent_alias set status='DISABLED' where id=?", selected.id());
            Long nextDefinition = seedRoute(manager);
            var next = api.createChannel(manager, ImCredentialFixture.signed(beans, manager, nextDefinition));
            String path = "/api/v1/im/binding-channels?after=" + (channel.id() - 1) + "&limit=1";
            assertThat(http(binder.context(), "GET", path, null).get(0).path("id").asText()).isEqualTo(next.id().toString());
            jdbc.update("update agent_alias set status='ACTIVE' where id=?", selected.id());
            assertThat(http(binder.context(), "GET", path, null).get(0).path("id").asText()).isEqualTo(channel.id().toString());
            var foreignScope = target.equals(scope) ? new ImScope(970101L, 970201L) : scope;
            var foreign = ordinary(foreignScope, IDS.incrementAndGet(), Set.of("im:binding:manage"));
            assertThat(http(foreign.context(), "GET", path, null).toString()).doesNotContain(channel.id().toString());
            var releases = beans.getBean(AgentReleaseRepository.class);
            var release = releases.findVisibleById(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(shared), selected.releaseId()).orElseThrow();
            assertThat(releases.updateStatusIfVersionMatches(release.retire(manager.actor().actorId(), Instant.now()), release.versionNo())).isTrue();
            assertThat(http(binder.context(), "GET", path, null).get(0).path("id").asText()).isEqualTo(next.id().toString());
            api.status(manager, next.id(), new io.saasforge.app.im.web.ImRequests.ChannelStatus(io.saasforge.im.core.ImChannelStatus.DISABLED, Long.toString(next.version())));
            assertThat(http(binder.context(), "GET", path, null)).isEmpty();
            jdbc.update("delete from sys_role_data_scope where role_id=?", binder.roleId());
            mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get(path)
                    .header("Authorization", "Bearer " + beans.getBean(io.saasforge.app.auth.token.AuthTokenService.class).issueToken(binder.context()).accessToken()))
                    .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isForbidden());
        }
    }

    @Test void ordinaryApprovalAvailabilityRequiresEveryReadAndDecideGrantInTwoScopes() throws Exception {
        var required = Set.of("im:action:read", "agent:approval:read", "im:action:decide", "agent:approval:decide");
        for (var target : List.of(scope, new ImScope(970101L, 970201L))) {
            var reviewer = ordinary(target, target.tenantId() + 242L, required);
            assertThat(http(reviewer.context(), "GET", "/api/v1/im/availability", null).path("canDecide").asBoolean()).isTrue();
            for (String permission : required) {
                Long permissionId = jdbc.queryForObject("select id from sys_permission where metadata_scope='GLOBAL' and permission_code=?", Long.class, permission);
                jdbc.update("delete from sys_role_permission where role_id=? and permission_id=?", reviewer.roleId(), permissionId);
                assertThat(http(reviewer.context(), "GET", "/api/v1/im/availability", null).path("canDecide").asBoolean())
                        .as("missing %s in %s", permission, target).isFalse();
                jdbc.update("insert into sys_role_permission(id,tenant_id,role_id,permission_id,created_at) values (?,?,?,?,now())",
                        IDS.incrementAndGet(), target.tenantId(), reviewer.roleId(), permissionId);
                assertThat(http(reviewer.context(), "GET", "/api/v1/im/availability", null).path("canDecide").asBoolean()).isTrue();
            }
            jdbc.update("delete from sys_role_data_scope where role_id=?", reviewer.roleId());
            assertThat(http(reviewer.context(), "GET", "/api/v1/im/availability", null).path("canDecide").asBoolean()).isFalse();
        }
    }

    @Test void attachmentBindingRemainsReadableWithinScopeAndDeletedReferenceDoesNotHideNormalHistory() {
        var conversation=nativeConversation();
        var draft=api.attachmentDraft(actor,conversation.id());
        var files=beans.getBean(io.saasforge.file.application.FileApplicationService.class);
        var file=files.directUpload(new io.saasforge.file.application.DirectFileUploadCommand(actor,"private.txt","text/plain",5L,null,"IM_ATTACHMENT",
                draft.bizType(),draft.bizId(),draft.bizRole(),io.saasforge.file.domain.FileVisibility.INTERNAL,
                io.saasforge.file.domain.FileSensitivityLevel.INTERNAL,"file-"+IDS.incrementAndGet(),new java.io.ByteArrayInputStream("hello".getBytes(java.nio.charset.StandardCharsets.UTF_8))));
        var content=new ImContent(List.of(new ImContent.Part(io.saasforge.im.core.ImMessageKind.ATTACHMENT,null,file.fileCode(),file.fileId(),
                draft.bizType(),draft.bizId(),null,"private.txt")));
        api.send(actor,conversation.id(),new io.saasforge.app.im.web.ImRequests.Send("file-input-"+IDS.incrementAndGet(),content,ImVisibility.RECIPIENT,null));
        api.send(actor,conversation.id(),new io.saasforge.app.im.web.ImRequests.Send("text-input-"+IDS.incrementAndGet(),ImContent.text("normal text"),ImVisibility.RECIPIENT,null));
        var other=seedActor(scope,960302L);
        api.member(actor,conversation.id(),new io.saasforge.app.im.web.ImRequests.Member("960302",true,false));
        assertThat(files.describeContentAccess(new io.saasforge.file.application.ReadFileContentForAccessCommand(other,file.fileCode(),
                io.saasforge.file.application.FileAccessAction.PREVIEW,draft.bizType(),draft.bizId(),Set.of("text/plain"))).fileCode()).isEqualTo(file.fileCode());
        org.mockito.Mockito.clearInvocations(storage);
        assertThat(api.messages(actor,conversation.id(),0,20)).hasSize(2);
        org.mockito.Mockito.verifyNoInteractions(storage);
        jdbc.update("update file_asset set status='DELETED' where file_code=?",file.fileCode());
        var page=api.messages(actor,conversation.id(),0,20);
        assertThat(page).hasSize(2);
        var first=new tools.jackson.databind.json.JsonMapper().rebuild().findAndAddModules().build().valueToTree(page.getFirst());
        assertThat(first.path("contentStatus").asText()).isEqualTo("UNAVAILABLE");
        assertThat(page.getFirst().content()).isNull();
        assertThat(page.getLast().content()).isEqualTo(ImContent.text("normal text"));
        org.mockito.Mockito.verifyNoInteractions(storage);
    }
    @Test void twoAppTwoTenantCatalogAndRuntimeStayIsolatedAndManagerCannotReadPrivateConversations() {
        var conversation=nativeConversation();
        var manager=seedActor(scope,960303L);
        assertThatThrownBy(()->api.conversation(manager,conversation.id())).isInstanceOf(ImException.class).hasMessage("IM_MEMBERSHIP_REQUIRED");
        var otherScope=new ImScope(970101L,970201L); var other=seedActor(otherScope,970301L); Long otherDefinition=seedRoute(other);
        assertThat(api.routes(other,0,100)).noneMatch(route->route.definitionId().equals(definitionId));
        assertThat(api.routes(actor,0,100)).noneMatch(route->route.definitionId().equals(otherDefinition));
        assertThat(api.nativeChannels(other,0,100)).noneMatch(channel->channel.id().equals(conversation.channelId()));
        assertThatThrownBy(()->api.createConversation(other,new io.saasforge.app.im.web.ImRequests.CreateConversation(conversation.channelId().toString())))
                .isInstanceOf(ImException.class);
        assertThat(api.users(actor,0,100)).noneMatch(user->user.id().equals(970301L));
    }
    @Test void draftDiscardIsOwnerOnlyAndCannotDeleteAnAcceptedMessageAttachment() throws Exception {
        var conversation=nativeConversation();
        var upload=upload(conversation.id());
        var other=seedActor(scope,960310L);
        api.member(actor,conversation.id(),new io.saasforge.app.im.web.ImRequests.Member("960310",true,false));
        assertThatThrownBy(()->discard(other,upload)).isInstanceOf(ImException.class).hasMessage("IM_ATTACHMENT_DELETE_DENIED");
        assertThatThrownBy(()->discard(seedActor(new ImScope(970101L,970201L),970310L),upload)).isInstanceOf(ImException.class);
        org.mockito.Mockito.clearInvocations(storage);
        var result=http(actor,"POST","/api/v1/im/attachment-drafts/"+upload.draftId()+"/discard",Map.of("fileCode",upload.fileCode()));
        assertThat(result.path("state").asText()).isEqualTo("DELETED");
        assertThat(result.path("cleanupComplete").asBoolean()).isTrue();
        assertThatThrownBy(()->sendUpload(conversation.id(),upload)).isInstanceOf(ImException.class).hasMessage("IM_FILE_ACCESS_DENIED");
        org.mockito.Mockito.verify(storage).deleteObject(org.mockito.ArgumentMatchers.anyString());
        var accepted=upload(conversation.id());
        sendUpload(conversation.id(),accepted);
        org.mockito.Mockito.clearInvocations(storage);
        assertThatThrownBy(()->discard(actor,accepted)).isInstanceOf(ImException.class).hasMessage("IM_ATTACHMENT_DELETE_DENIED");
        org.mockito.Mockito.verifyNoInteractions(storage);
        assertThat(jdbc.queryForObject("select status from file_asset where file_code=?",String.class,accepted.fileCode())).isEqualTo("AVAILABLE");
    }
    @Test void committedDiscardSurvivesCleanupFailureAndOwnerHttpRetryFinishesCleanup() throws Exception {
        var upload=upload(nativeConversation().id());
        org.mockito.Mockito.doThrow(new IllegalStateException("fixture storage unavailable")).doNothing().when(storage).deleteObject(org.mockito.ArgumentMatchers.anyString());
        var path="/api/v1/im/attachment-drafts/"+upload.draftId()+"/discard";
        var first=http(actor,"POST",path,Map.of("fileCode",upload.fileCode()));
        assertThat(first.path("state").asText()).isEqualTo("DELETED");
        assertThat(first.path("cleanupComplete").asBoolean()).isFalse();
        assertThat(jdbc.queryForObject("select status from file_asset where file_code=?",String.class,upload.fileCode())).isEqualTo("DELETED");
        assertThat(jdbc.queryForObject("select count(*) from file_binding where file_id=(select id from file_asset where file_code=?) and unbound_at is null",Integer.class,upload.fileCode())).isZero();
        assertThat(jdbc.queryForObject("select count(*) from audit_log where resource_type='file_asset' and resource_id=? and action='file.asset.deleted' and source_app_id=? and tenant_id=? and actor_type='SYS_USER' and actor_id=?",
                Integer.class,upload.fileCode(),actor.appId(),actor.tenantId(),actor.actor().actorId())).isZero();
        var unbound = jdbc.queryForMap("select source_app_id,tenant_id,unbound_by_type,unbound_by_id,unbound_at from file_binding"
                + " where file_id=(select id from file_asset where file_code=?)", upload.fileCode());
        assertThat(unbound).containsEntry("source_app_id", actor.appId()).containsEntry("tenant_id", actor.tenantId())
                .containsEntry("unbound_by_type", "SYS_USER").containsEntry("unbound_by_id", actor.actor().actorId());
        assertThat(unbound.get("unbound_at")).isNotNull();
        var retry=http(actor,"POST",path,Map.of("fileCode",upload.fileCode()));
        assertThat(jdbc.queryForMap("select source_app_id,tenant_id,unbound_by_type,unbound_by_id,unbound_at from file_binding"
                + " where file_id=(select id from file_asset where file_code=?)", upload.fileCode())).isEqualTo(unbound);
        assertThat(retry.path("cleanupComplete").asBoolean()).isTrue();
        assertThat(jdbc.queryForObject("select count(*) from audit_log where resource_type='file_asset' and resource_id=? and action='file.asset.deleted'",
                Integer.class,upload.fileCode())).isZero();
    }
    @Test void twoAppAttachmentLifecyclePersistsNativeOwnerAndActionsWithoutCentralAudit() throws Exception {
        var original=actor;
        var other=seedActor(new ImScope(970101L,970201L),970311L);
        org.mockito.Mockito.when(storage.createPresignedAccess(org.mockito.ArgumentMatchers.any())).thenReturn(
                new io.saasforge.file.port.PresignedAccessResponse(java.net.URI.create("https://fixture.invalid/file-access"),"GET",Map.of(),Instant.now().plusSeconds(300)));
        for(var owner:List.of(original,other)) {
            actor=owner; definitionId=seedRoute(owner);
            var draft=http(owner,"POST","/api/v1/im/conversations/"+nativeConversation().id()+"/attachment-drafts",null);
            var uploadRequest=org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart("/api/v1/files/direct-upload")
                    .file(new org.springframework.mock.web.MockMultipartFile("file","attachment.txt","text/plain","hello".getBytes(java.nio.charset.StandardCharsets.UTF_8)))
                    .header("Authorization","Bearer "+beans.getBean(io.saasforge.app.auth.token.AuthTokenService.class).issueToken(owner).accessToken())
                    .param("filePurpose","IM_ATTACHMENT").param("bizType",draft.path("bizType").asText())
                    .param("bizId",draft.path("bizId").asText()).param("bizRole",draft.path("bizRole").asText())
                    .param("visibility","INTERNAL").param("sensitivityLevel","INTERNAL").param("idempotencyKey","attachment-http-"+IDS.incrementAndGet());
            var uploaded=mvc.perform(uploadRequest).andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isOk()).andReturn();
            var file=new tools.jackson.databind.json.JsonMapper().readTree(uploaded.getResponse().getContentAsByteArray()).path("data");
            var upload=new Upload(Long.valueOf(draft.path("id").asText()),file.path("fileCode").asText(),null);
            var asset = jdbc.queryForMap("select tenant_id,created_by_type,created_by_id,status from file_asset where file_code=?", upload.fileCode());
            assertThat(asset).containsEntry("tenant_id", owner.tenantId()).containsEntry("created_by_type", "SYS_USER")
                    .containsEntry("created_by_id", owner.actor().actorId()).containsEntry("status", "AVAILABLE");
            var foreign = owner.appId().equals(original.appId()) ? other : original;
            assertThatThrownBy(() -> beans.getBean(io.saasforge.file.application.FileApplicationService.class)
                    .describeContentAccess(new io.saasforge.file.application.ReadFileContentForAccessCommand(
                            foreign, upload.fileCode(), io.saasforge.file.application.FileAccessAction.PREVIEW,
                            "IM_ATTACHMENT_DRAFT", upload.draftId().toString(), Set.of("text/plain"))))
                    .isInstanceOf(io.saasforge.file.application.FileNotFoundException.class);
            for(var action:List.of(io.saasforge.file.application.FileAccessAction.PREVIEW,io.saasforge.file.application.FileAccessAction.DOWNLOAD)) {
                http(owner,"POST","/api/v1/files/"+upload.fileCode()+"/access-urls",
                        Map.of("action",action.name(),"bizType","IM_ATTACHMENT_DRAFT","bizId",upload.draftId().toString()));
            }
            http(owner,"POST","/api/v1/im/attachment-drafts/"+upload.draftId()+"/discard",Map.of("fileCode",upload.fileCode()));
            assertThat(jdbc.queryForObject("select status from file_asset where file_code=?", String.class, upload.fileCode()))
                    .isEqualTo("DELETED");
            var bindings = jdbc.queryForList("select b.source_app_id,b.tenant_id,b.bound_by_type,b.bound_by_id,b.unbound_by_type,b.unbound_by_id,b.unbound_at"
                    + " from file_binding b join file_asset a on a.id=b.file_id where a.file_code=?", upload.fileCode());
            assertThat(bindings).singleElement().satisfies(binding -> {
                assertThat(binding).containsEntry("source_app_id", owner.appId()).containsEntry("tenant_id", owner.tenantId())
                        .containsEntry("bound_by_type", "SYS_USER").containsEntry("bound_by_id", owner.actor().actorId())
                        .containsEntry("unbound_by_type", "SYS_USER").containsEntry("unbound_by_id", owner.actor().actorId());
                assertThat(binding.get("unbound_at")).isNotNull();
            });
            assertThat(jdbc.queryForObject("select count(*) from audit_log where resource_type='file_asset' and resource_id=?",
                    Long.class, upload.fileCode())).isZero();
        }
    }
    @Test void discardedUploadRollbackPreservesNativeFactsWithoutCentralAudit() throws Exception {
        var upload=upload(nativeConversation().id());
        var files=beans.getBean(io.saasforge.file.application.FileApplicationService.class);
        var command=new io.saasforge.file.application.DiscardFileUploadCommand(actor,upload.fileCode(),"IM_ATTACHMENT_DRAFT",upload.draftId().toString());
        beans.getBean("agentTransactionOperations",TransactionOperations.class).executeWithoutResult(status->{
            files.discardOwnUpload(command);
            assertThat(jdbc.queryForObject("select status from file_asset where file_code=?",String.class,upload.fileCode())).isEqualTo("DELETED");
            status.setRollbackOnly();
        });
        assertThat(jdbc.queryForObject("select status from file_asset where file_code=?",String.class,upload.fileCode())).isEqualTo("AVAILABLE");
        assertThat(jdbc.queryForObject("select count(*) from file_binding where file_id=(select id from file_asset where file_code=?) and unbound_at is null",
                Integer.class, upload.fileCode())).isEqualTo(1);
        assertThat(jdbc.queryForObject("select count(*) from audit_log where resource_id=? and action='file.asset.deleted'",Integer.class,upload.fileCode())).isZero();
        http(actor,"POST","/api/v1/im/attachment-drafts/"+upload.draftId()+"/discard",Map.of("fileCode",upload.fileCode()));
        assertThat(jdbc.queryForObject("select count(*) from audit_log where resource_id=? and action='file.asset.deleted'",Integer.class,upload.fileCode())).isZero();
    }
    @Test void concurrentSendAndDiscardSerializeWithoutAcceptedDeletedAttachment() throws Exception {
        var conversation=nativeConversation(); var upload=upload(conversation.id());
        var start=new java.util.concurrent.CountDownLatch(1);
        try(var pool=java.util.concurrent.Executors.newFixedThreadPool(2)) {
            var sent=pool.submit(()->{ start.await(); try { sendUpload(conversation.id(),upload); return true; } catch(ImException expected) {
                assertThat(expected.getMessage()).isEqualTo("IM_FILE_ACCESS_DENIED"); return false; } });
            var discarded=pool.submit(()->{ start.await(); try { discard(actor,upload); return true; } catch(ImException expected) {
                assertThat(expected.getMessage()).isEqualTo("IM_ATTACHMENT_DELETE_DENIED"); return false; } });
            start.countDown();
            boolean accepted=sent.get(10,java.util.concurrent.TimeUnit.SECONDS);
            assertThat(discarded.get(10,java.util.concurrent.TimeUnit.SECONDS)).isNotEqualTo(accepted);
            assertThat(jdbc.queryForObject("select count(*) from im_attachment_message where draft_id=?",Integer.class,upload.draftId())).isEqualTo(accepted?1:0);
            assertThat(jdbc.queryForObject("select status from file_asset where file_code=?",String.class,upload.fileCode())).isEqualTo(accepted?"AVAILABLE":"DELETED");
        }
    }
    private record Upload(Long draftId,String fileCode,ImContent content) { }
    private Upload upload(Long conversationId) {
        var draft=api.attachmentDraft(actor,conversationId);
        var file=beans.getBean(io.saasforge.file.application.FileApplicationService.class).directUpload(new io.saasforge.file.application.DirectFileUploadCommand(
                actor,"discard.txt","text/plain",5L,null,"IM_ATTACHMENT",draft.bizType(),draft.bizId(),draft.bizRole(),
                io.saasforge.file.domain.FileVisibility.INTERNAL,io.saasforge.file.domain.FileSensitivityLevel.INTERNAL,
                "discard-"+IDS.incrementAndGet(),new java.io.ByteArrayInputStream("hello".getBytes(java.nio.charset.StandardCharsets.UTF_8))));
        return new Upload(draft.id(),file.fileCode(),new ImContent(List.of(new ImContent.Part(io.saasforge.im.core.ImMessageKind.ATTACHMENT,
                null,file.fileCode(),file.fileId(),draft.bizType(),draft.bizId(),null,"discard.txt"))));
    }
    private void sendUpload(Long conversationId,Upload upload) {
        api.send(actor,conversationId,new io.saasforge.app.im.web.ImRequests.Send("upload-"+IDS.incrementAndGet(),upload.content(),ImVisibility.RECIPIENT,null));
    }
    private Object discard(SecurityContext context,Upload upload) {
        return api.discardAttachment(context,upload.draftId(),new io.saasforge.app.im.web.ImRequests.DiscardAttachment(upload.fileCode()));
    }
    @Test void permissionCatalogIsExplicitGlobalWithoutImplicitRoleGrants() {
        var expected=Set.of("im:channel:manage","im:binding:manage","im:conversation:read","im:member:manage","im:message:send",
                "im:message:cancel","im:conversation:handle","im:delivery:manage","im:action:read","im:action:decide",
                "im:feedback:read","im:feedback:write","im:diagnostic:read");
        assertThat(jdbc.queryForList("select permission_code from sys_permission where permission_code like 'im:%' and metadata_scope='GLOBAL' and app_id is null and tenant_id is null and permission_type='API' and api_key_enabled=false and api_key_risk_level='FORBIDDEN'",String.class))
                .containsExactlyInAnyOrderElementsOf(expected);
        assertThat(jdbc.queryForObject("select count(*) from sys_role_permission r join sys_permission p on p.id=r.permission_id where p.permission_code like 'im:%'",Integer.class)).isZero();
    }
    @Test void currentOrdinaryFeedbackAndDiagnosticsUseExactScopedFactsAndScopeRevocationStopsWorker() throws Exception {
        assertThat(beans.getBean(io.saasforge.im.application.ImFeedbackService.class)).isNotNull();
        assertThat(beans.getBean(io.saasforge.im.port.ImOperationalQueryPort.class))
                .isInstanceOf(io.saasforge.app.im.operations.JdbcImOperationalQuery.class);
        var ordinary=ordinary(960320L,Set.of("im:conversation:read","im:message:send","agent:thread:run",
                "im:feedback:read","im:feedback:write","im:diagnostic:read"));
        var conversation=nativeConversation();
        api.member(actor,conversation.id(),new io.saasforge.app.im.web.ImRequests.Member("960320",true,false));
        var input=api.send(ordinary.context(),conversation.id(),new io.saasforge.app.im.web.ImRequests.Send(
                "operations-input-"+IDS.incrementAndGet(),ImContent.text("question"),ImVisibility.RECIPIENT,null));
        var queued=api.messageDiagnostics(ordinary.context(),input.messageId(),0,20);
        assertThat(queued.executionStatus()).isEqualTo(io.saasforge.im.port.ImOperationalQueryPort.ExecutionStatus.DISPATCH_ONLY);
        assertThat(queued.dispatch().state()).isEqualTo("QUEUED");
        assertThat(queued.run()).isNull();
        assertThat(queued.embedding().associationStatus()).isEqualTo(io.saasforge.im.port.ImOperationalQueryPort.EmbeddingAssociation.NOT_APPLICABLE);

        Long dispatchJob=job("DISPATCH",input.dispatchId());
        worker.runById(dispatchJob);
        var dispatch=beans.getBean(ImDispatchRepository.class).findDispatch(scope,input.dispatchId());
        worker.runById(jdbc.queryForObject("select async_job_id from agent_run where id=?",Long.class,dispatch.runId()));
        org.awaitility.Awaitility.await().atMost(Duration.ofSeconds(10)).untilAsserted(()->{
            worker.runById(dispatchJob);
            assertThat(beans.getBean(ImDispatchRepository.class).findDispatch(scope,input.dispatchId()).state())
                    .isEqualTo(io.saasforge.im.core.ImDispatchState.COMPLETE);
        });
        var answer=api.messages(ordinary.context(),conversation.id(),0,20).getLast();
        assertThat(answer.role()).isEqualTo(io.saasforge.im.core.ImMessageRole.BOT);
        assertThat(api.deliveries(actor,conversation.id(),0,20)).isEmpty();
        org.awaitility.Awaitility.await().atMost(Duration.ofSeconds(10)).untilAsserted(() ->
                assertThat(api.deliveries(ordinary.context(),conversation.id(),0,20)).isNotEmpty());
        var answerDelivery=api.deliveries(ordinary.context(),conversation.id(),0,20).getFirst();
        worker.runById(job("DELIVERY",answerDelivery.id()));

        var lifecycle=beans.getBean(io.saasforge.ai.application.AiInvocationLifecycleService.class);
        var unknown=(io.saasforge.ai.application.AiInvocationClaimResult.Claimed)lifecycle.claimOrReplay(
                new io.saasforge.ai.application.AiInvocationLifecycleCommands.CreateOrClaim(scope.sourceAppId(),scope.tenantId(),
                        io.saasforge.ai.core.AiInvocationType.AGENT_MODEL_TURN,null,"AGENT_RUN",dispatch.runId().toString(),null,
                        "fixture","fixture-model","diagnostic-unknown-"+IDS.incrementAndGet(),new tools.jackson.databind.json.JsonMapper().createObjectNode(),Duration.ofSeconds(30)));
        lifecycle.complete(new io.saasforge.ai.application.AiInvocationLifecycleCommands.Complete(scope.sourceAppId(),scope.tenantId(),
                unknown.invocationId(),unknown.attemptNo(),new tools.jackson.databind.json.JsonMapper().createObjectNode().put("text","unknown usage"),"{}","unknown-receipt"));
        var zero=(io.saasforge.ai.application.AiInvocationClaimResult.Claimed)lifecycle.claimOrReplay(
                new io.saasforge.ai.application.AiInvocationLifecycleCommands.CreateOrClaim(scope.sourceAppId(),scope.tenantId(),
                        io.saasforge.ai.core.AiInvocationType.AGENT_MODEL_TURN,null,"AGENT_RUN",dispatch.runId().toString(),null,
                        "fixture","fixture-model","diagnostic-zero-"+IDS.incrementAndGet(),new tools.jackson.databind.json.JsonMapper().createObjectNode(),Duration.ofSeconds(30)));
        lifecycle.complete(new io.saasforge.ai.application.AiInvocationLifecycleCommands.Complete(scope.sourceAppId(),scope.tenantId(),
                zero.invocationId(),zero.attemptNo(),new tools.jackson.databind.json.JsonMapper().createObjectNode().put("text","zero usage"),
                "{\"streamAccounting\":{\"usage\":{\"promptTokens\":0,\"completionTokens\":0}}}",
                "zero-receipt"));
        lifecycle.claimOrReplay(new io.saasforge.ai.application.AiInvocationLifecycleCommands.CreateOrClaim(scope.sourceAppId(),scope.tenantId(),
                io.saasforge.ai.core.AiInvocationType.AGENT_MODEL_TURN,null,"AGENT_RUN",dispatch.runId().toString(),null,
                "fixture","fixture-model","diagnostic-pending-"+IDS.incrementAndGet(),new tools.jackson.databind.json.JsonMapper().createObjectNode(),Duration.ofSeconds(30)));

        var diagnostic=api.messageDiagnostics(ordinary.context(),answer.id(),0,20);
        assertThat(diagnostic.executionStatus()).isEqualTo(io.saasforge.im.port.ImOperationalQueryPort.ExecutionStatus.ASSOCIATED);
        assertThat(diagnostic.run().id()).isEqualTo(dispatch.runId());
        assertThat(diagnostic.delivery().terminalAt()).isNotNull();
        assertThat(diagnostic.invocations().total()).isEqualTo(4);
        assertThat(diagnostic.invocations().pending()).isEqualTo(1);
        assertThat(diagnostic.invocations().measured()).isEqualTo(2);
        assertThat(diagnostic.invocations().unknown()).isEqualTo(1);
        assertThat(diagnostic.invocations().knownZero()).isEqualTo(1);
        assertThat(diagnostic.settledUsage()).extracting(io.saasforge.im.port.ImOperationalQueryPort.UsageGroup::unit)
                .contains("MODEL_TURN","INPUT_TOKEN","OUTPUT_TOKEN");
        assertThat(diagnostic.embedding().associationStatus()).isEqualTo(
                io.saasforge.im.port.ImOperationalQueryPort.EmbeddingAssociation.NO_EXACT_USAGE_ASSOCIATION);
        assertThat(diagnostic.embedding().measured()).isNull();
        assertThat(diagnostic.ttftMillis()).isNull();
        assertThat(diagnostic.monetaryCostStatus()).isEqualTo(io.saasforge.im.port.ImOperationalQueryPort.MonetaryCostStatus.NOT_RECORDED);

        var firstJson=http(ordinary.context(),"POST","/api/v1/im/messages/"+answer.id()+"/feedback",
                new io.saasforge.app.im.web.ImRequests.Feedback("feedback-1",io.saasforge.im.core.ImFeedback.Rating.POSITIVE,
                        io.saasforge.im.core.ImFeedback.Reason.HELPFUL));
        assertThat(firstJson.path("id").isTextual()).isTrue();
        assertThat(firstJson.path("messageId").asText()).isEqualTo(answer.id().toString());
        var replay=api.feedback(ordinary.context(),answer.id(),new io.saasforge.app.im.web.ImRequests.Feedback(
                "feedback-1",io.saasforge.im.core.ImFeedback.Rating.POSITIVE,io.saasforge.im.core.ImFeedback.Reason.HELPFUL));
        assertThat(replay.id().toString()).isEqualTo(firstJson.path("id").asText());
        assertThat(replay.replayed()).isTrue();
        assertThatThrownBy(()->api.feedback(ordinary.context(),answer.id(),new io.saasforge.app.im.web.ImRequests.Feedback(
                "feedback-1",io.saasforge.im.core.ImFeedback.Rating.NEGATIVE,io.saasforge.im.core.ImFeedback.Reason.INACCURATE)))
                .isInstanceOf(ImException.class).hasMessage("IM_FEEDBACK_OPERATION_CONFLICT");
        var second=api.feedback(ordinary.context(),answer.id(),new io.saasforge.app.im.web.ImRequests.Feedback(
                "feedback-2",io.saasforge.im.core.ImFeedback.Rating.NEGATIVE,io.saasforge.im.core.ImFeedback.Reason.INACCURATE));
        assertThat(second.revision()).isEqualTo(2);
        assertThat(api.feedback(ordinary.context(),answer.id(),0,20)).hasSize(2);
        assertThat(http(ordinary.context(),"GET","/api/v1/im/messages/"+answer.id()+"/feedback",null).get(0).path("id").isTextual()).isTrue();
        assertThatThrownBy(()->api.feedback(ordinary.context(),input.messageId(),new io.saasforge.app.im.web.ImRequests.Feedback(
                "feedback-user",io.saasforge.im.core.ImFeedback.Rating.POSITIVE,io.saasforge.im.core.ImFeedback.Reason.HELPFUL)))
                .isInstanceOf(ImException.class).hasMessage("IM_FEEDBACK_ANSWER_NOT_VISIBLE");
        var outsider=seedActor(scope,960322L);
        assertThatThrownBy(()->api.messageDiagnostics(outsider,answer.id(),0,20))
                .isInstanceOf(ImException.class).hasMessage("IM_MEMBERSHIP_REQUIRED");
        assertThatThrownBy(()->api.feedback(outsider,answer.id(),0,20))
                .isInstanceOf(ImException.class).hasMessage("IM_MEMBERSHIP_REQUIRED");
        var foreign=seedActor(new ImScope(970101L,970201L),970322L);
        assertThatThrownBy(()->api.messageDiagnostics(foreign,answer.id(),0,20))
                .isInstanceOf(ImException.class).hasMessage("IM_MESSAGE_NOT_FOUND");
        assertThatThrownBy(()->api.feedback(foreign,answer.id(),0,20))
                .isInstanceOf(ImException.class).hasMessage("IM_MESSAGE_NOT_FOUND");

        api.member(actor,conversation.id(),new io.saasforge.app.im.web.ImRequests.Member("960301",true,true));
        var mode=api.mode(actor,conversation.id(),new io.saasforge.app.im.web.ImRequests.Mode(
                io.saasforge.im.core.ImMode.WAIT_HUMAN,Long.toString(api.conversation(actor,conversation.id()).version())));
        api.mode(actor,conversation.id(),new io.saasforge.app.im.web.ImRequests.Mode(
                io.saasforge.im.core.ImMode.HUMAN,Long.toString(mode.version())));
        var overview=api.conversationOperations(actor,conversation.id());
        assertThat(overview.currentFeedback()).containsExactly(new io.saasforge.im.port.ImOperationalQueryPort.Count("NEGATIVE",1));
        assertThat(overview.feedbackRevisionCount()).isEqualTo(2);
        assertThat(overview.deliveryLatency().observedCount()).isOne();
        var replacementHandler=seedActor(scope,960321L);
        api.member(actor,conversation.id(),new io.saasforge.app.im.web.ImRequests.Member("960321",true,true));
        api.transfer(actor,conversation.id(),new io.saasforge.app.im.web.ImRequests.Transfer(
                "960321",Long.toString(api.conversation(actor,conversation.id()).version())));
        assertThatThrownBy(()->api.conversationOperations(actor,conversation.id()))
                .isInstanceOf(ImException.class).hasMessage("IM_ASSIGNED_HANDLER_REQUIRED");
        assertThat(api.conversationOperations(replacementHandler,conversation.id()).feedbackRevisionCount()).isEqualTo(2);

        var humanConversation=nativeConversation();
        api.member(actor,humanConversation.id(),new io.saasforge.app.im.web.ImRequests.Member("960320",true,false));
        api.member(actor,humanConversation.id(),new io.saasforge.app.im.web.ImRequests.Member("960301",true,true));
        var humanInput=api.send(ordinary.context(),humanConversation.id(),new io.saasforge.app.im.web.ImRequests.Send(
                "human-input-"+IDS.incrementAndGet(),ImContent.text("need a person"),ImVisibility.RECIPIENT,null));
        var humanMode=api.mode(actor,humanConversation.id(),new io.saasforge.app.im.web.ImRequests.Mode(
                io.saasforge.im.core.ImMode.WAIT_HUMAN,Long.toString(api.conversation(actor,humanConversation.id()).version())));
        api.mode(actor,humanConversation.id(),new io.saasforge.app.im.web.ImRequests.Mode(
                io.saasforge.im.core.ImMode.HUMAN,Long.toString(humanMode.version())));
        var human=api.humanReply(actor,humanConversation.id(),new io.saasforge.app.im.web.ImRequests.HumanReply(
                humanInput.dispatchId().toString(),"human-answer-"+IDS.incrementAndGet(),ImContent.text("human answer")));
        var humanDiagnostic=api.messageDiagnostics(ordinary.context(),human.messageId(),0,20);
        assertThat(humanDiagnostic.executionStatus()).isEqualTo(io.saasforge.im.port.ImOperationalQueryPort.ExecutionStatus.NOT_APPLICABLE);
        assertThat(humanDiagnostic.run()).isNull();
        assertThat(humanDiagnostic.delivery()).isNotNull();
        assertThat(api.feedback(ordinary.context(),human.messageId(),new io.saasforge.app.im.web.ImRequests.Feedback(
                "human-feedback",io.saasforge.im.core.ImFeedback.Rating.POSITIVE,io.saasforge.im.core.ImFeedback.Reason.HELPFUL)).revision()).isOne();
        api.member(actor,humanConversation.id(),new io.saasforge.app.im.web.ImRequests.Member("960320",false,false));
        assertThatThrownBy(()->api.messageDiagnostics(ordinary.context(),human.messageId(),0,20))
                .isInstanceOf(ImException.class).hasMessage("IM_MEMBERSHIP_REQUIRED");
        assertThatThrownBy(()->api.feedback(ordinary.context(),human.messageId(),0,20))
                .isInstanceOf(ImException.class).hasMessage("IM_MEMBERSHIP_REQUIRED");
        api.member(actor,humanConversation.id(),new io.saasforge.app.im.web.ImRequests.Member("960320",true,false));

        var heldConversation=nativeConversation();
        api.member(actor,heldConversation.id(),new io.saasforge.app.im.web.ImRequests.Member("960301",true,true));
        var heldInput=api.send(actor,heldConversation.id(),new io.saasforge.app.im.web.ImRequests.Send(
                "held-input-"+IDS.incrementAndGet(),ImContent.text("hold output"),ImVisibility.RECIPIENT,null));
        Long heldDispatchJob=job("DISPATCH",heldInput.dispatchId());
        worker.runById(heldDispatchJob);
        var heldDispatch=beans.getBean(ImDispatchRepository.class).findDispatch(scope,heldInput.dispatchId());
        var wait=api.mode(actor,heldConversation.id(),new io.saasforge.app.im.web.ImRequests.Mode(
                io.saasforge.im.core.ImMode.WAIT_HUMAN,Long.toString(api.conversation(actor,heldConversation.id()).version())));
        api.mode(actor,heldConversation.id(),new io.saasforge.app.im.web.ImRequests.Mode(
                io.saasforge.im.core.ImMode.HUMAN,Long.toString(wait.version())));
        worker.runById(jdbc.queryForObject("select async_job_id from agent_run where id=?",Long.class,heldDispatch.runId()));
        org.awaitility.Awaitility.await().atMost(Duration.ofSeconds(10)).untilAsserted(()->{
            worker.runById(heldDispatchJob);
            assertThat(api.messages(actor,heldConversation.id(),0,20)).hasSize(2);
        });
        var held=api.messages(actor,heldConversation.id(),0,20).getLast();
        assertThat(held.draft()).isTrue();
        assertThat(api.messageDiagnostics(actor,held.id(),0,20).run().id()).isEqualTo(heldDispatch.runId());
        assertThatThrownBy(()->api.feedback(actor,held.id(),new io.saasforge.app.im.web.ImRequests.Feedback(
                "held-feedback",io.saasforge.im.core.ImFeedback.Rating.POSITIVE,io.saasforge.im.core.ImFeedback.Reason.HELPFUL)))
                .isInstanceOf(ImException.class).hasMessage("IM_FEEDBACK_ANSWER_NOT_VISIBLE");

        beans.getBean(RefreshSessionService.class).revokeByPrincipal(scope.tenantId(),PrincipalType.SYS_USER,960320L,
                RefreshClientType.ADMIN_WEB,"im-flow-960201-web","operations session revocation");
        assertThatThrownBy(()->api.messageDiagnostics(ordinary.context(),answer.id(),0,20))
                .isInstanceOf(ImException.class).hasMessage("IM_IDENTITY_UNAVAILABLE");
        var renewedBase=beans.getBean(IamAuthenticationService.class).createSecurityContext(960320L,scope.tenantId(),
                new AppContext(scope.sourceAppId(),"im-flow-960201","IM Flow",0));
        var renewedSession=beans.getBean(RefreshSessionService.class).create(new CreateRefreshSessionCommand(
                renewedBase,RefreshClientType.ADMIN_WEB,"im-flow-960201-web", io.saasforge.authsession.domain.SessionAuthenticationOrigin.nativeAuthentication()));
        var renewed=renewedSession.context().withSessionId(renewedSession.sessionId());
        assertThat(api.messageDiagnostics(renewed,answer.id(),0,20).run().id()).isEqualTo(dispatch.runId());

        var revokedConversation=nativeConversation();
        api.member(actor,revokedConversation.id(),new io.saasforge.app.im.web.ImRequests.Member("960320",true,false));
        var revoked=api.send(renewed,revokedConversation.id(),new io.saasforge.app.im.web.ImRequests.Send(
                "scope-revoked-"+IDS.incrementAndGet(),ImContent.text("must not run"),ImVisibility.RECIPIENT,null));
        jdbc.update("delete from sys_role_data_scope where role_id=?",ordinary.roleId());
        var availability=http(renewed,"GET","/api/v1/im/availability",null);
        assertThat(availability.path("enabled").asBoolean()).isFalse();
        assertThat(availability.path("canReadFeedback").asBoolean()).isFalse();
        assertThatThrownBy(()->api.messageDiagnostics(renewed,answer.id(),0,20))
                .isInstanceOf(ImException.class).hasMessage("IM_PERMISSION_DENIED");
        assertThatThrownBy(()->api.feedback(renewed,answer.id(),0,20))
                .isInstanceOf(ImException.class).hasMessage("IM_PERMISSION_DENIED");
        worker.runById(job("DISPATCH",revoked.dispatchId()));
        var stopped=beans.getBean(ImDispatchRepository.class).findDispatch(scope,revoked.dispatchId());
        assertThat(stopped.state()).isEqualTo(io.saasforge.im.core.ImDispatchState.FAILED);
        assertThat(stopped.failureCode()).isEqualTo("IM_IDENTITY_REVOKED");
        assertThat(stopped.runId()).isNull();
    }
    @Test void conversationOperationsCountsActualRunOutcomesAndSeparatesUnknownDelivery()
            throws Exception {
        var conversation=nativeConversation();
        var unknown=completeSuccessfulDispatch(conversation.id(),"unknown acceptance");
        var rejected=completeSuccessfulDispatch(conversation.id(),"rejected delivery");
        var input=api.send(actor,conversation.id(),new io.saasforge.app.im.web.ImRequests.Send(
                "failed-outcome-"+IDS.incrementAndGet(),ImContent.text("fail without output"),ImVisibility.RECIPIENT,null));
        Long dispatchJob=job("DISPATCH",input.dispatchId());
        worker.runById(dispatchJob);
        var dispatch=beans.getBean(ImDispatchRepository.class).findDispatch(scope,input.dispatchId());
        model.permanentFailure.set(true);
        try {
            worker.runById(jdbc.queryForObject("select async_job_id from agent_run where id=?",Long.class,dispatch.runId()));
        } finally {
            model.permanentFailure.set(false);
        }
        assertThat(jdbc.queryForObject("select status from agent_run where id=?",String.class,dispatch.runId()))
                .isEqualTo("FAILED");
        org.awaitility.Awaitility.await().atMost(Duration.ofSeconds(10)).untilAsserted(()->{
            worker.runById(dispatchJob);
            assertThat(beans.getBean(ImDispatchRepository.class).findDispatch(scope,input.dispatchId()).state())
                    .isEqualTo(io.saasforge.im.core.ImDispatchState.COMPLETE);
        });
        assertThat(jdbc.queryForObject("select count(*) from im_delivery where dispatch_id=?",Integer.class,input.dispatchId()))
                .isZero();

        // An ambiguous failed SDK turn blocks further execution of that session.
        // Successful deliveries above therefore precede this failed turn.
        // These delivery terminal states are scoped persistence projections. The Agent runs above
        // are actual executed successes; this test does not claim an external transport round trip.
        jdbc.update("update im_delivery set state='UNKNOWN',terminal_at=now(),"
                + " unresolved_acceptance=true,failure_code='IM_RECEIPT_UNKNOWN' where id=?",
                unknown.deliveryId());
        jdbc.update("update im_delivery set state='REJECTED',terminal_at=now(),"
                + " unresolved_acceptance=false,failure_code='IM_REMOTE_REJECTED' where id=?",
                rejected.deliveryId());

        var cancelInput=api.send(actor,conversation.id(),new io.saasforge.app.im.web.ImRequests.Send(
                "cancel-outcome-"+IDS.incrementAndGet(),ImContent.text("cancel me"),ImVisibility.RECIPIENT,null));
        Long cancelDispatchJob=job("DISPATCH",cancelInput.dispatchId());
        worker.runById(cancelDispatchJob);
        var cancelDispatch=beans.getBean(ImDispatchRepository.class).findDispatch(scope,cancelInput.dispatchId());
        api.cancel(actor,conversation.id(),cancelInput.dispatchId());
        org.awaitility.Awaitility.await().atMost(Duration.ofSeconds(10)).untilAsserted(()->{
            worker.runById(cancelDispatchJob);
            assertThat(jdbc.queryForObject("select status from agent_run where id=?",String.class,
                    cancelDispatch.runId())).isIn("CANCEL_REQUESTED","CANCELLED");
        });
        if (jdbc.queryForObject("select status from agent_run where id=?",String.class,
                cancelDispatch.runId()).equals("CANCEL_REQUESTED")) {
            worker.runById(jdbc.queryForObject("select async_job_id from agent_run where id=?",Long.class,
                    cancelDispatch.runId()));
        }
        org.awaitility.Awaitility.await().atMost(Duration.ofSeconds(10)).untilAsserted(()->{
            worker.runById(cancelDispatchJob);
            assertThat(beans.getBean(ImDispatchRepository.class)
                    .findDispatch(scope,cancelInput.dispatchId()).state())
                    .isEqualTo(io.saasforge.im.core.ImDispatchState.COMPLETE);
        });
        assertThat(jdbc.queryForObject("select status from agent_run where id=?",String.class,
                cancelDispatch.runId())).isEqualTo("CANCELLED");

        var pendingInput=api.send(actor,conversation.id(),new io.saasforge.app.im.web.ImRequests.Send(
                "pending-outcome-"+IDS.incrementAndGet(),ImContent.text("leave queued"),ImVisibility.RECIPIENT,null));
        worker.runById(job("DISPATCH",pendingInput.dispatchId()));
        var pendingDispatch=beans.getBean(ImDispatchRepository.class).findDispatch(scope,pendingInput.dispatchId());
        assertThat(jdbc.queryForObject("select status from agent_run where id=?",String.class,
                pendingDispatch.runId())).isEqualTo("QUEUED");

        api.member(actor,conversation.id(),new io.saasforge.app.im.web.ImRequests.Member("960301",true,true));
        var waiting=api.mode(actor,conversation.id(),new io.saasforge.app.im.web.ImRequests.Mode(
                io.saasforge.im.core.ImMode.WAIT_HUMAN,Long.toString(api.conversation(actor,conversation.id()).version())));
        api.mode(actor,conversation.id(),new io.saasforge.app.im.web.ImRequests.Mode(
                io.saasforge.im.core.ImMode.HUMAN,Long.toString(waiting.version())));

        var overview=api.conversationOperations(actor,conversation.id());
        assertThat(overview.runs()).isEqualTo(new io.saasforge.im.port.ImOperationalQueryPort.RunOutcomes(
                5,2,1,1,0,1));
        assertThat(overview.dispatchAdmissionFailures()).isZero();
        assertThat(overview.deliveryRejections()).isOne();
        assertThat(overview.deliveryUnknownAcceptances()).isOne();
        assertThat(overview.failures()).isEqualTo(2);
        assertThat(overview.deliveries()).contains(
                new io.saasforge.im.port.ImOperationalQueryPort.Count("REJECTED",1),
                new io.saasforge.im.port.ImOperationalQueryPort.Count("UNKNOWN",1));
        var response=http(actor,"GET","/api/v1/im/conversations/"+conversation.id()+"/operations",null);
        assertThat(response.at("/runs/total").asLong()).isEqualTo(5);
        assertThat(response.at("/runs/succeeded").asLong()).isEqualTo(2);
        assertThat(response.at("/runs/failed").asLong()).isOne();
        assertThat(response.at("/runs/cancelled").asLong()).isOne();
        assertThat(response.at("/runs/unfinished").asLong()).isOne();
        assertThat(response.path("deliveryRejections").asLong()).isOne();
        assertThat(response.path("deliveryUnknownAcceptances").asLong()).isOne();
        assertThat(response.path("failures").asLong()).isEqualTo(2);
    }

    private record CompletedDispatch(Long dispatchId,Long runId,Long deliveryId) { }
    private CompletedDispatch completeSuccessfulDispatch(Long conversationId,String text) {
        var input=api.send(actor,conversationId,new io.saasforge.app.im.web.ImRequests.Send(
                "outcome-"+IDS.incrementAndGet(),ImContent.text(text),ImVisibility.RECIPIENT,null));
        Long dispatchJob=job("DISPATCH",input.dispatchId());
        worker.runById(dispatchJob);
        var dispatch=beans.getBean(ImDispatchRepository.class).findDispatch(scope,input.dispatchId());
        worker.runById(jdbc.queryForObject("select async_job_id from agent_run where id=?",Long.class,
                dispatch.runId()));
        org.awaitility.Awaitility.await().atMost(Duration.ofSeconds(10)).untilAsserted(()->{
            worker.runById(dispatchJob);
            assertThat(beans.getBean(ImDispatchRepository.class)
                    .findDispatch(scope,input.dispatchId()).state())
                    .isEqualTo(io.saasforge.im.core.ImDispatchState.COMPLETE);
        });
        return new CompletedDispatch(input.dispatchId(),dispatch.runId(),jdbc.queryForObject(
                "select id from im_delivery where tenant_id=? and source_app_id=? and dispatch_id=?",
                Long.class,scope.tenantId(),scope.sourceAppId(),input.dispatchId()));
    }
    @Test void ordinaryBusinessBearerNeedsExplicitSendAndAgentRunGrants() throws Exception {
        var conversation=nativeConversation();
        var grant=ordinary(960309L,Set.of("im:message:send","agent:thread:run","im:conversation:read"));
        var ordinary=grant.context();
        Long roleId=grant.roleId();
        try {
            api.member(actor,conversation.id(),new io.saasforge.app.im.web.ImRequests.Member("960309",true,false));
            assertThat(http(ordinary,"GET","/api/v1/im/availability",null).path("canSend").asBoolean()).isTrue();
            http(ordinary,"POST","/api/v1/im/conversations/"+conversation.id()+"/messages",new io.saasforge.app.im.web.ImRequests.Send("ordinary-"+IDS.incrementAndGet(),ImContent.text("hello"),ImVisibility.RECIPIENT,null));
            jdbc.update("delete from sys_role_permission where role_id=? and permission_id in(select id from sys_permission where permission_code='agent:thread:run')",roleId);
            assertThat(http(ordinary,"GET","/api/v1/im/availability",null).path("canSend").asBoolean()).isFalse();
            mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/api/v1/im/conversations/"+conversation.id()+"/messages")
                    .header("Authorization","Bearer "+beans.getBean(io.saasforge.app.auth.token.AuthTokenService.class).issueToken(ordinary).accessToken())
                    .contentType(org.springframework.http.MediaType.APPLICATION_JSON).content("{\"messageKey\":\"revoked-grant\",\"content\":{\"parts\":[{\"kind\":\"TEXT\",\"text\":\"input\"}]}}"))
                    .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isForbidden());
        } finally { jdbc.update("delete from sys_role_permission where role_id=?",roleId); }
    }
    @Test void realBearerHttpConfigBindingsSignedIngressAndScopeProjectionAreUsable() throws Exception {
        var channel=http(actor,"POST","/api/v1/im/channels",ImCredentialFixture.signed(beans, actor, definitionId));
        assertThat(channel.path("id").isTextual()).isTrue();
        Long channelId=Long.valueOf(channel.path("id").asText());
        var target=seedActor(scope,960307L);
        var pending=http(actor,"POST","/api/v1/im/channels/"+channelId+"/bindings/propose",new io.saasforge.app.im.web.ImRequests.ProposeBinding("external-fixture", "960307"));
        assertThat(pending.path("status").asText()).isEqualTo("PENDING");
        var own=http(target,"GET","/api/v1/im/bindings",null);
        assertThat(own.toString()).contains(pending.path("id").asText()).doesNotContain("sessionId","identityReference");
        var active=http(target,"POST","/api/v1/im/bindings/"+pending.path("id").asText()+"/activate",null);
        assertThat(active.path("status").asText()).isEqualTo("ACTIVE");
        byte[] raw=new tools.jackson.databind.json.JsonMapper().writeValueAsBytes(new io.saasforge.app.im.web.ImRequests.Webhook("external-message-"+IDS.incrementAndGet(),"external-conversation-"+IDS.incrementAndGet(),"external-fixture",ImContent.text("signed input")));
        var protocol=beans.getBean(io.saasforge.app.im.channel.ImSignedProtocol.class);
        String timestamp=Long.toString(Instant.now().getEpochSecond());
        String signature=protocol.sign(java.util.Base64.getDecoder().decode("MDEyMzQ1Njc4OWFiY2RlZjAxMjM0NTY3ODlhYmNkZWY="),"message","POST",channel.path("publicKey").asText(),timestamp,raw);
        var request=org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/api/v1/im/webhooks/"+channel.path("publicKey").asText())
                .header("X-Im-Timestamp",timestamp).header("X-Im-Signature",signature).contentType(org.springframework.http.MediaType.APPLICATION_JSON).content(raw);
        var accepted=mvc.perform(request).andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isOk()).andReturn();
        var first=new tools.jackson.databind.json.JsonMapper().readTree(accepted.getResponse().getContentAsByteArray()).path("data");
        var replay=mvc.perform(request).andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isOk()).andReturn();
        var replayed=new tools.jackson.databind.json.JsonMapper().readTree(replay.getResponse().getContentAsByteArray()).path("data");
        assertThat(replayed.path("messageId")).isEqualTo(first.path("messageId"));
        assertThat(replayed.path("replayed").asBoolean()).isTrue();
        assertThat(jdbc.queryForObject("select requested_by from im_dispatch where id=?",Long.class,Long.valueOf(first.path("dispatchId").asText()))).isEqualTo(960307L);
        var selectedAlias = beans.getBean(AgentAliasRepository.class).findVisibleByCode(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(MetadataOwner.tenant(actor.appId(), actor.tenantId())), definitionId, "main").orElseThrow();
        var selectedRoute = http(actor, "GET", "/api/v1/im/routes?after=" + (selectedAlias.id() - 1) + "&limit=1", null);
        assertThat(selectedRoute).hasSize(1);
        assertThat(selectedRoute.get(0).path("definitionId").asText()).isEqualTo(definitionId.toString());
        assertThat(http(actor,"GET","/api/v1/im/users",null).toString()).contains("displayName").doesNotContain("password","session");
        var other=seedActor(new ImScope(970101L,970201L),970308L);
        assertThat(http(other,"GET","/api/v1/im/bindings",null)).isEmpty();
        http(target,"POST","/api/v1/im/bindings/"+pending.path("id").asText()+"/revoke",null);
        mvc.perform(request).andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isForbidden());
    }
    @Test void channelMutationReturnsItsCommittedProjectionWhenAnotherWriteImmediatelyFollows() {
        var ids = new java.util.concurrent.atomic.AtomicLong(IDS.incrementAndGet());
        var actual = beans.getBean(ImTransactions.class).operations();
        var interleaved = new org.springframework.transaction.support.TransactionOperations() {
            @Override public <T> T execute(org.springframework.transaction.support.TransactionCallback<T> action) {
                var committed = actual.execute(action);
                assertThat(org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
                assertThat(jdbc.update("""
                        update im_channel set status='DISABLED',version=version+1
                        where tenant_id=? and source_app_id=? and id=?
                        """, scope.tenantId(), scope.sourceAppId(), ids.get())).isEqualTo(1);
                return committed;
            }
        };
        var alternate = channelApi(beans.getBean(ImConfigurationRepository.class), interleaved, ids::get);
        var request = ImCredentialFixture.signed(beans, actor, definitionId);
        var created = alternate.createChannel(actor, request);
        assertThat(created.status()).isEqualTo(io.saasforge.im.core.ImChannelStatus.ACTIVE);
        assertThat(created.version()).isZero();
        assertThat(created.ingressCredentialId().toString()).isEqualTo(request.ingressCredentialId());
        assertThat(created.outboundCredentialId().toString()).isEqualTo(request.outboundCredentialId());
        assertThat(jdbc.queryForObject("select version from im_channel where id=?", Long.class, created.id())).isEqualTo(1L);

        var enabled = alternate.status(actor, created.id(), new ImRequests.ChannelStatus(
                io.saasforge.im.core.ImChannelStatus.ACTIVE, "1"));
        assertThat(enabled.status()).isEqualTo(io.saasforge.im.core.ImChannelStatus.ACTIVE);
        assertThat(enabled.version()).isEqualTo(2L);
        assertThat(jdbc.queryForObject("select version from im_channel where id=?", Long.class, created.id())).isEqualTo(3L);

        String replacement = ImCredentialFixture.create(beans, actor, ImCredentialFixture.KEY);
        var rebound = alternate.bindChannelCredentials(actor, created.id(),
                new ImRequests.ChannelCredentials("3", request.ingressCredentialId(), replacement));
        assertThat(rebound.version()).isEqualTo(4L);
        assertThat(rebound.outboundCredentialId().toString()).isEqualTo(replacement);
        assertThat(jdbc.queryForObject("select version from im_channel where id=?", Long.class, created.id())).isEqualTo(5L);
    }

    @Test void channelPageReadsTheRowAndItsCredentialSlotsUnderTheSameOwnerFence() throws Exception {
        var request = ImCredentialFixture.signed(beans, actor, definitionId);
        var created = api.createChannel(actor, request);
        var replacement = ImCredentialFixture.create(beans, actor, ImCredentialFixture.KEY);
        var actual = beans.getBean(ImConfigurationRepository.class);
        var writer = new java.util.concurrent.atomic.AtomicReference<java.util.concurrent.Future<ImApiService.ChannelView>>();
        var writerStarted = new java.util.concurrent.CountDownLatch(1);
        var sql = beans.getBean(ImTransactions.class).operations();
        try (var executor = java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor()) {
            var repository = (ImConfigurationRepository) java.lang.reflect.Proxy.newProxyInstance(
                    ImConfigurationRepository.class.getClassLoader(), new Class<?>[]{ImConfigurationRepository.class},
                    (proxy, method, args) -> {
                        Object selected;
                        try { selected = method.invoke(actual, args); }
                        catch (java.lang.reflect.InvocationTargetException failure) { throw failure.getCause(); }
                        if (method.getName().startsWith("channels")) {
                            writer.set(executor.submit(() -> {
                                writerStarted.countDown();
                                return api.bindChannelCredentials(actor, created.id(),
                                        new ImRequests.ChannelCredentials("0", request.ingressCredentialId(), replacement));
                            }));
                            assertThat(writerStarted.await(3, java.util.concurrent.TimeUnit.SECONDS)).isTrue();
                            if (org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive()) {
                                org.awaitility.Awaitility.await().atMost(Duration.ofSeconds(5)).until(() -> {
                                    jdbc.execute("select pg_stat_clear_snapshot()");
                                    return Boolean.TRUE.equals(jdbc.queryForObject("""
                                            select exists(select 1 from pg_stat_activity where wait_event_type='Lock'
                                                and query like '%FROM im_channel WHERE tenant_id = %FOR UPDATE%')
                                            """, Boolean.class));
                                });
                            } else {
                                writer.get().get(5, java.util.concurrent.TimeUnit.SECONDS);
                            }
                        }
                        return selected;
                    });
            var alternate = channelApi(repository, sql, IDS::incrementAndGet);
            var snapshot = alternate.channels(actor, created.id() - 1, 1).getFirst();
            assertThat(snapshot.version()).isZero();
            assertThat(snapshot.outboundCredentialId().toString()).isEqualTo(request.outboundCredentialId());
            assertThat(writer.get().get(5, java.util.concurrent.TimeUnit.SECONDS).outboundCredentialId().toString())
                    .isEqualTo(replacement);
        }
    }

    private ImApiService channelApi(ImConfigurationRepository channels,
            org.springframework.transaction.support.TransactionOperations transactions, java.util.function.Supplier<Long> ids) {
        var policy = beans.getBean(ImApplicationPolicy.class);
        var managed = beans.getBean(ManagedImChannelCredentials.class);
        var configurations = new io.saasforge.im.application.ImConfigurationService(channels, policy,
                beans.getBean(ImIdentityPort.class), managed, transactions, ids, beans.getBean(ImClock.class).clock());
        return new ImApiService(policy, configurations, channels, null, null, null, beans.getBean(ImUiQueries.class),
                null, null, null, managed, beans.getBean(ImDestinationPolicy.class), null, null);
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(booleans = {false, true})
    void knownUnsentRotationRetriesTheSameDeliveryWithTheFreshKey(boolean afterAdmission) throws Exception {
        var channel = api.createChannel(actor, ImCredentialFixture.signed(beans, actor, definitionId));
        Long deliveryId = signedHumanReply(channel);
        byte[] newKey = java.util.Base64.getDecoder().decode("AQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQE=");
        String stable = jdbc.queryForObject("select delivery_key from im_delivery where id=?", String.class, deliveryId);
        var calls = new java.util.concurrent.atomic.AtomicInteger();
        var failure = new java.util.concurrent.atomic.AtomicReference<Throwable>();
        var server = com.sun.net.httpserver.HttpServer.create(new java.net.InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/delivery", exchange -> {
            try (exchange) {
                calls.incrementAndGet();
                var headers = exchange.getRequestHeaders();
                String timestamp = headers.getFirst("X-Im-Timestamp");
                assertThat(headers.getFirst("Idempotency-Key")).isEqualTo(stable);
                assertThat(headers.getFirst("X-Im-Signature")).isEqualTo(exactSignature(newKey, "delivery", channel.publicKey(),
                        timestamp, exchange.getRequestBody().readAllBytes()));
                byte[] receipt = ("{\"deliveryKey\":\"" + stable + "\",\"outcome\":\"ACCEPTED\","
                        + "\"receipt\":\"fresh-material\",\"recipientApplied\":true}").getBytes(java.nio.charset.StandardCharsets.UTF_8);
                exchange.getResponseHeaders().set("X-Im-Timestamp", timestamp);
                exchange.getResponseHeaders().set("X-Im-Signature", exactSignature(newKey, "receipt", channel.publicKey(), timestamp, receipt));
                exchange.sendResponseHeaders(200, receipt.length);
                exchange.getResponseBody().write(receipt);
            } catch (Throwable problem) {
                failure.set(problem);
            }
        });
        server.start();
        try {
            var json = new tools.jackson.databind.json.JsonMapper();
            var transport = new PinnedImHttpTransport();
            var observed = new java.util.concurrent.atomic.AtomicReference<CredentialMaterialLease>();
            var keys = afterAdmission ? changeAfterAdmission(() -> rotate(channel.outboundCredentialId(), 0), observed)
                    : beans.getBean(ManagedImChannelCredentials.class);
            var adapter = new SignedImDeliveryAdapter(beans.getBean(ImConfigurationRepository.class),
                    keys, beans.getBean(ImDestinationPolicy.class), request -> {
                        assertThat(request.uri().toASCIIString()).isEqualTo(ImCredentialFixture.URL);
                        return transport.post(new ImHttpTransport.Request(
                                java.net.URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/delivery"),
                                List.of(java.net.InetAddress.getLoopbackAddress()), request.headers(), request.body(), request.timeout()));
                    }, json, beans.getBean(ImClock.class).clock());
            var service = deliveryService(delivery -> {
                if (!afterAdmission && delivery.claim().attempt() == 1) rotate(channel.outboundCredentialId(), 0);
                return adapter.deliver(delivery);
            });
            service.tick(scope, deliveryId);
            assertThat(calls).hasValue(0);
            if (afterAdmission) {
                assertThat(observed.get()).isNotNull();
                org.mockito.Mockito.verify(observed.get(), org.mockito.Mockito.never()).material();
            }
            assertThat(jdbc.queryForMap("select state,signing_dispatched_attempt,unresolved_acceptance from im_delivery where id=?", deliveryId))
                    .containsEntry("state", "RETRYABLE").containsEntry("signing_dispatched_attempt", null)
                    .containsEntry("unresolved_acceptance", false);
            assertThat(jdbc.queryForObject("select next_attempt_at>now() from im_delivery where id=?", Boolean.class, deliveryId)).isTrue();
            jdbc.update("update im_delivery set next_attempt_at=now()-interval '1 second' where id=?", deliveryId);
            service.tick(scope, deliveryId);
            assertThat(failure.get()).isNull();
            assertThat(calls).hasValue(1);
            assertThat(jdbc.queryForMap("select state,receipt,delivery_key,signing_dispatched_attempt from im_delivery where id=?", deliveryId))
                    .containsEntry("state", "ACCEPTED").containsEntry("receipt", "fresh-material")
                    .containsEntry("delivery_key", stable).containsEntry("signing_dispatched_attempt", 2);
        } finally {
            server.stop(0);
        }
    }

    @Test void revokedOutboundLeaseCannotReadMaterialOrRetry() throws Exception {
        var channel = api.createChannel(actor, ImCredentialFixture.signed(beans, actor, definitionId));
        Long id = signedHumanReply(channel);
        var observed = new java.util.concurrent.atomic.AtomicReference<CredentialMaterialLease>();
        var keys = changeAfterAdmission(() -> beans.getBean(CredentialManagementService.class).changeStatus(actor,
                new CredentialScope(actor.appId(), actor.tenantId()), channel.outboundCredentialId(), 0, CredentialStatus.REVOKED), observed);
        var adapter = new SignedImDeliveryAdapter(beans.getBean(ImConfigurationRepository.class), keys,
                beans.getBean(ImDestinationPolicy.class), request -> { throw new AssertionError("revoked attempt entered transport"); },
                new tools.jackson.databind.json.JsonMapper(), beans.getBean(ImClock.class).clock());
        deliveryService(adapter).tick(scope, id);
        assertThat(observed.get()).isNotNull();
        org.mockito.Mockito.verify(observed.get(), org.mockito.Mockito.never()).material();
        assertThat(jdbc.queryForMap("select state,signing_dispatched_attempt from im_delivery where id=?", id))
                .containsEntry("state", "REJECTED").containsEntry("signing_dispatched_attempt", null);
    }

    @Test void rotationKeepsAnEarlierUnresolvedAcceptanceUnknown() throws Exception {
        var channel = api.createChannel(actor, ImCredentialFixture.signed(beans, actor, definitionId));
        Long id = signedHumanReply(channel);
        var calls = new java.util.concurrent.atomic.AtomicInteger();
        var adapter = new SignedImDeliveryAdapter(beans.getBean(ImConfigurationRepository.class),
                beans.getBean(ManagedImChannelCredentials.class), beans.getBean(ImDestinationPolicy.class), request -> {
                    calls.incrementAndGet();
                    return new ImHttpTransport.Response(503, Map.of(), new byte[0]);
                }, new tools.jackson.databind.json.JsonMapper(), beans.getBean(ImClock.class).clock());
        var service = deliveryService(delivery -> {
            if (delivery.claim().attempt() == 2) rotate(channel.outboundCredentialId(), 0);
            return adapter.deliver(delivery);
        });
        service.tick(scope, id);
        assertThat(calls).hasValue(1);
        assertThat(jdbc.queryForMap("select state,unresolved_acceptance from im_delivery where id=?", id))
                .containsEntry("state", "RETRYABLE").containsEntry("unresolved_acceptance", true);
        jdbc.update("update im_delivery set next_attempt_at=now()-interval '1 second' where id=?", id);
        service.tick(scope, id);
        assertThat(calls).hasValue(1);
        assertThat(jdbc.queryForMap("select state,signing_dispatched_attempt,unresolved_acceptance from im_delivery where id=?", id))
                .containsEntry("state", "UNKNOWN").containsEntry("signing_dispatched_attempt", 1)
                .containsEntry("unresolved_acceptance", true);
    }

    private ManagedImChannelCredentials changeAfterAdmission(Runnable change,
            java.util.concurrent.atomic.AtomicReference<CredentialMaterialLease> observed) {
        var vault = org.mockito.Mockito.spy(beans.getBean(CredentialAccessService.class));
        org.mockito.Mockito.doAnswer(call -> {
            var lease = (CredentialMaterialLease) call.callRealMethod();
            if (observed.get() != null) return lease;
            var watched = org.mockito.Mockito.spy(lease);
            observed.set(watched);
            change.run();
            return watched;
        }).when(vault).openMaterial(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.anyLong(),
                org.mockito.ArgumentMatchers.any());
        var protocol = beans.getBean(ImSignedProtocol.class);
        return new ManagedImChannelCredentials(beans.getBean(ImChannelCredentialSlots.class), beans.getBean(ImOutboundClaimStore.class),
                beans.getBean(ImChannelCredentialAuthority.class), beans.getBean(CredentialRepository.class),
                beans.getBean(CredentialBindingRepository.class), beans.getBean(CredentialBindingService.class), vault,
                beans.getBean(CredentialUnitOfWork.class), protocol, new ImHttpReceipt(protocol, new tools.jackson.databind.json.JsonMapper()),
                beans.getBean(ImClock.class).clock());
    }

    @Test void managedChannelWritesAndViewsEnforceScopedCredentialAuthority() throws Exception {
        var selection = ImCredentialFixture.signed(beans, actor, definitionId);
        var channel = api.createChannel(actor, selection);
        assertThat(channel.ingressCredentialId().toString()).isEqualTo(selection.ingressCredentialId());
        assertThat(channel.outboundCredentialId().toString()).isEqualTo(selection.outboundCredentialId());

        var limited = ordinary(scope, IDS.incrementAndGet(), Set.of("im:channel:manage")).context();
        var view = http(limited, "GET", "/api/v1/im/channels?after=" + (channel.id() - 1) + "&limit=1", null).get(0);
        assertThat(view.path("ingressConfigured").asBoolean()).isTrue();
        assertThat(view.path("outboundConfigured").asBoolean()).isTrue();
        assertThat(view.path("ingressCredentialId").isNull()).isTrue();
        assertThat(view.path("outboundCredentialId").isNull()).isTrue();
        assertThat(view.toString()).doesNotContain(ImCredentialFixture.KEY, "secretReference", "bindingGeneration");

        var other = seedActor(new ImScope(970101L, 970201L), IDS.incrementAndGet());
        var foreign = ImCredentialFixture.create(beans, other, ImCredentialFixture.KEY);
        long count = jdbc.queryForObject("select count(*) from im_channel where tenant_id=? and source_app_id=?",
                Long.class, scope.tenantId(), scope.sourceAppId());
        var bad = new ImRequests.CreateChannel(ImChannelType.SIGNED_HTTP, definitionId.toString(), "main",
                selection.ingressCredentialId(), ImCredentialFixture.URL, true, foreign);
        assertThatThrownBy(() -> api.createChannel(actor, bad)).hasMessage("IM_CHANNEL_CREDENTIAL_DENIED");
        assertThat(jdbc.queryForObject("select count(*) from im_channel where tenant_id=? and source_app_id=?",
                Long.class, scope.tenantId(), scope.sourceAppId())).isEqualTo(count);

        for (int invalidSize : List.of(31, 65)) {
            String tooShortOrLong = java.util.Base64.getEncoder().encodeToString(new byte[invalidSize]);
            var invalid = ImCredentialFixture.create(beans, actor, tooShortOrLong);
            assertThatThrownBy(() -> api.bindChannelCredentials(actor, channel.id(), new ImRequests.ChannelCredentials(
                    "0", selection.ingressCredentialId(), invalid))).hasMessage("IM_CHANNEL_SIGNING_MATERIAL_INVALID");
            assertThat(api.channels(actor, channel.id() - 1, 1).getFirst().outboundCredentialId()).isEqualTo(channel.outboundCredentialId());
            assertThatThrownBy(() -> beans.getBean(CredentialManagementService.class).rotate(actor, new RotateCredentialCommand(
                    new CredentialScope(actor.appId(), actor.tenantId()), channel.outboundCredentialId(), 0,
                    new CredentialMaterial.SigningKey(CredentialMaterial.SigningAlgorithm.NATIVE_HMAC_SHA256, tooShortOrLong), null)))
                    .hasMessage("IM_CHANNEL_SIGNING_MATERIAL_INVALID");
        }

        var newOutbound = ImCredentialFixture.create(beans, actor, ImCredentialFixture.KEY);
        var updated = http(actor, "POST", "/api/v1/im/channels/" + channel.id() + "/credentials",
                new ImRequests.ChannelCredentials("0", selection.ingressCredentialId(), newOutbound));
        assertThat(updated.path("version").asText()).isEqualTo("1");
        assertThat(updated.path("ingressCredentialId").asText()).isEqualTo(selection.ingressCredentialId());
        assertThat(updated.path("outboundCredentialId").asText()).isEqualTo(newOutbound);
        assertThatThrownBy(() -> api.bindChannelCredentials(actor, channel.id(), new ImRequests.ChannelCredentials(
                "0", selection.ingressCredentialId(), selection.outboundCredentialId()))).hasMessage("IM_CONCURRENT_CHANGE");
    }

    @Test void selfBindingProofIsSingleUseAfterRevocationAndANewProofCanBind() throws Exception {
        var channel = api.createChannel(actor, ImCredentialFixture.signed(beans, actor, definitionId));
        String subject = "self-replay";
        byte[] key = java.util.Base64.getDecoder().decode(ImCredentialFixture.KEY);
        byte[] claim = io.saasforge.app.im.channel.SignedImBindingProofVerifier.claim(actor, subject);
        long seconds = Instant.now().getEpochSecond();
        String first = Long.toString(seconds);
        var original = new ImRequests.BindSelf(subject, first + ":" + exactSignature(key, "binding", channel.publicKey(), first, claim));
        var bound = api.bindSelf(actor, channel.id(), original);
        assertThat(bound.status()).isEqualTo("ACTIVE");
        api.revokeBinding(actor, bound.id());
        assertThatThrownBy(() -> api.bindSelf(actor, channel.id(), original))
                .hasMessage("IM_BINDING_PROOF_REPLAYED");
        String next = Long.toString(seconds + 1);
        var fresh = new ImRequests.BindSelf(subject, next + ":" + exactSignature(key, "binding", channel.publicKey(), next, claim));
        assertThat(api.bindSelf(actor, channel.id(), fresh).status()).isEqualTo("ACTIVE");
    }

    @Test void managedSignedClaimProducesOneExactTlsRequestAndRejectsForgedOrExpiredAuthority() throws Exception {
        var ingressKey = ImCredentialFixture.create(beans, actor, ImCredentialFixture.KEY);
        byte[] outboundBytes = "separate-outbound-key-32-bytes!!".getBytes(java.nio.charset.StandardCharsets.US_ASCII);
        assertThat(outboundBytes).hasSize(32);
        String encoded = java.util.Base64.getEncoder().encodeToString(outboundBytes);
        var outboundKey = ImCredentialFixture.create(beans, actor, encoded);
        var channel = api.createChannel(actor, new ImRequests.CreateChannel(ImChannelType.SIGNED_HTTP,
                definitionId.toString(), "main", ingressKey, ImCredentialFixture.URL, false, outboundKey));
        var deliveryId = signedHumanReply(channel);
        var tls = io.saasforge.testsupport.ControlledHttpsIdentity.create(List.of("im-fixture.test"));
        var server = com.sun.net.httpserver.HttpsServer.create(new java.net.InetSocketAddress("127.0.0.1", 0), 0);
        var failure = new java.util.concurrent.atomic.AtomicReference<Throwable>();
        var calls = new java.util.concurrent.atomic.AtomicInteger();
        var inside = new java.util.concurrent.CountDownLatch(1);
        var release = new java.util.concurrent.CountDownLatch(1);
        server.setHttpsConfigurator(new com.sun.net.httpserver.HttpsConfigurator(tls.sslContext()));
        server.createContext("/delivery", exchange -> {
            try (exchange) {
                calls.incrementAndGet();
                byte[] body = exchange.getRequestBody().readAllBytes();
                var headers = exchange.getRequestHeaders();
                String time = headers.getFirst("X-Im-Timestamp");
                assertThat(headers.getFirst("X-Im-Channel")).isEqualTo(channel.publicKey());
                assertThat(headers.getFirst("X-Im-Signature")).isEqualTo(exactSignature(outboundBytes, "delivery", channel.publicKey(), time, body));
                var parsed = new tools.jackson.databind.json.JsonMapper().readTree(body);
                assertThat(parsed.path("recipient").asText()).isEqualTo("managed-recipient");
                assertThat(parsed.path("content").path("parts").get(0).path("text").asText()).isEqualTo("managed output");
                assertThat(parsed.toString()).doesNotContain(encoded, "credentialId", "claimToken", "tenantId", "sourceAppId");
                String key = headers.getFirst("Idempotency-Key");
                assertThat(parsed.path("deliveryKey").asText()).isEqualTo(key);
                inside.countDown();
                assertThat(release.await(5, java.util.concurrent.TimeUnit.SECONDS)).isTrue();
                byte[] receipt = ("{\"deliveryKey\":\"" + key + "\",\"outcome\":\"ACCEPTED\","
                        + "\"receipt\":\"managed-receipt\",\"recipientApplied\":true}").getBytes(java.nio.charset.StandardCharsets.UTF_8);
                exchange.getResponseHeaders().set("X-Im-Timestamp", time);
                exchange.getResponseHeaders().set("X-Im-Signature", exactSignature(outboundBytes, "receipt", channel.publicKey(), time, receipt));
                exchange.sendResponseHeaders(200, receipt.length);
                exchange.getResponseBody().write(receipt);
            } catch (Throwable problem) {
                failure.set(problem);
                inside.countDown();
            }
        });
        server.start();
        try (tls; var executors = java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor()) {
            var pinned = new PinnedImHttpTransport(tls.sslContext());
            var json = new tools.jackson.databind.json.JsonMapper();
            var clock = beans.getBean(ImClock.class).clock();
            var adapter = new SignedImDeliveryAdapter(beans.getBean(ImConfigurationRepository.class),
                    beans.getBean(ManagedImChannelCredentials.class), beans.getBean(ImDestinationPolicy.class), request -> {
                        assertThat(org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
                        assertThat(request.uri().toASCIIString()).isEqualTo(ImCredentialFixture.URL);
                        return pinned.post(new ImHttpTransport.Request(
                                java.net.URI.create("https://im-fixture.test:" + server.getAddress().getPort() + "/delivery"),
                                List.of(java.net.InetAddress.getLoopbackAddress()), request.headers(), request.body(), request.timeout()));
                    }, json, clock);
            var deliveryService = deliveryService(delivery -> {
                var claim = delivery.claim();
                assertThat(jdbc.queryForObject("select claim_token from im_delivery where id=?", String.class, claim.id()))
                        .isEqualTo(claim.token());
                var wrongToken = new ImDeliveryPort.Claim(claim.id(), claim.version(), claim.attempt(), "forged", claim.until());
                assertThat(adapter.deliver(deliveryWithClaim(delivery, wrongToken)).outcome()).isEqualTo(ImDeliveryPort.Outcome.REJECTED);
                var wrongAttempt = new ImDeliveryPort.Claim(claim.id(), claim.version(), claim.attempt() + 1, claim.token(), claim.until());
                assertThat(adapter.deliver(deliveryWithClaim(delivery, wrongAttempt)).outcome()).isEqualTo(ImDeliveryPort.Outcome.REJECTED);
                var wrongUntil = new ImDeliveryPort.Claim(claim.id(), claim.version(), claim.attempt(), claim.token(), clock.instant().minusSeconds(1));
                assertThat(adapter.deliver(deliveryWithClaim(delivery, wrongUntil)).outcome()).isEqualTo(ImDeliveryPort.Outcome.REJECTED);
                var forged = new ImDeliveryPort.Delivery(new ImScope(scope.tenantId(), scope.sourceAppId() + 1),
                        delivery.channel(), delivery.conversationId(), delivery.messageId(), delivery.recipientId(),
                        delivery.externalConversationKey(), delivery.identityReference(), delivery.externalBindingId(),
                        delivery.deliveryKey(), delivery.content(), delivery.recipientSessionId(), claim);
                assertThat(adapter.deliver(forged).outcome()).isEqualTo(ImDeliveryPort.Outcome.REJECTED);
                var wrongBody = new ImDeliveryPort.Delivery(scope, delivery.channel(), delivery.conversationId(), delivery.messageId(),
                        delivery.recipientId(), delivery.externalConversationKey(), delivery.identityReference(), delivery.externalBindingId(),
                        delivery.deliveryKey(), ImContent.text("wrong persisted message"), delivery.recipientSessionId(), claim);
                assertThat(adapter.deliver(wrongBody).outcome()).isEqualTo(ImDeliveryPort.Outcome.REJECTED);
                var expiredUntil = jdbc.queryForObject("""
                        update im_delivery set claim_until=clock_timestamp()-interval '1 second' where id=? returning claim_until
                        """, java.time.OffsetDateTime.class, claim.id());
                var expired = new ImDeliveryPort.Claim(claim.id(), claim.version(), claim.attempt(), claim.token(), expiredUntil.toInstant());
                assertThat(adapter.deliver(deliveryWithClaim(delivery, expired)).outcome()).isEqualTo(ImDeliveryPort.Outcome.REJECTED);
                jdbc.update("update im_delivery set claim_until=? where id=?", java.sql.Timestamp.from(claim.until()), claim.id());
                var first = executors.submit(() -> adapter.deliver(delivery));
                try {
                    assertThat(inside.await(5, java.util.concurrent.TimeUnit.SECONDS)).isTrue();
                    assertThat(failure.get()).isNull();
                    assertThat(adapter.deliver(delivery).outcome()).isEqualTo(ImDeliveryPort.Outcome.REJECTED);
                    assertThat(calls).hasValue(1);
                    release.countDown();
                    return first.get(5, java.util.concurrent.TimeUnit.SECONDS);
                } catch (Exception exception) {
                    throw new AssertionError(exception);
                } finally {
                    release.countDown();
                }
            });
            deliveryService.tick(scope, deliveryId);
            assertThat(failure.get()).isNull();
            assertThat(calls).hasValue(1);
            assertThat(jdbc.queryForMap("select state,receipt,signing_dispatched_attempt from im_delivery where id=?", deliveryId))
                    .containsEntry("state", "ACCEPTED").containsEntry("receipt", "managed-receipt")
                    .containsEntry("signing_dispatched_attempt", 1);
            assertThat(jdbc.queryForObject("""
                    select count(*) from credential_use_log where admission_phase='DISPATCH_ADMITTED' and execution_reference=?
                        and source_app_id=? and execution_tenant_id=? and actor_type='SYSTEM' and actor_id is null
                    """, Integer.class, "im:delivery:" + deliveryId + ":1", scope.sourceAppId(), scope.tenantId())).isEqualTo(1);
        } finally {
            release.countDown();
            server.stop(0);
        }
    }

    @Test void rotationAfterVerificationCannotCommitSignedIngressOrReviveAClaimPinnedToThePriorKey() throws Exception {
        var channel = api.createChannel(actor, ImCredentialFixture.signed(beans, actor, definitionId));
        var deliveryId = signedHumanReply(channel);
        var ordinaryAdapter = beans.getBean(SignedImDeliveryAdapter.class);
        var service = deliveryService(delivery -> {
            rotate(channel.outboundCredentialId(), 0);
            return ordinaryAdapter.deliver(delivery);
        });
        service.tick(scope, deliveryId);
        assertThat(jdbc.queryForMap("select state,signing_dispatched_attempt from im_delivery where id=?", deliveryId))
                .containsEntry("state", "RETRYABLE").containsEntry("signing_dispatched_attempt", null);

        var managed = beans.getBean(ManagedImChannelCredentials.class);
        var rotating = new ImSignedChannelKeys() {
            @Override public ImVerifiedChannelProof verify(ImChannel row, SecurityContext requester, ImSignedProtocol.VerificationWindow window,
                    java.util.function.Consumer<byte[]> check) {
                var verified = managed.verify(row, requester, window, check);
                rotate(channel.ingressCredentialId(), 0);
                return verified;
            }

            @Override public ImDeliveryPort.Result send(ImDeliveryPort.Delivery delivery, ImExternalBinding recipient,
                    byte[] body, SignedTransport transport) {
                throw new AssertionError("ingress may not access outbound credentials");
            }
        };
        var ingress = new ImIngressService(beans.getBean(ImApplicationPolicy.class), beans.getBean(ImConfigurationRepository.class),
                beans.getBean(ImIdentityPort.class), beans.getBean(ImConversationService.class), beans.getBean(ImMessageService.class),
                beans.getBean(ImUiQueries.class), rotating, beans.getBean(ImSignedProtocol.class), beans.getBean(ImRequestCodec.class));
        byte[] body = new tools.jackson.databind.json.JsonMapper().writeValueAsBytes(new ImRequests.Webhook(
                "after-revocation", "raced-conversation", "managed-recipient", ImContent.text("must not be stored")));
        String timestamp = Long.toString(Instant.now().getEpochSecond());
        byte[] prior = java.util.Base64.getDecoder().decode(ImCredentialFixture.KEY);
        assertThatThrownBy(() -> ingress.signed(channel.publicKey(), timestamp,
                exactSignature(prior, "message", channel.publicKey(), timestamp, body), body))
                .hasMessage("IM_CHANNEL_CREDENTIAL_DENIED");
        assertThat(jdbc.queryForObject("select count(*) from im_inbox where channel_id=? and external_message_key=?",
                Integer.class, channel.id(), "after-revocation")).isZero();
        assertThat(jdbc.queryForObject("select count(*) from im_conversation where channel_id=? and external_key=?",
                Integer.class, channel.id(), "raced-conversation")).isZero();
        var identities = beans.getBean(ImIdentityPort.class);
        var rotatingIdentity = new ImIdentityPort() {
            @Override public io.saasforge.im.core.ImExecutionIdentity capture(SecurityContext context) {
                return identities.capture(context);
            }

            @Override public SecurityContext validate(io.saasforge.im.core.ImExecutionIdentity identity) {
                return identities.validate(identity);
            }

            @Override public io.saasforge.im.port.ImVerifiedBindingProof verifyBinding(SecurityContext context, ImChannel row,
                    String subject, String proof) {
                var verified = identities.verifyBinding(context, row, subject, proof);
                rotate(channel.ingressCredentialId(), 1);
                return verified;
            }
        };
        var ownerService = new io.saasforge.im.application.ImConfigurationService(beans.getBean(ImConfigurationRepository.class),
                beans.getBean(ImApplicationPolicy.class), rotatingIdentity, managed, beans.getBean(ImTransactions.class).operations(),
                IDS::incrementAndGet, beans.getBean(ImClock.class).clock());
        byte[] newKey = java.util.Base64.getDecoder().decode("AQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQE=");
        String subject = "raced-self";
        var claim = io.saasforge.app.im.channel.SignedImBindingProofVerifier.claim(actor, subject);
        String proof = timestamp + ":" + exactSignature(newKey, "binding", channel.publicKey(), timestamp, claim);
        assertThatThrownBy(() -> ownerService.bindSelf(actor, channel.id(), subject, proof)).hasMessage("IM_CHANNEL_CREDENTIAL_DENIED");
        assertThat(jdbc.queryForObject("select count(*) from im_external_binding where channel_id=? and external_subject=?",
                Integer.class, channel.id(), subject)).isZero();
    }

    private Long signedHumanReply(ImApiService.ChannelView channel) throws Exception {
        var binding = api.proposeBinding(actor, channel.id(), new ImRequests.ProposeBinding("managed-recipient", actor.actor().actorId().toString()));
        api.activateBinding(actor, binding.id());
        var ingress = beans.getBean(ImIngressService.class);
        byte[] body = new tools.jackson.databind.json.JsonMapper().writeValueAsBytes(new ImRequests.Webhook(
                "managed-input", "managed-conversation", "managed-recipient", ImContent.text("need a person")));
        String timestamp = Long.toString(Instant.now().getEpochSecond());
        byte[] key = java.util.Base64.getDecoder().decode(ImCredentialFixture.KEY);
        var acceptance = ingress.signed(channel.publicKey(), timestamp, exactSignature(key, "message", channel.publicKey(), timestamp, body), body);
        Long conversation = jdbc.queryForObject("select conversation_id from im_dispatch where id=?", Long.class, acceptance.dispatchId());
        api.member(actor, conversation, new ImRequests.Member(actor.actor().actorId().toString(), true, true));
        var waiting = api.mode(actor, conversation, new ImRequests.Mode(io.saasforge.im.core.ImMode.WAIT_HUMAN,
                Long.toString(api.conversation(actor, conversation).version())));
        api.mode(actor, conversation, new ImRequests.Mode(io.saasforge.im.core.ImMode.HUMAN, Long.toString(waiting.version())));
        return api.humanReply(actor, conversation, new ImRequests.HumanReply(acceptance.dispatchId().toString(), "managed-output",
                ImContent.text("managed output"))).deliveryId();
    }

    private ImDeliveryService deliveryService(ImDeliveryPort transport) {
        return new ImDeliveryService(beans.getBean(ImConversationRepository.class), beans.getBean(ImConfigurationRepository.class),
                beans.getBean(ImMessageRepository.class), beans.getBean(ImDispatchRepository.class), beans.getBean(ImDeliveryRepository.class),
                beans.getBean(ImIdentityPort.class), beans.getBean(ImAttachmentPort.class), beans.getBean(ImContentCodec.class), transport,
                beans.getBean(ImAccess.class), beans.getBean(ImChannelCredentials.class), beans.getBean(ImTransactions.class).operations(),
                beans.getBean(ImClock.class).clock());
    }

    private void rotate(Long id, long version) {
        var owner = new CredentialScope(actor.appId(), actor.tenantId());
        beans.getBean(CredentialManagementService.class).rotate(actor, new RotateCredentialCommand(owner, id, version,
                new CredentialMaterial.SigningKey(CredentialMaterial.SigningAlgorithm.NATIVE_HMAC_SHA256,
                        "AQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQE="), null));
    }

    private static ImDeliveryPort.Delivery deliveryWithClaim(ImDeliveryPort.Delivery delivery, ImDeliveryPort.Claim claim) {
        return new ImDeliveryPort.Delivery(delivery.scope(), delivery.channel(), delivery.conversationId(), delivery.messageId(),
                delivery.recipientId(), delivery.externalConversationKey(), delivery.identityReference(), delivery.externalBindingId(),
                delivery.deliveryKey(), delivery.content(), delivery.recipientSessionId(), claim);
    }

    private static String exactSignature(byte[] key, String purpose, String channel, String timestamp, byte[] body) throws Exception {
        var mac = javax.crypto.Mac.getInstance("HmacSHA256");
        mac.init(new javax.crypto.spec.SecretKeySpec(key, "HmacSHA256"));
        mac.update(("IM-HTTP/1\n" + purpose + "\nPOST\n" + channel + "\n" + timestamp + "\n")
                .getBytes(java.nio.charset.StandardCharsets.US_ASCII));
        return java.util.HexFormat.of().formatHex(mac.doFinal(body));
    }
    private tools.jackson.databind.JsonNode http(SecurityContext context,String method,String path,Object body) throws Exception {
        var request=org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request(org.springframework.http.HttpMethod.valueOf(method),path)
                .header("Authorization","Bearer "+beans.getBean(io.saasforge.app.auth.token.AuthTokenService.class).issueToken(context).accessToken());
        if(body!=null) { request.contentType(org.springframework.http.MediaType.APPLICATION_JSON).content(new tools.jackson.databind.json.JsonMapper().writeValueAsBytes(body)); }
        var response=mvc.perform(request).andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isOk()).andReturn();
        return new tools.jackson.databind.json.JsonMapper().readTree(response.getResponse().getContentAsByteArray()).path("data");
    }
    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.CsvSource({"im:message:send,im_conversation,960101,960201","im:message:send,im_conversation,970101,970201","im:message:send,im_dispatch,960101,960201","im:message:send,im_dispatch,970101,970201","agent:thread:run,im_conversation,960101,960201","agent:thread:run,im_conversation,970101,970201","agent:thread:run,im_dispatch,960101,960201","agent:thread:run,im_dispatch,970101,970201"})
    void guardedRegistrationUsesCurrentSendIdentityAfterLocks(String permission,String table,long tenant,long app) throws Exception {
        var scope=new ImScope(tenant,app);var actor=seedActor(scope,IDS.incrementAndGet());Long definitionId=seedRoute(actor);
        var channel=api.createChannel(actor,new io.saasforge.app.im.web.ImRequests.CreateChannel(ImChannelType.NATIVE,definitionId.toString(),"main",null,null,true, null));
        var conversation=api.createConversation(actor,new io.saasforge.app.im.web.ImRequests.CreateConversation(channel.id().toString()));
        var sender=ordinary(scope,IDS.incrementAndGet(),Set.of("im:conversation:read","im:message:send","agent:thread:run"));
        api.member(actor,conversation.id(),new io.saasforge.app.im.web.ImRequests.Member(sender.context().actor().actorId().toString(),true,false));
        var input=api.send(sender.context(),conversation.id(),new io.saasforge.app.im.web.ImRequests.Send("registration-"+IDS.incrementAndGet(),ImContent.text("current registration"),ImVisibility.RECIPIENT,null));
        jdbc.update("update im_dispatch set state='CLAIMED',claim_token='barrier',claim_until=now()+interval '2 minutes',version=version+1 where id=?",input.dispatchId());
        jdbc.update("update im_conversation set active_dispatch_id=? where id=?",input.dispatchId(),conversation.id());
        var d=beans.getBean(ImDispatchRepository.class).findDispatch(scope,input.dispatchId());
        var request=new io.saasforge.im.port.ImAgentPort.Submission(scope,conversation.id(),input.messageId(),d.requestedBy(),
            new io.saasforge.im.core.ImExecutionIdentity(d.identityReference(),scope,d.requestedBy(),d.sessionId()),definitionId,"main",null,
            "im:"+input.messageId(),ImContent.text("current registration"),d.id(),d.claimToken(),d.version());
        int modelCalls=model.calls.get();
        var failure=io.saasforge.app.testing.PostgresLockBarrier.duringWait(jdbc,
            "select id from "+table+" where id="+(table.equals("im_conversation")?conversation.id():d.id())+" for update",
            ()->org.assertj.core.api.Assertions.catchThrowable(()->beans.getBean(ImAgentBridge.class).submit(request)),
            ()->revoke(sender,permission));
        assertThat(failure).isInstanceOf(ImException.class).hasMessage("IM_PERMISSION_DENIED");
        assertThat(jdbc.queryForObject("select count(*) from agent_run where idempotency_key=?",Long.class,request.executionKey())).isZero();
        assertThat(jdbc.queryForObject("select count(*) from agent_thread where idempotency_key=?",Long.class,"im-thread:"+conversation.id()+":"+d.requestedBy())).isZero();
        assertThat(jdbc.queryForObject("select run_id from im_dispatch where id=?",Long.class,d.id())).isNull();
        assertThat(model.calls.get()).isEqualTo(modelCalls);
    }
    private record ApprovalFixture(OrdinaryGrant reviewer, io.saasforge.app.im.agent.ImApprovalBridge.Card card) { }
    private ApprovalFixture pendingApproval() {
        var repository=beans.getBean(io.saasforge.agent.port.metadata.AgentCapabilityRepository.class);
        var reference=io.saasforge.agent.core.capability.AgentCapabilityRef.of(io.saasforge.app.agent.tool.AgentCreateFollowUpTodoToolHandler.CAPABILITY_CODE, 1);
        var metadata = MetadataOwner.tenant(scope.sourceAppId(), scope.tenantId());
        var existingVersion = repository.findVisibleVersionByRef(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(metadata), reference);
        io.saasforge.agent.core.capability.AgentCapabilityVersion version;
        if (existingVersion.isEmpty()) {
            var definition = new io.saasforge.app.agent.tool.AgentCreateFollowUpTodoToolHandler(
                    beans.getBean(io.saasforge.todo.application.TodoApplicationService.class),
                    io.saasforge.app.testsupport.AgentTodoToolFixtures.deploymentManifest()).definition();
            var specification = io.saasforge.app.testsupport.AgentTodoToolFixtures.specification(definition);
            var now = Instant.now();
            Long capabilityId = IDS.incrementAndGet();
            repository.insert(new io.saasforge.agent.core.capability.AgentCapability(
                    capabilityId, metadata, reference.capabilityCode(), "IM Approval Fixture",
                    io.saasforge.agent.core.capability.AgentCapabilityKind.TOOL,
                    io.saasforge.agent.core.capability.AgentCapabilityStatus.ACTIVE,
                    actor.actor().actorId(), now, actor.actor().actorId(), now, 0));
            version = new io.saasforge.agent.core.capability.AgentCapabilityVersion(
                    IDS.incrementAndGet(), metadata, capabilityId, reference,
                    io.saasforge.agent.core.capability.AgentCapabilityKind.TOOL, specification.executionTarget(),
                    io.saasforge.agent.core.capability.AgentCapabilityVersionStatus.ACTIVE,
                    specification.inputSchema(), specification.outputSchema(), specification.dataClassification(),
                    specification.requiredPermissions(), specification.allowedPrincipalTypes(),
                    specification.allowedAuthenticationMethods(), specification.audiences(), specification.riskLevel(),
                    specification.minimumApprovalMode(), specification.idempotencyMode(), specification.retryPolicyPayload(),
                    specification.costModelPayload(), specification.timeoutMillis(), specification.maxInputBytes(),
                    specification.maxOutputBytes(), null,
                    io.saasforge.agent.core.capability.AgentCapabilityContentHasher.sha256Hex(specification),
                    actor.actor().actorId(), now, null, null, now, now, 0);
            repository.insertVersion(version);
        } else {
            version = existingVersion.orElseThrow();
        }
        definitionId = seedRoute(actor, List.of(new io.saasforge.agent.core.definition.AgentReleaseCapabilityBinding(
                version.id(), reference, version.riskLevel(), version.minimumApprovalMode())));
        var conversation=nativeConversation();
        var reviewer=ordinary(IDS.incrementAndGet(), Set.of("im:conversation:read", "im:conversation:handle", "im:action:read",
                "agent:approval:read", "im:action:decide", "agent:approval:decide", "im:feedback:write"));
        var handler=reviewer.context();
        assertThat(api.availability(handler).canDecide()).isTrue();
        api.member(actor,conversation.id(),new io.saasforge.app.im.web.ImRequests.Member("960301",true,true));
        api.member(actor,conversation.id(),new io.saasforge.app.im.web.ImRequests.Member(handler.actor().actorId().toString(),true,true));
        model.approval.set(true);
        var input=api.send(actor,conversation.id(),new io.saasforge.app.im.web.ImRequests.Send("approval-"+IDS.incrementAndGet(),ImContent.text("request approval"),ImVisibility.RECIPIENT,null));
        worker.runById(job("DISPATCH",input.dispatchId()));
        var dispatch=beans.getBean(ImDispatchRepository.class).findDispatch(scope,input.dispatchId());
        worker.runById(jdbc.queryForObject("select async_job_id from agent_run where id=?",Long.class,dispatch.runId()));
        assertThat(jdbc.queryForObject("select status from agent_run where id=?",String.class,dispatch.runId())).isEqualTo("WAITING_APPROVAL");
        var current=api.conversation(actor,conversation.id());
        current=api.mode(actor,conversation.id(),new io.saasforge.app.im.web.ImRequests.Mode(io.saasforge.im.core.ImMode.WAIT_HUMAN,Long.toString(current.version())));
        current=api.mode(actor,conversation.id(),new io.saasforge.app.im.web.ImRequests.Mode(io.saasforge.im.core.ImMode.HUMAN,Long.toString(current.version())));
        assertThat(api.discover(actor,conversation.id(),20)).isEmpty();
        api.transfer(actor,conversation.id(),new io.saasforge.app.im.web.ImRequests.Transfer(handler.actor().actorId().toString(),Long.toString(current.version())));
        var cards=api.discover(handler,conversation.id(),20);
        assertThat(cards).hasSize(1); var card=cards.getFirst();
        return new ApprovalFixture(reviewer,card);
    }
    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.CsvSource({
        "im:action:decide,im_conversation", "agent:approval:decide,im_conversation",
        "im:action:decide,agent_run", "agent:approval:decide,agent_run",
        "im:action:decide,agent_approval", "agent:approval:decide,agent_approval"})
    void decisionRefreshesBothGrantsAfterEveryApprovalLock(String permission,String table) throws Exception {
        var f=pendingApproval(); var card=f.card();
        Long lockedId=switch(table) { case "im_conversation" -> jdbc.queryForObject("select conversation_id from im_action where id=?",Long.class,card.actionId()); case "agent_run" -> card.runId(); default -> card.approvalId(); };
        var beforeRun=jdbc.queryForMap("select status,version_no from agent_run where id=?",card.runId());
        var failure=io.saasforge.app.testing.PostgresLockBarrier.duringWait(jdbc,
                "select id from "+table+" where id="+lockedId+" for update",
                () -> org.assertj.core.api.Assertions.catchThrowable(()->api.decide(f.reviewer().context(),card.actionId(),
                    new io.saasforge.app.im.web.ImRequests.Decide(io.saasforge.agent.core.approval.AgentApprovalDecisionValue.REJECT,"current grant"))),
                () -> revoke(f.reviewer(),permission));
        assertThat(failure).isInstanceOf(ImException.class).hasMessage("IM_PERMISSION_DENIED");
        assertThat(jdbc.queryForObject("select claimed_at from im_action where id=?",java.sql.Timestamp.class,card.actionId())).isNull();
        assertThat(jdbc.queryForObject("select count(*) from agent_approval_decision where approval_id=?",Long.class,card.approvalId())).isZero();
        assertThat(approvalDecisions(card.approvalId())).isZero();
        assertThat(centralApprovalRecords(card.approvalId())).isZero();
        assertThat(jdbc.queryForMap("select status,version_no from agent_run where id=?",card.runId())).isEqualTo(beforeRun);
    }
    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings={"FAIL","EXPIRE","CANCEL"})
    void terminalRunThenDecisionDoesNotInvertActionCursor(String terminalKind) throws Exception {
        var f=pendingApproval();var card=f.card();
        var acquired=new java.util.concurrent.CompletableFuture<Integer>();
        var proceed=new java.util.concurrent.CountDownLatch(1);
        try(var pool=java.util.concurrent.Executors.newFixedThreadPool(2)) {
            var terminal=pool.submit(()->beans.getBean("agentTransactionOperations",TransactionOperations.class).executeWithoutResult(tx->{
                jdbc.queryForObject("select id from agent_run where id=? for update",Long.class,card.runId());
                acquired.complete(jdbc.queryForObject("select pg_backend_pid()",Integer.class));
                try { assertThat(proceed.await(15,java.util.concurrent.TimeUnit.SECONDS)).isTrue(); }
                catch(InterruptedException interrupted) { Thread.currentThread().interrupt();throw new IllegalStateException(interrupted); }
                terminate(card.runId(),terminalKind);
            }));
            int pid=acquired.get(10,java.util.concurrent.TimeUnit.SECONDS);
            var decide=pool.submit(()->org.assertj.core.api.Assertions.catchThrowable(()->api.decide(f.reviewer().context(),card.actionId(),
                new io.saasforge.app.im.web.ImRequests.Decide(io.saasforge.agent.core.approval.AgentApprovalDecisionValue.REJECT,"concurrent terminal"))));
            try {
                org.awaitility.Awaitility.await().atMost(Duration.ofSeconds(10)).untilAsserted(()->assertThat(jdbc.queryForObject(
                    "select count(*) from pg_stat_activity where ?=any(pg_blocking_pids(pid))",Integer.class,pid)).isPositive());
            } finally { proceed.countDown(); }
            terminal.get(10,java.util.concurrent.TimeUnit.SECONDS);
            assertThat(decide.get(10,java.util.concurrent.TimeUnit.SECONDS)).isInstanceOf(ImException.class).hasMessage("IM_ACTION_REFERENCE_DENIED");
        } finally { proceed.countDown(); }
        assertThat(jdbc.queryForObject("select count(*) from agent_approval_decision where approval_id=?",Long.class,card.approvalId())).isZero();
        assertThat(approvalDecisions(card.approvalId())).isZero();
        assertThat(centralApprovalRecords(card.approvalId())).isZero();
        assertThat(jdbc.queryForObject("select claimed_at from im_action where id=?",java.sql.Timestamp.class,card.actionId())).isNull();
        assertThat(jdbc.queryForObject("select count(*) from im_event where run_id=? and kind='RUN_TERMINAL'",Long.class,card.runId())).isEqualTo(1L);
    }
    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings={"FAIL","EXPIRE","CANCEL"})
    void decisionOwnsRunBeforeApprovalAndConcurrentTerminalWaitsForIt(String terminalKind) throws Exception {
        var f=pendingApproval();var card=f.card();
        var decisionPid=new java.util.concurrent.CompletableFuture<Integer>();
        var terminal=new java.util.concurrent.atomic.AtomicReference<java.util.concurrent.Future<?>>();
        try(var pool=java.util.concurrent.Executors.newSingleThreadExecutor()) {
            var result=io.saasforge.app.testing.PostgresLockBarrier.duringWait(jdbc,
                // Approval decisions acquire Run before Approval. Claiming an existing action does not append a cursor event.
                "select id from agent_approval where id="+card.approvalId()+" for update", () ->
                    beans.getBean("agentTransactionOperations",TransactionOperations.class).execute(tx->{
                        decisionPid.complete(jdbc.queryForObject("select pg_backend_pid()",Integer.class));
                        return api.decide(f.reviewer().context(),card.actionId(),new io.saasforge.app.im.web.ImRequests.Decide(io.saasforge.agent.core.approval.AgentApprovalDecisionValue.REJECT,"decision first"));
                    }), () -> {
                        int pid=decisionPid.join();terminal.set(pool.submit(()->terminate(card.runId(),terminalKind)));
                        org.awaitility.Awaitility.await().atMost(Duration.ofSeconds(10)).untilAsserted(()->assertThat(jdbc.queryForObject(
                            "select count(*) from pg_stat_activity where ?=any(pg_blocking_pids(pid))",Integer.class,pid)).as("terminal waits on decision Run, not approval holder").isPositive());
                    });
            assertThat(result.changed()).isTrue();
            terminal.get().get(10,java.util.concurrent.TimeUnit.SECONDS);
        }
        assertThat(jdbc.queryForObject("select count(*) from agent_approval_decision where approval_id=?",Long.class,card.approvalId())).isEqualTo(1L);
        assertThat(approvalDecisions(card.approvalId())).isEqualTo(1L);
        assertThat(centralApprovalRecords(card.approvalId())).isZero();
        assertNativeRejection(card.approvalId(), f.reviewer().context());
        assertThat(jdbc.queryForObject("select claimed_at from im_action where id=?",java.sql.Timestamp.class,card.actionId())).isNotNull();
        assertThat(jdbc.queryForObject("select count(*) from im_event where run_id=? and kind='RUN_TERMINAL'",Long.class,card.runId())).isEqualTo(1L);
    }
    private long approvalDecisions(Long approvalId) {
        return jdbc.queryForObject("select count(*) from agent_approval_decision where source_app_id=? and tenant_id=? and approval_id=?",
                Long.class, scope.sourceAppId(), scope.tenantId(), approvalId);
    }
    private long centralApprovalRecords(Long approvalId) {
        return jdbc.queryForObject("select count(*) from audit_log where source_app_id=? and tenant_id=? and action='agent.approval.decided' and resource_id=?",
                Long.class, scope.sourceAppId(), scope.tenantId(), approvalId.toString());
    }
    private void assertNativeRejection(Long approvalId, SecurityContext reviewer) {
        var decision = jdbc.queryForMap("select source_app_id,tenant_id,decision,decided_by_type,decided_by_id,decision_event_id,decision_digest,slot_no"
                + " from agent_approval_decision where source_app_id=? and tenant_id=? and approval_id=?",
                reviewer.appId(), reviewer.tenantId(), approvalId);
        assertThat(decision).containsEntry("source_app_id", reviewer.appId()).containsEntry("tenant_id", reviewer.tenantId())
                .containsEntry("decision", "REJECT").containsEntry("decided_by_type", "SYS_USER")
                .containsEntry("decided_by_id", reviewer.actor().actorId()).containsEntry("slot_no", 1);
        assertThat(decision.get("decision_event_id").toString()).isNotBlank();
        assertThat(decision.get("decision_digest").toString()).matches("[0-9a-f]{64}");
    }
    private void terminate(Long runId,String kind) {
        var host=beans.getBean(io.saasforge.agent.application.runtime.AgentRunHostService.class);
        var runtime=new io.saasforge.agent.core.scope.AgentRuntimeScope(scope.tenantId(),scope.sourceAppId());
        if(kind.equals("FAIL")) host.fail(runtime,runId,"FIXTURE_FAILURE");
        else if(kind.equals("EXPIRE")) host.expire(runtime,runId,"FIXTURE_EXPIRY");
        else host.cancel(runtime,runId,"FIXTURE_CANCEL");
    }
    private void revoke(OrdinaryGrant grant,String permission) {
        jdbc.update("delete from sys_role_permission rp using sys_permission p where rp.permission_id=p.id and rp.role_id=? and p.permission_code=?",grant.roleId(),permission);
    }
    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.CsvSource({"im:message:send,960101,960201", "agent:thread:run,960101,960201", "im:message:send,970101,970201", "agent:thread:run,970101,970201"})
    void nativePlaintextIntakeRefreshesGrantsAfterConversationWait(String permission,long tenant,long app) throws Exception {
        var target=new ImScope(tenant,app); var owner=seedActor(target,IDS.incrementAndGet());
        Long definition=seedRoute(owner);
        var channel=api.createChannel(owner,new io.saasforge.app.im.web.ImRequests.CreateChannel(ImChannelType.NATIVE,definition.toString(),"main",null,null,true, null));
        var conversation=api.createConversation(owner,new io.saasforge.app.im.web.ImRequests.CreateConversation(channel.id().toString()));
        var sender=ordinary(target,IDS.incrementAndGet(),Set.of("im:conversation:read","im:message:send","agent:thread:run"));
        api.member(owner,conversation.id(),new io.saasforge.app.im.web.ImRequests.Member(sender.context().actor().actorId().toString(),true,false));
        String key="lock-intake-"+IDS.incrementAndGet();
        int status=io.saasforge.app.testing.PostgresLockBarrier.duringWait(jdbc,
                "select id from im_conversation where id="+conversation.id()+" for update", () -> {
                    var request=org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/api/v1/im/conversations/"+conversation.id()+"/messages")
                        .header("Authorization","Bearer "+beans.getBean(io.saasforge.app.auth.token.AuthTokenService.class).issueToken(sender.context()).accessToken())
                        .contentType(org.springframework.http.MediaType.APPLICATION_JSON)
                        .content(new tools.jackson.databind.json.JsonMapper().writeValueAsBytes(new io.saasforge.app.im.web.ImRequests.Send(key,ImContent.text("must not commit"),ImVisibility.RECIPIENT,null)));
                    return mvc.perform(request).andReturn().getResponse().getStatus();
                }, () -> revoke(sender,permission));
        assertThat(status).isEqualTo(403);
        assertThat(jdbc.queryForObject("select count(*) from im_message where conversation_id=?",Long.class,conversation.id())).isZero();
        assertThat(jdbc.queryForObject("select count(*) from im_dispatch where conversation_id=?",Long.class,conversation.id())).isZero();
        assertThat(jdbc.queryForObject("select count(*) from im_inbox where external_message_key=?",Long.class,key)).isZero();
    }
    @Test void actualApprovalIsDiscoveredPrivatelyAndClaimPlusDecisionCommitOnce() {
        var f=pendingApproval(); var handler=f.reviewer().context(); var card=f.card();
        Long conversationId=jdbc.queryForObject("select conversation_id from im_action where id=?",Long.class,card.actionId());
        var conversation=api.conversation(actor,conversationId);
        assertThat(api.discover(handler,conversation.id(),20)).containsExactly(card);
        assertThat(api.actions(actor,conversation.id(),0,20)).isEmpty();
        assertThat(api.message(handler,card.messageId()).content().parts().getFirst().referenceId()).isEqualTo(card.actionId());
        assertThatThrownBy(()->api.message(actor,card.messageId())).isInstanceOf(ImException.class).hasMessage("IM_MESSAGE_NOT_VISIBLE");
        assertThatThrownBy(()->api.feedback(handler,card.messageId(),new io.saasforge.app.im.web.ImRequests.Feedback(
                "action-card-feedback",io.saasforge.im.core.ImFeedback.Rating.POSITIVE,
                io.saasforge.im.core.ImFeedback.Reason.HELPFUL)))
                .isInstanceOf(ImException.class).hasMessage("IM_FEEDBACK_ANSWER_NOT_VISIBLE");
        assertThat(api.preview(handler,card.actionId()).canDecide()).isTrue();
        var tx=beans.getBean("agentTransactionOperations",TransactionOperations.class);
        tx.executeWithoutResult(status->{
            api.decide(handler,card.actionId(),new io.saasforge.app.im.web.ImRequests.Decide(io.saasforge.agent.core.approval.AgentApprovalDecisionValue.REJECT,"Fixture rejection"));
            status.setRollbackOnly();
        });
        assertThat(jdbc.queryForObject("select claimed_at from im_action where id=?",java.sql.Timestamp.class,card.actionId())).isNull();
        assertThat(jdbc.queryForObject("select status from agent_approval where id=?",String.class,card.approvalId())).isEqualTo("PENDING");
        assertThat(approvalDecisions(card.approvalId())).isZero();
        assertThat(centralApprovalRecords(card.approvalId())).isZero();
        assertThat(jdbc.queryForObject("select status from agent_run where id=?",String.class,card.runId())).isEqualTo("WAITING_APPROVAL");
        api.decide(handler,card.actionId(),new io.saasforge.app.im.web.ImRequests.Decide(io.saasforge.agent.core.approval.AgentApprovalDecisionValue.REJECT,"Fixture rejection"));
        assertThatThrownBy(()->api.decide(handler,card.actionId(),new io.saasforge.app.im.web.ImRequests.Decide(io.saasforge.agent.core.approval.AgentApprovalDecisionValue.REJECT,"Fixture replay"))).isInstanceOf(ImException.class);
        assertThat(jdbc.queryForObject("select count(*) from agent_approval_decision where approval_id=?",Integer.class,card.approvalId())).isEqualTo(1);
        assertThat(approvalDecisions(card.approvalId())).isEqualTo(1L);
        assertThat(centralApprovalRecords(card.approvalId())).isZero();
        assertNativeRejection(card.approvalId(), f.reviewer().context());
        assertThat(worker.runById(jdbc.queryForObject("select async_job_id from agent_run where id=?",Long.class,card.runId()))).isTrue();
        assertThat(jdbc.queryForObject("select count(*) from im_event where run_id=? and kind='RUN_TERMINAL'",Long.class,card.runId())).isEqualTo(1L);
        assertThat(api.message(handler,card.messageId()).contentStatus()).isEqualTo(ImMessageService.ContentStatus.UNAVAILABLE);
    }
    @Test void realAiLifecycleReleasesLeaseAndRetainsRequestOnCompletionAndRetry() {
        var lifecycle=beans.getBean(io.saasforge.ai.application.AiInvocationLifecycleService.class);
        for(boolean succeed:List.of(true,false)) {
            var claim=(io.saasforge.ai.application.AiInvocationClaimResult.Claimed)lifecycle.claimOrReplay(
                    new io.saasforge.ai.application.AiInvocationLifecycleCommands.CreateOrClaim(scope.sourceAppId(),scope.tenantId(),
                    io.saasforge.ai.core.AiInvocationType.AGENT_MODEL_TURN,null,"IM_FIXTURE",Long.toString(IDS.incrementAndGet()),null,
                    "fixture","fixture-model","lifecycle-"+IDS.incrementAndGet(),new tools.jackson.databind.json.JsonMapper().createObjectNode().put("input","private"),Duration.ofSeconds(30)));
            if(succeed) {
                lifecycle.complete(new io.saasforge.ai.application.AiInvocationLifecycleCommands.Complete(scope.sourceAppId(),scope.tenantId(),
                        claim.invocationId(),claim.attemptNo(),new tools.jackson.databind.json.JsonMapper().createObjectNode().put("text","done"),"{}","receipt"));
            } else {
                lifecycle.retryableFailure(new io.saasforge.ai.application.AiInvocationLifecycleCommands.Fail(scope.sourceAppId(),scope.tenantId(),
                        claim.invocationId(),claim.attemptNo(),"FIXTURE_RETRY","{}",Duration.ofSeconds(5)));
            }
            var row=jdbc.queryForMap("select status,lease_expires_at,request_payload,request_redacted_at,response_payload,response_redacted_at,retention_expires_at from ai_invocation where id=?",claim.invocationId());
            assertThat(row.get("status")).isEqualTo(succeed?"SUCCEEDED":"PENDING");
            assertThat(row.get("lease_expires_at")).isNull();
            assertThat(row.get("request_payload")).isNotNull();
            assertThat(row.get("request_redacted_at")).isNull();
            assertThat(row.get("retention_expires_at")).isNotNull();
            assertThat(jdbc.queryForObject("select retention_expires_at > coalesce(completed_at,created_at) from ai_invocation where id=?",Boolean.class,claim.invocationId())).isTrue();
            if(succeed) { assertThat(row.get("response_payload")).isNotNull(); assertThat(row.get("response_redacted_at")).isNull(); }
        }
    }
    @Test void privateRecipientCannotRepublishOwnersAttachmentOrOverwriteOriginalAssociation() {
        var conversation=nativeConversation();
        var handler=seedActor(scope,960304L);
        api.member(actor,conversation.id(),new io.saasforge.app.im.web.ImRequests.Member("960304",true,true));
        var input=api.send(actor,conversation.id(),new io.saasforge.app.im.web.ImRequests.Send("handoff-input-"+IDS.incrementAndGet(),ImContent.text("help"),ImVisibility.RECIPIENT,null));
        var current=api.conversation(handler,conversation.id());
        current=api.mode(handler,conversation.id(),new io.saasforge.app.im.web.ImRequests.Mode(io.saasforge.im.core.ImMode.WAIT_HUMAN,Long.toString(current.version())));
        api.mode(handler,conversation.id(),new io.saasforge.app.im.web.ImRequests.Mode(io.saasforge.im.core.ImMode.HUMAN,Long.toString(current.version())));
        var draft=api.attachmentDraft(handler,conversation.id());
        var files=beans.getBean(io.saasforge.file.application.FileApplicationService.class);
        var file=files.directUpload(new io.saasforge.file.application.DirectFileUploadCommand(handler,"handler-private.txt","text/plain",5L,null,"IM_ATTACHMENT",
                draft.bizType(),draft.bizId(),draft.bizRole(),io.saasforge.file.domain.FileVisibility.INTERNAL,
                io.saasforge.file.domain.FileSensitivityLevel.INTERNAL,"handler-file-"+IDS.incrementAndGet(),new java.io.ByteArrayInputStream("hello".getBytes(java.nio.charset.StandardCharsets.UTF_8))));
        var read=new io.saasforge.file.application.ReadFileContentForAccessCommand(actor,file.fileCode(),io.saasforge.file.application.FileAccessAction.PREVIEW,draft.bizType(),draft.bizId(),Set.of("text/plain"));
        assertThat(files.describeContentAccess(read).fileCode()).isEqualTo(file.fileCode());
        var content=new ImContent(List.of(new ImContent.Part(io.saasforge.im.core.ImMessageKind.ATTACHMENT,null,file.fileCode(),file.fileId(),draft.bizType(),draft.bizId(),null,"handler-private.txt")));
        var reply=api.humanReply(handler,conversation.id(),new io.saasforge.app.im.web.ImRequests.HumanReply(input.dispatchId().toString(),"handler-reply-"+IDS.incrementAndGet(),content));
        assertThat(files.describeContentAccess(read).fileCode()).isEqualTo(file.fileCode());
        assertThatThrownBy(()->api.send(actor,conversation.id(),new io.saasforge.app.im.web.ImRequests.Send("repost-"+IDS.incrementAndGet(),content,ImVisibility.PUBLIC,null)))
                .isInstanceOf(ImException.class).hasMessage("IM_ATTACHMENT_DRAFT_DENIED");
        assertThat(jdbc.queryForObject("select message_id from im_attachment_message where draft_id=?",Long.class,draft.id())).isEqualTo(reply.messageId());
        assertThat(jdbc.queryForObject("select count(*) from im_message where conversation_id=?",Integer.class,conversation.id())).isEqualTo(2);
        assertThat(jdbc.queryForObject("select count(*) from agent_run where id in(select run_id from im_dispatch where conversation_id=?)",Integer.class,conversation.id())).isZero();
        var outsider=seedActor(scope,960305L);
        api.member(handler,conversation.id(),new io.saasforge.app.im.web.ImRequests.Member("960305",true,false));
        assertThat(files.describeContentAccess(new io.saasforge.file.application.ReadFileContentForAccessCommand(outsider,file.fileCode(),io.saasforge.file.application.FileAccessAction.PREVIEW,draft.bizType(),draft.bizId(),Set.of("text/plain"))).fileCode()).isEqualTo(file.fileCode());
        api.member(handler,conversation.id(),new io.saasforge.app.im.web.ImRequests.Member("960301",false,false));
        assertThatThrownBy(() -> api.messages(actor, conversation.id(), 0, 20))
                .isInstanceOf(ImException.class).hasMessage("IM_MEMBERSHIP_REQUIRED");
        assertThat(files.describeContentAccess(read).fileCode()).isEqualTo(file.fileCode());
    }
    @Test void durableJobsAreAtomicScopedAndRepairedOnceAfterTerminalAndMissingJobs() throws Exception {
        var conversation=nativeConversation();
        var work=beans.getBean(io.saasforge.app.im.jobs.ImDurableWorkScheduler.class);
        var tx=beans.getBean("agentTransactionOperations",TransactionOperations.class);
        Long[] rolledBack={null};
        tx.executeWithoutResult(status->{
            rolledBack[0]=api.send(actor,conversation.id(),new io.saasforge.app.im.web.ImRequests.Send("rollback-"+IDS.incrementAndGet(),ImContent.text("rollback"),ImVisibility.RECIPIENT,null)).dispatchId();
            assertThat(job("DISPATCH",rolledBack[0])).isNotNull();
            status.setRollbackOnly();
        });
        assertThat(beans.getBean(ImDispatchRepository.class).findDispatch(scope,rolledBack[0])).isNull();
        assertThat(jdbc.queryForObject("select count(*) from im_work_job where work_id=?",Integer.class,rolledBack[0])).isZero();
        var input=api.send(actor,conversation.id(),new io.saasforge.app.im.web.ImRequests.Send("repair-"+IDS.incrementAndGet(),ImContent.text("repair"),ImVisibility.RECIPIENT,null));
        Long original=job("DISPATCH",input.dispatchId());
        jdbc.update("update async_job set status='FAILED' where job_id=?",original);
        work.reconcile(0);
        assertThat(job("DISPATCH",input.dispatchId())).isEqualTo(original);
        try(var pool=java.util.concurrent.Executors.newFixedThreadPool(2)) {
            var first=pool.submit(()->work.dispatch(scope,input.dispatchId()));
            var second=pool.submit(()->work.dispatch(scope,input.dispatchId()));
            first.get(10,java.util.concurrent.TimeUnit.SECONDS); second.get(10,java.util.concurrent.TimeUnit.SECONDS);
        }
        Long repaired=job("DISPATCH",input.dispatchId());
        assertThat(repaired).isNotEqualTo(original);
        assertThat(jdbc.queryForObject("select generation from im_work_job where work_id=?",Long.class,input.dispatchId())).isEqualTo(2L);
        var rows=beans.getBean(io.saasforge.asynctask.port.AsyncJobRepository.class);
        assertThatThrownBy(()->work.validate(rows.findById(scope.tenantId(),scope.sourceAppId(),original).orElseThrow(),io.saasforge.app.im.jobs.ImDurableWorkScheduler.Kind.DISPATCH))
                .isInstanceOf(ImException.class).hasMessage("IM_JOB_REFERENCE_DENIED");
        assertThat(rows.findById(970101L,970201L,repaired)).isEmpty();
        jdbc.update("delete from async_job where job_id=?",repaired);
        work.reconcile(100);
        assertThat(job("DISPATCH",input.dispatchId())).isNotEqualTo(repaired);
        assertThat(jdbc.queryForObject("select generation from im_work_job where work_id=?",Long.class,input.dispatchId())).isEqualTo(3L);
    }
    private io.saasforge.im.core.ImConversation nativeConversation() {
        var channel=api.createChannel(actor,new io.saasforge.app.im.web.ImRequests.CreateChannel(ImChannelType.NATIVE,definitionId.toString(),"main",null,null,true, null));
        return api.createConversation(actor,new io.saasforge.app.im.web.ImRequests.CreateConversation(channel.id().toString()));
    }
    private Long job(String kind,Long id) {
        return jdbc.queryForObject("select current_job_id from im_work_job where tenant_id=? and source_app_id=? and work_kind=? and work_id=?",Long.class,
                scope.tenantId(),scope.sourceAppId(),kind,id);
    }
    private Long providerJob(String kind, Long id) {
        return jdbc.queryForObject("""
                select job_id from async_job where tenant_id=? and source_app_id=? and job_type=?
                  and biz_type=job_type and biz_id=? order by created_at desc,job_id desc limit 1
                """, Long.class, scope.tenantId(), scope.sourceAppId(), kind, id.toString());
    }
    private record OrdinaryGrant(SecurityContext context,Long roleId,Long dataScopeId) { }
    private OrdinaryGrant ordinary(Long user,Set<String> permissions) {
        return ordinary(scope, user, permissions);
    }
    private OrdinaryGrant ordinary(ImScope scope, Long user, Set<String> permissions) {
        var context=seedActor(scope,user);
        Long roleId=IDS.incrementAndGet();
        jdbc.update("insert into sys_role(id,tenant_id,role_code,role_name,user_type,status,created_at,updated_at) values (?,?,?,'IM operations','INTERNAL','ACTIVE',now(),now())",
                roleId,scope.tenantId(),"IM_OPERATIONS_"+user);
        jdbc.update("delete from sys_user_role where tenant_id=? and user_id=?",scope.tenantId(),user);
        jdbc.update("insert into sys_user_role(id,tenant_id,user_id,role_id,created_at) values (?,?,?,?,now())",
                IDS.incrementAndGet(),scope.tenantId(),user,roleId);
        var existingScopeIds=jdbc.queryForList("select id from sys_data_scope where tenant_id=?"
                + " and resource_code='im' and scope_type='ALL' and binding_type is null and binding_id is null",
                Long.class,scope.tenantId());
        Long dataScopeId=existingScopeIds.isEmpty()?IDS.incrementAndGet():existingScopeIds.getFirst();
        if(existingScopeIds.isEmpty()) {
            jdbc.update("insert into sys_data_scope(id,tenant_id,resource_code,scope_type,description,created_at,updated_at) values (?,?,'im','ALL','Operations fixture',now(),now())",
                    dataScopeId,scope.tenantId());
        }
        jdbc.update("insert into sys_role_data_scope(id,tenant_id,role_id,data_scope_id,created_at) values (?,?,?,?,now())",
                IDS.incrementAndGet(),scope.tenantId(),roleId,dataScopeId);
        var ids=jdbc.queryForList("select id from sys_permission where metadata_scope='GLOBAL' and permission_code in ("
                +String.join(",",java.util.Collections.nCopies(permissions.size(),"?"))+")",Long.class,permissions.toArray());
        assertThat(ids).hasSize(permissions.size());
        ids.forEach(permission->jdbc.update("insert into sys_role_permission(id,tenant_id,role_id,permission_id,created_at) values (?,?,?,?,now())",
                IDS.incrementAndGet(),scope.tenantId(),roleId,permission));
        return new OrdinaryGrant(context,roleId,dataScopeId);
    }
    private Map<String, String> providerKeys(SecurityContext requester, Map<String, String> values) {
        var vault = beans.getBean(CredentialManagementService.class);
        var owner = new CredentialScope(requester.appId(), requester.tenantId());
        var references = new java.util.LinkedHashMap<String, String>();
        values.forEach((field, material) -> {
            var managed = vault.create(requester, new CreateCredentialCommand(owner, "im-fixture-" + IDS.incrementAndGet(),
                    field, new CredentialMaterial.ApiKey(material), null));
            references.put(field, managed.id().toString());
        });
        return references;
    }

    private SecurityContext seedActor(ImScope target,Long user) {
        String appCode="im-flow-"+target.sourceAppId(),tenantCode="im-flow-"+target.tenantId();
        jdbc.update("insert into sys_app(id,app_code,app_name,app_type,status,config_payload,created_at,updated_at,version_no) values (?,?,?,'BUSINESS','ACTIVE','{}',now(),now(),0) on conflict do nothing",target.sourceAppId(),appCode,"IM Flow");
        jdbc.update("insert into sys_tenant(id,tenant_code,tenant_name,tenant_type,status,isolation_mode,created_at,updated_at) values (?,?,?,'ORGANIZATION','ACTIVE','SHARED_SCHEMA',now(),now()) on conflict do nothing",target.tenantId(),tenantCode,"IM Flow");
        jdbc.update("insert into sys_tenant_app(id,tenant_id,app_id,status,config_payload,enabled_at,created_at,updated_at,version_no) values (?,?,?,'ACTIVE','{}',now(),now(),now(),0) on conflict do nothing",IDS.incrementAndGet(),target.tenantId(),target.sourceAppId());
        jdbc.update("insert into sys_user(id,user_type,username,password_hash,display_name,status,mfa_enabled,created_at,updated_at,created_by_type,created_by_id,created_execution_reference,updated_by_type,updated_by_id,updated_execution_reference,version_no) values (?,'INTERNAL',?,'fixture-only',?,'ACTIVE',false,now(),now(),'SYSTEM',null,'test:ImProductionFlowTest','SYSTEM',null,'test:ImProductionFlowTest',0) on conflict do nothing",user,"im-user-"+user,"IM User");
        jdbc.update("insert into sys_user_tenant(id,user_id,tenant_id,status,created_at,updated_at) values (?,?,?,'ACTIVE',now(),now()) on conflict do nothing",IDS.incrementAndGet(),user,target.tenantId());
        jdbc.update("insert into sys_role(id,tenant_id,role_code,role_name,user_type,status,created_at,updated_at) values (?,?,'SUPER_ADMIN','Fixture authority','INTERNAL','ACTIVE',now(),now()) on conflict do nothing",target.tenantId()+1000,target.tenantId());
        jdbc.update("insert into sys_user_role(id,tenant_id,user_id,role_id,created_at) values (?,?,?,?,now()) on conflict do nothing",IDS.incrementAndGet(),target.tenantId(),user,target.tenantId()+1000);
        jdbc.update("insert into sys_app_client(id,app_id,client_code,client_name,client_type,status) values (?,?,?,'IM Flow','ADMIN_WEB','ACTIVE') on conflict do nothing",target.sourceAppId()+1000,target.sourceAppId(),appCode+"-web");
        var current=beans.getBean(IamAuthenticationService.class).createSecurityContext(user,target.tenantId(),new AppContext(target.sourceAppId(),appCode,"IM Flow",0));
        var issued=beans.getBean(RefreshSessionService.class).create(new CreateRefreshSessionCommand(current,RefreshClientType.ADMIN_WEB,appCode+"-web", io.saasforge.authsession.domain.SessionAuthenticationOrigin.nativeAuthentication()));
        return issued.context().withSessionId(issued.sessionId());
    }
    private Long seedRoute(SecurityContext context) { return seedRoute(context,List.of()); }
    private Long seedRoute(SecurityContext context,List<io.saasforge.agent.core.definition.AgentReleaseCapabilityBinding> bindings) {
        return seedRoute(context, MetadataOwner.tenant(context.appId(), context.tenantId()), bindings);
    }
    private Long seedRoute(SecurityContext context, MetadataOwner metadata,
            List<io.saasforge.agent.core.definition.AgentReleaseCapabilityBinding> bindings) {
        var now=Instant.now();
        Long definition=IDS.incrementAndGet(),release=IDS.incrementAndGet();
        beans.getBean(AgentDefinitionRepository.class).insert(AgentDefinition.create(definition,metadata,"im-"+definition,"IM Flow",null,context.actor().actorId(),now));
        beans.getBean("agentTransactionOperations",TransactionOperations.class).executeWithoutResult(tx->{
            var repository = beans.getBean(AgentReleaseRepository.class);
            var staged = AgentRelease.stage(release, metadata, definition, 1, content(), bindings,
                    "release-" + release, "a".repeat(64), context.actor().actorId(), now);
            repository.insert(staged);
            assertThat(repository.updateStatusIfVersionMatches(staged.activate(context.actor().actorId(), now), staged.versionNo())).isTrue();
            beans.getBean(AgentAliasRepository.class).insert(new AgentAlias(IDS.incrementAndGet(),metadata,definition,"main",release,AgentAliasStatus.ACTIVE,
                    context.actor().actorId(),now,context.actor().actorId(),now,0));
        });
        return definition;
    }
    private static AgentReleaseContent content() {
        return new AgentReleaseContent(AgentExecutionMode.AGENT_LOOP, "fixture", Set.of("STRUCTURED_OUTPUT"), "Answer safely.",
                AgentDataClassification.INTERNAL, AgentDataClassification.INTERNAL, new tools.jackson.databind.json.JsonMapper().createObjectNode().put("type", "object"),
                new AgentRetentionPolicy(Duration.ofDays(7),Duration.ofDays(3),Duration.ofDays(3),Duration.ofDays(1)),
                new AgentTimingPolicy(Duration.ofMinutes(2)), Set.of("admin-web"), Set.of(PrincipalType.SYS_USER), Set.of(AuthenticationMethod.BEARER),
                3,3,1,60000,8000,2000,32000,AgentCapabilityRiskLevel.READ_ONLY,AgentApprovalMode.NONE);
    }
    static final class FixtureProvider implements io.saasforge.ai.port.AiModelProvider, AutoCloseable {
        final com.sun.net.httpserver.HttpServer server;
        final java.util.concurrent.ExecutorService executor=java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor();
        final java.util.concurrent.atomic.AtomicReference<tools.jackson.databind.JsonNode> latestRequest =
                new java.util.concurrent.atomic.AtomicReference<>();
        FixtureProvider() throws java.io.IOException {
            server=com.sun.net.httpserver.HttpServer.create(new java.net.InetSocketAddress("127.0.0.1",0),0);
            server.setExecutor(executor);
            server.createContext("/v1/chat/completions",exchange->{
                try {
                    calls.incrementAndGet();var json=new tools.jackson.databind.json.JsonMapper();var request=json.readTree(exchange.getRequestBody());
                    latestRequest.set(request);
                    if(permanentFailure.get()) { exchange.sendResponseHeaders(400,-1);return; }
                    var response=json.createObjectNode().put("id","fixture-receipt").put("model","fixture-model");
                    var choice=response.putArray("choices").addObject().put("index",0);
                    var message=choice.putObject("message").put("role","assistant");
                    boolean hasResult=false;
                    for(var m:request.path("messages")) if(m.path("role").asText().equals("tool")) hasResult=true;
                    if(approval.get() && !hasResult) {
                        String name=null;
                        for(var tool:request.path("tools")) if(tool.path("function").path("description").asText().equals("Agent capability platform.todo.create-follow-up")) name=tool.path("function").path("name").asText();
                        assertThat(name).isNotBlank();
                        message.putArray("tool_calls").addObject().put("id","im-follow-up-call").put("type","function").putObject("function")
                                .put("name",name).put("arguments","{\"title\":\"IM approval fixture\"}");
                        choice.put("finish_reason","tool_calls");
                    } else {
                        message.put("content","{\"output\":{\"text\":\"canonical result\"}}");choice.put("finish_reason","stop");
                    }
                    response.putObject("usage").put("prompt_tokens",12).put("completion_tokens",3);
                    byte[] body=json.writeValueAsBytes(response);exchange.getResponseHeaders().add("Content-Type","application/json");
                    exchange.sendResponseHeaders(200,body.length);exchange.getResponseBody().write(body);
                } finally { exchange.close(); }
            });server.start();
        }
        @Override public void close() { server.stop(0);executor.close(); }

        final java.util.concurrent.atomic.AtomicBoolean approval=new java.util.concurrent.atomic.AtomicBoolean();
        final java.util.concurrent.atomic.AtomicBoolean permanentFailure=new java.util.concurrent.atomic.AtomicBoolean();
        final java.util.concurrent.atomic.AtomicInteger calls=new java.util.concurrent.atomic.AtomicInteger();
        @Override public String providerCode() { return "fixture"; }
        @Override public Set<io.saasforge.ai.port.AiProviderCapability> capabilities() {
            return Set.of(io.saasforge.ai.port.AiProviderCapability.STRUCTURED_OUTPUT);
        }
        @Override public io.saasforge.ai.port.AiModelResponse generate(io.saasforge.ai.port.AiModelRequest request) {
            assertThat(org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
            assertThat(io.saasforge.security.SecurityContextHolder.requireContext().actor().actorId())
                    .isIn(960301L,960320L);
            calls.incrementAndGet();
            if(permanentFailure.get()) {
                throw new io.saasforge.ai.adapter.provider.ProviderException(
                        "AI_PROVIDER_REFUSAL", "fixture permanent failure", false);
            }
            var envelope=new tools.jackson.databind.json.JsonMapper().createObjectNode().put("outcome","FINAL");
            if(approval.get()) {
                envelope.put("outcome","TOOL_INTENT");
                var tool=envelope.putObject("tool").put("code","platform.todo.create-follow-up").put("version",1);
                tool.putObject("arguments").put("title","IM approval fixture");
            } else { envelope.putObject("assistant").put("text","canonical result"); }
            return new io.saasforge.ai.port.AiModelResponse("fixture-receipt",envelope,12,3);
        }
    }

    @TestConfiguration(proxyBeanMethods=false) static class ExternalBoundaries {
        @Bean(destroyMethod="close") FixtureProvider fixtureProvider() {
            return modelBoundary;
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
