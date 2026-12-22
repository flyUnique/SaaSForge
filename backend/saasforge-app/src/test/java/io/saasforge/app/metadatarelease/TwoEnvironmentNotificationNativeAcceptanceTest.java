package io.saasforge.app.metadatarelease;

import io.saasforge.metadata.MetadataScope;

import io.saasforge.event.catalog.EventDefinition;
import io.saasforge.event.catalog.EventDefinitionProvider;
import io.saasforge.event.catalog.EventFieldDefinition;
import io.saasforge.event.catalog.EventFieldType;
import io.saasforge.metadata.installation.NativeMetadataOwner;
import io.saasforge.metadatachange.port.MetadataRevisionRepository;
import io.saasforge.metadatarelease.core.EnvironmentBindingService;
import io.saasforge.metadatarelease.core.ReleasePromotionService;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.Receipt;
import io.saasforge.metadatarelease.core.model.ArtifactKey;
import io.saasforge.metadatarelease.core.model.BindingValue;
import io.saasforge.metadatarelease.core.model.EnvironmentRequirement;
import io.saasforge.metadatarelease.core.model.ExportRequest;
import io.saasforge.metadatarelease.core.model.InstallationState;
import io.saasforge.metadatarelease.port.publication.MetadataPublicationHeadRepository;
import io.saasforge.metadatarelease.port.EnvironmentBindingResolver.CandidateQuery;
import io.saasforge.notification.application.CreateMessageEventRuleCommand;
import io.saasforge.notification.application.CreateMessageTemplateCommand;
import io.saasforge.notification.application.CreateNotificationFromTriggerCommand;
import io.saasforge.notification.application.MessageEventRuleInstallationService;
import io.saasforge.notification.application.MessageEventRuleManagementService;
import io.saasforge.notification.application.MessageEventRulePublicationCoordinator;
import io.saasforge.notification.application.NotificationApplicationService;
import io.saasforge.notification.application.NotificationRuleCatalog;
import io.saasforge.notification.application.NotificationTriggerStatus;
import io.saasforge.notification.application.TemplateBinding;
import io.saasforge.notification.application.TemplateBindingJsonCodec;
import io.saasforge.notification.application.recipient.RecipientStrategyBinding;
import io.saasforge.notification.application.recipient.TriggerFieldRecipientStrategyResolver;
import io.saasforge.notification.domain.MessageChannel;
import io.saasforge.notification.domain.MessageContentFormat;
import io.saasforge.notification.domain.MessageDeliveryStatus;
import io.saasforge.notification.domain.MessageEventRule;
import io.saasforge.notification.domain.MessageEventRuleStatus;
import io.saasforge.notification.domain.MessageTemplate;
import io.saasforge.notification.domain.MessageTemplateDefinition;
import io.saasforge.notification.domain.MessageTemplateStatus;
import io.saasforge.notification.domain.MessageTriggerKey;
import io.saasforge.notification.domain.MessageType;
import io.saasforge.notification.domain.RecipientType;
import io.saasforge.notification.port.NotificationRepository;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import static org.assertj.core.api.Assertions.assertThat;

/** Ordinary App and tenant publications cross real HTTP receivers and drive native local inbox routing. */
@Testcontainers
class TwoEnvironmentNotificationNativeAcceptanceTest {
    @Container static final PostgreSQLContainer SOURCE = new PostgreSQLContainer("postgres:16-alpine");
    @Container static final PostgreSQLContainer TARGET = new PostgreSQLContainer("postgres:16-alpine");
    private static final String EVENT = "native.metadata.changed";
    private static final String TEMPLATE = "native_metadata_notice";
    private static final String RULE = "native_metadata_rule";
    private static final MessageTriggerKey TRIGGER = MessageTriggerKey.event(EVENT, 1);

