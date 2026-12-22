package io.saasforge.fileparsing.application.request;

import io.saasforge.fileparsing.core.business.FileParseBusinessContext;
import io.saasforge.fileparsing.core.business.FileParseBusinessHandler;
import io.saasforge.fileparsing.core.business.FileParseBusinessHandlerRegistry;
import io.saasforge.fileparsing.core.business.FileParseBusinessReference;
import io.saasforge.fileparsing.core.business.FileParseSubmissionAuthorization;
import io.saasforge.fileparsing.core.profile.FileParseProfileVersion;
import io.saasforge.fileparsing.port.DescribeFileParseSourceInputCommand;
import io.saasforge.fileparsing.port.FileParseInputBindingPort;
import io.saasforge.fileparsing.port.FileParseProfileRepository;
import io.saasforge.fileparsing.port.FileParseRequestRepository;
import io.saasforge.fileparsing.port.FileParseRequestSnapshot;
import io.saasforge.fileparsing.port.FileParseSourceInputDescriptor;
import io.saasforge.security.SecurityContext;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

public class FileParseBusinessSubmissionService {

    private final FileParseProfileRepository profileRepository;
    private final FileParseBusinessHandlerRegistry businessHandlerRegistry;
    private final FileParseInputBindingPort inputBindingPort;
    private final FileParseRequestSubmissionService submissionService;
    private final FileParseRequestRepository requestRepository;

    public FileParseBusinessSubmissionService(
            FileParseProfileRepository profileRepository,
            FileParseBusinessHandlerRegistry businessHandlerRegistry,
            FileParseInputBindingPort inputBindingPort,
            FileParseRequestSubmissionService submissionService,
            FileParseRequestRepository requestRepository
    ) {
        this.profileRepository = Objects.requireNonNull(profileRepository, "profileRepository must not be null");
        this.businessHandlerRegistry = Objects.requireNonNull(
                businessHandlerRegistry,
                "businessHandlerRegistry must not be null"
        );
        this.inputBindingPort = Objects.requireNonNull(inputBindingPort, "inputBindingPort must not be null");
        this.submissionService = Objects.requireNonNull(submissionService, "submissionService must not be null");
        this.requestRepository = Objects.requireNonNull(requestRepository, "requestRepository must not be null");
    }

