package io.saasforge.app.fileparsing;

import io.saasforge.app.SaaSForgeApplication;
import io.saasforge.fileparsing.application.debug.FileParseDebugDemoProfileDefinitionFactory;
import io.saasforge.fileparsing.application.debug.FileParseDebugDemoProfileService;
import io.saasforge.fileparsing.application.debug.FileParseDebugSubmissionService;
import io.saasforge.fileparsing.application.profile.FileParseProfileDetailView;
import io.saasforge.fileparsing.application.profile.FileParseProfileManagementApplicationService;
import io.saasforge.fileparsing.application.profile.FileParseProfileVersionView;
import io.saasforge.fileparsing.core.profile.FileParseProfile;
import io.saasforge.fileparsing.core.profile.FileParseProfileDefinition;
import io.saasforge.fileparsing.core.profile.FileParseProfileVersion;
import io.saasforge.security.AppContext;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.SecurityDataScope;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@SpringBootTest(
        classes = SaaSForgeApplication.class,
        webEnvironment = SpringBootTest.WebEnvironment.NONE,
        properties = {
                "spring.autoconfigure.exclude="
                        + "io.saasforge.scheduledtask.autoconfigure.ScheduledTaskSpringSchedulerAutoConfiguration",
                "saasforge.redis.enabled=false",
                "saasforge.messaging.enabled=false",
                "saasforge.ocr.enabled=false",
                "saasforge.ai.enabled=false",
                "saasforge.file-parsing.debug.enabled=true"
        }
)
@Testcontainers(disabledWithoutDocker = true)
class FileParseProfilePersistenceIntegrationTest {

    @Container
    private static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:16-alpine");

    @Autowired
    private FileParseProfileManagementApplicationService service;

    @Autowired
    private FileParseDebugDemoProfileDefinitionFactory definitionFactory;

    @Autowired
    private ApplicationContext applicationContext;

