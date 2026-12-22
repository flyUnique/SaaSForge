package io.saasforge.app.metadatarelease;

import io.saasforge.metadata.MetadataScope;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.fileparsing.application.catalog.FileParseCapabilityCatalogQueryService;
import io.saasforge.fileparsing.application.profile.FileParseProfileDefinitionValidator;
import io.saasforge.fileparsing.application.profile.FileParseProfileInstallationService;
import io.saasforge.fileparsing.application.profile.FileParseProfileManagementApplicationService;
import io.saasforge.fileparsing.application.profile.FileParseProfileManagementApplicationService.CreateProfileCommand;
import io.saasforge.fileparsing.application.profile.FileParseProfileManagementApplicationService.PublishDraftCommand;
import io.saasforge.fileparsing.application.profile.FileParseProfileManagementApplicationService.SaveDraftCommand;
import io.saasforge.fileparsing.core.business.BusinessAdoptionResult;
import io.saasforge.fileparsing.core.business.BusinessMatchResult;
import io.saasforge.fileparsing.core.business.BusinessValidationResult;
import io.saasforge.fileparsing.core.business.FileParseBusinessAction;
import io.saasforge.fileparsing.core.business.FileParseBusinessContext;
import io.saasforge.fileparsing.core.business.FileParseBusinessHandler;
import io.saasforge.fileparsing.core.business.FileParseBusinessReadCriteria;
import io.saasforge.fileparsing.core.business.FileParseBusinessReadScope;
import io.saasforge.fileparsing.core.business.FileParseBusinessReference;
import io.saasforge.fileparsing.core.business.FileParseCandidateView;
import io.saasforge.fileparsing.core.business.FileParseReviewedCandidate;
import io.saasforge.fileparsing.core.business.FileParseSourceBinding;
import io.saasforge.fileparsing.core.business.FileParseSubmissionAuthorization;
import io.saasforge.fileparsing.core.crypto.CanonicalJson;
import io.saasforge.fileparsing.core.profile.FileParseProfile;
import io.saasforge.fileparsing.core.profile.FileParseProfileDefinition;
import io.saasforge.fileparsing.core.profile.FileParseProfileDefinition.StageDefinition;
import io.saasforge.fileparsing.core.profile.FileParseProfileVersion;
import io.saasforge.fileparsing.core.stage.FileParseDefinitionRoutingContext;
import io.saasforge.fileparsing.core.stage.FileParseExecutionPolicyRegistry;
import io.saasforge.fileparsing.core.stage.FileParseExecutionTarget;
import io.saasforge.fileparsing.core.stage.FileParseProcessorContext;
import io.saasforge.fileparsing.core.stage.FileParseProcessorDescriptor;
import io.saasforge.fileparsing.core.stage.FileParseProcessorRegistry;
import io.saasforge.fileparsing.core.stage.FileParseProcessorResult;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.workspace.FileParseArtifactRole;
import io.saasforge.fileparsing.port.FileParseProfileRepository;
import io.saasforge.fileparsing.port.FileParseStageProcessor;
import io.saasforge.fileparsing.port.SandboxStageExecutorPort;
import io.saasforge.metadata.installation.NativeMetadataOwner;
import io.saasforge.metadatarelease.core.ReleasePromotionService;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.Receipt;
import io.saasforge.metadatarelease.core.model.ArtifactKey;
import io.saasforge.metadatarelease.core.model.ExportRequest;
import io.saasforge.metadatarelease.core.model.InstallationState;
import java.util.ArrayList;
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
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Genuine ordinary authoring and native runtime selection across two databases and HTTP receivers.
 * Only the external extraction, business handler and Sandbox execution ports are controlled fixtures.
 * Profile validation, registries, all six other processors and release contributors are production beans.
 * No AI inference, Sandbox worker execution, file request pipeline or business adoption is claimed here.
 */