    @Test
    void ordinaryAppAndTenantTemplatesAndRulesPromoteRouteAndWithdrawInTwoAppsAndTwoRealTenants() {
        try (var fixture = new NotificationEnvironments(SOURCE, TARGET)) {
            for (int appIndex : List.of(0, 1)) {
                long sourceApp = appIndex == 0 ? fixture.source.appId : fixture.source.otherAppId;
                long targetApp = appIndex == 0 ? fixture.target.appId : fixture.target.otherAppId;
                for (String ownerCase : List.of("APP", "TENANT_A", "TENANT_B")) {
                    boolean tenantB = ownerCase.equals("TENANT_B");
                    Long sourceTenant = ownerCase.equals("APP") ? null : tenantB ? fixture.source.tenantB : fixture.source.tenantA;
                    long targetTenant = tenantB ? fixture.target.tenantB : fixture.target.tenantA;
                    Long targetOwnerTenant = ownerCase.equals("APP") ? null : targetTenant;
                    String scope = ownerCase.equals("APP") ? "APP" : "TENANT";
                    String operation = "notification-native:" + appIndex + ":" + ownerCase;
                    var published = ordinarySource(fixture.source, sourceApp, sourceTenant);
                    var sourceAccess = fixture.source.access(sourceApp, sourceTenant == null ? 1L : sourceTenant);
                    var root = new ExportRequest(new ArtifactKey("MESSAGE_EVENT_RULE", scope, sourceAccess.appCode(),
                            sourceTenant == null ? null : sourceAccess.securityContext().tenantContext().tenantCode(), RULE), published.revisionId(), "notification");
                    var promoted = fixture.promote(root, operation, sourceApp, targetApp);
                    var bundle = fixture.source.bean(ReleasePromotionService.class).getBundle(sourceAccess, promoted.sourceBundleId());
                    assertThat(bundle.artifacts()).hasSize(2);
                    assertThat(bundle.artifacts()).extracting(artifact -> artifact.ref().key().resourceType())
                            .containsExactlyInAnyOrder("MESSAGE_TEMPLATE", "MESSAGE_EVENT_RULE");
                    var ruleArtifact = bundle.artifacts().stream().filter(artifact -> artifact.ref().key().resourceType().equals("MESSAGE_EVENT_RULE"))
                            .findFirst().orElseThrow();
                    assertThat(ruleArtifact.dependencies()).singleElement().satisfies(reference -> {
                        assertThat(reference.key().resourceType()).isEqualTo("MESSAGE_TEMPLATE");
                        assertThat(reference.key().metadataScope()).isEqualTo(scope);
                        assertThat(reference.key().tenantCode()).isEqualTo(root.key().tenantCode());
                        assertThat(reference.version()).isEqualTo(published.template().version().toString());
                    });
                    assertThat(ruleArtifact.capabilities()).extracting(capability -> capability.kind())
                            .contains("NOTIFICATION_EVENT", "NOTIFICATION_RECIPIENT");
                    Long installation = bindNativeCandidates(fixture.target, targetApp, targetTenant, promoted.targetInstallationId(),
                            bundle.artifacts().stream().flatMap(artifact -> artifact.environmentRequirements().stream()).toList());
                    assertThat(fixture.target.prepare(installation, targetApp)).isEqualTo(InstallationState.READY);
                    var applied = fixture.target.apply(installation, operation + ":apply", targetApp);
                    assertThat(applied.items()).hasSize(2);
                    assertThat(applied.items()).allSatisfy(item -> assertThat(item.plan().key().owner())
                            .isEqualTo(new NativeMetadataOwner(MetadataScope.valueOf(scope), targetApp, targetOwnerTenant)));
                    var templateItem = item(applied, "MESSAGE_TEMPLATE");
                    var ruleItem = item(applied, "MESSAGE_EVENT_RULE");
                    assertThat(templateItem.nativeVersion().versionId()).isPositive().isNotEqualTo(published.template().id());
                    assertThat(ruleItem.nativeVersion().versionId()).isPositive().isNotEqualTo(published.revisionId());
                    verifyTargetRuntime(fixture.target, targetApp, targetTenant, published, applied, operation);
                    fixture.target.restore(applied, operation + ":restore", targetApp);
                    verifyWithdrawal(fixture.target, targetApp, targetTenant, applied, operation);
                    assertThat(fixture.source.bean(NotificationRepository.class).findExactTemplate(sourceApp, sourceTenant,
                            TEMPLATE, published.template().id())).contains(published.template());
                    assertThat(fixture.source.bean(NotificationRepository.class).findExactEventRule(sourceApp, sourceTenant,
                            published.rule().id())).contains(published.rule());
                    assertThat(fixture.source.bean(MessageEventRuleInstallationService.class).export(sourceAccess.securityContext(),
                            new NativeMetadataOwner(MetadataScope.valueOf(scope), sourceApp, sourceTenant), RULE, published.revisionId())).isEqualTo(published.source());
                    long otherSourceTenant = tenantB ? fixture.source.tenantA : fixture.source.tenantB;
                    assertThat(fixture.source.bean(NotificationRepository.class).findExactTemplate(sourceApp, otherSourceTenant,
                            TEMPLATE, published.template().id())).isEmpty();
                    assertThat(fixture.source.bean(NotificationRepository.class).findExactEventRule(sourceApp, otherSourceTenant,
                            published.rule().id())).isEmpty();
                }
            }
        }
    }

