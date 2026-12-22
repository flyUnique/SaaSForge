package io.saasforge.document.adapter.file;

import io.saasforge.document.DocumentProperties;
import io.saasforge.document.application.DocumentTemplateFiles;
import io.saasforge.document.domain.DocumentTemplateFileLimits;
import io.saasforge.document.port.PublishedDocumentVariableSource;
import io.saasforge.file.application.ExpectedFileBinding;
import io.saasforge.file.application.ReadOwnedInternalFileCommand;
import io.saasforge.document.domain.DocumentTemplateView;
import io.saasforge.document.domain.DocumentTemplateSourceType;
import io.saasforge.document.port.DocumentTemplateSourcePort;
import io.saasforge.file.application.FileApplicationService;
import io.saasforge.file.application.FileAccessDeniedException;
import io.saasforge.file.application.InternalFileContent;
import io.saasforge.file.application.InternalFileExecutionContext;
import io.saasforge.file.application.ReadInternalFileContentCommand;
import io.saasforge.security.AppContextResolver;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Objects;
import java.util.Set;

public class FileAssetDocumentTemplateSource implements DocumentTemplateSourcePort {

    private final DocumentProperties properties;
    private final FileApplicationService fileApplicationService;
    private final AppContextResolver appContextResolver;

    public FileAssetDocumentTemplateSource(
            DocumentProperties properties,
            FileApplicationService fileApplicationService,
            AppContextResolver appContextResolver
    ) {
        this.properties = Objects.requireNonNull(properties, "properties must not be null");
        this.fileApplicationService = Objects.requireNonNull(
                fileApplicationService,
                "fileApplicationService must not be null"
        );
        this.appContextResolver = Objects.requireNonNull(appContextResolver, "appContextResolver must not be null");
    }

    @Override
    public byte[] loadPublishedVariables(PublishedDocumentVariableSource proof) {
        var template = proof.template();
        var source = template.source();
        if (source.type() != DocumentTemplateSourceType.FILE_ASSET || !fileApplicationService.usesScopedStorageDispatch()) {
            return load(template);
        }
        var context = new InternalFileExecutionContext(appContextResolver.requireAppContext(template.appId()), proof.reference(), proof);
        var binding = new ExpectedFileBinding(DocumentTemplateFiles.BIZ_TYPE, template.id().toString(),
                DocumentTemplateFiles.BIZ_ROLE_SOURCE_FILE);
        var content = fileApplicationService.readOwnedInternalFile(new ReadOwnedInternalFileCommand(context,
                source.fileTenantId(), source.fileTenantId(), source.fileCode(), binding, Set.of(template.contentType()),
                PublishedDocumentVariableSource.PURPOSE), DocumentTemplateFileLimits.MAXIMUM_SOURCE_BYTES);
        if (!Objects.equals(template.checksumSha256(), content.checksumSha256())) {
            throw new FileAccessDeniedException("Published document source checksum mismatch");
        }
        return content.bytes();
    }

    @Override
    public byte[] load(DocumentTemplateView template) {
        Objects.requireNonNull(template, "template must not be null");
        if (template.source().type() == DocumentTemplateSourceType.FILE_ASSET) {
            InternalFileContent content = fileApplicationService.readInternalContent(
                    new ReadInternalFileContentCommand(
                            template.source().fileTenantId(),
                            template.source().fileCode(),
                            PublishedDocumentVariableSource.PURPOSE,
                            Set.of(template.contentType())
                    ),
                    new InternalFileExecutionContext(
                            appContextResolver.requireAppContext(template.appId()),
                            "document-template:" + template.id()
                    )
            );
            return content.bytes();
        }
        if (!properties.isAllowLocalTemplateSource()) {
            throw new IllegalStateException("LOCAL_PATH document template sources are disabled");
        }
        try {
            Path path = localTemplatePath(template.source().localPath());
            if (!Files.isRegularFile(path)) {
                throw new IllegalArgumentException("document template file not found: " + path);
            }
            return Files.readAllBytes(path);
        } catch (IOException ex) {
            throw new IllegalStateException(
                    "failed to read document template: "
                            + template.templateCode()
                            + "/"
                            + template.templateVersion(),
                    ex
            );
        }
    }

    private Path localTemplatePath(String localPath) {
        Path path = Path.of(localPath);
        if (path.isAbsolute() || !hasText(properties.getLocalTemplateRoot())) {
            return path;
        }
        return Path.of(properties.getLocalTemplateRoot()).resolve(path).normalize();
    }

    private static boolean hasText(String value) {
        return value != null && !value.isBlank();
    }
}
