package io.saasforge.fileparsing.application.debug;

import io.saasforge.fileparsing.application.profile.FileParseProfilePublisher;
import io.saasforge.fileparsing.core.profile.FileParseProfileDefinition;
import io.saasforge.fileparsing.core.profile.FileParseProfileVersion;
import io.saasforge.security.SecurityContext;
import org.springframework.transaction.annotation.Transactional;

import java.util.Objects;

public class FileParseDebugDemoProfileService {

    private final FileParseDebugDemoProfileDefinitionFactory definitionFactory;
    private final FileParseProfilePublisher publisher;

    public FileParseDebugDemoProfileService(
            FileParseDebugDemoProfileDefinitionFactory definitionFactory,
            FileParseProfilePublisher publisher
    ) {
        this.definitionFactory = Objects.requireNonNull(definitionFactory, "definitionFactory must not be null");
        this.publisher = Objects.requireNonNull(publisher, "publisher must not be null");
    }

    public FileParseDebugDemoReferenceView reference() {
        return new FileParseDebugDemoReference().view();
    }

    public byte[] referenceFile() {
        return new FileParseDebugDemoReference().sampleBytes();
    }

    @Transactional
    public FileParseDebugDemoProfileView ensureDemoProfile(SecurityContext context) {
        Objects.requireNonNull(context, "context must not be null");
        FileParseProfileDefinition definition = definitionFactory.definition(context.appId());
        FileParseProfileVersion version = publisher.publish(definition, io.saasforge.fileparsing.port.FileParseProfilePublication.user(context));
        return new FileParseDebugDemoProfileView(
                definition.profileCode(),
                definition.displayName(),
                definition.businessHandlerCode(),
                version.versionNo(),
                version.profileVersionId(),
                version.status().name()
        );
    }
}
