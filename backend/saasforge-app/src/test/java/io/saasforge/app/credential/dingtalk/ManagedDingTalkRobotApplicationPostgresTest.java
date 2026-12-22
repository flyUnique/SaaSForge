package io.saasforge.app.credential.dingtalk;

import io.saasforge.app.SaaSForgeApplication;
import io.saasforge.app.auth.token.AuthTokenService;
import io.saasforge.app.metadatarelease.adapter.MessageRuleMetadataContributor;
import io.saasforge.app.metadatarelease.adapter.MessageRulePortableArtifactExporter;
import io.saasforge.app.metadatarelease.adapter.MessageRuleReleaseContent;
import io.saasforge.app.metadatarelease.adapter.binding.BusinessReferenceBindingResolver;
import io.saasforge.app.credential.schema.CredentialAdoptionReadiness;
import io.saasforge.app.credential.upgrade.DingTalkRobotAdoptionFixture;
import io.saasforge.app.credential.upgrade.FileParseDeliveryAdoptionFixture;
import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobTriggerMode;
import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.authsession.application.CreateRefreshSessionCommand;
import io.saasforge.authsession.application.RefreshSessionService;
import io.saasforge.authsession.domain.RefreshClientType;
import io.saasforge.authsession.domain.SessionAuthenticationOrigin;
import io.saasforge.common.crypto.Sha256Digests;
import io.saasforge.common.http.BoundedPinnedHttpTransport;
import io.saasforge.common.id.MybatisPlusIdGenerator;
import io.saasforge.credential.core.model.CredentialMaterial;
import io.saasforge.credential.core.model.CredentialScope;
import io.saasforge.credential.core.model.CredentialStatus;
import io.saasforge.credential.core.service.CredentialManagementService;
import io.saasforge.credential.core.service.RotateCredentialCommand;
import io.saasforge.iam.application.IamAuthenticationService;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.metadata.installation.NativeMetadataOwner;
import io.saasforge.metadatarelease.core.json.PortableArtifactJson;
import io.saasforge.metadatarelease.core.model.ArtifactKey;
import io.saasforge.metadatarelease.core.model.ArtifactRef;
import io.saasforge.metadatarelease.core.model.BindingScope;
import io.saasforge.metadatarelease.core.model.BindingSnapshot;
import io.saasforge.metadatarelease.core.model.BindingValue;
import io.saasforge.metadatarelease.core.model.EnvironmentRequirement;
import io.saasforge.metadatarelease.core.model.PortableArtifact;
import io.saasforge.metadatarelease.core.model.ResolvedBinding;
import io.saasforge.metadatarelease.core.model.ReleaseAccess;
import io.saasforge.metadatarelease.core.model.ReleaseActor;
import io.saasforge.metadatarelease.port.EnvironmentBindingResolver.CandidateQuery;
import io.saasforge.metadatarelease.port.BusinessReferenceBindingProvider.TargetReference;
import io.saasforge.metadatarelease.port.NativeBusinessReferenceBindingProvider;
import org.springframework.beans.factory.annotation.Qualifier;
import io.saasforge.notification.adapter.channel.dingtalk.DingTalkRobotGateway;
import io.saasforge.notification.adapter.channel.dingtalk.DingTalkRobotProperties;
import io.saasforge.notification.adapter.channel.dingtalk.HttpDingTalkRobotGateway;
import io.saasforge.notification.adapter.messaging.NotificationSendJobHandler;
import io.saasforge.notification.adapter.metadata.MessageEventRuleMetadataSchema.Content;
import io.saasforge.notification.application.CreateMessageEventRuleCommand;
import io.saasforge.notification.application.DispatchMessageDeliveryCommand;
import io.saasforge.notification.application.NotificationApplicationService;
import io.saasforge.notification.application.PublishMessageTemplateCommand;
import io.saasforge.notification.application.TemplateBinding;
import io.saasforge.notification.application.recipient.RecipientStrategyBinding;
import io.saasforge.notification.application.release.MessageRulePortableContent;
import io.saasforge.notification.domain.MessageChannel;
import io.saasforge.notification.domain.MessageContentFormat;
import io.saasforge.notification.domain.MessageDelivery;
import io.saasforge.notification.domain.MessageDeliveryStatus;
import io.saasforge.notification.domain.MessageRequest;
import io.saasforge.notification.domain.MessageRequestSource;
import io.saasforge.notification.domain.MessageTemplate;
import io.saasforge.notification.domain.MessageTriggerKey;
import io.saasforge.notification.domain.MessageType;
import io.saasforge.notification.domain.RecipientType;
import io.saasforge.notification.port.NotificationRepository;
import io.saasforge.notification.port.NotificationProviderBindingCatalog;
import io.saasforge.security.AppContextResolver;
import io.saasforge.security.SecurityContext;
import io.saasforge.testsupport.PlatformSchemaFixture;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.flyway.autoconfigure.FlywayMigrationStrategy;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.util.AopTestUtils;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.net.InetAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import static io.saasforge.app.credential.upgrade.DingTalkRobotAdoptionFixture.ACCOUNT_ID;
import static io.saasforge.app.credential.upgrade.DingTalkRobotAdoptionFixture.GROUP;
import static io.saasforge.app.credential.upgrade.DingTalkRobotAdoptionFixture.SIGNING;
import static io.saasforge.app.credential.upgrade.DingTalkRobotAdoptionFixture.TOKEN;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Testcontainers
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@SpringBootTest(classes = {SaaSForgeApplication.class, ManagedDingTalkRobotApplicationPostgresTest.ControlledNetwork.class},
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"saasforge.redis.enabled=false", "saasforge.messaging.enabled=false",
                "saasforge.bootstrap.admin.enabled=true", "saasforge.bootstrap.admin.execution-id=managed-dingtalk-fixture",
                "saasforge.notification.dingtalk.robot.enabled=true"})
