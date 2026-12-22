package io.saasforge.ai.adapter.file;

import io.saasforge.ai.port.FileModelInputPort;
import io.saasforge.file.application.CreateInternalFileProcessingUrlCommand;
import io.saasforge.file.application.FileApplicationService;
import io.saasforge.file.application.InternalFileExecutionContext;
import io.saasforge.file.application.InternalFileProcessingUrl;
import io.saasforge.security.AppContextResolver;

import java.util.Objects;
import java.util.Set;

public class FileApplicationServiceModelInputAdapter implements FileModelInputPort {

    private static final String PURPOSE = "ai";

    private final FileApplicationService fileApplicationService;
    private final AppContextResolver appContextResolver;

    public FileApplicationServiceModelInputAdapter(
            FileApplicationService fileApplicationService,
            AppContextResolver appContextResolver
    ) {
        this.fileApplicationService = Objects.requireNonNull(fileApplicationService, "fileApplicationService must not be null");
        this.appContextResolver = Objects.requireNonNull(appContextResolver, "appContextResolver must not be null");
    }

    @Override
    public ModelFileInput createTemporaryUrl(
            Long sourceAppId,
            Long tenantId,
            String fileCode,
            Set<String> allowedContentTypes
    ) {
        InternalFileProcessingUrl result = fileApplicationService.createInternalProcessingUrl(
                new CreateInternalFileProcessingUrlCommand(tenantId, fileCode, PURPOSE, allowedContentTypes),
                new InternalFileExecutionContext(
                        appContextResolver.requireAppContext(sourceAppId),
                        "ai-model-input:" + fileCode
                )
        );
        return new ModelFileInput(result.url(), result.filename(), result.contentType(), result.expiresAt());
    }
}
