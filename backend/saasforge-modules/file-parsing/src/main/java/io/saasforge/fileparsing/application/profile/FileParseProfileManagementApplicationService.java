package io.saasforge.fileparsing.application.profile;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.error.ApplicationException;
import io.saasforge.error.ErrorType;
import io.saasforge.fileparsing.core.business.FileParseBusinessHandler;
import io.saasforge.fileparsing.core.business.FileParseBusinessHandlerRegistry;
import io.saasforge.fileparsing.core.business.FileParseSummaryProjection;
import io.saasforge.fileparsing.core.crypto.CanonicalJson;
import io.saasforge.fileparsing.core.profile.FileParseProfile;
import io.saasforge.fileparsing.core.profile.FileParseProfileDefinition;
import io.saasforge.fileparsing.core.profile.FileParseProfileVersion;
import io.saasforge.fileparsing.port.FileParseProfileRepository;
import io.saasforge.fileparsing.port.FileParseProfilePublication;
import io.saasforge.security.SecurityContext;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;

public class FileParseProfileManagementApplicationService {

    private final FileParseBusinessHandlerRegistry businessHandlers;
    private final FileParseProfileRepository repository;
    private final FileParseProfileDefinitionValidator validator;
    private final Clock clock;
    private final ObjectMapper objectMapper;

    public FileParseProfileManagementApplicationService(
            FileParseProfileRepository repository,
            FileParseProfileDefinitionValidator validator,
            Clock clock,
            ObjectMapper objectMapper
    ) {
        this(repository, validator, clock, objectMapper, new FileParseBusinessHandlerRegistry(List.of()));
    }