@Testcontainers
class TwoEnvironmentFileParseNativeAcceptanceTest {
    @Container static final PostgreSQLContainer SOURCE = new PostgreSQLContainer("postgres:16-alpine");
    @Container static final PostgreSQLContainer TARGET = new PostgreSQLContainer("postgres:16-alpine");

    private static final String CODE = "NATIVE_FILE_PARSE";
    private static final String HANDLER = "native-file-parse-business-fixture";
    private static final String EXTRACT = "fixture.native-file-parse-extract";
    private static final FileParseProfileDefinition.InputPolicy INPUT = new FileParseProfileDefinition.InputPolicy(
            Set.of("image/png"), 1_048_576L, 5, 1_000_000L);
    private static final FileParseProfileDefinition.QualityPolicy QUALITY = new FileParseProfileDefinition.QualityPolicy(75);
    private static final FileParseProfileDefinition.ReviewPolicy REVIEW = new FileParseProfileDefinition.ReviewPolicy(true);
    private static final FileParseProfileDefinition.RetentionPolicy RETENTION = new FileParseProfileDefinition.RetentionPolicy(1);

    @Test
    void ordinarySevenStageProfilesValidateSelectAndRestoreIndependentlyForTwoApps() {
        try (var fixture = new TwoEnvironmentMetadataReleaseFixture(SOURCE, TARGET,
                List.of(FileParseExternalConfiguration.class), Map.of())) {
            var sources = List.of(
                    createPublishedSource(fixture, fixture.source.appId, fixture.target.appId, "App one"),
                    createPublishedSource(fixture, fixture.source.otherAppId, fixture.target.otherAppId, "App two"));
            var installed = new ArrayList<Installed>();
            for (var source : sources) {
                var access = fixture.source.access(source.sourceApp(), 1L);
                var promotion = fixture.promote(List.of(new ExportRequest(new ArtifactKey("FILE_PARSE_PROFILE", "APP",
                        access.appCode(), null, CODE), source.version().profileVersionId(), "file-parsing")),
                        "file-parse-native:" + source.sourceApp(), source.sourceApp(), source.targetApp());
                var bundle = fixture.source.bean(ReleasePromotionService.class).getBundle(access, promotion.sourceBundleId());
                assertThat(bundle.artifacts()).hasSize(1);
                var artifact = bundle.artifacts().getFirst();
                // This production contract validates registry declarations; it has no environment binding API.
                assertThat(artifact.environmentRequirements()).isEmpty();
                assertThat(artifact.attachments()).isEmpty();
                assertThat(artifact.dependencies()).isEmpty();
                assertThat(artifact.capabilities()).singleElement().satisfies(capability -> {
                    assertThat(capability.kind()).isEqualTo("FILE_PARSE_RUNTIME");
                    assertThat(capability.code()).isEqualTo("PROFILE");
                });
                var installation = fixture.bindAll(promotion, source.sourceApp(), source.targetApp());
                assertThat(fixture.target.prepare(installation, source.targetApp())).isEqualTo(InstallationState.READY);
                var receipt = fixture.target.apply(installation, "file-parse-native-apply:" + source.sourceApp(), source.targetApp());
                assertThat(receipt.items()).hasSize(1);
                var nativeVersion = receipt.items().getFirst().nativeVersion();
                assertThat(nativeVersion.key().owner()).isEqualTo(new NativeMetadataOwner(MetadataScope.APP, source.targetApp(), null));
                var selected = fixture.target.bean(FileParseProfileRepository.class)
                        .findCurrentPublishedVersion(source.targetApp(), CODE).orElseThrow();
                assertThat(selected.profileId()).isEqualTo(nativeVersion.resourceId()).isNotEqualTo(source.version().profileId());
                assertThat(selected.profileVersionId()).isEqualTo(nativeVersion.versionId()).isNotEqualTo(source.version().profileVersionId());
                assertThat(selected.appId()).isEqualTo(source.targetApp());
                assertThat(selected.status()).isEqualTo(FileParseProfileVersion.Status.PUBLISHED);
                assertThat(selected.stageConfig()).isEqualTo(source.version().stageConfig());
                var definition = definition(selected, source.label());
                assertThat(selected.contentHash()).isEqualTo(CanonicalJson.sha256Hex(
                        definition.toSnapshotJson(fixture.target.bean(ObjectMapper.class))));
                assertThat(selected.contentHash()).isNotEqualTo(source.version().contentHash());
                assertNativeContracts(fixture.target, definition);
                assertRealValidatorRejectsInvalidContracts(fixture.target, definition);
                assertThat(fixture.target.bean(FileParseProfileRepository.class)
                        .findVersionById(otherApp(fixture.target, source.targetApp()), selected.profileVersionId())).isEmpty();
                var versionRow = versionRow(fixture.target, source.targetApp(), selected.profileVersionId());
                assertThat(versionRow.get("created_by_type")).isEqualTo("SYS_USER");
                assertThat(versionRow.get("created_by_id")).isEqualTo(1L);
                assertThat(versionRow.get("published_by_type")).isEqualTo("SYS_USER");
                assertThat(versionRow.get("published_by_id")).isEqualTo(1L);
                installed.add(new Installed(source, selected, receipt, versionRow));
            }
            assertThat(installed.getFirst().version().profileVersionId()).isNotEqualTo(installed.getLast().version().profileVersionId());
            for (int index = 0; index < installed.size(); index++) {
                var current = installed.get(index);
                fixture.target.restore(current.receipt(), "file-parse-native-restore:" + current.source().sourceApp(), current.source().targetApp());
                var repository = fixture.target.bean(FileParseProfileRepository.class);
                assertThat(repository.findCurrentPublishedVersion(current.source().targetApp(), CODE)).isEmpty();
                assertThat(repository.findProfile(current.source().targetApp(), CODE).orElseThrow().status())
                        .isEqualTo(FileParseProfile.Status.WITHDRAWN);
                var retained = repository.findVersionById(current.source().targetApp(), current.version().profileVersionId()).orElseThrow();
                assertThat(retained.status()).isEqualTo(FileParseProfileVersion.Status.RETIRED);
                assertThat(retained.stageConfig()).isEqualTo(current.version().stageConfig());
                var restored = versionRow(fixture.target, current.source().targetApp(), current.version().profileVersionId());
                for (String fact : List.of("created_by_type", "created_by_id", "created_at", "published_by_type", "published_by_id", "published_at"))
                    assertThat(restored.get(fact)).as("retained immutable native fact %s", fact).isEqualTo(current.row().get(fact));
                assertThat(restored.get("updated_by_type")).isEqualTo("SYS_USER");
                assertThat(restored.get("updated_by_id")).isEqualTo(1L);
                if (index == 0) assertThat(repository.findCurrentPublishedVersion(installed.getLast().source().targetApp(), CODE))
                        .contains(installed.getLast().version());
                assertSourceUnchanged(fixture, current.source());
            }
        }
    }

