package io.saasforge.fileparsing.application.profile;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;
import io.saasforge.fileparsing.config.FileParsingProperties;
import io.saasforge.fileparsing.core.business.BusinessAdoptionResult;
import io.saasforge.fileparsing.core.business.BusinessMatchResult;
import io.saasforge.fileparsing.core.business.BusinessValidationResult;
import io.saasforge.fileparsing.core.business.FileParseBusinessAction;
import io.saasforge.fileparsing.core.business.FileParseBusinessContext;
import io.saasforge.fileparsing.core.business.FileParseBusinessHandler;
import io.saasforge.fileparsing.core.business.FileParseBusinessHandlerRegistry;
import io.saasforge.fileparsing.core.business.FileParseBusinessReadCriteria;
import io.saasforge.fileparsing.core.business.FileParseBusinessReadScope;
import io.saasforge.fileparsing.core.business.FileParseBusinessReference;
import io.saasforge.fileparsing.core.business.FileParseCandidateView;
import io.saasforge.fileparsing.core.business.FileParseReviewedCandidate;
import io.saasforge.fileparsing.core.business.FileParseSourceBinding;
import io.saasforge.fileparsing.core.business.FileParseSubmissionAuthorization;
import io.saasforge.fileparsing.core.profile.FileParseProfile;
import io.saasforge.fileparsing.core.profile.FileParseProfileDefinition;
import io.saasforge.fileparsing.core.profile.FileParseProfileDefinitionProvider;
import io.saasforge.fileparsing.core.profile.FileParseProfileVersion;
import io.saasforge.fileparsing.core.stage.FileParseExecutionPolicyRegistry;
import io.saasforge.fileparsing.core.stage.FileParseExecutionTarget;
import io.saasforge.fileparsing.core.stage.FileParseInputAdapterRegistry;
import io.saasforge.fileparsing.core.stage.FileParseInputInspection;
import io.saasforge.fileparsing.core.stage.FileParseProcessorContext;
import io.saasforge.fileparsing.core.stage.FileParseProcessorRegistry;
import io.saasforge.fileparsing.core.stage.FileParseProcessorResult;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.stage.FileParseStageOutcome;
import io.saasforge.fileparsing.port.FileParseExecutionPolicy;
import io.saasforge.fileparsing.port.FileParseInputAdapter;
import io.saasforge.fileparsing.port.FileParseProfilePublication;
import io.saasforge.fileparsing.port.FileParseProfileRepository;
import io.saasforge.fileparsing.port.FileParseStageProcessor;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class FileParseProfilePublisherTest {

    private static final Instant NOW = Instant.parse("2026-10-01T00:00:00Z");
    private final ObjectMapper objectMapper = new tools.jackson.databind.json.JsonMapper();

    @Test
    void refusesUnfrozenPublishedBuiltinEvenWhenItsAuthorHashMatches() {
        var repository = new InMemoryProfileRepository();
        var publisher = publisher(repository, false);
        var actor = FileParseProfilePublication.system(21L, "test-current-publication");
        var definition = validDefinition(21L, "current-only", 4, outputSchema()).withStage(3,
                validStage(FileParseStageCode.CLEAN, "builtin.clean", 10, false));
        var current = publisher.publish(definition, actor);
        assertThat(current.stageConfig().get(3).frozenTransform()).isNotNull();
        var unfrozen = FileParseProfileVersion.published(definition.appId(), definition.profileCode(),
                definition.versionNo(), definition.businessHandlerCode(), definition,
                io.saasforge.fileparsing.core.crypto.CanonicalJson.sha256Hex(definition.toSnapshotJson(objectMapper)))
                .withProfileId(current.profileId()).withProfileVersionId(current.profileVersionId());
        repository.versions.replaceAll((key, value) -> unfrozen);
        assertThatThrownBy(() -> publisher.publish(definition, actor))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("content hash drift");
        assertThat(repository.versionCount()).isEqualTo(1);
    }

    @Test
    void publishesImmutableVersionSnapshotsIdempotently() {
        InMemoryProfileRepository repository = new InMemoryProfileRepository();
        FileParseProfilePublisher publisher = publisher(repository, false);
        ObjectNode outputSchema = outputSchema();
        FileParseProfileDefinition definition = validDefinition(1L, "invoice", 1, outputSchema);

        FileParseProfileVersion first = publisher.publish(definition, FileParseProfilePublication.system(1L, "test-code-profile-publication"));
        outputSchema.put("mutatedAfterDefinition", true);
        FileParseProfileVersion second = publisher.publish(definition, FileParseProfilePublication.system(1L, "test-code-profile-publication"));

        assertThat(second.profileVersionId()).isEqualTo(first.profileVersionId());
        assertThat(second.contentHash()).isEqualTo(first.contentHash()).hasSize(64);
        assertThat(repository.versionCount()).isEqualTo(1);
        assertThat(repository.lastPublication).isEqualTo(FileParseProfilePublication.system(1L, "test-code-profile-publication"));
        assertThat(repository.lastPublishedAt).isEqualTo(NOW);
        assertThat(repository.findProfile(1L, "invoice").orElseThrow().status())
                .isEqualTo(FileParseProfile.Status.ACTIVE);
        assertThat(repository.findProfile(1L, "invoice").orElseThrow().currentVersionId())
                .isEqualTo(first.profileVersionId());
        assertThat(repository.findVersion(1L, "invoice", 1).orElseThrow().outputSchema().has("mutatedAfterDefinition"))
                .isFalse();

        ObjectNode fetchedSchema = (ObjectNode) repository.findVersion(1L, "invoice", 1).orElseThrow().outputSchema();
        fetchedSchema.put("mutatedFromAccessor", true);

        assertThat(repository.findVersion(1L, "invoice", 1).orElseThrow().outputSchema().has("mutatedFromAccessor"))
                .isFalse();
    }

    @Test
    void everyNewPublicationCarriesItsOwnDeclaredPresentation() {
        var repository = new InMemoryProfileRepository();
        var publisher = publisher(repository, false);
        var first = validDefinition(22L, "presentation", 1, outputSchema());
        publisher.publish(first, FileParseProfilePublication.system(22L, "test-publication:first"));
        var next = new FileParseProfileDefinition(first.appId(), first.profileCode(), "New declared name", 2,
                first.businessHandlerCode(), first.inputPolicy(), first.stages(), first.outputSchema(),
                first.qualityPolicy(), first.reviewPolicy(), first.retentionPolicy());
        publisher.publish(next, FileParseProfilePublication.system(22L, "test-publication:second"));
        assertThat(repository.findProfile(22L, first.profileCode()).orElseThrow().displayName()).isEqualTo(next.displayName());
    }

    @Test
    void rejectsPublicationFromAnotherAppBeforeReadingOrSavingProfiles() {
        InMemoryProfileRepository repository = new InMemoryProfileRepository();
        FileParseProfilePublisher publisher = publisher(repository, false);
        assertThatThrownBy(() -> publisher.publish(validDefinition(22L, "invoice", 1, outputSchema()),
                FileParseProfilePublication.system(11L, "bootstrap:11:invoice:1")))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("App must match");
        assertThat(repository.versionCount()).isZero();
        assertThat(repository.lastPublication).isNull();
    }

    @Test
    void rejectsSameVersionWithDifferentContentHash() {
        InMemoryProfileRepository repository = new InMemoryProfileRepository();
        FileParseProfilePublisher publisher = publisher(repository, false);

        publisher.publish(validDefinition(1L, "invoice", 1, outputSchema()), FileParseProfilePublication.system(1L, "test-code-profile-publication"));

        assertThatThrownBy(() -> publisher.publish(validDefinition(
                1L,
                "invoice",
                1,
                outputSchema().put("description", "different content")
        ), FileParseProfilePublication.system(1L, "test-code-profile-publication")))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("content hash drift");
    }

    @Test
    void validatesRegistriesStageOrderUnsafeFieldsReviewPolicyAndRouting() {
        FileParseProfilePublisher publisher = publisher(new InMemoryProfileRepository(), false);

        assertThatThrownBy(() -> publisher.publish(validDefinition(1L, "invoice", 1, outputSchema())
                .withBusinessHandlerCode("missing-handler"), FileParseProfilePublication.system(1L, "test-code-profile-publication")))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("business handler");

        assertThatThrownBy(() -> publisher.publish(validDefinition(1L, "invoice", 1, outputSchema())
                .withStage(0, validStage(FileParseStageCode.PREPROCESS, "builtin.document-preprocess", 20, false))
                .withStage(1, validStage(FileParseStageCode.INPUT_VALIDATE, "builtin.input-validate", 5, false)), FileParseProfilePublication.system(1L, "test-code-profile-publication")))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("stage dependency order");

        assertThatThrownBy(() -> publisher.publish(validDefinition(1L, "invoice", 1, outputSchema())
                .withStage(0, validStage(FileParseStageCode.INPUT_VALIDATE, "builtin.input-validate", 6, false)), FileParseProfilePublication.system(1L, "test-code-profile-publication")))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("weight");

        assertThatThrownBy(() -> publisher.publish(validDefinition(1L, "invoice", 1, outputSchema())
                .withStage(1, validStage(
                        FileParseStageCode.PREPROCESS,
                        "builtin.document-preprocess",
                        20,
                        false,
                        "local-only-v1",
                        Map.of("endpointUrl", "https://example.invalid")
                )), FileParseProfilePublication.system(1L, "test-code-profile-publication")))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("forbidden profile field");

        assertThatThrownBy(() -> publisher.publish(validDefinition(1L, "invoice", 1, outputSchema())
                .withReviewPolicy(new FileParseProfileDefinition.ReviewPolicy(false)), FileParseProfilePublication.system(1L, "test-code-profile-publication")))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("review");

        assertThatThrownBy(() -> publisher.publish(validDefinition(1L, "invoice", 1, outputSchema())
                .withStage(2, validStage(
                        FileParseStageCode.EXTRACT,
                        "document.extract",
                        45,
                        false,
                        "sandbox-only-v1",
                        Map.of()
                )), FileParseProfilePublication.system(1L, "test-code-profile-publication")))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("SANDBOX");
    }

    @Test
    void allowsSkippingOnlyRegisteredSkippableOptionalStages() {
        FileParseProfilePublisher publisher = publisher(new InMemoryProfileRepository(), false);

        FileParseProfileVersion published = publisher.publish(validDefinition(1L, "invoice", 1, outputSchema())
                .withStage(1, validStage(FileParseStageCode.PREPROCESS, "builtin.document-preprocess", 0, true))
                .withStage(2, validStage(FileParseStageCode.EXTRACT, "document.extract", 65, false)), FileParseProfilePublication.system(1L, "test-code-profile-publication"));

        assertThat(published.stageConfig().get(1).skipped()).isTrue();
    }

    @Test
    void bootstrapPublishesDefinitionsInDeterministicOrder() {
        InMemoryProfileRepository repository = new InMemoryProfileRepository();
        FileParseProfilePublisher publisher = publisher(repository, false);
        FileParseProfileBootstrap bootstrap = new FileParseProfileBootstrap(List.of(
                provider(validDefinition(2L, "b", 1, outputSchema())),
                provider(
                        validDefinition(1L, "z", 1, outputSchema()),
                        validDefinition(1L, "a", 1, outputSchema())
                )
        ), publisher);

        bootstrap.bootstrap();

        assertThat(repository.publicationKeys()).containsExactly(
                "1/a/1",
                "1/z/1",
                "2/b/1"
        );
    }

    @Test
    void bootstrapSkipsDefinitionsWithUnavailableProfileDependencies() {
        InMemoryProfileRepository repository = new InMemoryProfileRepository();
        FileParseProfilePublisher publisher = publisher(repository, false);
        FileParseProfileBootstrap bootstrap = new FileParseProfileBootstrap(List.of(
                provider(validDefinition(1L, "missing-extract", 1, outputSchema())
                        .withStage(2, validStage(FileParseStageCode.EXTRACT, "missing.extract", 45, false))),
                provider(validDefinition(1L, "available", 1, outputSchema()))
        ), publisher);

        bootstrap.bootstrap();

        assertThat(repository.publicationKeys()).containsExactly("1/available/1");
    }

    private FileParseProfilePublisher publisher(InMemoryProfileRepository repository, boolean sandboxAvailable) {
        return publisher(repository, sandboxAvailable, java.util.Optional.empty());
    }

    FileParseProfilePublisher publisher(InMemoryProfileRepository repository, boolean sandboxAvailable,
            java.util.Optional<io.saasforge.fileparsing.application.toolflow.compile.FileParseFlowPublicationAdmission> flows) {
        FileParsingProperties properties = new FileParsingProperties();
        FileParseProfileDefinitionValidator validator = new FileParseProfileDefinitionValidator(
                new FileParseBusinessHandlerRegistry(List.of(handler("invoice-handler"))),
                new FileParseProcessorRegistry(processors(), sandboxAvailable ? Optional.of(context -> FileParseProcessorResult.success(Map.of())) : Optional.empty()),
                new FileParseExecutionPolicyRegistry(List.of(
                        policy("local-only-v1", FileParseExecutionTarget.IN_PROCESS),
                        policy("sandbox-only-v1", FileParseExecutionTarget.SANDBOX)
                )),
                new FileParseInputAdapterRegistry(List.of(inputAdapter("image-adapter", Set.of("image/png")))),
                properties,
                io.saasforge.fileparsing.core.transform.FileParseProjectionTransformRegistry.builtins(objectMapper),
                null, null, flows
        );
        return new FileParseProfilePublisher(repository, validator, objectMapper, Clock.fixed(NOW, ZoneOffset.UTC));
    }

    FileParseProfileDefinition validDefinition(
            Long appId,
            String profileCode,
            int versionNo,
            JsonNode outputSchema
    ) {
        return new FileParseProfileDefinition(
                appId,
                profileCode,
                "Invoice Parser",
                versionNo,
                "invoice-handler",
                new FileParseProfileDefinition.InputPolicy(Set.of("image/png"), 1024, 1, 1000),
                List.of(
                        validStage(FileParseStageCode.INPUT_VALIDATE, "builtin.input-validate", 5, false),
                        validStage(FileParseStageCode.PREPROCESS, "builtin.document-preprocess", 20, false),
                        validStage(FileParseStageCode.EXTRACT, "document.extract", 45, false),
                        validStage(FileParseStageCode.NORMALIZE, "builtin.normalize", 10, false),
                        validStage(FileParseStageCode.BUSINESS_MATCH, "business-handler.match", 5, false),
                        validStage(FileParseStageCode.BUSINESS_VALIDATE, "business-handler.validate", 5, false),
                        validStage(FileParseStageCode.BUILD_CANDIDATE, "builtin.build-candidate", 10, false)
                ),
                outputSchema,
                new FileParseProfileDefinition.QualityPolicy(80),
                new FileParseProfileDefinition.ReviewPolicy(true),
                new FileParseProfileDefinition.RetentionPolicy(7)
        );
    }

    private static FileParseProfileDefinition.StageDefinition validStage(
            FileParseStageCode stageCode,
            String processorCode,
            int weight,
            boolean skipped
    ) {
        return validStage(stageCode, processorCode, weight, skipped, "local-only-v1", Map.of());
    }

    private static FileParseProfileDefinition.StageDefinition validStage(
            FileParseStageCode stageCode,
            String processorCode,
            int weight,
            boolean skipped,
            String routePolicyCode,
            Map<String, Object> safeParameters
    ) {
        return new FileParseProfileDefinition.StageDefinition(
                stageCode,
                processorCode,
                stageCode == FileParseStageCode.BUSINESS_MATCH ? "2" : "1",
                routePolicyCode,
                weight,
                skipped,
                safeParameters
        );
    }

    ObjectNode outputSchema() {
        ObjectNode schema = objectMapper.createObjectNode();
        schema.put("type", "object");
        schema.set("properties", objectMapper.createObjectNode());
        return schema;
    }

    static List<FileParseStageProcessor> processors() {
        return List.of(
                processor("builtin.input-validate", FileParseStageCode.INPUT_VALIDATE, false, Set.of(FileParseExecutionTarget.IN_PROCESS)),
                processor("builtin.document-preprocess", FileParseStageCode.PREPROCESS, true, Set.of(FileParseExecutionTarget.IN_PROCESS)),
                processor("document.extract", FileParseStageCode.EXTRACT, false, Set.of(FileParseExecutionTarget.IN_PROCESS, FileParseExecutionTarget.SANDBOX)),
                processor("flow.extract", FileParseStageCode.EXTRACT, false, Set.of(FileParseExecutionTarget.IN_PROCESS)),
                processor("builtin.normalize", FileParseStageCode.NORMALIZE, false, Set.of(FileParseExecutionTarget.IN_PROCESS)),
                processor("builtin.clean", FileParseStageCode.CLEAN, false, Set.of(FileParseExecutionTarget.IN_PROCESS)),
                processor("business-handler.match", FileParseStageCode.BUSINESS_MATCH, false, Set.of(FileParseExecutionTarget.IN_PROCESS)),
                processor("business-handler.validate", FileParseStageCode.BUSINESS_VALIDATE, false, Set.of(FileParseExecutionTarget.IN_PROCESS)),
                processor("builtin.build-candidate", FileParseStageCode.BUILD_CANDIDATE, false, Set.of(FileParseExecutionTarget.IN_PROCESS))
        );
    }

    private static FileParseStageProcessor processor(
            String code,
            FileParseStageCode stageCode,
            boolean skippable,
            Set<FileParseExecutionTarget> targets
    ) {
        return new FileParseStageProcessor() {
            @Override
            public io.saasforge.fileparsing.core.stage.FileParseProcessorDescriptor descriptor() {
                return io.saasforge.fileparsing.core.stage.FileParseProcessorDescriptor
                        .builder(code, stageCode == FileParseStageCode.BUSINESS_MATCH ? "2" : "1", stageCode)
                        .supportedTargets(targets)
                        .skippable(skippable)
                        .candidateItems(stageCode == FileParseStageCode.BUILD_CANDIDATE)
                        .build();
            }

            @Override
            public String processorCode() {
                return code;
            }

            @Override
            public String processorVersion() {
                return stageCode == FileParseStageCode.BUSINESS_MATCH ? "2" : "1";
            }

            @Override
            public FileParseStageCode stageCode() {
                return stageCode;
            }

            @Override
            public Set<FileParseExecutionTarget> allowedTargets() {
                return targets;
            }

            @Override
            public boolean skippable() {
                return skippable;
            }

            @Override
            public long maximumInputBytes() {
                return 20_971_520;
            }

            @Override
            public long maximumOutputBytes() {
                return 20_971_520;
            }

            @Override
            public FileParseProcessorResult execute(FileParseProcessorContext context) {
                return new FileParseProcessorResult(FileParseStageOutcome.SUCCEEDED, Map.of(), List.of());
            }
        };
    }

    private static FileParseExecutionPolicy policy(String code, FileParseExecutionTarget target) {
        return new FileParseExecutionPolicy() {
            @Override
            public Set<FileParseExecutionTarget> targetsForDefinition(
                    io.saasforge.fileparsing.core.stage.FileParseDefinitionRoutingContext definition
            ) {
                return Set.of(target);
            }

            @Override
            public String policyCode() {
                return code;
            }

            @Override
            public io.saasforge.fileparsing.core.stage.FileParseExecutionPlan resolve(FileParseProcessorContext context) {
                return new io.saasforge.fileparsing.core.stage.FileParseExecutionPlan(code, target, Map.of());
            }
        };
    }

    private static FileParseInputAdapter inputAdapter(String code, Set<String> contentTypes) {
        return new FileParseInputAdapter() {
            @Override
            public String adapterCode() {
                return code;
            }

            @Override
            public Set<String> supportedContentTypes() {
                return contentTypes;
            }

            @Override
            public FileParseInputInspection inspect(String contentType, byte[] header) {
                return new FileParseInputInspection(contentType.toLowerCase(), 1, 1000, true);
            }
        };
    }

    private static FileParseBusinessHandler handler(String code) {
        return new FileParseBusinessHandler() {
            @Override
            public String handlerCode() {
                return code;
            }

            @Override
            public FileParseSubmissionAuthorization authorizeSubmission(
                    FileParseBusinessContext context,
                    FileParseBusinessReference reference,
                    String fileCode
            ) {
                return new FileParseSubmissionAuthorization(
                        fileCode,
                        reference,
                        new FileParseSourceBinding(reference.bizType(), reference.bizId(), "SOURCE")
                );
            }

            @Override
            public FileParseBusinessReadScope resolveReadScope(
                    FileParseBusinessContext context,
                    FileParseBusinessAction action,
                    FileParseBusinessReadCriteria criteria
            ) {
                return FileParseBusinessReadScope.all();
            }

            @Override
            public void requireAccess(
                    FileParseBusinessContext context,
                    FileParseBusinessReference reference,
                    FileParseBusinessAction action
            ) {
            }

            @Override
            public BusinessMatchResult match(
                    FileParseBusinessContext context,
                    FileParseBusinessReference reference,
                    FileParseCandidateView candidate
            ) {
                return BusinessMatchResult.matched();
            }

            @Override
            public BusinessValidationResult validate(
                    FileParseBusinessContext context,
                    FileParseBusinessReference reference,
                    FileParseCandidateView candidate
            ) {
                return BusinessValidationResult.valid();
            }

            @Override
            public BusinessAdoptionResult adopt(
                    FileParseBusinessContext context,
                    FileParseBusinessReference reference,
                    FileParseReviewedCandidate candidate
            ) {
                return new BusinessAdoptionResult("invoice", reference.bizId(), "INV-1");
            }
        };
    }

    private static FileParseProfileDefinitionProvider provider(FileParseProfileDefinition... definitions) {
        return () -> List.of(definitions);
    }

    static final class InMemoryProfileRepository implements FileParseProfileRepository {
        @Override public java.util.List<HistoryVersion> pageHistory(Long appId, Long profileId, String code, int offset, int limit) {
            throw new UnsupportedOperationException("Native history tested with PostgreSQL");
        }
        @Override public long countHistory(Long appId, Long profileId) {
            throw new UnsupportedOperationException("Native history tested with PostgreSQL");
        }
        @Override public java.util.Optional<HistoryVersion> findHistoryVersion(Long appId, Long profileId, String code, Long id) {
            return Optional.empty();
        }


        private final Map<String, FileParseProfile> profiles = new LinkedHashMap<>();
        private final Map<String, FileParseProfileVersion> versions = new LinkedHashMap<>();
        private final List<String> publicationKeys = new ArrayList<>();
        private long nextProfileId = 100;
        private FileParseProfilePublication lastPublication;
        private Instant lastPublishedAt;
        private long nextVersionId = 1000;

        @Override
        public Optional<FileParseProfile> findProfile(Long appId, String profileCode) {
            return Optional.ofNullable(profiles.get(profileKey(appId, profileCode)));
        }

        @Override
        public Optional<FileParseProfileVersion> findVersion(Long appId, String profileCode, int versionNo) {
            return Optional.ofNullable(versions.get(versionKey(appId, profileCode, versionNo)));
        }

        @Override
        public FileParseProfileVersion savePublishedSnapshot(
                FileParseProfile profile,
                FileParseProfileVersion version,
                FileParseProfilePublication publication,
                Instant now
        ) {
            lastPublication = publication;
            lastPublishedAt = now;
            String profileKey = profileKey(profile.appId(), profile.profileCode());
            FileParseProfile storedProfile = profiles.containsKey(profileKey)
                    ? profile.withProfileId(profiles.get(profileKey).profileId())
                    : profile.withProfileId(nextProfileId++);
            FileParseProfileVersion storedVersion = version
                    .withProfileId(storedProfile.profileId())
                    .withProfileVersionId(nextVersionId++);
            versions.put(versionKey(version.appId(), version.profileCode(), version.versionNo()), storedVersion);
            profiles.put(profileKey, storedProfile.withCurrentVersion(storedVersion.profileVersionId()));
            publicationKeys.add(storedVersion.appId() + "/" + storedVersion.profileCode() + "/" + storedVersion.versionNo());
            return storedVersion;
        }

        int versionCount() {
            return versions.size();
        }

        List<String> publicationKeys() {
            return List.copyOf(publicationKeys);
        }

        private static String profileKey(Long appId, String profileCode) {
            return appId + "/" + profileCode;
        }

        private static String versionKey(Long appId, String profileCode, int versionNo) {
            return appId + "/" + profileCode + "/" + versionNo;
        }

        @Override
        public io.saasforge.fileparsing.port.FileParseProfileRepository.StoredVersion insertDraftProfile(
            io.saasforge.fileparsing.core.profile.FileParseProfile profile,
            io.saasforge.fileparsing.core.profile.FileParseProfileVersion version,
            Long actorUserId,
            java.time.Instant now
    ) {
            throw new AssertionError("Unused repository capability: insertDraftProfile");
        }

        @Override
        public io.saasforge.fileparsing.port.FileParseProfileRepository.StoredVersion insertDraftVersion(
            io.saasforge.fileparsing.core.profile.FileParseProfileVersion version,
            Long actorUserId,
            java.time.Instant now
    ) {
            throw new AssertionError("Unused repository capability: insertDraftVersion");
        }

        @Override
        public java.util.Optional<io.saasforge.fileparsing.core.profile.FileParseProfileVersion> findCurrentPublishedVersion(Long appId, String profileCode) {
            return findProfile(appId, profileCode).flatMap(profile -> versions.values().stream()
                    .filter(value -> value.appId().equals(appId) && value.profileVersionId().equals(profile.currentVersionId())).findFirst());
        }

        @Override
        public java.util.Optional<io.saasforge.fileparsing.core.profile.FileParseProfileVersion> findVersionById(Long appId, Long profileVersionId) {
            throw new AssertionError("Unused repository capability: findVersionById");
        }

        @Override
        public java.util.List<io.saasforge.fileparsing.port.FileParseProfileRepository.StoredProfile> listStoredProfiles(Long appId) {
            throw new AssertionError("Unused repository capability: listStoredProfiles");
        }

        @Override
        public java.util.Optional<io.saasforge.fileparsing.port.FileParseProfileRepository.StoredProfile> findStoredProfile(Long appId, String profileCode) {
            throw new AssertionError("Unused repository capability: findStoredProfile");
        }

        @Override
        public java.util.List<io.saasforge.fileparsing.port.FileParseProfileRepository.StoredVersion> listStoredVersions(Long appId, Long profileId, String profileCode) {
            throw new AssertionError("Unused repository capability: listStoredVersions");
        }

        @Override
        public java.util.Optional<io.saasforge.fileparsing.port.FileParseProfileRepository.StoredVersion> findDraftVersion(Long appId, Long profileId, String profileCode) {
            throw new AssertionError("Unused repository capability: findDraftVersion");
        }

        @Override
        public boolean updateDraftVersion(
            io.saasforge.fileparsing.core.profile.FileParseProfileVersion version,
            long expectedRowVersionNo,
            Long actorUserId,
            java.time.Instant now
    ) {
            throw new AssertionError("Unused repository capability: updateDraftVersion");
        }

        @Override
        public boolean publishDraftVersion(
            io.saasforge.fileparsing.core.profile.FileParseProfile profile,
            io.saasforge.fileparsing.core.profile.FileParseProfileVersion version,
            long expectedVersionRowVersionNo,
            Long actorUserId,
            java.time.Instant now
    ) {
            throw new AssertionError("Unused repository capability: publishDraftVersion");
        }

        @Override
        public boolean updateProfileStatus(
            Long appId,
            String profileCode,
            io.saasforge.fileparsing.core.profile.FileParseProfile.Status status,
            long expectedProfileRowVersionNo,
            Long actorUserId,
            java.time.Instant now
    ) {
            throw new AssertionError("Unused repository capability: updateProfileStatus");
        }
}
}
