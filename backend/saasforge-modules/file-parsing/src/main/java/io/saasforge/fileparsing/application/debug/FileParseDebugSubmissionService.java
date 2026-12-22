package io.saasforge.fileparsing.application.debug;

import io.saasforge.fileparsing.application.request.FileParseRequestSubmissionService;
import io.saasforge.fileparsing.application.request.SubmitFileParseInputItemCommand;
import io.saasforge.fileparsing.application.request.SubmitFileParseRequestCommand;
import io.saasforge.fileparsing.application.request.SubmitFileParseRequestResult;
import io.saasforge.fileparsing.core.business.FileParseBusinessAction;
import io.saasforge.fileparsing.core.business.FileParseBusinessContext;
import io.saasforge.fileparsing.core.business.FileParseBusinessHandler;
import io.saasforge.fileparsing.core.business.FileParseBusinessHandlerRegistry;
import io.saasforge.fileparsing.core.business.FileParseBusinessReference;
import io.saasforge.fileparsing.core.business.FileParseSourceBinding;
import io.saasforge.fileparsing.core.profile.FileParseProfileVersion;
import io.saasforge.fileparsing.core.workspace.FileParseInputSourceKind;
import io.saasforge.fileparsing.port.DescribeFileParseSourceInputCommand;
import io.saasforge.fileparsing.port.FileParseInputBindingPort;
import io.saasforge.fileparsing.port.FileParseProfileRepository;
import io.saasforge.fileparsing.port.FileParseSourceInputDescriptor;
import io.saasforge.security.SecurityContext;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

public class FileParseDebugSubmissionService {

    private final FileParseProfileRepository profileRepository;
    private final FileParseBusinessHandlerRegistry businessHandlerRegistry;
    private final FileParseInputBindingPort inputBindingPort;
    private final FileParseRequestSubmissionService requestSubmissionService;

    public FileParseDebugSubmissionService(
            FileParseProfileRepository profileRepository,
            FileParseBusinessHandlerRegistry businessHandlerRegistry,
            FileParseInputBindingPort inputBindingPort,
            FileParseRequestSubmissionService requestSubmissionService
    ) {
        this.profileRepository = Objects.requireNonNull(profileRepository, "profileRepository must not be null");
        this.businessHandlerRegistry = Objects.requireNonNull(
                businessHandlerRegistry,
                "businessHandlerRegistry must not be null"
        );
        this.inputBindingPort = Objects.requireNonNull(inputBindingPort, "inputBindingPort must not be null");
        this.requestSubmissionService = Objects.requireNonNull(
                requestSubmissionService,
                "requestSubmissionService must not be null"
        );
    }

    @Transactional
    public SubmitFileParseRequestResult submit(SubmitFileParseDebugRequestCommand command) {
        SubmitFileParseDebugRequestCommand requiredCommand = Objects.requireNonNull(
                command,
                "command must not be null"
        );
        SecurityContext context = requiredCommand.context();
        FileParseProfileVersion version = profileRepository.findCurrentPublishedVersion(
                        context.appId(),
                        requiredCommand.profileCode()
                )
                .orElseThrow(() -> new IllegalArgumentException(
                        "current published file parse profile version not found: appId=" + context.appId()
                                + " profileCode=" + requiredCommand.profileCode()
                ));
        FileParseBusinessReference reference = new FileParseBusinessReference(
                requiredCommand.bizType(),
                requiredCommand.bizId()
        );
        FileParseBusinessHandler handler = businessHandlerRegistry.require(version.businessHandlerCode());
        handler.requireAccess(businessContext(context), reference, FileParseBusinessAction.OPERATE);

        return requestSubmissionService.submit(new SubmitFileParseRequestCommand(
                context.tenantId(),
                context.appId(),
                version.profileCode(),
                version.versionNo(),
                inputItems(context, reference, requiredCommand.files()),
                reference.bizType(),
                reference.bizId(),
                requiredCommand.idempotencyKey(),
                context.actor().actorType(),
                context.actor().actorId(),
                requiredCommand.priority()
        ));
    }

    private List<SubmitFileParseInputItemCommand> inputItems(
            SecurityContext context,
            FileParseBusinessReference reference,
            List<SubmitFileParseDebugRequestCommand.InputFile> files
    ) {
        List<SubmitFileParseInputItemCommand> values = new ArrayList<>();
        for (int index = 0; index < files.size(); index++) {
            SubmitFileParseDebugRequestCommand.InputFile file = files.get(index);
            FileParseSourceBinding sourceBinding = new FileParseSourceBinding(
                    reference.bizType(),
                    reference.bizId(),
                    file.bizRole()
            );
            FileParseSourceInputDescriptor sourceInput = inputBindingPort.describeSourceInput(
                    new DescribeFileParseSourceInputCommand(context.tenantId(), context.appId(), file.fileCode(), sourceBinding)
            );
            requireSameSourceInputFileCode(file, sourceInput);
            values.add(new SubmitFileParseInputItemCommand(
                    sourceInput.fileCode(),
                    file.clientFileId(),
                    sourceInput.safeFilename(),
                    sourceInput.contentType(),
                    sourceInput.sizeBytes(),
                    sourceInput.checksumSha256(),
                    index,
                    FileParseInputSourceKind.BOUND_FILE,
                    sourceBinding
            ));
        }
        return List.copyOf(values);
    }

    private static void requireSameSourceInputFileCode(
            SubmitFileParseDebugRequestCommand.InputFile file,
            FileParseSourceInputDescriptor sourceInput
    ) {
        if (!file.fileCode().equals(sourceInput.fileCode())) {
            throw new IllegalStateException("source input fileCode must match debug fileCode");
        }
    }

    private static FileParseBusinessContext businessContext(SecurityContext context) {
        return new FileParseBusinessContext(
                context.appId(),
                context.tenantId(),
                context.actor().actorId(),
                context.sessionId().toString(),
                context.traceId()
        );
    }
}