    private static Source createPublishedSource(TwoEnvironmentMetadataReleaseFixture fixture, long sourceApp, long targetApp, String label) {
        var environment = fixture.source;
        var author = environment.caller(sourceApp, 1L);
        var management = environment.bean(FileParseProfileManagementApplicationService.class);
        var created = management.create(author, new CreateProfileCommand(CODE, label, HANDLER, INPUT, stages("Initial draft"),
                outputSchema(environment.bean(ObjectMapper.class)), QUALITY, REVIEW, RETENTION));
        var saved = management.saveDraft(author, new SaveDraftCommand(CODE, HANDLER, INPUT, stages(label),
                outputSchema(environment.bean(ObjectMapper.class)), QUALITY, REVIEW, RETENTION,
                created.draftVersion().orElseThrow().rowVersionNo()));
        assertThat(saved.rowVersionNo()).isEqualTo(created.draftVersion().orElseThrow().rowVersionNo() + 1);
        management.publishDraft(author, new PublishDraftCommand(CODE, saved.rowVersionNo()));
        var version = environment.bean(FileParseProfileRepository.class).findCurrentPublishedVersion(sourceApp, CODE).orElseThrow();
        assertNativeContracts(environment, definition(version, label));
        var state = environment.bean(FileParseProfileInstallationService.class).inspect(author, new NativeMetadataOwner(MetadataScope.APP, sourceApp, null), CODE);
        return new Source(sourceApp, targetApp, label, version, state, profileRows(environment, sourceApp),
                versionRow(environment, sourceApp, version.profileVersionId()));
    }