    public FileParseProfileManagementApplicationService(
            FileParseProfileRepository repository,
            FileParseProfileDefinitionValidator validator,
            Clock clock,
            ObjectMapper objectMapper,
            FileParseBusinessHandlerRegistry businessHandlers
    ) {
        this.businessHandlers = Objects.requireNonNull(businessHandlers, "businessHandlers must not be null");
        this.repository = Objects.requireNonNull(repository, "repository must not be null");
        this.validator = Objects.requireNonNull(validator, "validator must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
        this.objectMapper = objectMapper == null ? new tools.jackson.databind.json.JsonMapper() : objectMapper.rebuild().build();
    }

    @Transactional(readOnly = true)
    public List<FileParseProfileSummaryView> list(SecurityContext context) {
        Long appId = appId(context);
        return repository.listStoredProfiles(appId).stream()
                .map(stored -> FileParseProfileSummaryView.from(stored,
                        businessHandlers.find(stored.profile().businessHandlerCode())
                                .map(FileParseBusinessHandler::summaryProjection)
                                .orElseGet(FileParseSummaryProjection::empty).columns()))
                .toList();
    }

    @Transactional(readOnly = true)
    public FileParseProfileDetailView get(SecurityContext context, String profileCode) {
        return detail(appId(context), requireText(profileCode, "profileCode"));
    }

    @Transactional
    public FileParseProfileDetailView create(SecurityContext context, CreateProfileCommand command) {
        Objects.requireNonNull(command, "command must not be null");
        Long appId = appId(context);
        String profileCode = requireText(command.profileCode(), "profileCode");
        if (repository.findStoredProfile(appId, profileCode).isPresent()) {
            throw conflict("FILE_PARSE_PROFILE_CONFLICT", "file parse profile already exists");
        }
        FileParseProfileDefinition definition = command.toDefinition(appId, 1);
        validator.validate(definition);
        String contentHash = contentHash(definition);
        FileParseProfile profile = new FileParseProfile(
                null,
                appId,
                profileCode,
                command.displayName(),
                command.businessHandlerCode(),
                null,
                FileParseProfile.Status.DRAFT
        );
        FileParseProfileVersion version = new FileParseProfileVersion(
                null,
                null,
                appId,
                profileCode,
                1,
                command.businessHandlerCode(),
                FileParseProfileVersion.Status.DRAFT,
                command.inputPolicy(),
                command.stageConfig(),
                command.outputSchema(),
                command.qualityPolicy(),
                command.reviewPolicy(),
                command.retentionPolicy(),
                contentHash
        );
        repository.insertDraftProfile(profile, version, actorUserId(context), clock.instant());
        return detail(appId, profileCode);
    }

    @Transactional
    public FileParseProfileDetailView createDraft(SecurityContext context, String profileCode) {
        Long appId = appId(context);
        String safeProfileCode = requireText(profileCode, "profileCode");
        FileParseProfileRepository.StoredProfile profile = storedProfile(appId, safeProfileCode);
        if (repository.findDraftVersion(appId, profile.profile().profileId(), safeProfileCode).isPresent()) {
            throw conflict("FILE_PARSE_PROFILE_DRAFT_EXISTS", "file parse profile draft already exists");
        }
        List<FileParseProfileRepository.StoredVersion> versions = repository.listStoredVersions(
                appId,
                profile.profile().profileId(),
                safeProfileCode
        );
        FileParseProfileVersion current = versions.stream()
                .map(FileParseProfileRepository.StoredVersion::version)
                .filter(version -> Objects.equals(version.profileVersionId(), profile.profile().currentVersionId()))
                .filter(version -> version.status() == FileParseProfileVersion.Status.PUBLISHED)
                .findFirst()
                .orElseThrow(() -> conflict("FILE_PARSE_PROFILE_NO_CURRENT_VERSION", "file parse profile has no current version"));
        int nextVersionNo = versions.stream()
                .map(FileParseProfileRepository.StoredVersion::version)
                .map(FileParseProfileVersion::versionNo)
                .max(Comparator.naturalOrder())
                .orElse(0) + 1;
        FileParseProfileDefinition definition = toDefinition(profile.profile(), current, nextVersionNo);
        String contentHash = contentHash(definition);
        repository.insertDraftVersion(new FileParseProfileVersion(
                null,
                profile.profile().profileId(),
                appId,
                safeProfileCode,
                nextVersionNo,
                current.businessHandlerCode(),
                FileParseProfileVersion.Status.DRAFT,
                current.inputPolicy(),
                current.stageConfig(),
                current.outputSchema(),
                current.qualityPolicy(),
                current.reviewPolicy(),
                current.retentionPolicy(),
                contentHash
        ), actorUserId(context), clock.instant());
        return detail(appId, safeProfileCode);
    }

    @Transactional
    public FileParseProfileVersionView saveDraft(SecurityContext context, SaveDraftCommand command) {
        Objects.requireNonNull(command, "command must not be null");
        Long appId = appId(context);
        String profileCode = requireText(command.profileCode(), "profileCode");
        FileParseProfileRepository.StoredProfile profile = storedProfile(appId, profileCode);
        requireSameHandler(profile.profile(), command.businessHandlerCode());
        FileParseProfileRepository.StoredVersion draft = draftVersion(appId, profile.profile(), profileCode);
        FileParseProfileDefinition definition = command.toDefinition(
                appId,
                profile.profile().displayName(),
                draft.version().versionNo()
        );
        validator.validate(definition);
        FileParseProfileVersion updated = new FileParseProfileVersion(
                draft.version().profileVersionId(),
                draft.version().profileId(),
                appId,
                profileCode,
                draft.version().versionNo(),
                command.businessHandlerCode(),
                FileParseProfileVersion.Status.DRAFT,
                command.inputPolicy(),
                command.stageConfig(),
                command.outputSchema(),
                command.qualityPolicy(),
                command.reviewPolicy(),
                command.retentionPolicy(),
                contentHash(definition)
        );
        boolean updatedRows = repository.updateDraftVersion(
                updated,
                command.expectedVersionNo(),
                actorUserId(context),
                clock.instant()
        );
        if (!updatedRows) {
            throw conflict("FILE_PARSE_PROFILE_VERSION_CONFLICT", "file parse profile draft version conflict");
        }
        return repository.findDraftVersion(appId, profile.profile().profileId(), profileCode)
                .map(FileParseProfileVersionView::from)
                .orElseThrow(() -> conflict("FILE_PARSE_PROFILE_DRAFT_MISSING", "file parse profile draft is missing"));
    }

    @Transactional(readOnly = true)
    public FileParseProfileValidationResult validateDraft(SecurityContext context, String profileCode) {
        Long appId = appId(context);
        String safeProfileCode = requireText(profileCode, "profileCode");
        FileParseProfileRepository.StoredProfile profile = storedProfile(appId, safeProfileCode);
        FileParseProfileRepository.StoredVersion draft = draftVersion(appId, profile.profile(), safeProfileCode);
        try {
            validator.validate(toDefinition(profile.profile(), draft.version(), draft.version().versionNo()));
            return FileParseProfileValidationResult.ok();
        } catch (RuntimeException exception) {
            return FileParseProfileValidationResult.invalid(exception.getMessage());
        }
    }

    @Transactional
    public FileParseProfileDetailView publishDraft(SecurityContext context, PublishDraftCommand command) {
        return publishDraft(context, command, null);
    }

    @Transactional
    public FileParseProfileDetailView publishExactDraft(SecurityContext context, String profileCode, Long versionId, long expectedVersionNo) {
        if (versionId == null || versionId <= 0) throw conflict("FILE_PARSE_PROFILE_VERSION_CONFLICT", "Exact profile version is required");
        return publishDraft(context, new PublishDraftCommand(profileCode, expectedVersionNo), versionId);
    }

    private FileParseProfileDetailView publishDraft(SecurityContext context, PublishDraftCommand command, Long expectedVersionId) {
        Objects.requireNonNull(command, "command must not be null");
        Long appId = appId(context);
        String profileCode = requireText(command.profileCode(), "profileCode");
        FileParseProfileRepository.StoredProfile profile = storedProfile(appId, profileCode);
        FileParseProfileRepository.StoredVersion draft = draftVersion(appId, profile.profile(), profileCode);
        if (expectedVersionId != null && !expectedVersionId.equals(draft.version().profileVersionId())) {
            throw conflict("FILE_PARSE_PROFILE_VERSION_CONFLICT", "File parse profile draft changed before publication");
        }
        FileParseProfileDefinition definition = toDefinition(profile.profile(), draft.version(), draft.version().versionNo());
        validator.validate(definition);
        definition = validator.freezeImplementations(definition);
        FileParseProfileVersion published = new FileParseProfileVersion(
                draft.version().profileVersionId(),
                draft.version().profileId(),
                draft.version().appId(),
                draft.version().profileCode(),
                draft.version().versionNo(),
                draft.version().businessHandlerCode(),
                FileParseProfileVersion.Status.PUBLISHED,
                draft.version().inputPolicy(),
                definition.stages(),
                draft.version().outputSchema(),
                draft.version().qualityPolicy(),
                draft.version().reviewPolicy(),
                draft.version().retentionPolicy(),
                contentHash(definition)
        );
        boolean publishedRows = repository.publishDraftVersion(
                profile.profile(),
                published,
                command.expectedVersionNo(),
                actorUserId(context),
                clock.instant()
        );
        if (!publishedRows) {
            throw conflict("FILE_PARSE_PROFILE_VERSION_CONFLICT", "file parse profile draft version conflict");
        }
        return detail(appId, profileCode);
    }

    @Transactional
    public FileParseProfileDetailView enable(SecurityContext context, String profileCode, long expectedVersionNo) {
        Long appId = appId(context);
        String safeProfileCode = requireText(profileCode, "profileCode");
        FileParseProfileRepository.StoredProfile profile = storedProfile(appId, safeProfileCode);
        if (profile.profile().currentVersionId() == null) {
            throw conflict("FILE_PARSE_PROFILE_NO_CURRENT_VERSION", "file parse profile has no current version");
        }
        updateProfileStatus(context, profile, safeProfileCode, FileParseProfile.Status.ACTIVE, expectedVersionNo);
        return detail(appId, safeProfileCode);
    }

    @Transactional
    public FileParseProfileDetailView disable(SecurityContext context, String profileCode, long expectedVersionNo) {
        Long appId = appId(context);
        String safeProfileCode = requireText(profileCode, "profileCode");
        FileParseProfileRepository.StoredProfile profile = storedProfile(appId, safeProfileCode);
        updateProfileStatus(context, profile, safeProfileCode, FileParseProfile.Status.DISABLED, expectedVersionNo);
        return detail(appId, safeProfileCode);
    }

    private void updateProfileStatus(
            SecurityContext context,
            FileParseProfileRepository.StoredProfile profile,
            String profileCode,
            FileParseProfile.Status status,
            long expectedVersionNo
    ) {
        boolean updatedRows = repository.updateProfileStatus(
                profile.profile().appId(),
                profileCode,
                status,
                expectedVersionNo,
                actorUserId(context),
                clock.instant()
        );
        if (!updatedRows) {
            throw conflict("FILE_PARSE_PROFILE_CONFLICT", "file parse profile version conflict");
        }
    }

    private FileParseProfileDetailView detail(Long appId, String profileCode) {
        FileParseProfileRepository.StoredProfile profile = storedProfile(appId, profileCode);
        return FileParseProfileDetailView.from(profile, repository.listStoredVersions(
                appId,
                profile.profile().profileId(),
                profileCode
        ));
    }

    private FileParseProfileRepository.StoredProfile storedProfile(Long appId, String profileCode) {
        return repository.findStoredProfile(appId, profileCode)
                .orElseThrow(() -> new ApplicationException(
                        ErrorType.NOT_FOUND,
                        "FILE_PARSE_PROFILE_NOT_FOUND",
                        "file parse profile not found"
                ));
    }

    private FileParseProfileRepository.StoredVersion draftVersion(
            Long appId,
            FileParseProfile profile,
            String profileCode
    ) {
        return repository.findDraftVersion(appId, profile.profileId(), profileCode)
                .orElseThrow(() -> new ApplicationException(
                        ErrorType.NOT_FOUND,
                        "FILE_PARSE_PROFILE_DRAFT_NOT_FOUND",
                        "file parse profile draft not found"
                ));
    }

    private FileParseProfileDefinition toDefinition(
            FileParseProfile profile,
            FileParseProfileVersion version,
            int versionNo
    ) {
        return new FileParseProfileDefinition(
                profile.appId(),
                profile.profileCode(),
                profile.displayName(),
                versionNo,
                version.businessHandlerCode(),
                version.inputPolicy(),
                version.stageConfig(),
                version.outputSchema(),
                version.qualityPolicy(),
                version.reviewPolicy(),
                version.retentionPolicy()
        );
    }

    private String contentHash(FileParseProfileDefinition definition) {
        return CanonicalJson.sha256Hex(definition.toSnapshotJson(objectMapper));
    }

    private static void requireSameHandler(FileParseProfile profile, String businessHandlerCode) {
        if (!profile.businessHandlerCode().equals(requireText(businessHandlerCode, "businessHandlerCode"))) {
            throw new IllegalArgumentException("businessHandlerCode cannot be changed after profile creation");
        }
    }

    private static Long appId(SecurityContext context) {
        return FileParseProfilePublication.user(context).appId();
    }

    private static Long actorUserId(SecurityContext context) {
        return FileParseProfilePublication.user(context).actorId();
    }

    private static String requireText(String value, String fieldName) {
        if (value == null || value.isBlank() || !value.equals(value.trim())) {
            throw new IllegalArgumentException(fieldName + " must not be blank or untrimmed");
        }
        return value;
    }

    private static ApplicationException conflict(String errorCode, String message) {
        return new ApplicationException(ErrorType.CONFLICT, errorCode, message);
    }

    public record CreateProfileCommand(
            String profileCode,
            String displayName,
            String businessHandlerCode,
            FileParseProfileDefinition.InputPolicy inputPolicy,
            List<FileParseProfileDefinition.StageDefinition> stageConfig,
            JsonNode outputSchema,
            FileParseProfileDefinition.QualityPolicy qualityPolicy,
            FileParseProfileDefinition.ReviewPolicy reviewPolicy,
            FileParseProfileDefinition.RetentionPolicy retentionPolicy
    ) {

        public CreateProfileCommand {
            profileCode = requireText(profileCode, "profileCode");
            displayName = requireText(displayName, "displayName");
            businessHandlerCode = requireText(businessHandlerCode, "businessHandlerCode");
            if (inputPolicy == null) {
                throw new IllegalArgumentException("inputPolicy must not be null");
            }
            stageConfig = stageConfig == null ? List.of() : List.copyOf(stageConfig);
            outputSchema = outputSchema == null ? null : outputSchema.deepCopy();
            if (qualityPolicy == null) {
                throw new IllegalArgumentException("qualityPolicy must not be null");
            }
            if (reviewPolicy == null) {
                throw new IllegalArgumentException("reviewPolicy must not be null");
            }
            if (retentionPolicy == null) {
                throw new IllegalArgumentException("retentionPolicy must not be null");
            }
        }

        @Override
        public JsonNode outputSchema() {
            return outputSchema == null ? null : outputSchema.deepCopy();
        }

        private FileParseProfileDefinition toDefinition(Long appId, int versionNo) {
            return new FileParseProfileDefinition(
                    appId,
                    profileCode,
                    displayName,
                    versionNo,
                    businessHandlerCode,
                    inputPolicy,
                    stageConfig,
                    outputSchema,
                    qualityPolicy,
                    reviewPolicy,
                    retentionPolicy
            );
        }
    }

    public record SaveDraftCommand(
            String profileCode,
            String businessHandlerCode,
            FileParseProfileDefinition.InputPolicy inputPolicy,
            List<FileParseProfileDefinition.StageDefinition> stageConfig,
            JsonNode outputSchema,
            FileParseProfileDefinition.QualityPolicy qualityPolicy,
            FileParseProfileDefinition.ReviewPolicy reviewPolicy,
            FileParseProfileDefinition.RetentionPolicy retentionPolicy,
            long expectedVersionNo
    ) {

        public SaveDraftCommand {
            profileCode = requireText(profileCode, "profileCode");
            businessHandlerCode = requireText(businessHandlerCode, "businessHandlerCode");
            if (inputPolicy == null) {
                throw new IllegalArgumentException("inputPolicy must not be null");
            }
            stageConfig = stageConfig == null ? List.of() : List.copyOf(stageConfig);
            outputSchema = outputSchema == null ? null : outputSchema.deepCopy();
            if (qualityPolicy == null) {
                throw new IllegalArgumentException("qualityPolicy must not be null");
            }
            if (reviewPolicy == null) {
                throw new IllegalArgumentException("reviewPolicy must not be null");
            }
            if (retentionPolicy == null) {
                throw new IllegalArgumentException("retentionPolicy must not be null");
            }
            if (expectedVersionNo < 0) {
                throw new IllegalArgumentException("expectedVersionNo must not be negative");
            }
        }

        @Override
        public JsonNode outputSchema() {
            return outputSchema == null ? null : outputSchema.deepCopy();
        }

        private FileParseProfileDefinition toDefinition(Long appId, String displayName, int versionNo) {
            return new FileParseProfileDefinition(
                    appId,
                    profileCode,
                    displayName,
                    versionNo,
                    businessHandlerCode,
                    inputPolicy,
                    stageConfig,
                    outputSchema,
                    qualityPolicy,
                    reviewPolicy,
                    retentionPolicy
            );
        }
    }

    public record PublishDraftCommand(String profileCode, long expectedVersionNo) {

        public PublishDraftCommand {
            profileCode = requireText(profileCode, "profileCode");
            if (expectedVersionNo < 0) {
                throw new IllegalArgumentException("expectedVersionNo must not be negative");
            }
        }
    }
}