    private static Published ordinarySource(TwoEnvironmentMetadataReleaseFixture.Environment environment, long app, Long tenant) {
        var caller = environment.caller(app, tenant == null ? 1L : tenant);
        var ownerScope = tenant == null ? io.saasforge.metadata.MetadataScope.APP : io.saasforge.metadata.MetadataScope.TENANT;
        var notifications = environment.bean(NotificationApplicationService.class);
        var draft = notifications.createTemplate(new CreateMessageTemplateCommand(caller, ownerScope, TEMPLATE, "Native metadata notice",
                List.of(MessageChannel.INBOX), MessageType.OPERATIONS, MessageContentFormat.PLAIN_TEXT, "en", 1,
                "Native {{label}}", "Body {{label}}", null, "{\"label\":{\"type\":\"STRING\",\"required\":true}}", "{}"));
        var template = notifications.publishExactTemplate(caller, TEMPLATE, draft.id(), tenant, draft.versionNo());
        assertThat(template.status()).isEqualTo(MessageTemplateStatus.PUBLISHED);
        var management = environment.bean(MessageEventRuleManagementService.class);
        var authored = management.create(new CreateMessageEventRuleCommand(caller, ownerScope, RULE, "Native metadata routing", TRIGGER,
                null, null, List.of(new TemplateBinding(MessageChannel.INBOX, TEMPLATE, true)),
                List.of(new RecipientStrategyBinding(TriggerFieldRecipientStrategyResolver.STRATEGY_TYPE, List.of(MessageChannel.INBOX), true,
                        Map.of("recipientType", "SYS_USER", "recipientIdField", "recipientUserId"))), List.of(), 321, 0, null));
        var identity = authored.publication().identity();
        var history = environment.bean(MetadataRevisionRepository.class);
        var revision = (tenant == null ? history.findApp(app, identity.resourceType(), identity.resourceKey(), authored.publication().draftRevisionId())
                : history.findTenant(app, tenant, identity.resourceType(), identity.resourceKey(), authored.publication().draftRevisionId())).orElseThrow();
        var published = management.publish(caller, ownerScope, authored.rule().id(), revision.id(), revision.contentRevision());
        assertThat(published.rule().status()).isEqualTo(MessageEventRuleStatus.ENABLED);
        assertThat(published.publication().draftRevisionId()).isNull();
        assertThat(published.publication().publishedRevisionId()).isEqualTo(revision.id());
        var source = environment.bean(MessageEventRuleInstallationService.class).export(caller,
                new NativeMetadataOwner(io.saasforge.metadata.MetadataScope.valueOf(ownerScope.name()), app, tenant), RULE, revision.id());
        var actualTemplate = environment.bean(NotificationRepository.class).findExactTemplate(app, tenant, TEMPLATE, template.id()).orElseThrow();
        var actualRule = environment.bean(NotificationRepository.class).findExactEventRule(app, tenant, published.rule().id()).orElseThrow();
        return new Published(actualTemplate, actualRule, revision.id(), source);
    }