    @DynamicPropertySource
    static void databaseProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
    }

    @Test
    void savesAndPublishesDraftProfileWithJsonbFieldsUsingPostgres() {
        FileParseProfileDefinition definition = definitionFactory.definition(1L);
        FileParseProfileDetailView created = service.create(context(), createCommand(definition));
        FileParseProfileVersionView draft = created.draftVersion().orElseThrow();

        FileParseProfileVersionView saved = service.saveDraft(context(), saveCommand(definition, draft.rowVersionNo()));
        FileParseProfileDetailView published = service.publishDraft(
                context(),
                new FileParseProfileManagementApplicationService.PublishDraftCommand(
                        definition.profileCode(),
                        saved.rowVersionNo()
                )
        );

        assertThat(saved.status()).isEqualTo(FileParseProfileVersion.Status.DRAFT);
        assertThat(saved.rowVersionNo()).isEqualTo(draft.rowVersionNo() + 1);
        assertThat(published.status()).isEqualTo(FileParseProfile.Status.ACTIVE);
        assertThat(published.currentVersion()).isPresent();
        assertThat(published.currentVersion().orElseThrow().status())
                .isEqualTo(FileParseProfileVersion.Status.PUBLISHED);
        assertThat(published.draftVersion()).isEmpty();

        assertThat(applicationContext.getBean(io.saasforge.cache.application.CachePolicyRefreshService.class).refresh().successful()).isTrue();
        var repository = applicationContext.getBean(io.saasforge.fileparsing.port.FileParseProfileRepository.class);
        var meters = applicationContext.getBean(io.micrometer.core.instrument.MeterRegistry.class);
        var source = meters.counter("saasforge.cache.operations", "scene", "metadata-file-parse-profile-content",
                "mode", "LOCAL", "operation", "source", "result", "found");
        double before = source.count();
        var transaction = new org.springframework.transaction.support.TransactionTemplate(
                applicationContext.getBean(org.springframework.transaction.PlatformTransactionManager.class));
        transaction.setReadOnly(true);
        transaction.executeWithoutResult(status -> {
            var first = repository.findCurrentPublishedVersion(1L, definition.profileCode()).orElseThrow();
            var second = repository.findCurrentPublishedVersion(1L, definition.profileCode()).orElseThrow();
            assertThat(second.profileVersionId()).isEqualTo(first.profileVersionId());
            assertThat(second.outputSchema()).isEqualTo(first.outputSchema()).isNotSameAs(first.outputSchema());
        });
        assertThat(source.count() - before).isEqualTo(1);

        var demo = applicationContext.getBean(FileParseDebugDemoProfileService.class);
        var reference = demo.ensureDemoProfile(context());
        assertThat(reference.versionNo()).isEqualTo(12);
        assertThat(demo.ensureDemoProfile(context())).isEqualTo(reference);
        var current = repository.findCurrentPublishedVersion(1L, definition.profileCode()).orElseThrow();
        assertThat(current.profileVersionId()).isEqualTo(reference.profileVersionId());
        assertThat(current.stageConfig().stream().filter(stage -> stage.stageCode() == io.saasforge.fileparsing.core.stage.FileParseStageCode.EXTRACT)
                .findFirst().orElseThrow().frozenFlow()).isNotNull();
        var other = demo.ensureDemoProfile(context(2L));
        assertThat(other.profileVersionId()).isNotEqualTo(reference.profileVersionId());
        assertThat(repository.findCurrentPublishedVersion(2L, definition.profileCode()).orElseThrow().appId()).isEqualTo(2L);
        assertThat(repository.findCurrentPublishedVersion(1L, definition.profileCode()).orElseThrow().profileVersionId()).isEqualTo(reference.profileVersionId());



    }

    @Test
    void registersDebugServicesInFullApplicationContext() {
        assertThat(applicationContext.getBeansOfType(FileParseDebugDemoProfileService.class)).hasSize(1);
        assertThat(applicationContext.getBeansOfType(FileParseDebugSubmissionService.class)).hasSize(1);
    }

    @Test
    void registersEveryOrdinaryMetadataDefinitionWithOneDefaultLocalScene() {
        assertThat(applicationContext.getBeansOfType(io.saasforge.cache.adapter.metadata.NativeMetadataContentCache.class)).hasSize(1);
        var definitions = applicationContext.getBeansOfType(io.saasforge.cache.adapter.metadata.NativeMetadataContentDefinition.class).values();
        assertThat(definitions).extracting(value -> value.resourceType()).containsExactlyInAnyOrder(
                "WORKFLOW_TEMPLATE", "FILE_PARSE_PROFILE", "DOCUMENT_TEMPLATE", "CONTRACT_TEMPLATE", "IAM_INITIALIZATION_TEMPLATE",
                "MESSAGE_EVENT_RULE", "MESSAGE_TEMPLATE", "AI_PROMPT", "REPORT_VERSION", "BI_DATASET_VERSION", "BI_DIMENSION",
                "BI_METRIC_VERSION", "BI_CHART", "BI_DASHBOARD", "EXCHANGE_DATA_SOURCE", "EXCHANGE_QUERY_VERSION", "EXCHANGE_TEMPLATE",
                "AGENT_CAPABILITY", "AGENT_SKILL_RELEASE", "AGENT_RELEASE", "AGENT_POLICY", "SANDBOX_TEMPLATE", "SANDBOX_PROFILE", "SANDBOX_PROVIDER_ROUTE",
                "MESSAGING_CONNECTION", "MESSAGING_BINDING", "MESSAGING_SUBSCRIPTION");
        var scenes = applicationContext.getBean(io.saasforge.cache.core.CacheSceneRegistry.class);
        definitions.forEach(definition -> {
            assertThat(scenes.require(definition.scene().code())).isSameAs(definition.scene());
            assertThat(definition.scene().defaultPolicy().mode()).isEqualTo(io.saasforge.cache.core.CacheMode.LOCAL);
            assertThat(definition.scene().defaultPolicy().negativeTtl()).isEqualTo(java.time.Duration.ZERO);
        });
        assertThat(scenes.scenes()).noneMatch(scene -> scene.code().equals("metadata-cache-policy-content"));
    }

    private static FileParseProfileManagementApplicationService.CreateProfileCommand createCommand(
            FileParseProfileDefinition definition
    ) {
        return new FileParseProfileManagementApplicationService.CreateProfileCommand(
                definition.profileCode(),
                definition.displayName(),
                definition.businessHandlerCode(),
                definition.inputPolicy(),
                definition.stages(),
                definition.outputSchema(),
                definition.qualityPolicy(),
                definition.reviewPolicy(),
                definition.retentionPolicy()
        );
    }

    private static FileParseProfileManagementApplicationService.SaveDraftCommand saveCommand(
            FileParseProfileDefinition definition,
            long expectedVersionNo
    ) {
        return new FileParseProfileManagementApplicationService.SaveDraftCommand(
                definition.profileCode(),
                definition.businessHandlerCode(),
                definition.inputPolicy(),
                definition.stages(),
                definition.outputSchema(),
                definition.qualityPolicy(),
                definition.reviewPolicy(),
                definition.retentionPolicy(),
                expectedVersionNo
        );
    }

    private static SecurityContext context() { return context(1L); }

    private static SecurityContext context(Long appId) {
        return new SecurityContext(
                new TenantContext(1L, "tenant-1", "PLATFORM", "Tenant 1", 1L),
                new AppContext(appId, "app-" + appId, "App " + appId, 1L),
                Set.of(1L),
                new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, 1001L, "Admin", "INTERNAL"),
                Set.of(),
                Set.of(),
                List.<SecurityDataScope>of(),
                null,
                Set.of(),
                Set.of(),
                "trace-file-parse-profile-persistence",
                AuthenticationMethod.BEARER,
                9001L
        );
    }
}