    private static void assertNativeContracts(TwoEnvironmentMetadataReleaseFixture.Environment environment, FileParseProfileDefinition definition) {
        environment.bean(FileParseProfileDefinitionValidator.class).validate(definition);
        var catalog = environment.bean(FileParseCapabilityCatalogQueryService.class).catalog();
        assertThat(catalog.businessHandlers()).anySatisfy(value -> assertThat(value.handlerCode()).isEqualTo(HANDLER));
        assertThat(catalog.contentTypes()).contains("image/png");
        assertThat(definition.stages()).extracting(StageDefinition::stageCode).containsExactly(
                FileParseStageCode.INPUT_VALIDATE, FileParseStageCode.PREPROCESS, FileParseStageCode.EXTRACT,
                FileParseStageCode.NORMALIZE, FileParseStageCode.BUSINESS_MATCH,
                FileParseStageCode.BUSINESS_VALIDATE, FileParseStageCode.BUILD_CANDIDATE);
        assertThat(definition.stages().stream().mapToInt(StageDefinition::weight).sum()).isEqualTo(100);
        var processors = environment.bean(FileParseProcessorRegistry.class);
        var routes = environment.bean(FileParseExecutionPolicyRegistry.class);
        assertThat(processors.sandboxExecutor()).isPresent();
        for (var stage : definition.stages()) {
            var route = routes.require(stage.routePolicyCode());
            var targets = route.targetsForDefinition(new FileParseDefinitionRoutingContext(definition.appId(), stage.stageCode(), INPUT, stage.safeParameters()));
            assertThat(targets).isNotEmpty();
            for (var target : targets) {
                var descriptor = processors.require(stage.processorCode(), stage.processorVersion(), target).descriptor();
                assertThat(descriptor.stageCode()).isEqualTo(stage.stageCode());
                assertThat(descriptor.supportedTargets()).contains(target);
                assertThat(catalog.processors()).anySatisfy(value -> {
                    assertThat(value.processorCode()).isEqualTo(descriptor.processorCode());
                    assertThat(value.processorVersion()).isEqualTo(descriptor.processorVersion());
                    assertThat(value.safeParameterSchema()).isEqualTo(descriptor.safeParameterSchema());
                });
            }
        }
        assertThat(routes.require("sandbox-only-v1").targetsForDefinition(new FileParseDefinitionRoutingContext(
                definition.appId(), FileParseStageCode.PREPROCESS, INPUT, Map.of()))).containsExactly(FileParseExecutionTarget.SANDBOX);
        assertThat(processors.require("builtin.document-preprocess", "1", FileParseExecutionTarget.SANDBOX).descriptor().outputArtifactRoles())
                .contains(FileParseArtifactRole.PREPROCESS_PAGE, FileParseArtifactRole.NATIVE_TEXT);
    }

