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
import io.saasforge.fileparsing.core.business.FileParseSummaryProjection;
import io.saasforge.fileparsing.core.business.FileParseSummaryColumn;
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
import io.saasforge.fileparsing.port.FileParseProfileRepository;
import io.saasforge.fileparsing.port.FileParseStageProcessor;
import io.saasforge.security.AppContext;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.SecurityDataScope;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class FileParseProfileManagementApplicationServiceTest {

    private static final Instant NOW = Instant.parse("2026-08-24T08:00:00Z");
    private final ObjectMapper objectMapper = new tools.jackson.databind.json.JsonMapper();
    private final InMemoryProfileRepository repository = new InMemoryProfileRepository();
    private final FileParseProfileManagementApplicationService service = new FileParseProfileManagementApplicationService(
            repository,
            validator(),
            Clock.fixed(NOW, ZoneOffset.UTC),
            objectMapper
    );

    @Test
    void refusesCustomerContextBeforeProfileManagement() {
        SecurityContext customer = new SecurityContext(context().tenantContext(), context().appContext(),
                new io.saasforge.security.SecurityActor(PrincipalType.CUSTOMER, 501L, "Customer", null),
                Set.of(), Set.of(), List.of(), "customer-profile-test").withSessionId(901L);

        assertThatThrownBy(() -> service.create(customer, createCommand("invoice")))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("SYS_USER");
        assertThat(repository.profiles).isEmpty();
    }

    @Test
    void createsProfileWithInitialDraftAndListsItByApp() {
        FileParseProfileDetailView created = service.create(context(), createCommand("invoice"));

        assertThat(created.profileCode()).isEqualTo("invoice");
        assertThat(created.status()).isEqualTo(FileParseProfile.Status.DRAFT);
        assertThat(created.currentVersion()).isEmpty();
        assertThat(created.draftVersion()).isPresent();
        assertThat(created.draftVersion().orElseThrow().status()).isEqualTo(FileParseProfileVersion.Status.DRAFT);
        assertThat(created.draftVersion().orElseThrow().versionNo()).isEqualTo(1);

        assertThat(service.list(context()))
                .extracting(FileParseProfileSummaryView::profileCode)
                .containsExactly("invoice");
    }

    @Test
    void listsOnlyCurrentAppProfilesWithTheirOwnHandlerColumns() {
        repository.profiles.put("1/shared", new FileParseProfileRepository.StoredProfile(
                new FileParseProfile(101L, 1L, "shared", "First", "first-handler", null,
                        FileParseProfile.Status.DRAFT), 0));
        repository.profiles.put("2/shared", new FileParseProfileRepository.StoredProfile(
                new FileParseProfile(102L, 2L, "shared", "Second", "second-handler", null,
                        FileParseProfile.Status.DRAFT), 0));
        var registry = new FileParseBusinessHandlerRegistry(List.of(handler("first-handler"), handler("second-handler")));
        var queryService = new FileParseProfileManagementApplicationService(
                repository, validator(), Clock.fixed(NOW, ZoneOffset.UTC), objectMapper, registry);
        assertThat(queryService.list(context(1L))).singleElement().satisfies(view -> {
            assertThat(view.profileId()).isEqualTo(101L);
            assertThat(view.summaryColumns()).extracting(FileParseSummaryColumn::key).containsExactly("first-handler");
        });
        assertThat(queryService.list(context(2L))).singleElement().satisfies(view -> {
            assertThat(view.profileId()).isEqualTo(102L);
            assertThat(view.summaryColumns()).extracting(FileParseSummaryColumn::key).containsExactly("second-handler");
        });
    }

    @Test
    void publishDraftValidatesDefinitionAndMakesVersionCurrent() {
        FileParseProfileDetailView created = service.create(context(), createCommand("invoice"));
        FileParseProfileVersionView draft = created.draftVersion().orElseThrow();

        FileParseProfileDetailView published = service.publishDraft(
                context(),
                new FileParseProfileManagementApplicationService.PublishDraftCommand("invoice", draft.rowVersionNo())
        );

        assertThat(published.status()).isEqualTo(FileParseProfile.Status.ACTIVE);
        assertThat(published.currentVersion()).isPresent();
        assertThat(published.currentVersion().orElseThrow().status())
                .isEqualTo(FileParseProfileVersion.Status.PUBLISHED);
        assertThat(published.currentVersion().orElseThrow().contentHash()).hasSize(64);
        assertThat(published.draftVersion()).isEmpty();
    }

    @Test
    void rejectsUnsafeDraftDefinitionBeforeSaving() {
        FileParseProfileDetailView created = service.create(context(), createCommand("invoice"));
        FileParseProfileVersionView draft = created.draftVersion().orElseThrow();

        FileParseProfileManagementApplicationService.SaveDraftCommand command =
                saveCommand("invoice", draft.rowVersionNo(), unsafeOutputSchema());

        assertThatThrownBy(() -> service.saveDraft(context(), command))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("forbidden profile field");
    }

    @Test
    void exactPublicationRejectsAReplacedDraftEvenWhenItsRowVersionMatches() {
        var draft = service.create(context(), createCommand("exact")).draftVersion().orElseThrow();
        assertThatThrownBy(() -> service.publishExactDraft(context(), "exact", draft.profileVersionId() + 1, draft.rowVersionNo()))
                .isInstanceOf(io.saasforge.error.ApplicationException.class)
                .extracting(error -> ((io.saasforge.error.ApplicationException) error).errorCode())
                .isEqualTo("FILE_PARSE_PROFILE_VERSION_CONFLICT");
        assertThat(service.get(context(), "exact").draftVersion()).isPresent();
        assertThat(service.get(context(), "exact").currentVersion()).isEmpty();
    }

    @Test void publishesServerFrozenPureDependenciesForEachApp() {
        var registered = new ArrayList<>(processors());
        registered.add(processor("builtin.map", FileParseStageCode.MAP, false));
        var validator = new FileParseProfileDefinitionValidator(new FileParseBusinessHandlerRegistry(List.of(handler("invoice-handler"))),
                new FileParseProcessorRegistry(registered, Optional.empty()),
                new FileParseExecutionPolicyRegistry(List.of(policy("local-only-v1", FileParseExecutionTarget.IN_PROCESS))),
                new FileParseInputAdapterRegistry(List.of(inputAdapter("image-adapter", Set.of("image/png")))), new FileParsingProperties());
        var management = new FileParseProfileManagementApplicationService(repository, validator, Clock.fixed(NOW, ZoneOffset.UTC), objectMapper);
        for (Long app : List.of(1L, 2L)) {
            var definition = validDefinition(app, "pure", 1, outputSchema()).withStage(3,
                    validStage(FileParseStageCode.MAP, "builtin.map", 10, false));
            var command = new FileParseProfileManagementApplicationService.CreateProfileCommand("pure", "Pure", "invoice-handler",
                    definition.inputPolicy(), definition.stages(), definition.outputSchema(), definition.qualityPolicy(), definition.reviewPolicy(), definition.retentionPolicy());
            var draft = management.create(context(app), command).draftVersion().orElseThrow();
            var published = management.publishDraft(context(app), new FileParseProfileManagementApplicationService.PublishDraftCommand("pure", draft.rowVersionNo()))
                    .currentVersion().orElseThrow();
            assertThat(published.stageConfig().stream().filter(stage -> stage.stageCode() == FileParseStageCode.MAP).findFirst().orElseThrow().frozenTransform())
                    .isNotNull();
            assertThat(repository.findVersion(app, "pure", 1).orElseThrow().appId()).isEqualTo(app);
        }
    }

    private FileParseProfileManagementApplicationService.CreateProfileCommand createCommand(String profileCode) {
        FileParseProfileDefinition definition = validDefinition(1L, profileCode, 1, outputSchema());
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

    private FileParseProfileManagementApplicationService.SaveDraftCommand saveCommand(
            String profileCode,
            long expectedVersionNo,
            JsonNode outputSchema
    ) {
        FileParseProfileDefinition definition = validDefinition(1L, profileCode, 1, outputSchema);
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

    private FileParseProfileDefinition validDefinition(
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
        return new FileParseProfileDefinition.StageDefinition(
                stageCode,
                processorCode,
                stageCode == FileParseStageCode.BUSINESS_MATCH ? "2" : "1",
                "local-only-v1",
                weight,
                skipped,
                Map.of()
        );
    }

    private ObjectNode outputSchema() {
        ObjectNode schema = objectMapper.createObjectNode();
        schema.put("type", "object");
        schema.set("properties", objectMapper.createObjectNode());
        return schema;
    }

    private ObjectNode unsafeOutputSchema() {
        ObjectNode schema = outputSchema();
        schema.put("endpointUrl", "https://example.invalid/parse");
        return schema;
    }

    private FileParseProfileDefinitionValidator validator() {
        return new FileParseProfileDefinitionValidator(
                new FileParseBusinessHandlerRegistry(List.of(handler("invoice-handler"))),
                new FileParseProcessorRegistry(processors(), Optional.empty()),
                new FileParseExecutionPolicyRegistry(List.of(policy("local-only-v1", FileParseExecutionTarget.IN_PROCESS))),
                new FileParseInputAdapterRegistry(List.of(inputAdapter("image-adapter", Set.of("image/png")))),
                new FileParsingProperties()
        );
    }

    private static List<FileParseStageProcessor> processors() {
        return List.of(
                processor("builtin.input-validate", FileParseStageCode.INPUT_VALIDATE, false),
                processor("builtin.document-preprocess", FileParseStageCode.PREPROCESS, true),
                processor("document.extract", FileParseStageCode.EXTRACT, false),
                processor("builtin.normalize", FileParseStageCode.NORMALIZE, false),
                processor("business-handler.match", FileParseStageCode.BUSINESS_MATCH, false),
                processor("business-handler.validate", FileParseStageCode.BUSINESS_VALIDATE, false),
                processor("builtin.build-candidate", FileParseStageCode.BUILD_CANDIDATE, false)
        );
    }

    private static FileParseStageProcessor processor(
            String code,
            FileParseStageCode stageCode,
            boolean skippable
    ) {
        return new FileParseStageProcessor() {
            @Override
            public io.saasforge.fileparsing.core.stage.FileParseProcessorDescriptor descriptor() {
                return new io.saasforge.fileparsing.core.stage.FileParseProcessorDescriptor(
                        code,
                        stageCode == FileParseStageCode.BUSINESS_MATCH ? "2" : "1",
                        stageCode,
                        Set.of(FileParseExecutionTarget.IN_PROCESS),
                        Set.of(),
                        Set.of(),
                        new tools.jackson.databind.json.JsonMapper().createObjectNode().put("type", "object"),
                        Set.of(),
                        false,
                        stageCode == FileParseStageCode.BUILD_CANDIDATE,
                        skippable, Set.of()
                );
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
                return Set.of(FileParseExecutionTarget.IN_PROCESS);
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
            public io.saasforge.fileparsing.core.stage.FileParseExecutionPlan resolve(
                    FileParseProcessorContext context
            ) {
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
            public FileParseSummaryProjection summaryProjection() {
                return new FileParseSummaryProjection(List.of(code), List.of(""),
                        List.of(new FileParseSummaryColumn(code, "Label", 120)));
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

    private static SecurityContext context() {
        return context(1L);
    }

    private static SecurityContext context(Long appId) {
        return new SecurityContext(
                new TenantContext(7L, "tenant-7", "PLATFORM", "Tenant 7", 1L),
                new AppContext(appId, "app-" + appId, "App " + appId, 0L),
                Set.of(7L),
                new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, 501L, "Ada", "INTERNAL"),
                Set.of(),
                Set.of(),
                List.<SecurityDataScope>of(),
                null,
                Set.of(),
                Set.of(),
                "trace-1",
                AuthenticationMethod.BEARER,
                901L
        );
    }

    private static final class InMemoryProfileRepository implements FileParseProfileRepository {
        @Override public java.util.List<HistoryVersion> pageHistory(Long appId, Long profileId, String code, int offset, int limit) {
            throw new UnsupportedOperationException("Native history tested with PostgreSQL");
        }
        @Override public long countHistory(Long appId, Long profileId) {
            throw new UnsupportedOperationException("Native history tested with PostgreSQL");
        }
        @Override public java.util.Optional<HistoryVersion> findHistoryVersion(Long appId, Long profileId, String code, Long id) {
            throw new UnsupportedOperationException("Native history tested with PostgreSQL");
        }


        private final Map<String, FileParseProfileRepository.StoredProfile> profiles = new LinkedHashMap<>();
        private final Map<Long, FileParseProfileRepository.StoredVersion> versionsById = new LinkedHashMap<>();
        private long nextProfileId = 100;
        private long nextVersionId = 1000;

        @Override
        public Optional<FileParseProfile> findProfile(Long appId, String profileCode) {
            return findStoredProfile(appId, profileCode).map(FileParseProfileRepository.StoredProfile::profile);
        }

        @Override
        public Optional<FileParseProfileVersion> findVersion(Long appId, String profileCode, int versionNo) {
            return listStoredVersions(appId, profileId(appId, profileCode), profileCode).stream()
                    .map(FileParseProfileRepository.StoredVersion::version)
                    .filter(version -> version.versionNo() == versionNo)
                    .findFirst();
        }

        @Override
        public FileParseProfileVersion savePublishedSnapshot(
                FileParseProfile profile,
                FileParseProfileVersion version
        , io.saasforge.fileparsing.port.FileParseProfilePublication publication, java.time.Instant now) {
            throw new UnsupportedOperationException("publisher path is not used by this test");
        }

        @Override
        public List<FileParseProfileRepository.StoredProfile> listStoredProfiles(Long appId) {
            return profiles.values().stream()
                    .filter(profile -> profile.profile().appId().equals(appId))
                    .sorted(Comparator.comparing(profile -> profile.profile().profileCode()))
                    .toList();
        }

        @Override
        public Optional<FileParseProfileRepository.StoredProfile> findStoredProfile(Long appId, String profileCode) {
            return Optional.ofNullable(profiles.get(profileKey(appId, profileCode)));
        }

        @Override
        public List<FileParseProfileRepository.StoredVersion> listStoredVersions(
                Long appId,
                Long profileId,
                String profileCode
        ) {
            return versionsById.values().stream()
                    .filter(version -> version.version().appId().equals(appId))
                    .filter(version -> version.version().profileId().equals(profileId))
                    .sorted(Comparator.comparingInt(version -> version.version().versionNo()))
                    .toList();
        }

        @Override
        public Optional<FileParseProfileRepository.StoredVersion> findDraftVersion(
                Long appId,
                Long profileId,
                String profileCode
        ) {
            return listStoredVersions(appId, profileId, profileCode).stream()
                    .filter(version -> version.version().status() == FileParseProfileVersion.Status.DRAFT)
                    .findFirst();
        }

        @Override
        public FileParseProfileRepository.StoredVersion insertDraftProfile(
                FileParseProfile profile,
                FileParseProfileVersion version,
                Long actorUserId,
                Instant now
        ) {
            FileParseProfile storedProfile = profile.withProfileId(nextProfileId++);
            FileParseProfileVersion storedVersion = version
                    .withProfileId(storedProfile.profileId())
                    .withProfileVersionId(nextVersionId++);
            profiles.put(profileKey(storedProfile.appId(), storedProfile.profileCode()),
                    new FileParseProfileRepository.StoredProfile(storedProfile, 0L));
            FileParseProfileRepository.StoredVersion stored =
                    new FileParseProfileRepository.StoredVersion(storedVersion, 0L);
            versionsById.put(storedVersion.profileVersionId(), stored);
            return stored;
        }

        @Override
        public boolean updateDraftVersion(
                FileParseProfileVersion version,
                long expectedRowVersionNo,
                Long actorUserId,
                Instant now
        ) {
            FileParseProfileRepository.StoredVersion current = versionsById.get(version.profileVersionId());
            if (current == null || current.rowVersionNo() != expectedRowVersionNo) {
                return false;
            }
            versionsById.put(version.profileVersionId(), new FileParseProfileRepository.StoredVersion(
                    version,
                    expectedRowVersionNo + 1L
            ));
            return true;
        }

        @Override
        public boolean publishDraftVersion(
                FileParseProfile profile,
                FileParseProfileVersion version,
                long expectedVersionRowVersionNo,
                Long actorUserId,
                Instant now
        ) {
            FileParseProfileRepository.StoredVersion current = versionsById.get(version.profileVersionId());
            if (current == null || current.rowVersionNo() != expectedVersionRowVersionNo) {
                return false;
            }
            FileParseProfile publishedProfile = profile.withCurrentVersion(version.profileVersionId());
            profiles.put(profileKey(publishedProfile.appId(), publishedProfile.profileCode()),
                    new FileParseProfileRepository.StoredProfile(publishedProfile, 1L));
            versionsById.put(version.profileVersionId(), new FileParseProfileRepository.StoredVersion(
                    version,
                    expectedVersionRowVersionNo + 1L
            ));
            return true;
        }

        private Long profileId(Long appId, String profileCode) {
            return findStoredProfile(appId, profileCode)
                    .map(FileParseProfileRepository.StoredProfile::profile)
                    .map(FileParseProfile::profileId)
                    .orElse(null);
        }

        private static String profileKey(Long appId, String profileCode) {
            return appId + "/" + profileCode;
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
            throw new AssertionError("Unused repository capability: findCurrentPublishedVersion");
        }

        @Override
        public java.util.Optional<io.saasforge.fileparsing.core.profile.FileParseProfileVersion> findVersionById(Long appId, Long profileVersionId) {
            throw new AssertionError("Unused repository capability: findVersionById");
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