    @Transactional
    public SubmitFileParseRequestResult submit(SubmitBusinessFileParseCommand command) {
        SubmitBusinessFileParseCommand requiredCommand = Objects.requireNonNull(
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
        FileParseBusinessHandler handler = businessHandlerRegistry.require(version.businessHandlerCode());
        List<AuthorizedInput> authorizedInputs = authorizeInputs(requiredCommand, context, handler);
        List<SubmitFileParseInputItemCommand> inputItems = describeInputs(context, authorizedInputs);
        SubmitFileParseRequestResult result = submissionService.submit(new SubmitFileParseRequestCommand(
                context.tenantId(),
                context.appId(),
                version.profileCode(),
                version.versionNo(),
                inputItems,
                requiredCommand.businessReference().bizType(),
                requiredCommand.businessReference().bizId(),
                requiredCommand.idempotencyKey(),
                context.actor().actorType(),
                context.actor().actorId(),
                requiredCommand.priority()
        ));
        FileParseRequestSnapshot snapshot = requestRepository.findSnapshotById(
                        context.tenantId(),
                        context.appId(),
                        result.requestId()
                )
                .orElseThrow(() -> new IllegalStateException(
                        "file parse request snapshot not found after submit: requestId=" + result.requestId()
                ));
        requireMatchingIdempotentSnapshot(snapshot, version, inputItems, requiredCommand.businessReference());
        return result;
    }

    private List<AuthorizedInput> authorizeInputs(
            SubmitBusinessFileParseCommand command,
            SecurityContext context,
            FileParseBusinessHandler handler
    ) {
        FileParseBusinessContext businessContext = businessContext(context);
        List<AuthorizedInput> authorizedInputs = new ArrayList<>();
        for (SubmitFileParseInputItemCommand input : command.inputItems()) {
            FileParseSubmissionAuthorization authorization = handler.authorizeSubmission(
                    businessContext,
                    command.businessReference(),
                    input.fileCode()
            );
            requireSameFileCode(input, authorization);
            requireSameBusinessReference(command, authorization);
            authorizedInputs.add(new AuthorizedInput(input, authorization));
        }
        return List.copyOf(authorizedInputs);
    }

    private List<SubmitFileParseInputItemCommand> describeInputs(
            SecurityContext context,
            List<AuthorizedInput> authorizedInputs
    ) {
        List<SubmitFileParseInputItemCommand> describedInputs = new ArrayList<>();
        for (AuthorizedInput input : authorizedInputs) {
            FileParseSourceInputDescriptor sourceInput = inputBindingPort.describeSourceInput(
                    new DescribeFileParseSourceInputCommand(
                            context.tenantId(), context.appId(),
                            input.authorization().fileCode(),
                            input.authorization().sourceBinding()
                    )
            );
            requireSameSourceInputFileCode(input.authorization(), sourceInput);
            describedInputs.add(new SubmitFileParseInputItemCommand(
                    sourceInput.fileCode(),
                    input.command().clientFileId(),
                    sourceInput.safeFilename(),
                    sourceInput.contentType(),
                    sourceInput.sizeBytes(),
                    sourceInput.checksumSha256(),
                    input.command().itemOrder(),
                    input.command().sourceKind(),
                    input.authorization().sourceBinding()
            ));
        }
        return List.copyOf(describedInputs);
    }

    private static void requireSameSourceInputFileCode(
            FileParseSubmissionAuthorization authorization,
            FileParseSourceInputDescriptor sourceInput
    ) {
        if (!authorization.fileCode().equals(sourceInput.fileCode())) {
            throw new IllegalStateException("source input fileCode must match authorized fileCode");
        }
    }

    private static void requireMatchingIdempotentSnapshot(
            FileParseRequestSnapshot snapshot,
            FileParseProfileVersion version,
            List<SubmitFileParseInputItemCommand> inputItems,
            FileParseBusinessReference businessReference
    ) {
        if (!Objects.equals(snapshot.profileVersionId(), version.profileVersionId())) {
            throw new IllegalStateException("idempotent file parse request profileVersionId mismatch");
        }
        SubmitFileParseInputItemCommand primaryInput = inputItems.get(0);
        if (!Objects.equals(snapshot.inputFileCode(), primaryInput.fileCode())) {
            throw new IllegalStateException("idempotent file parse request inputFileCode mismatch");
        }
        if (!Objects.equals(snapshot.inputDigest(), primaryInput.checksumSha256())) {
            throw new IllegalStateException("idempotent file parse request inputDigest mismatch");
        }
        if (snapshot.inputItemCount() != inputItems.size()) {
            throw new IllegalStateException("idempotent file parse request input item count mismatch");
        }
        if (!Objects.equals(snapshot.bizType(), businessReference.bizType())) {
            throw new IllegalStateException("idempotent file parse request bizType mismatch");
        }
        if (!Objects.equals(snapshot.bizId(), businessReference.bizId())) {
            throw new IllegalStateException("idempotent file parse request bizId mismatch");
        }
    }

    private static void requireSameFileCode(
            SubmitFileParseInputItemCommand input,
            FileParseSubmissionAuthorization authorization
    ) {
        if (!input.fileCode().equals(authorization.fileCode())) {
            throw new IllegalStateException("authorized fileCode must match requested fileCode");
        }
    }

    private static void requireSameBusinessReference(
            SubmitBusinessFileParseCommand command,
            FileParseSubmissionAuthorization authorization
    ) {
        if (!command.businessReference().equals(authorization.businessReference())) {
            throw new IllegalStateException("authorized businessReference must match requested businessReference");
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

    private record AuthorizedInput(
            SubmitFileParseInputItemCommand command,
            FileParseSubmissionAuthorization authorization
    ) {
    }
}