    private static Long bindNativeCandidates(TwoEnvironmentMetadataReleaseFixture.Environment target, long app, long tenant,
            Long installation, List<EnvironmentRequirement> requirements) {
        var bindings = target.bean(EnvironmentBindingService.class);
        var access = target.access(app, 1L);
        for (var requirement : requirements.stream().distinct()
                .sorted(Comparator.comparingInt(value -> value.kind().equals("TENANT") ? 0 : 1)).toList()) {
            var candidates = bindings.candidates(access, installation, requirement.logicalKey(), new CandidateQuery(0, 100,
                    requirement.kind().equals("MESSAGE_PROVIDER") ? "local-inbox" : ""));
            BindingValue selected;
            if (requirement.kind().equals("TENANT")) {
                selected = candidates.items().stream().map(candidate -> candidate.value())
                        .filter(value -> value instanceof BindingValue.Tenant reference && reference.tenantId().equals(tenant))
                        .findFirst().orElseThrow(() -> new AssertionError("Missing actual tenant candidate"));
            } else {
                assertThat(requirement.kind()).isEqualTo("MESSAGE_PROVIDER");
                assertThat(candidates.items()).hasSize(1);
                selected = candidates.items().getFirst().value();
                assertThat(selected).isInstanceOfSatisfying(BindingValue.CodeReference.class, reference -> {
                    assertThat(reference.kind()).isEqualTo(BindingValue.Kind.MESSAGE_PROVIDER);
                    assertThat(reference.owner()).isEqualTo(new NativeMetadataOwner(MetadataScope.GLOBAL, null, null));
                    assertThat(reference.code()).isEqualTo("local-inbox");
                });
            }
            installation = bindings.bind(access, installation, requirement.logicalKey(), selected, 0).installationId();
        }
        return installation;
    }