    private static void assertRealValidatorRejectsInvalidContracts(TwoEnvironmentMetadataReleaseFixture.Environment environment, FileParseProfileDefinition valid) {
        var validator = environment.bean(FileParseProfileDefinitionValidator.class);
        var missingProcessor = new ArrayList<>(valid.stages());
        var extract = missingProcessor.get(2);
        missingProcessor.set(2, new StageDefinition(extract.stageCode(), EXTRACT, "99", extract.routePolicyCode(), extract.weight(), false, extract.safeParameters()));
        assertThatThrownBy(() -> validator.validate(withStages(valid, missingProcessor))).hasMessageContaining("processor unavailable");
        var invalidParameters = new ArrayList<>(valid.stages());
        invalidParameters.set(2, new StageDefinition(extract.stageCode(), EXTRACT, "1", extract.routePolicyCode(), extract.weight(), false,
                Map.of("fixtureLabel", 99)));
        assertThatThrownBy(() -> validator.validate(withStages(valid, invalidParameters))).hasMessageContaining("safeParameters");
        var unsupportedSandbox = new ArrayList<>(valid.stages());
        var normalize = unsupportedSandbox.get(3);
        unsupportedSandbox.set(3, new StageDefinition(normalize.stageCode(), normalize.processorCode(), "1", "sandbox-only-v1", normalize.weight(), false, Map.of()));
        assertThatThrownBy(() -> validator.validate(withStages(valid, unsupportedSandbox))).hasMessageContaining("does not support route target SANDBOX");
    }

    private static List<StageDefinition> stages(String label) {
        return List.of(stage(FileParseStageCode.INPUT_VALIDATE, "builtin.input-validate", 5),
                new StageDefinition(FileParseStageCode.PREPROCESS, "builtin.document-preprocess", "1", "sandbox-only-v1", 20, false, Map.of()),
                new StageDefinition(FileParseStageCode.EXTRACT, EXTRACT, "1", "local-only-v1", 35, false, Map.of("fixtureLabel", label)),
                stage(FileParseStageCode.NORMALIZE, "builtin.normalize", 10),
                stage(FileParseStageCode.BUSINESS_MATCH, "business-handler.match", 10),
                stage(FileParseStageCode.BUSINESS_VALIDATE, "business-handler.validate", 10),
                stage(FileParseStageCode.BUILD_CANDIDATE, "builtin.build-candidate", 10));
    }

    private static StageDefinition stage(FileParseStageCode stage, String code, int weight) {
        return new StageDefinition(stage, code, stage == FileParseStageCode.BUSINESS_MATCH ? "2" : "1", "local-only-v1", weight, false, Map.of());
    }
    private static JsonNode outputSchema(ObjectMapper mapper) {
        return mapper.createObjectNode().put("type", "object").set("properties",
                mapper.createObjectNode().set("documentName", mapper.createObjectNode().put("type", "string")));
    }
    private static FileParseProfileDefinition definition(FileParseProfileVersion version, String label) {
        return new FileParseProfileDefinition(version.appId(), version.profileCode(), label, version.versionNo(), version.businessHandlerCode(),
                version.inputPolicy(), version.stageConfig(), version.outputSchema(), version.qualityPolicy(), version.reviewPolicy(), version.retentionPolicy());
    }
    private static FileParseProfileDefinition withStages(FileParseProfileDefinition definition, List<StageDefinition> stages) {
        return new FileParseProfileDefinition(definition.appId(), definition.profileCode(), definition.displayName(), definition.versionNo(),
                definition.businessHandlerCode(), definition.inputPolicy(), stages, definition.outputSchema(), definition.qualityPolicy(), definition.reviewPolicy(), definition.retentionPolicy());
    }
    private static long otherApp(TwoEnvironmentMetadataReleaseFixture.Environment environment, long app) {
        return app == environment.appId ? environment.otherAppId : environment.appId;
    }
    private static Map<String, Object> versionRow(TwoEnvironmentMetadataReleaseFixture.Environment environment, long app, long version) {
        return environment.jdbc.queryForMap("select * from file_parse_profile_version where app_id=? and id=?", app, version);
    }
    private static List<Map<String, Object>> profileRows(TwoEnvironmentMetadataReleaseFixture.Environment environment, long app) {
        return environment.jdbc.queryForList("select * from file_parse_profile where app_id=? and profile_code=?", app, CODE);
    }
    private static void assertSourceUnchanged(TwoEnvironmentMetadataReleaseFixture fixture, Source source) {
        assertThat(fixture.source.bean(FileParseProfileInstallationService.class).inspect(fixture.source.caller(source.sourceApp(), 1L),
                new NativeMetadataOwner(MetadataScope.APP, source.sourceApp(), null), CODE)).isEqualTo(source.state());
        assertThat(fixture.source.bean(FileParseProfileRepository.class).findCurrentPublishedVersion(source.sourceApp(), CODE)).contains(source.version());
        assertThat(profileRows(fixture.source, source.sourceApp())).isEqualTo(source.rows());
        assertThat(versionRow(fixture.source, source.sourceApp(), source.version().profileVersionId())).isEqualTo(source.versionRow());
    }