class ManagedDingTalkRobotApplicationPostgresTest {
    @Container static final PostgreSQLContainer DATABASE = new PostgreSQLContainer("postgres:16-alpine");
    private static final ControlledDingTalkRobotReceiver RECEIVER = receiver();
    private static final AtomicReference<Runnable> BEFORE_PERMIT = new AtomicReference<>(() -> { });
    private static final AtomicReference<Runnable> AFTER_RESPONSE = new AtomicReference<>(() -> { });
    private static final JsonMapper JSON = new JsonMapper();
    private static final AtomicReference<LegacyRuleEvidence> LEGACY_RULE = new AtomicReference<>();

    @LocalServerPort int port;
    @Autowired AuthTokenService tokens;
    @Autowired JdbcTemplate jdbc;
    @Autowired CredentialAdoptionReadiness readiness;
    @Autowired IamAuthenticationService authentication;
    @Autowired RefreshSessionService sessions;
    @Autowired AppContextResolver apps;
    @Autowired CredentialManagementService credentials;
    @Autowired NotificationApplicationService application;
    @Autowired NotificationRepository notifications;
    @Autowired NotificationProviderBindingCatalog providerBindings;
    @Autowired @Qualifier("messageRuleDingTalkGroupBinding") NativeBusinessReferenceBindingProvider ruleGroups;
    @Autowired BusinessReferenceBindingResolver businessReferences;
    @Autowired MessageRuleMetadataContributor ruleContributor;
    @Autowired NotificationSendJobHandler handler;
    @Autowired AsyncJobRepository jobs;
    @Autowired TransactionTemplate transactions;
    @Autowired Clock clock;

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", DATABASE::getJdbcUrl);
        registry.add("spring.datasource.username", DATABASE::getUsername);
        registry.add("spring.datasource.password", DATABASE::getPassword);
        registry.add("saasforge.bootstrap.admin.username", () -> "admin");
        registry.add("saasforge.bootstrap.admin.password", () -> "Synthetic-" + java.util.UUID.randomUUID());
        registry.add("saasforge.credential.keyring.active-version", () -> FileParseDeliveryAdoptionFixture.KEYRING_VERSION);
        registry.add("saasforge.credential.keyring.keys." + FileParseDeliveryAdoptionFixture.KEYRING_VERSION,
                () -> FileParseDeliveryAdoptionFixture.KEYRING_KEY);
    }

    @AfterAll static void closeReceiver() throws Exception { RECEIVER.close(); }

    @Test
    void importedRobotSendsThroughOwnedJobAndManualPathsAndFencesTheExactBundleAtTls() throws Exception {
        assertThat(readiness.status(DingTalkRobotCredentialCutover.BATCH, DingTalkRobotCredentialCutover.STAGE, false))
                .isEqualTo(CredentialAdoptionReadiness.Status.CUTOVER);
        var operator = session();
        var before = account(operator);
        var bindingGenerations = bindingGenerations();
        var ownerScope = new NativeMetadataOwner(MetadataScope.TENANT, 1L, 1L);
        var legacyVersion = ACCOUNT_ID + ":7";
        verifyPreCutoverRuleEvidence(operator, ownerScope, true);
        var groupBeforeRename = verifyRuleReference(operator, ownerScope, GROUP);
        var legacy = providerBindings.findExact(operator, ownerScope, MessageChannel.DINGTALK, ownerScope, GROUP, legacyVersion);
        assertThat(legacy).isPresent();
        assertThat(before.path("dingTalkConfiguration").path("endpoint").asString()).isEqualTo(RECEIVER.endpoint().toString());
        assertThat(before.path("credentialConfigured").asBoolean()).isTrue();
        assertThat(request(operator, "GET", "/dingtalk/groups", null).toString()).contains(GROUP).doesNotContain(TOKEN, SIGNING);
        var rename = """
                {"channel":"DINGTALK","providerCode":"legacy-incident-room","accountName":"Renamed incident room","expectedVersion":"7"}
                """;
        var renamed = request(operator, "PUT", "/channel-accounts/" + ACCOUNT_ID, rename);
        assertThat(renamed.path("accountName").asString()).isEqualTo("Renamed incident room");
        assertThat(renamed.path("versionNo").asString()).isEqualTo("8");
        verifyPreCutoverRuleEvidence(operator, ownerScope, true);
        assertThat(renamed.path("dingTalkConfiguration")).isEqualTo(before.path("dingTalkConfiguration"));
        var groupAfterRename = verifyRuleReference(operator, ownerScope, GROUP);
        assertThat(groupAfterRename.label()).isEqualTo("Renamed incident room");
        assertThat(groupAfterRename.targetEvidenceDigest()).isEqualTo(groupBeforeRename.targetEvidenceDigest());
        assertThat(bindingGenerations()).isEqualTo(bindingGenerations);
        assertThat(providerBindings.findExact(operator, ownerScope, MessageChannel.DINGTALK, ownerScope, GROUP, legacyVersion))
                .isEqualTo(legacy);
        assertThat(http(operator, "PUT", "/channel-accounts/" + ACCOUNT_ID, rename).statusCode()).isEqualTo(409);

        var foreignApp = delivery(804L, 1L, operator.actor().actorId());
        handler.handle(job(804L, 1L, foreignApp.id()));
        assertThat(current(foreignApp).providerErrorCode()).isEqualTo("DINGTALK_GROUP_ACCOUNT_NOT_FOUND");
        var foreignTenant = delivery(1L, 805L, operator.actor().actorId());
        handler.handle(job(1L, 805L, foreignTenant.id()));
        assertThat(current(foreignTenant).providerErrorCode()).isEqualTo("DINGTALK_GROUP_ACCOUNT_NOT_FOUND");
        var stale = delivery(1L, 1L, operator.actor().actorId());
        var staleJob = job(1L, 1L, stale.id());
        jdbc.update("update async_job set attempts=2 where job_id=?", staleJob.jobId());
        handler.handle(staleJob);
        assertThat(current(stale).providerErrorCode()).isEqualTo("DINGTALK_CREDENTIAL_UNAVAILABLE");
        assertThat(RECEIVER.connections()).isZero();

        var sent = delivery(1L, 1L, operator.actor().actorId());
        var sentJob = job(1L, 1L, sent.id());
        assertThat(handler.handle(sentJob).succeeded()).isTrue();
        assertThat(current(sent).status()).isEqualTo(MessageDeliveryStatus.SENT);
        assertThat(notifications.dingTalkEffectAdmittedAt(1L, 1L, sent.id())).isPresent();
        assertWire(false);
        assertThat(jdbc.queryForObject("""
                select count(distinct binding_id) from credential_use_log
                where admission_phase='DISPATCH_ADMITTED' and execution_scope='APP' and source_app_id=1 and execution_tenant_id=1
                    and actor_type='SYSTEM' and actor_id is null
                """, Long.class)).isEqualTo(2);
        assertThat(jdbc.queryForObject("select to_jsonb(j)::text from async_job j where j.job_id=?",
                String.class, sentJob.jobId())).doesNotContain(TOKEN, SIGNING);

        publicLiveTests(operator);

        var rejected = delivery(1L, 1L, operator.actor().actorId());
        recordFenceRemovalStatus();
        RECEIVER.responseCode(310000);
        assertThat(application.dispatchDelivery(new DispatchMessageDeliveryCommand(operator, rejected.id())).status())
                .isEqualTo(MessageDeliveryStatus.RETRYING);
        assertWire(false);
        assertThat(current(rejected).providerStatus()).isEqualTo("310000");
        assertThat(current(rejected).providerErrorMessage()).doesNotContain(TOKEN, SIGNING);
        assertThat(notifications.dingTalkEffectAdmittedAt(1L, 1L, rejected.id())).isEmpty();

        org.junit.jupiter.api.Assertions.assertAll(
                () -> verifyRuleReference(operator, ownerScope, GROUP),
                () -> assertThat(jdbc.queryForList("select next_status from fixture_robot_fence_removal where delivery_id=?",
                        String.class, rejected.id())).containsExactly("RETRYING"),
                () -> verifyIntermediary(operator, 302),
                () -> verifyIntermediary(operator, 503),
                () -> verifyIntermediary(operator, ControlledDingTalkRobotReceiver.MALFORMED_RECEIPT),
                () -> verifyMentionPolicyBeforeWire(operator, ownerScope, legacyVersion));

        RECEIVER.responseCode(null);
        var lost = delivery(1L, 1L, operator.actor().actorId());
        var lostJob = job(1L, 1L, lost.id());
        handler.handle(lostJob);
        assertWire(false);
        assertThat(current(lost).status()).isEqualTo(MessageDeliveryStatus.UNKNOWN);
        assertThat(notifications.dingTalkEffectAdmittedAt(1L, 1L, lost.id())).isPresent();
        int afterLost = RECEIVER.connections();
        handler.handle(lostJob);
        application.dispatchDelivery(new DispatchMessageDeliveryCommand(operator, lost.id()));
        assertThat(RECEIVER.connections()).isEqualTo(afterLost);

        var owner = new CredentialScope(1L, 1L);
        var signingId = Long.parseLong(renamed.path("dingTalkConfiguration").path("signingCredentialId").asString());
        long signingVersion = jdbc.queryForObject("select version_no from credential where id=?", Long.class, signingId);
        RECEIVER.responseCode(0);
        BEFORE_PERMIT.set(() -> credentials.rotate(operator, new RotateCredentialCommand(owner, signingId, signingVersion,
                signingKey(ControlledDingTalkRobotReceiver.ROTATED_SIGNING), null)));
        var rotated = delivery(1L, 1L, operator.actor().actorId());
        handler.handle(job(1L, 1L, rotated.id()));
        assertThat(current(rotated).providerErrorCode()).isEqualTo("DINGTALK_CREDENTIAL_UNAVAILABLE");
        assertThat(RECEIVER.connections()).isEqualTo(afterLost);

        var fresh = delivery(1L, 1L, operator.actor().actorId());
        handler.handle(job(1L, 1L, fresh.id()));
        assertWire(true);
        assertThat(current(fresh).status()).isEqualTo(MessageDeliveryStatus.SENT);

        var previousNativeVersion = ACCOUNT_ID + ":managed:1:mentions:10";
        var referenceBeforeRebind = verifyRuleReference(operator, ownerScope, GROUP);
        assertThat(providerBindings.findExact(operator, ownerScope, MessageChannel.DINGTALK, ownerScope, GROUP,
                previousNativeVersion)).isPresent();
        int beforeRevocation = RECEIVER.connections();
        BEFORE_PERMIT.set(() -> credentials.changeStatus(operator, owner, signingId, signingVersion + 1, CredentialStatus.REVOKED));
        var revoked = delivery(1L, 1L, operator.actor().actorId());
        handler.handle(job(1L, 1L, revoked.id()));
        assertThat(current(revoked).providerErrorCode()).isEqualTo("DINGTALK_CREDENTIAL_UNAVAILABLE");
        var partial = delivery(1L, 1L, operator.actor().actorId());
        handler.handle(job(1L, 1L, partial.id()));
        assertThat(current(partial).providerErrorCode()).isEqualTo("DINGTALK_CREDENTIAL_UNAVAILABLE");
        assertThat(RECEIVER.connections()).isEqualTo(beforeRevocation);
        assertThat(account(operator).path("credentialConfigured").asBoolean()).isFalse();

        var selected = request(operator, "PUT", "/channel-accounts/" + ACCOUNT_ID, JSON.writeValueAsString(Map.of(
                "channel", "DINGTALK", "providerCode", GROUP, "accountName", "Renamed incident room", "expectedVersion", "10",
                "dingTalkSelection", Map.of("endpoint", RECEIVER.endpoint().toString(),
                        "tokenCredentialId", renamed.path("dingTalkConfiguration").path("tokenCredentialId").asString()))));
        assertThat(selected.path("dingTalkConfiguration").path("policyRevision").asString()).isEqualTo("2");
        assertThat(providerBindings.findExact(operator, ownerScope, MessageChannel.DINGTALK, ownerScope, GROUP, legacyVersion)).isEmpty();
        assertThat(providerBindings.findExact(operator, ownerScope, MessageChannel.DINGTALK, ownerScope, GROUP,
                previousNativeVersion)).isEmpty();
        assertThat(providerBindings.findExact(operator, ownerScope, MessageChannel.DINGTALK, ownerScope, GROUP,
                ACCOUNT_ID + ":managed:2:mentions:10")).isPresent();
        assertThat(current(sent).status()).isEqualTo(MessageDeliveryStatus.SENT);
        assertThat(current(lost).status()).isEqualTo(MessageDeliveryStatus.UNKNOWN);
        var selectedToken = selected.path("dingTalkConfiguration").path("tokenCredentialId").asString();
        String create = """
                {"channel":"DINGTALK","providerCode":"new-robot","accountName":"New robot",
                 "dingTalkSelection":{"endpoint":"%s","tokenCredentialId":"%s"}}
                """;
        assertThat(http(operator, "POST", "/channel-accounts", create.formatted(RECEIVER.endpoint(), selectedToken)).statusCode())
                .isEqualTo(400);
        assertThat(jdbc.queryForObject("select count(*) from message_channel_account where provider_code='new-robot'", Long.class))
                .isZero();
        var newAccount = request(operator, "POST", "/channel-accounts", create.formatted("https://oapi.dingtalk.com/robot/send", selectedToken));
        assertThat(newAccount.path("credentialConfigured").asBoolean()).isTrue();
        assertThat(newAccount.path("dingTalkConfiguration").path("signingBindingId").isNull()).isTrue();
        var newReference = verifyRuleReference(operator, ownerScope, "new-robot");
        var newNative = providerBindings.findExact(operator, ownerScope, MessageChannel.DINGTALK, ownerScope, "new-robot",
                newAccount.path("id").asString() + ":managed:1").orElseThrow();
        assertThat(newReference.targetConfigRevision()).isEqualTo(newNative.configurationRevision());
        assertThat(verifyRuleReference(operator, ownerScope, GROUP).targetEvidenceDigest())
                .isNotEqualTo(referenceBeforeRebind.targetEvidenceDigest());
        verifyPreCutoverRuleEvidence(operator, ownerScope, false);

        providerIndependentRecovery(operator);
        var tokenId = Long.parseLong(selected.path("dingTalkConfiguration").path("tokenCredentialId").asString());
        long tokenVersion = jdbc.queryForObject("select version_no from credential where id=?", Long.class, tokenId);
        RECEIVER.beforeReply(() -> credentials.rotate(operator, new RotateCredentialCommand(owner, tokenId, tokenVersion,
                new CredentialMaterial.ApiKey("synthetic-after-wire"), null)));
        var unsigned = delivery(1L, 1L, operator.actor().actorId());
        handler.handle(job(1L, 1L, unsigned.id()));
        assertThat(current(unsigned).status()).isEqualTo(MessageDeliveryStatus.SENT);
        var wire = RECEIVER.next();
        assertThat(wire).isNotNull();
        assertThat(wire.unsigned()).isTrue();
        assertThat(wire.tokenMatches()).isTrue();
        assertThat(wire.targetMatches()).isTrue();
        assertThat(jdbc.queryForObject("select version_no from credential where id=?", Long.class, tokenId)).isEqualTo(tokenVersion + 1);
    }

    private void verifyPreCutoverRuleEvidence(SecurityContext operator, NativeMetadataOwner owner, boolean eligible) {
        var fixture = LEGACY_RULE.get();
        assertThat(fixture).isNotNull();
        var access = new ReleaseAccess(operator.appId(), operator.appContext().appCode(), operator.tenantId(),
                new ReleaseActor(operator.actor().actorType(), operator.actor().actorId(), null), operator);
        var scope = new BindingScope(access, owner, "metadata-release:installation:install");
        var verification = businessReferences.revalidate(scope, fixture.requirement(), fixture.snapshot().target());
        assertThat(verification.valid()).as("revalidate the binding captured from the predecessor database").isEqualTo(eligible);
        if (eligible) {
            assertThat(businessReferences.resolve(scope, fixture.requirement(), fixture.snapshot().value()))
                    .isEqualTo(fixture.snapshot().target());
            Content projected = ReflectionTestUtils.invokeMethod(ruleContributor, "content", access, owner, fixture.artifact(),
                    fixture.payload(), fixture.snapshots(), Map.of());
            assertThat(JSON.readTree(projected.recipientStrategy()).get(0).path("configPayload").path("recipients")
                    .get(0).path("recipientId").asString()).isEqualTo(GROUP);
            assertThat(providerBindings.candidates(operator, owner, MessageChannel.DINGTALK, 0, 20, GROUP).items())
                    .extracting(NotificationProviderBindingCatalog.Definition::version).containsExactly(ACCOUNT_ID + ":managed:1");
        } else {
            assertThat(verification.issues()).extracting(issue -> issue.code())
                    .containsExactly("RELEASE_TARGET_BUSINESS_REFERENCE_CHANGED");
            assertThatThrownBy(() -> ReflectionTestUtils.invokeMethod(ruleContributor, "content", access, owner, fixture.artifact(),
                    fixture.payload(), fixture.snapshots(), Map.of()))
                    .isInstanceOf(IllegalArgumentException.class);
        }
    }

    private record LegacyRuleEvidence(PortableArtifact artifact, MessageRuleReleaseContent payload,
            EnvironmentRequirement requirement, BindingSnapshot snapshot) {
        Map<String, BindingSnapshot> snapshots() {
            var tenant = artifact.environmentRequirements().stream().filter(item -> item.kind().equals("TENANT"))
                    .findFirst().orElseThrow();
            var tenantBinding = new BindingSnapshot(82003L, 1, tenant.logicalKey(),
                    new ResolvedBinding(new BindingValue.Tenant(1L), "fixture-owner", tenant.contractDigest()), tenant.contractDigest());
            return Map.of(requirement.logicalKey(), snapshot, tenant.logicalKey(), tenantBinding);
        }

        private static LegacyRuleEvidence capture(JdbcTemplate jdbc) {
            var json = new PortableArtifactJson();
            var owner = new NativeMetadataOwner(MetadataScope.TENANT, 1L, 1L);
            var nativeContent = new Content("legacy-rule-group", "Legacy group rule",
                    MessageTriggerKey.event("fixture.dingtalk-live-test", 1), 0, "{}", """
                    [{"strategyType":"FIXED_RECIPIENTS","channels":["DINGTALK"],"required":true,"configPayload":{
                        "recipients":[{"recipientType":"DINGTALK_GROUP","recipientId":"legacy-incident-room","channels":["DINGTALK"]}]
                    }}]
                    """, "[]", "[]", "{}", "{}", null, null, null);
            var portable = new MessageRulePortableContent(List.of()).export(nativeContent).content();
            var payload = new MessageRuleReleaseContent(portable, true, Map.of());
            var key = new ArtifactKey("MESSAGE_EVENT_RULE", "TENANT", "saasforge", "1", nativeContent.ruleCode());
            String payloadJson = json.canonicalJson(payload);
            var requirements = MessageRulePortableArtifactExporter.requirements(key, "fixture-source", "1", portable);
            var requirement = requirements.stream().filter(item -> item.kind().equals("BUSINESS_REFERENCE")).findFirst().orElseThrow();
            String digest = json.artifactDigest(key, "fixture-source", "1", 1, payloadJson, List.of(), requirements, List.of(), List.of());
            var artifact = new PortableArtifact(new ArtifactRef(key, "fixture-source", "1", digest), 1, payloadJson, List.of(),
                    requirements, List.of(), List.of());
            return jdbc.queryForObject("""
                    select id,version_no,config_payload::text,secret_ref,credential_key_version,sender_name,sender_address,
                        priority,daily_quota,monthly_quota,provider_code
                    from message_channel_account where app_id=1 and tenant_id=1 and id=? and channel='DINGTALK'
                        and status='ENABLED' and credential_ciphertext is not null
                    """, (row, index) -> {
                // Predecessor framing, deliberately independent of the new catalog and adoption digest.
                Object[] fields = {row.getLong(1), row.getLong(2), row.getString(3), row.getString(4), row.getString(5),
                        row.getString(6), row.getString(7), row.getObject(8, Integer.class),
                        row.getObject(9, Integer.class), row.getObject(10, Integer.class)};
                String revision = Sha256Digests.framed(Arrays.stream(fields)
                        .map(value -> value == null ? "NULL" : value.getClass().getName() + ":" + value)
                        .toArray(String[]::new));
                String group = row.getString(11);
                String evidence = json.digestValue(Map.of("owner", owner, "code", group,
                        "version", row.getLong(1) + ":" + row.getLong(2), "configurationRevision", revision,
                        "formats", List.of("MARKDOWN", "PLAIN_TEXT")));
                var reference = portable.references().getFirst();
                var value = new BindingValue.BusinessReference(reference.namespace(), group, json.digest(reference.contractJson()));
                var snapshot = new BindingSnapshot(82002L, 1, requirement.logicalKey(), new ResolvedBinding(value, revision, evidence),
                        "a".repeat(64));
                return new LegacyRuleEvidence(artifact, payload, requirement, snapshot);
            }, ACCOUNT_ID);
        }
    }

    private TargetReference verifyRuleReference(SecurityContext operator, NativeMetadataOwner owner, String code) {
        var json = new PortableArtifactJson();
        var scope = new BindingScope(new ReleaseAccess(operator.appId(), operator.appContext().appCode(), operator.tenantId(),
                new ReleaseActor(operator.actor().actorType(), operator.actor().actorId(), null), operator),
                owner, "metadata-release:installation:install");
        String nativeContract = json.canonicalJson(Map.of("recipientType", "DINGTALK_GROUP", "channels", List.of("DINGTALK")));
        String contract = json.canonicalJson(Map.of("schemaVersion", 1, "namespace", ruleGroups.namespace(), "schemaDigest", json.digest(nativeContract)));
        var requirement = new EnvironmentRequirement("group", "BUSINESS_REFERENCE", contract, json.digest(contract));
        var target = ruleGroups.resolve(scope, requirement, code);
        assertThat(target).isPresent();
        assertThat(ruleGroups.candidates(scope, requirement, new CandidateQuery(0, 20, code)).items()).contains(target.orElseThrow());
        assertThat(ruleGroups.nativeValue(scope, requirement, code, nativeContract).path("recipientId").asString()).isEqualTo(code);
        return target.orElseThrow();
    }

    private void recordFenceRemovalStatus() {
        jdbc.execute("create table fixture_robot_fence_removal(delivery_id bigint, next_status text)");
        jdbc.execute("""
                create function fixture_robot_fence_capture() returns trigger language plpgsql as $$
                begin
                  insert into fixture_robot_fence_removal values (new.id, new.status);
                  return new;
                end $$;
                create trigger fixture_robot_fence_capture after update on message_delivery
                  for each row when (old.dingtalk_effect_version is not null and new.dingtalk_effect_version is null)
                  execute function fixture_robot_fence_capture();
                """);
    }

    private void verifyIntermediary(SecurityContext operator, int responseCode) throws Exception {
        RECEIVER.responseCode(responseCode);
        var delivery = delivery(1L, 1L, operator.actor().actorId());
        int before = RECEIVER.connections();
        var result = application.dispatchDelivery(new DispatchMessageDeliveryCommand(operator, delivery.id()));
        assertWire(false);
        assertThat(result.status()).isEqualTo(MessageDeliveryStatus.UNKNOWN);
        assertThat(notifications.dingTalkEffectAdmittedAt(1L, 1L, delivery.id())).isPresent();
        application.dispatchDelivery(new DispatchMessageDeliveryCommand(operator, delivery.id()));
        assertThat(RECEIVER.connections()).isEqualTo(before + 1);
    }

    private void verifyMentionPolicyBeforeWire(SecurityContext operator, NativeMetadataOwner owner, String legacyVersion) throws Exception {
        RECEIVER.responseCode(0);
        int before = RECEIVER.connections();
        var delivery = delivery(1L, 1L, operator.actor().actorId());
        var generations = bindingGenerations();
        var previousNative = verifyRuleReference(operator, owner, GROUP);
        BEFORE_PERMIT.set(() -> {
            try { updateMention(operator, false, "8"); }
            catch (Exception failure) { throw new AssertionError(failure); }
        });
        var result = application.dispatchDelivery(new DispatchMessageDeliveryCommand(operator, delivery.id()));
        assertThat(result.providerErrorCode()).isEqualTo("DINGTALK_CREDENTIAL_UNAVAILABLE");
        assertThat(RECEIVER.connections()).isEqualTo(before);
        assertThat(providerBindings.findExact(operator, owner, MessageChannel.DINGTALK, owner, GROUP, legacyVersion)).isEmpty();
        assertThat(bindingGenerations()).isEqualTo(generations);
        verifyPreCutoverRuleEvidence(operator, owner, false);
        assertThat(account(operator).path("configPayload").asString()).doesNotContain("_dingTalkMentionRevision");
        assertThat(verifyRuleReference(operator, owner, GROUP).targetEvidenceDigest()).isNotEqualTo(previousNative.targetEvidenceDigest());
        var fresh = delivery(1L, 1L, operator.actor().actorId());
        assertThat(application.dispatchDelivery(new DispatchMessageDeliveryCommand(operator, fresh.id())).status()).isEqualTo(MessageDeliveryStatus.SENT);
        assertThat(RECEIVER.next().payload().path("at").path("isAtAll").asBoolean()).isFalse();
        updateMention(operator, true, "9");
        assertThat(providerBindings.findExact(operator, owner, MessageChannel.DINGTALK, owner, GROUP, legacyVersion)).isEmpty();
    }

    private void updateMention(SecurityContext operator, boolean atAll, String version) throws Exception {
        request(operator, "PUT", "/channel-accounts/" + ACCOUNT_ID, JSON.writeValueAsString(Map.of(
                "channel", "DINGTALK", "providerCode", GROUP, "accountName", "Renamed incident room",
                "expectedVersion", version, "atAll", atAll, "configPayload", "{\"_dingTalkMentionRevision\":0}")));
    }

    private List<Map<String, Object>> bindingGenerations() {
        return jdbc.queryForList("""
                select b.id,b.binding_generation from credential_binding b
                join notification_dingtalk_robot_credential r on b.id in (r.token_binding_id,r.signing_binding_id)
                where r.app_id=1 and r.tenant_id=1 and r.account_id=? order by b.id
                """, ACCOUNT_ID);
    }

    private void providerIndependentRecovery(SecurityContext operator) throws Exception {
        var crash = delivery(1L, 1L, operator.actor().actorId());
        var job = job(1L, 1L, crash.id());
        AFTER_RESPONSE.set(() -> { throw new AssertionError("fixture process stopped after receipt"); });
        assertThatThrownBy(() -> handler.handle(job)).isInstanceOf(AssertionError.class);
        assertThat(RECEIVER.next()).isNotNull();
        assertThat(current(crash).status()).isEqualTo(MessageDeliveryStatus.SENDING);
        assertThat(notifications.dingTalkEffectAdmittedAt(1L, 1L, crash.id())).isPresent();
        jdbc.update("update message_delivery set dingtalk_effect_at=clock_timestamp()-interval '61 seconds' where id=?", crash.id());
        int before = RECEIVER.connections();
        var target = AopTestUtils.getTargetObject(application);
        Object ports = ReflectionTestUtils.getField(target, "channelPorts");
        try {
            ReflectionTestUtils.setField(target, "channelPorts", Map.of());
            assertThat(handler.handle(job).succeeded()).isFalse();
            assertThat(current(crash).status()).isEqualTo(MessageDeliveryStatus.UNKNOWN);
            assertThat(current(crash).providerErrorCode()).isEqualTo("DINGTALK_ACCEPTANCE_UNKNOWN");
        } finally {
            ReflectionTestUtils.setField(target, "channelPorts", ports);
        }
        assertThat(RECEIVER.connections()).isEqualTo(before);
    }

    private void publicLiveTests(SecurityContext operator) throws Exception {
        var draft = template(1L, 1L, operator.actor().actorId());
        notifications.saveTemplate(draft);
        String test = """
                {"liveSend":true,"testChannel":"DINGTALK","variables":{},"testRecipient":{"channelAccountId":"82001"}}
                """;
        var templateResult = request(operator, "POST", "/templates/" + draft.id() + "/test?ownerScope=TENANT", test);
        assertThat(templateResult.path("deliveries").get(0).path("status").asString()).isEqualTo("SENT");
        assertWire(false);
        var published = application.publishTemplate(new PublishMessageTemplateCommand(operator, MetadataScope.TENANT, draft.id()));
        var recipient = new RecipientStrategyBinding("FIXED_RECIPIENTS", List.of(MessageChannel.DINGTALK), true,
                Map.of("recipients", List.of(Map.of("recipientType", "DINGTALK_GROUP", "recipientId", GROUP,
                        "channels", List.of("DINGTALK")))));
        var rule = application.createEventRule(new CreateMessageEventRuleCommand(operator, MetadataScope.TENANT,
                "dingtalk_public_test", "DingTalk test", MessageTriggerKey.event("fixture.dingtalk-live-test", 1),
                null, null, List.of(new TemplateBinding(MessageChannel.DINGTALK, published.templateCode(), true)),
                List.of(recipient), 0));
        var head = application.eventRulePublication(operator, rule);
        application.publishEventRule(operator, rule.id(), rule.tenantId(), head.draftRevisionId(), head.draftRevisionId().toString());
        var ruleResult = request(operator, "POST", "/event-rules/" + rule.id() + "/test?ownerScope=TENANT", test);
        assertThat(ruleResult.path("deliveries").get(0).path("status").asString()).isEqualTo("SENT");
        assertWire(false);
    }

    private void assertWire(boolean rotated) throws Exception {
        var wire = RECEIVER.next();
        assertThat(wire).isNotNull();
        assertThat(wire.targetMatches()).isTrue();
        assertThat(wire.tokenMatches()).isTrue();
        assertThat(wire.signatureMatches()).isEqualTo(!rotated);
        assertThat(wire.rotatedSignatureMatches()).isEqualTo(rotated);
        assertThat(wire.unsigned()).isFalse();
        assertThat(wire.authorizationHeader()).isFalse();
        assertThat(wire.payload().path("text").path("content").asString()).isEqualTo("Fixture DingTalk message");
        assertThat(wire.payload().path("at").path("isAtAll").asBoolean()).isTrue();
    }

    private JsonNode account(SecurityContext operator) throws Exception {
        return request(operator, "GET", "/channel-accounts?channel=DINGTALK", null).path("items").get(0);
    }

    private JsonNode request(SecurityContext operator, String method, String path, String body) throws Exception {
        var response = http(operator, method, path, body);
        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
        assertThat(response.body()).doesNotContain(TOKEN, SIGNING);
        return JSON.readTree(response.body()).path("data");
    }

    private HttpResponse<String> http(SecurityContext operator, String method, String path, String body) throws Exception {
        try (var client = HttpClient.newHttpClient()) {
            return client.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/v1/notifications" + path))
                    .header("Authorization", "Bearer " + tokens.issueToken(operator).accessToken()).header("Content-Type", "application/json")
                    .method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body)).build(),
                    HttpResponse.BodyHandlers.ofString());
        }
    }

    private SecurityContext session() {
        Long admin = jdbc.queryForObject("select id from sys_user where username='admin'", Long.class);
        var context = authentication.createSecurityContext(admin, 1L, apps.requireAppContext(1L));
        var session = sessions.create(new CreateRefreshSessionCommand(context, RefreshClientType.ADMIN_WEB,
                "platform-admin-web", SessionAuthenticationOrigin.nativeAuthentication()));
        return context.withSessionId(session.sessionId());
    }

    private MessageDelivery delivery(Long app, Long tenant, Long author) throws Exception {
        if (app != 1L || tenant != 1L) {
            PlatformSchemaFixture.seedScope(jdbc.getDataSource(), app, tenant);
            jdbc.update("""
                    insert into sys_tenant_app(id,tenant_id,app_id,status,enabled_at,created_at,updated_at)
                    values(?,?,?,'ACTIVE',now(),now(),now())
                    """, MybatisPlusIdGenerator.nextId(), tenant, app);
        }
        var now = clock.instant();
        var template = template(app, tenant, author);
        var request = MessageRequest.create(MybatisPlusIdGenerator.nextId(), tenant, app, MessageRequestSource.SYSTEM,
                null, null, null, MessageType.OPERATIONS, "dingtalk-fixture", "fixture", "dingtalk:" + template.id(),
                "{}", null, "dingtalk-fixture", "SYSTEM", null, "fixture:dingtalk", now);
        var delivery = MessageDelivery.pending(MybatisPlusIdGenerator.nextId(), tenant, request.id(), MessageChannel.DINGTALK,
                template.id(), template.templateCode(), 1, MessageContentFormat.PLAIN_TEXT, RecipientType.DINGTALK_GROUP,
                GROUP, null, null, false, null, "Fixture DingTalk message", "{}", ACCOUNT_ID, 2, now);
        transactions.executeWithoutResult(status -> {
            notifications.saveTemplate(template);
            notifications.saveRequestIfAbsent(request);
            notifications.saveDelivery(delivery);
        });
        return delivery;
    }

    private MessageTemplate template(Long app, Long tenant, Long author) {
        long id = MybatisPlusIdGenerator.nextId();
        return MessageTemplate.draft(id, app, tenant, "dingtalk-" + id, "Fixture DingTalk", MessageChannel.DINGTALK,
                MessageType.OPERATIONS, MessageContentFormat.PLAIN_TEXT, "zh-HK", 1, null,
                "Fixture DingTalk message", null, "{}", "{}", author, clock.instant());
    }

    private AsyncJob job(Long app, Long tenant, Long deliveryId) {
        Long id = MybatisPlusIdGenerator.nextId();
        var job = AsyncJob.create(tenant, app, id, NotificationSendJobHandler.JOB_TYPE, "message_delivery",
                deliveryId.toString(), Map.of("deliveryId", deliveryId.toString()), 2, "notification:delivery:" + deliveryId,
                AsyncJobTriggerMode.THREAD, 0, Duration.ofMinutes(2), "dingtalk-fixture", clock.instant());
        return transactions.execute(status -> {
            jobs.insert(job);
            return jobs.claimById(id, clock.instant()).orElseThrow();
        });
    }

    private MessageDelivery current(MessageDelivery delivery) {
        return notifications.findDeliveryById(delivery.tenantId(), delivery.id()).orElseThrow();
    }

    private static CredentialMaterial.SigningKey signingKey(String secret) {
        return new CredentialMaterial.SigningKey(CredentialMaterial.SigningAlgorithm.NATIVE_HMAC_SHA256,
                Base64.getEncoder().encodeToString(secret.getBytes(StandardCharsets.UTF_8)));
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class ControlledNetwork {
        @Bean FlywayMigrationStrategy prepareRobotAdoption() {
            return flyway -> DingTalkRobotAdoptionFixture.migrateLegacy(flyway, RECEIVER.endpoint(),
                    jdbc -> LEGACY_RULE.set(LegacyRuleEvidence.capture(jdbc)));
        }

        @Bean DingTalkRobotGateway controlledDingTalkGateway(DingTalkRobotProperties properties, Clock clock) {
            var gateway = new HttpDingTalkRobotGateway(properties, clock, (host, timeout) -> {
                if (!"robot-fixture.test".equals(host)) throw new java.net.UnknownHostException();
                BEFORE_PERMIT.getAndSet(() -> { }).run();
                return List.of(InetAddress.getByName("127.0.0.1"));
            }, new BoundedPinnedHttpTransport(RECEIVER.sslContext()));
            return (target, request, token, signing, deadline, beforeSend) -> {
                var response = gateway.send(target, request, token, signing, deadline, beforeSend);
                AFTER_RESPONSE.getAndSet(() -> { }).run();
                return response;
            };
        }

        @Bean io.saasforge.event.catalog.EventDefinitionProvider dingTalkTestEvent() {
            return new io.saasforge.event.catalog.EventDefinitionProvider() {
                @Override public String sourceModule() { return "fixture"; }
                @Override public String providerId() { return "dingtalk-fixture"; }
                @Override public List<io.saasforge.event.catalog.EventDefinition> definitions() {
                    return List.of(new io.saasforge.event.catalog.EventDefinition("fixture.dingtalk-live-test",
                            "Fixture DingTalk live test", "Fixture DingTalk live test", sourceModule(), "fixture", 1, true, Map.of()));
                }
            };
        }
    }

    private static ControlledDingTalkRobotReceiver receiver() {
        try {
            return new ControlledDingTalkRobotReceiver();
        } catch (IOException invalid) {
            throw new IllegalStateException(invalid);
        }
    }
}