    private static void verifyTargetRuntime(TwoEnvironmentMetadataReleaseFixture.Environment target, long app, long tenant,
            Published source, Receipt applied, String operation) {
        var repository = target.bean(NotificationRepository.class);
        var templateId = item(applied, "MESSAGE_TEMPLATE").nativeVersion().versionId();
        var ruleId = item(applied, "MESSAGE_EVENT_RULE").nativeVersion().resourceId();
        var nativeTemplate = repository.findPublishedTemplate(app, tenant, TEMPLATE, MessageChannel.INBOX).orElseThrow();
        assertThat(nativeTemplate.id()).isEqualTo(templateId);
        assertThat(nativeTemplate.appId()).isEqualTo(app);
        assertThat(nativeTemplate.tenantId()).isEqualTo(source.rule().tenantId() == null ? null : tenant);
        assertThat(MessageTemplateDefinition.of(nativeTemplate)).isEqualTo(MessageTemplateDefinition.of(source.template()));
        var nativeRule = target.bean(NotificationRuleCatalog.class).find(app, tenant, TRIGGER);
        assertThat(nativeRule).singleElement().satisfies(rule -> {
            assertThat(rule.id()).isEqualTo(ruleId);
            assertThat(rule.appId()).isEqualTo(app);
            assertThat(rule.tenantId()).isEqualTo(source.rule().tenantId() == null ? null : tenant);
            assertThat(rule.priority()).isEqualTo(321);
            assertThat(new TemplateBindingJsonCodec().parse(rule.templateBindings())).containsExactly(new TemplateBinding(MessageChannel.INBOX, TEMPLATE, true));
        });
        var caller = target.caller(app, tenant);
        var runtime = target.bean(NotificationApplicationService.class).createFromTrigger(runtimeCommand(target, app, tenant, operation));
        assertThat(runtime.status()).isEqualTo(NotificationTriggerStatus.CREATED);
        assertThat(runtime.requestResult().request().sourceAppId()).isEqualTo(app);
        assertThat(runtime.requestResult().request().tenantId()).isEqualTo(tenant);
        assertThat(runtime.requestResult().request().ruleId()).isEqualTo(ruleId);
        assertThat(runtime.requestResult().deliveries()).singleElement().satisfies(delivery -> {
            assertThat(delivery.templateId()).isEqualTo(templateId);
            assertThat(delivery.templateCode()).isEqualTo(TEMPLATE);
            assertThat(delivery.subjectSnapshot()).isEqualTo("Native " + operation);
            assertThat(delivery.bodySnapshot()).isEqualTo("Body " + operation);
            assertThat(delivery.recipientType()).isEqualTo(RecipientType.SYS_USER);
            assertThat(delivery.recipientId()).isEqualTo(caller.actor().actorId().toString());
            org.awaitility.Awaitility.await().atMost(java.time.Duration.ofSeconds(10)).untilAsserted(() ->
                    assertThat(repository.findDeliveryById(tenant, delivery.id()).orElseThrow().status())
                            .isEqualTo(MessageDeliveryStatus.SENT));
            assertThat(repository.findInboxByRecipient(tenant, RecipientType.SYS_USER, caller.actor().actorId().toString()))
                    .anySatisfy(inbox -> {
                        assertThat(inbox.deliveryId()).isEqualTo(delivery.id());
                        assertThat(inbox.title()).isEqualTo("Native " + operation);
                        assertThat(inbox.content()).isEqualTo("Body " + operation);
                    });
        });
        long otherApp = app == target.appId ? target.otherAppId : target.appId;
        long otherTenant = tenant == target.tenantA ? target.tenantB : target.tenantA;
        assertThat(repository.findExactTemplate(otherApp, source.rule().tenantId() == null ? null : tenant, TEMPLATE, templateId)).isEmpty();
        assertThat(repository.findExactTemplate(app, otherTenant, TEMPLATE, templateId)).isEmpty();
        assertThat(repository.findExactEventRule(otherApp, source.rule().tenantId() == null ? null : tenant, ruleId)).isEmpty();
        assertThat(repository.findExactEventRule(app, otherTenant, ruleId)).isEmpty();
        assertThat(target.bean(NotificationRuleCatalog.class).find(otherApp, tenant, TRIGGER)).isEmpty();
        if (source.rule().tenantId() == null) {
            assertThat(target.bean(NotificationRuleCatalog.class).find(app, otherTenant, TRIGGER)).singleElement().satisfies(row -> assertThat(row.id()).isEqualTo(ruleId));
            assertThat(repository.findPublishedTemplate(app, otherTenant, TEMPLATE, MessageChannel.INBOX).orElseThrow().id()).isEqualTo(templateId);
        } else assertThat(target.bean(NotificationRuleCatalog.class).find(app, otherTenant, TRIGGER)).isEmpty();
        assertThat(target.bean(NotificationApplicationService.class).createFromTrigger(runtimeCommand(target, otherApp, tenant, operation + ":wrong-app")).status())
                .isEqualTo(NotificationTriggerStatus.NO_MATCH);
        if (source.rule().tenantId() != null) assertThat(target.bean(NotificationApplicationService.class).createFromTrigger(runtimeCommand(target, app, otherTenant, operation + ":wrong-tenant")).status())
                .isEqualTo(NotificationTriggerStatus.NO_MATCH);
    }

    private static CreateNotificationFromTriggerCommand runtimeCommand(TwoEnvironmentMetadataReleaseFixture.Environment environment,
            long app, long tenant, String operation) {
        var caller = environment.caller(app, tenant);
        return new CreateNotificationFromTriggerCommand(caller, "native-trigger:" + operation, TRIGGER, "GENERIC", "native-object:" + operation,
                Map.of("label", operation, "recipientUserId", caller.actor().actorId().toString()), "native-notice:" + operation);
    }

