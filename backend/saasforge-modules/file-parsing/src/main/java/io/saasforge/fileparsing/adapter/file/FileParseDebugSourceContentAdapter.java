package io.saasforge.fileparsing.adapter.file;

import io.saasforge.file.application.DescribeInternalFileCommand;
import io.saasforge.file.application.ExpectedFileBinding;
import io.saasforge.file.application.FileApplicationService;
import io.saasforge.file.application.InternalFileReference;
import io.saasforge.file.application.ReadInternalFileContentCommand;
import io.saasforge.fileparsing.port.FileParseArtifactContent;
import io.saasforge.fileparsing.port.FileParseDebugSourceContentPort;
import io.saasforge.security.AppContextResolver;
import java.util.Objects;
import java.util.Set;

/** Never uses the source request as the debug execution identity. Production artifact reads stay unchanged. */
public final class FileParseDebugSourceContentAdapter implements FileParseDebugSourceContentPort {
    private final FileApplicationService files;
    private final AppContextResolver apps;
    public FileParseDebugSourceContentAdapter(FileApplicationService files, AppContextResolver apps) {
        this.files = Objects.requireNonNull(files); this.apps = Objects.requireNonNull(apps);
    }
    @Override public void requireAvailable(Read command) {
        var artifact = command.artifact();
        var descriptor = files.describeInternalFile(new DescribeInternalFileCommand(command.scope().tenantId(),
                InternalFileReference.fileCode(artifact.fileCode()), binding(command), apps.requireAppContext(command.scope().sourceAppId())));
        if (!artifact.fileCode().equals(descriptor.fileCode()) || !artifact.contentType().equals(descriptor.contentType())
                || artifact.sizeBytes() != descriptor.sizeBytes() || !artifact.checksumSha256().equals(descriptor.checksumSha256()))
            throw new IllegalArgumentException("FILE_PARSE_DEBUG_SOURCE_CONTENT_CHANGED");
    }
    @Override public FileParseArtifactContent read(Read command) {
        requireAvailable(command);
        var value = files.readInternalContent(new ReadInternalFileContentCommand(command.scope().tenantId(), command.artifact().fileCode(),
                "file-parse-debug-source", Set.of(command.artifact().contentType()), binding(command)),
                FileParseNativeFileExecution.of(apps.requireAppContext(command.scope().sourceAppId()), command.executionReference()));
        return new FileParseArtifactContent(value.fileCode(), value.filename(), value.contentType(), value.sizeBytes(), value.checksumSha256(), value.bytes());
    }
    private static ExpectedFileBinding binding(Read command) {
        return new ExpectedFileBinding("FILE_PARSE_REQUEST", command.artifact().requestId().toString(), command.artifact().artifactRole().name());
    }
}
