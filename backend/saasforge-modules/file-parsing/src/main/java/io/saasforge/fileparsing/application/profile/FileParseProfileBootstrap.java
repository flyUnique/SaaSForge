package io.saasforge.fileparsing.application.profile;

import io.saasforge.fileparsing.core.profile.FileParseProfileDefinition;
import io.saasforge.fileparsing.core.profile.FileParseProfileDefinitionProvider;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.stream.Stream;

public final class FileParseProfileBootstrap {

    private static final Logger log = LoggerFactory.getLogger(FileParseProfileBootstrap.class);
    private static final List<String> UNAVAILABLE_DEPENDENCY_MESSAGES = List.of(
            "profile processor unavailable:",
            "file parse business handler unavailable:",
            "file parse input adapter unavailable:",
            "file parse execution policy unavailable:"
    );

    private final Collection<FileParseProfileDefinitionProvider> providers;
    private final FileParseProfilePublisher publisher;

    public FileParseProfileBootstrap(
            Collection<FileParseProfileDefinitionProvider> providers,
            FileParseProfilePublisher publisher
    ) {
        this.providers = providers == null ? List.of() : List.copyOf(providers);
        this.publisher = Objects.requireNonNull(publisher, "publisher must not be null");
    }

    public void bootstrap() {
        definitions()
                .forEach(this::publishIfAvailable);
    }

    private Stream<FileParseProfileDefinition> definitions() {
        return providers.stream()
                .filter(Objects::nonNull)
                .flatMap(FileParseProfileBootstrap::definitions)
                .sorted(Comparator.comparing(FileParseProfileDefinition::appId)
                        .thenComparing(FileParseProfileDefinition::profileCode)
                        .thenComparingInt(FileParseProfileDefinition::versionNo));
    }

    private void publishIfAvailable(FileParseProfileDefinition definition) {
        try {
            publisher.publish(definition, io.saasforge.fileparsing.port.FileParseProfilePublication.system(
                    definition.appId(), "file-parse-profile-bootstrap:" + definition.appId() + ":"
                            + definition.profileCode() + ":" + definition.versionNo()));
        } catch (IllegalArgumentException ex) {
            if (!isUnavailableDependency(ex)) {
                throw ex;
            }
            log.warn(
                    "file parse profile bootstrap skipped unavailable profile: appId={} profileCode={} versionNo={} reason={}",
                    definition.appId(),
                    definition.profileCode(),
                    definition.versionNo(),
                    ex.getMessage()
            );
        }
    }

    private static boolean isUnavailableDependency(IllegalArgumentException ex) {
        String message = ex.getMessage();
        return message != null && UNAVAILABLE_DEPENDENCY_MESSAGES.stream().anyMatch(message::startsWith);
    }

    private static Stream<FileParseProfileDefinition> definitions(FileParseProfileDefinitionProvider provider) {
        Collection<FileParseProfileDefinition> definitions = provider.definitions();
        if (definitions == null) {
            return Stream.empty();
        }
        return definitions.stream();
    }
}
