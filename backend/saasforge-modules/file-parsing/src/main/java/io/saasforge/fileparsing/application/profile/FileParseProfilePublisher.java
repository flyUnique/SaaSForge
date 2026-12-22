package io.saasforge.fileparsing.application.profile;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.fileparsing.core.crypto.CanonicalJson;
import io.saasforge.fileparsing.core.profile.FileParseProfile;
import io.saasforge.fileparsing.core.profile.FileParseProfileDefinition;
import io.saasforge.fileparsing.core.profile.FileParseProfileVersion;
import io.saasforge.fileparsing.port.FileParseProfilePublication;
import io.saasforge.fileparsing.port.FileParseProfileRepository;

import java.time.Clock;
import java.util.Objects;

public final class FileParseProfilePublisher {

    private final FileParseProfileRepository repository;
    private final FileParseProfileDefinitionValidator validator;
    private final ObjectMapper objectMapper;
    private final Clock clock;

    public FileParseProfilePublisher(
            FileParseProfileRepository repository,
            FileParseProfileDefinitionValidator validator,
            ObjectMapper objectMapper,
            Clock clock
    ) {
        this.repository = Objects.requireNonNull(repository, "repository must not be null");
        this.validator = Objects.requireNonNull(validator, "validator must not be null");
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper must not be null").rebuild().build();
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
    }

    public FileParseProfileVersion publish(FileParseProfileDefinition definition, FileParseProfilePublication publication) {
        Objects.requireNonNull(publication, "publication must not be null");
        Objects.requireNonNull(definition, "definition must not be null");
        if (!publication.appId().equals(definition.appId())) {
            throw new IllegalArgumentException("publication App must match profile App");
        }
        validator.validate(definition);
        FileParseProfileDefinition frozen = validator.freezeImplementations(definition);
        JsonNode snapshot = frozen.toSnapshotJson(objectMapper);
        String contentHash = CanonicalJson.sha256Hex(snapshot);

        return repository.findVersion(definition.appId(), definition.profileCode(), definition.versionNo())
                .map(existing -> requireSameHash(existing, snapshot))
                .orElseGet(() -> publishMissing(frozen, contentHash, publication));
    }

    private FileParseProfileVersion publishMissing(FileParseProfileDefinition definition, String contentHash, FileParseProfilePublication publication) {
        FileParseProfile profile = repository.findProfile(definition.appId(), definition.profileCode())
                .map(existing -> {
                    requireSameHandler(existing, definition.businessHandlerCode());
                    // savePublishedSnapshot retains the observed current pointer and rejects concurrent changes under its row lock.
                    return new FileParseProfile(existing.profileId(), existing.appId(), existing.profileCode(),
                            definition.displayName(), existing.businessHandlerCode(), existing.currentVersionId(), existing.status());
                })
                .orElseGet(() -> new FileParseProfile(
                        null,
                        definition.appId(),
                        definition.profileCode(),
                        definition.displayName(),
                        definition.businessHandlerCode(),
                        null,
                        FileParseProfile.Status.ACTIVE
                ));
        FileParseProfileVersion version = FileParseProfileVersion.published(
                definition.appId(),
                definition.profileCode(),
                definition.versionNo(),
                definition.businessHandlerCode(),
                definition,
                contentHash
        );
        return repository.savePublishedSnapshot(profile, version, publication, clock.instant());
    }

    private FileParseProfileVersion requireSameHash(
            FileParseProfileVersion existing,
            JsonNode snapshot
    ) {
        if (!existing.contentHash().equals(CanonicalJson.sha256Hex(snapshot))) {
            throw new IllegalStateException(
                    "file parse profile content hash drift: appId=" + existing.appId()
                            + " profileCode=" + existing.profileCode()
                            + " versionNo=" + existing.versionNo()
            );
        }
        return existing;
    }

    private static FileParseProfile requireSameHandler(
            FileParseProfile existing,
            String businessHandlerCode
    ) {
        if (!existing.businessHandlerCode().equals(businessHandlerCode)) {
            throw new IllegalStateException(
                    "file parse profile business handler drift: appId=" + existing.appId()
                            + " profileCode=" + existing.profileCode()
            );
        }
        return existing;
    }
}