    private record Source(long sourceApp, long targetApp, String label, FileParseProfileVersion version,
            FileParseProfileInstallationService.State state, List<Map<String, Object>> rows, Map<String, Object> versionRow) { }
    private record Installed(Source source, FileParseProfileVersion version, Receipt receipt, Map<String, Object> row) { }

    @TestConfiguration(proxyBeanMethods = false)
    static class FileParseExternalConfiguration {
        @Bean FileParseBusinessHandler nativeFileParseBusinessHandler() { return new NativeBusinessHandler(); }
        @Bean FileParseStageProcessor nativeFileParseExtractProcessor(ObjectMapper mapper) {
            var schema = mapper.createObjectNode().put("type", "object").put("additionalProperties", false);
            schema.putArray("required").add("fixtureLabel");
            schema.putObject("properties").putObject("fixtureLabel").put("type", "string");
            var descriptor = FileParseProcessorDescriptor.builder(EXTRACT, "1", FileParseStageCode.EXTRACT)
                    .inputRoles(Set.of(FileParseArtifactRole.PREPROCESS_PAGE))
                    .outputRoles(Set.of(FileParseArtifactRole.EXTRACTED_JSON)).safeParameters(schema).build();
            return new FileParseStageProcessor() {
                @Override public FileParseProcessorDescriptor descriptor() { return descriptor; }
                @Override public long maximumInputBytes() { return 1_048_576L; }
                @Override public long maximumOutputBytes() { return 16_384L; }
                @Override public FileParseProcessorResult execute(FileParseProcessorContext context) {
                    throw new AssertionError("Metadata acceptance must not execute external extraction");
                }
            };
        }
        @Bean SandboxStageExecutorPort nativeFileParseSandboxExecutionPort() {
            return context -> { throw new AssertionError("Metadata acceptance must not execute the external Sandbox worker"); };
        }
    }

    /** Explicit test business extension; the generic platform does not register a business policy. */
    private static final class NativeBusinessHandler implements FileParseBusinessHandler {
        @Override public String handlerCode() { return HANDLER; }
        @Override public FileParseSubmissionAuthorization authorizeSubmission(FileParseBusinessContext context,
                FileParseBusinessReference reference, String fileCode) {
            return new FileParseSubmissionAuthorization(fileCode, reference, new FileParseSourceBinding(reference.bizType(), reference.bizId(), "INPUT"));
        }
        @Override public FileParseBusinessReadScope resolveReadScope(FileParseBusinessContext context,
                FileParseBusinessAction action, FileParseBusinessReadCriteria criteria) { return FileParseBusinessReadScope.none(); }
        @Override public void requireAccess(FileParseBusinessContext context, FileParseBusinessReference reference,
                FileParseBusinessAction action) { throw new UnsupportedOperationException("Business execution is outside metadata acceptance"); }
        @Override public BusinessMatchResult match(FileParseBusinessContext context, FileParseBusinessReference reference,
                FileParseCandidateView candidate) { return BusinessMatchResult.matched(); }
        @Override public BusinessValidationResult validate(FileParseBusinessContext context, FileParseBusinessReference reference,
                FileParseCandidateView candidate) { return BusinessValidationResult.valid(); }
        @Override public BusinessAdoptionResult adopt(FileParseBusinessContext context, FileParseBusinessReference reference,
                FileParseReviewedCandidate candidate) { throw new UnsupportedOperationException("Business adoption is outside metadata acceptance"); }
    }
}