    private static void verifyWithdrawal(TwoEnvironmentMetadataReleaseFixture.Environment target, long app, long tenant,
            Receipt applied, String operation) {
        var repository = target.bean(NotificationRepository.class);
        var templateId = item(applied, "MESSAGE_TEMPLATE").nativeVersion().versionId();
        var ruleId = item(applied, "MESSAGE_EVENT_RULE").nativeVersion().resourceId();
        assertThat(repository.findExactTemplate(app, item(applied, "MESSAGE_TEMPLATE").plan().key().owner().tenantId(), TEMPLATE, templateId).orElseThrow().status()).isEqualTo(MessageTemplateStatus.ARCHIVED);
        assertThat(repository.findPublishedTemplate(app, tenant, TEMPLATE, MessageChannel.INBOX)).isEmpty();
        var rule = repository.findExactEventRule(app, item(applied, "MESSAGE_EVENT_RULE").plan().key().owner().tenantId(), ruleId).orElseThrow();
        assertThat(rule.status()).isEqualTo(MessageEventRuleStatus.WITHDRAWN);
        var publication = target.bean(MetadataPublicationHeadRepository.class).find(MessageEventRulePublicationCoordinator.identity(rule)).orElseThrow();
        assertThat(publication.publishedRevisionId()).isNull();
        assertThat(publication.draftRevisionId()).isNull();
        assertThat(target.bean(NotificationRuleCatalog.class).find(app, tenant, TRIGGER)).isEmpty();
        assertThat(target.bean(NotificationApplicationService.class).createFromTrigger(runtimeCommand(target, app, tenant, operation + ":withdrawn")).status())
                .isEqualTo(NotificationTriggerStatus.NO_MATCH);
    }

    private static io.saasforge.metadatarelease.core.application.MetadataApplicationModels.AppliedItem item(Receipt receipt, String type) {
        return receipt.items().stream().filter(item -> item.plan().key().resourceType().equals(type)).findFirst().orElseThrow();
    }

    private record Published(MessageTemplate template, MessageEventRule rule, Long revisionId, MessageEventRuleInstallationService.Source source) { }

    @TestConfiguration(proxyBeanMethods = false)
    static class NotificationNativeConfiguration {
        @Bean
        EventDefinitionProvider nativeMetadataEventDefinition() {
            return new EventDefinitionProvider() {
                @Override public String sourceModule() { return "native-metadata-acceptance"; }
                @Override public String providerId() { return "native-metadata-acceptance:event-v1"; }
                @Override public Collection<EventDefinition> definitions() {
                    return List.of(new EventDefinition(EVENT, "Generic metadata change", "Controlled native event contract", sourceModule(), "GENERIC", 1, true,
                            Map.of("label", new EventFieldDefinition("label", EventFieldType.STRING, true, true, true, false, "Native message text"),
                                    "recipientUserId", new EventFieldDefinition("recipientUserId", EventFieldType.STRING, true, true, false, false, "Registered actor recipient"))));
                }
            };
        }

        @Bean TriggerFieldRecipientStrategyResolver nativeTriggerFieldRecipients() { return new TriggerFieldRecipientStrategyResolver(); }
    }

    /** Only extension declarations are controlled; contributors, authoring, transport and runtime repositories are production beans. */
    private static final class NotificationEnvironments implements AutoCloseable {
        private final TwoEnvironmentMetadataReleaseFixture fixture;
        private final TwoEnvironmentMetadataReleaseFixture.Environment source;
        private final TwoEnvironmentMetadataReleaseFixture.Environment target;

        NotificationEnvironments(PostgreSQLContainer sourceDatabase, PostgreSQLContainer targetDatabase) {
            fixture = new TwoEnvironmentMetadataReleaseFixture(sourceDatabase, targetDatabase,
                    List.of(NotificationNativeConfiguration.class), Map.of());
            source = fixture.source;
            target = fixture.target;
        }

        TwoEnvironmentMetadataReleaseFixture.Promotion promote(ExportRequest root, String key, long sourceApp, long targetApp) {
            return fixture.promote(List.of(root), key, sourceApp, targetApp);
        }

        @Override public void close() { fixture.close(); }
    }
}
