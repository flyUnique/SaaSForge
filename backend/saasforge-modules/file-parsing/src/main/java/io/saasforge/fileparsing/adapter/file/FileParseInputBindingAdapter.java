package io.saasforge.fileparsing.adapter.file;

import io.saasforge.file.application.AttachExistingForProcessingCommand;
import io.saasforge.file.application.DirectFileUploadCommand;
import io.saasforge.file.application.DescribeInternalFileCommand;
import io.saasforge.file.application.ExpectedFileBinding;
import io.saasforge.file.application.FileApplicationService;
import io.saasforge.file.application.InternalFileContent;
import io.saasforge.file.application.InternalFileDescriptor;
import io.saasforge.file.application.InternalFileExecutionContext;
import io.saasforge.file.application.InternalFileReference;
import io.saasforge.file.application.InternalProcessingBindingService;
import io.saasforge.file.application.ReadInternalFileContentCommand;
import io.saasforge.file.domain.FileSensitivityLevel;
import io.saasforge.file.domain.FileAsset;
import io.saasforge.file.domain.FileVisibility;
import io.saasforge.fileparsing.core.business.FileParseSourceBinding;
import io.saasforge.fileparsing.port.AttachFileParseInputBindingCommand;
import io.saasforge.fileparsing.port.CreateFileParseSourceInputCommand;
import io.saasforge.fileparsing.port.DescribeFileParseSourceInputCommand;
import io.saasforge.fileparsing.port.FileParseInputBindingPort;
import io.saasforge.fileparsing.port.FileParseSourceInputContent;
import io.saasforge.fileparsing.port.FileParseSourceInputDescriptor;
import io.saasforge.fileparsing.port.ReadFileParseSourceInputContentCommand;
import io.saasforge.security.AppContextResolver;

import java.util.Objects;

public class FileParseInputBindingAdapter implements FileParseInputBindingPort {

    private static final String FILE_PARSE_REQUEST = "FILE_PARSE_REQUEST";
    private static final String INPUT = "INPUT";
    private static final String INPUT_PROCESSING_PURPOSE = "file-parse-input";

    private final FileApplicationService fileApplicationService;
    private final InternalProcessingBindingService processingBindingService;
    private final AppContextResolver appContextResolver;

    public FileParseInputBindingAdapter(
            FileApplicationService fileApplicationService,
            InternalProcessingBindingService processingBindingService,
            AppContextResolver appContextResolver
    ) {
        this.fileApplicationService = Objects.requireNonNull(
                fileApplicationService,
                "fileApplicationService must not be null"
        );
        this.processingBindingService = Objects.requireNonNull(
                processingBindingService,
                "processingBindingService must not be null"
        );
        this.appContextResolver = Objects.requireNonNull(appContextResolver, "appContextResolver must not be null");
    }

    @Override
    public FileParseSourceInputDescriptor describeSourceInput(DescribeFileParseSourceInputCommand command) {
        Objects.requireNonNull(command, "command must not be null");
        InternalFileDescriptor descriptor = fileApplicationService.describeInternalFile(new DescribeInternalFileCommand(
                command.tenantId(),
                InternalFileReference.fileCode(command.fileCode()),
                expectedBinding(command.sourceBinding())
        , appContextResolver.requireAppContext(command.sourceAppId())));
        return new FileParseSourceInputDescriptor(
                descriptor.fileCode(),
                descriptor.filename(),
                descriptor.contentType(),
                descriptor.sizeBytes(),
                descriptor.checksumSha256()
        );
    }

    @Override
    public FileParseSourceInputContent readSourceInputContent(ReadFileParseSourceInputContentCommand command) {
        Objects.requireNonNull(command, "command must not be null");
        InternalFileContent content = fileApplicationService.readInternalContent(
                new ReadInternalFileContentCommand(
                        command.tenantId(),
                        command.fileCode(),
                        command.purpose(),
                        command.allowedContentTypes(),
                        expectedBinding(command.sourceBinding())
                ),
                new InternalFileExecutionContext(
                        appContextResolver.requireAppContext(command.sourceAppId()),
                        command.sourceBinding().bizType() + ":" + command.sourceBinding().bizId()
                                + ":" + command.purpose()
                )
        );
        return new FileParseSourceInputContent(
                content.fileCode(),
                content.filename(),
                content.contentType(),
                content.sizeBytes(),
                content.checksumSha256(),
                content.bytes()
        );
    }

    @Override
    public FileParseSourceInputDescriptor createSourceInput(CreateFileParseSourceInputCommand command) {
        Objects.requireNonNull(command, "command must not be null");
        FileAsset asset = fileApplicationService.directUpload(new DirectFileUploadCommand(
                command.context(),
                command.safeFilename(),
                command.contentType(),
                command.sizeBytes(),
                command.checksumSha256(),
                "file-parse-archive-member",
                command.sourceBinding().bizType(),
                command.sourceBinding().bizId(),
                command.sourceBinding().bizRole(),
                FileVisibility.INTERNAL,
                FileSensitivityLevel.INTERNAL,
                command.idempotencyKey(),
                command.inputStream()
        ));
        return new FileParseSourceInputDescriptor(
                asset.fileCode(),
                asset.originalFilename(),
                asset.contentType(),
                asset.sizeBytes(),
                asset.checksumSha256()
        );
    }

    @Override
    public void attachProcessingInput(AttachFileParseInputBindingCommand command) {
        Objects.requireNonNull(command, "command must not be null");
        processingBindingService.attach(new AttachExistingForProcessingCommand(
                command.tenantId(),
                command.fileCode(),
                expectedBinding(command.sourceBinding()),
                new ExpectedFileBinding(FILE_PARSE_REQUEST, command.requestId().toString(), INPUT),
                INPUT_PROCESSING_PURPOSE,
                appContextResolver.requireAppContext(command.sourceAppId()),
                FILE_PARSE_REQUEST + ":" + command.requestId() + ":attach-input"
        ));
    }

    private static ExpectedFileBinding expectedBinding(FileParseSourceBinding sourceBinding) {
        return new ExpectedFileBinding(sourceBinding.bizType(), sourceBinding.bizId(), sourceBinding.bizRole());
    }
}
