package io.saasforge.fileparsing.application.debug;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.fileparsing.adapter.capability.DemoFileParseBusinessHandler;
import io.saasforge.fileparsing.application.request.FileParseRequestSubmissionService;
import io.saasforge.fileparsing.application.request.SubmitFileParseInputItemCommand;
import io.saasforge.fileparsing.application.request.SubmitFileParseRequestCommand;
import io.saasforge.fileparsing.application.request.SubmitFileParseRequestResult;
import io.saasforge.fileparsing.core.business.FileParseBusinessAction;
import io.saasforge.fileparsing.core.business.FileParseBusinessContext;
import io.saasforge.fileparsing.core.business.FileParseBusinessHandler;
import io.saasforge.fileparsing.core.business.FileParseBusinessHandlerRegistry;
import io.saasforge.fileparsing.core.business.FileParseBusinessReadCriteria;
import io.saasforge.fileparsing.core.business.FileParseBusinessReadScope;
import io.saasforge.fileparsing.core.business.FileParseBusinessReference;
import io.saasforge.fileparsing.core.business.FileParseCandidateView;
import io.saasforge.fileparsing.core.business.FileParseReviewedCandidate;
import io.saasforge.fileparsing.core.business.FileParseSourceBinding;
import io.saasforge.fileparsing.core.business.FileParseSubmissionAuthorization;
import io.saasforge.fileparsing.core.business.BusinessAdoptionResult;
import io.saasforge.fileparsing.core.business.BusinessMatchResult;
import io.saasforge.fileparsing.core.business.BusinessValidationResult;
import io.saasforge.fileparsing.core.profile.FileParseProfileDefinition;
import io.saasforge.fileparsing.core.profile.FileParseProfileVersion;
import io.saasforge.fileparsing.core.request.FileParseRequestStatus;
import io.saasforge.fileparsing.core.workspace.FileParseInputSourceKind;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.port.DescribeFileParseSourceInputCommand;
import io.saasforge.fileparsing.port.FileParseInputBindingPort;
import io.saasforge.fileparsing.port.FileParseProfileRepository;
import io.saasforge.fileparsing.port.FileParseSourceInputDescriptor;
import io.saasforge.security.AppContext;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class FileParseDebugSubmissionServiceTest {

    private static final String DIGEST_ONE = "1".repeat(64);
    private static final String DIGEST_TWO = "2".repeat(64);

    private final FileParseProfileRepository profileRepository = mock(FileParseProfileRepository.class);
    private final FileParseInputBindingPort inputBindingPort = mock(FileParseInputBindingPort.class);
    private final FileParseRequestSubmissionService requestSubmissionService = mock(FileParseRequestSubmissionService.class);
    private final CapturingBusinessHandler businessHandler = new CapturingBusinessHandler();
    private final FileParseBusinessHandlerRegistry businessHandlerRegistry =
            new FileParseBusinessHandlerRegistry(List.of(businessHandler));
    private final FileParseDebugSubmissionService service = new FileParseDebugSubmissionService(
            profileRepository,
            businessHandlerRegistry,
            inputBindingPort,
            requestSubmissionService
    );

    @Test
    void submitsMultiFileDebugBatchWithPerFileSourceBindingsAndRealDescriptors() {
        SubmitFileParseRequestResult expected = new SubmitFileParseRequestResult(
                801L,
                901L,
                201L,
                FileParseRequestStatus.CREATED,
                false
        );
        when(profileRepository.findCurrentPublishedVersion(1L, "demo-batch-document"))
                .thenReturn(Optional.of(profileVersion()));
        when(inputBindingPort.describeSourceInput(any(DescribeFileParseSourceInputCommand.class)))
                .thenAnswer(invocation -> descriptorFor(invocation.getArgument(0)));
        when(requestSubmissionService.submit(any(SubmitFileParseRequestCommand.class)))
                .thenReturn(expected);
        SecurityContext context = securityContext();

        SubmitFileParseRequestResult result = service.submit(new SubmitFileParseDebugRequestCommand(
                context,
                "demo-batch-document",
                "FILE_PARSE_DEMO_BATCH",
                "debug-batch-1",
                List.of(
                        new SubmitFileParseDebugRequestCommand.InputFile("F002", "client-B", "DEMO_INPUT_0"),
                        new SubmitFileParseDebugRequestCommand.InputFile("F001", null, "DEMO_INPUT_1")
                ),
                "idem-debug-1",
                5
        ));

        assertThat(result).isSameAs(expected);
        assertThat(businessHandler.accessContext).isEqualTo(new FileParseBusinessContext(
                1L,
                7L,
                501L,
                "601",
                "trace-1"
        ));
        assertThat(businessHandler.accessReference).isEqualTo(new FileParseBusinessReference(
                "FILE_PARSE_DEMO_BATCH",
                "debug-batch-1"
        ));
        assertThat(businessHandler.accessAction).isEqualTo(FileParseBusinessAction.OPERATE);

        ArgumentCaptor<DescribeFileParseSourceInputCommand> describeCaptor =
                ArgumentCaptor.forClass(DescribeFileParseSourceInputCommand.class);
        verify(inputBindingPort, org.mockito.Mockito.times(2)).describeSourceInput(describeCaptor.capture());
        assertThat(describeCaptor.getAllValues())
                .extracting(
                        DescribeFileParseSourceInputCommand::tenantId,
                        DescribeFileParseSourceInputCommand::fileCode,
                        command -> command.sourceBinding().bizType(),
                        command -> command.sourceBinding().bizId(),
                        command -> command.sourceBinding().bizRole()
                )
                .containsExactly(
                        tuple(7L, "F002", "FILE_PARSE_DEMO_BATCH", "debug-batch-1", "DEMO_INPUT_0"),
                        tuple(7L, "F001", "FILE_PARSE_DEMO_BATCH", "debug-batch-1", "DEMO_INPUT_1")
                );

        ArgumentCaptor<SubmitFileParseRequestCommand> requestCaptor =
                ArgumentCaptor.forClass(SubmitFileParseRequestCommand.class);
        verify(requestSubmissionService).submit(requestCaptor.capture());
        SubmitFileParseRequestCommand forwarded = requestCaptor.getValue();
        assertThat(forwarded.tenantId()).isEqualTo(7L);
        assertThat(forwarded.sourceAppId()).isEqualTo(1L);
        assertThat(forwarded.profileCode()).isEqualTo("demo-batch-document");
        assertThat(forwarded.profileVersionNo()).isEqualTo(3);
        assertThat(forwarded.bizType()).isEqualTo("FILE_PARSE_DEMO_BATCH");
        assertThat(forwarded.bizId()).isEqualTo("debug-batch-1");
        assertThat(forwarded.idempotencyKey()).isEqualTo("idem-debug-1");
        assertThat(forwarded.requestedByType()).isEqualTo(PrincipalType.SYS_USER);
        assertThat(forwarded.requestedById()).isEqualTo(501L);
        assertThat(forwarded.priority()).isEqualTo(5);
        assertThat(forwarded.inputItems())
                .extracting(
                        SubmitFileParseInputItemCommand::fileCode,
                        SubmitFileParseInputItemCommand::clientFileId,
                        SubmitFileParseInputItemCommand::safeFilename,
                        SubmitFileParseInputItemCommand::contentType,
                        SubmitFileParseInputItemCommand::sizeBytes,
                        SubmitFileParseInputItemCommand::checksumSha256,
                        SubmitFileParseInputItemCommand::itemOrder,
                        SubmitFileParseInputItemCommand::sourceKind,
                        item -> item.sourceBinding().bizRole()
                )
                .containsExactly(
                        tuple("F002", "client-B", "statement.pdf", "application/pdf", 1200L, DIGEST_ONE, 0,
                                FileParseInputSourceKind.BOUND_FILE, "DEMO_INPUT_0"),
                        tuple("F001", null, "invoice.png", "image/png", 800L, DIGEST_TWO, 1,
                                FileParseInputSourceKind.BOUND_FILE, "DEMO_INPUT_1")
                );
    }

    @Test
    void validatesDebugSubmissionCommandBoundary() {
        assertThatThrownBy(() -> new SubmitFileParseDebugRequestCommand(
                securityContext(),
                "demo-batch-document",
                "FILE_PARSE_DEMO_BATCH",
                "debug-batch-1",
                List.of(),
                "idem-debug-1",
                0
        ))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("files must not be empty");

        assertThatThrownBy(() -> new SubmitFileParseDebugRequestCommand(
                securityContext(),
                "demo-batch-document",
                "FILE_PARSE_DEMO_BATCH",
                "debug-batch-1",
                List.of(new SubmitFileParseDebugRequestCommand.InputFile("F001", null, "DEMO_INPUT_0")),
                "idem-debug-1",
                -1
        ))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("priority must not be negative");

        assertThatThrownBy(() -> new SubmitFileParseDebugRequestCommand.InputFile("F001", null, " "))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("bizRole must not be blank");
    }

    private static FileParseSourceInputDescriptor descriptorFor(DescribeFileParseSourceInputCommand command) {
        if ("F002".equals(command.fileCode())) {
            return new FileParseSourceInputDescriptor("F002", "statement.pdf", "application/pdf", 1200L, DIGEST_ONE);
        }
        if ("F001".equals(command.fileCode())) {
            return new FileParseSourceInputDescriptor("F001", "invoice.png", "image/png", 800L, DIGEST_TWO);
        }
        throw new IllegalArgumentException("unexpected fileCode: " + command.fileCode());
    }

    private static FileParseProfileVersion profileVersion() {
        FileParseProfileDefinition definition = new FileParseProfileDefinition(
                1L,
                "demo-batch-document",
                "文件解析调试示例",
                3,
                DemoFileParseBusinessHandler.HANDLER_CODE,
                new FileParseProfileDefinition.InputPolicy(Set.of("application/pdf", "image/png"), 10_000_000L, 20, 50_000_000L),
                List.of(new FileParseProfileDefinition.StageDefinition(
                        FileParseStageCode.INPUT_VALIDATE,
                        "builtin.input-validate",
                        "1",
                        "local-only-v1",
                        100,
                        false,
                        Map.of()
                )),
                new tools.jackson.databind.json.JsonMapper().createObjectNode().put("type", "object"),
                new FileParseProfileDefinition.QualityPolicy(80),
                new FileParseProfileDefinition.ReviewPolicy(true),
                new FileParseProfileDefinition.RetentionPolicy(7)
        );
        return new FileParseProfileVersion(
                201L,
                101L,
                definition.appId(),
                definition.profileCode(),
                definition.versionNo(),
                definition.businessHandlerCode(),
                FileParseProfileVersion.Status.PUBLISHED,
                definition.inputPolicy(),
                definition.stages(),
                definition.outputSchema(),
                definition.qualityPolicy(),
                definition.reviewPolicy(),
                definition.retentionPolicy(),
                "a".repeat(64)
        );
    }

    private static SecurityContext securityContext() {
        return new SecurityContext(
                new TenantContext(7L, "tenant-7", "ORG", "Tenant 7", 0L),
                new AppContext(1L, "platform", "Platform Console", 0L),
                new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, 501L, "Admin", "INTERNAL"),
                Set.of("admin"),
                Set.of("file-parsing:request:debug"),
                List.of(),
                "trace-1"
        ).withSessionId(601L);
    }

    private static final class CapturingBusinessHandler implements FileParseBusinessHandler {

        private FileParseBusinessContext accessContext;
        private FileParseBusinessReference accessReference;
        private FileParseBusinessAction accessAction;

        @Override
        public String handlerCode() {
            return DemoFileParseBusinessHandler.HANDLER_CODE;
        }

        @Override
        public FileParseSubmissionAuthorization authorizeSubmission(
                FileParseBusinessContext context,
                FileParseBusinessReference reference,
                String fileCode
        ) {
            throw new UnsupportedOperationException("debug submission should use explicit source binding");
        }

        @Override
        public FileParseBusinessReadScope resolveReadScope(
                FileParseBusinessContext context,
                FileParseBusinessAction action,
                FileParseBusinessReadCriteria criteria
        ) {
            return FileParseBusinessReadScope.all();
        }

        @Override
        public void requireAccess(
                FileParseBusinessContext context,
                FileParseBusinessReference reference,
                FileParseBusinessAction action
        ) {
            accessContext = context;
            accessReference = reference;
            accessAction = action;
        }

        @Override
        public BusinessMatchResult match(
                FileParseBusinessContext context,
                FileParseBusinessReference reference,
                FileParseCandidateView candidate
        ) {
            return BusinessMatchResult.matched();
        }

        @Override
        public BusinessValidationResult validate(
                FileParseBusinessContext context,
                FileParseBusinessReference reference,
                FileParseCandidateView candidate
        ) {
            return BusinessValidationResult.valid();
        }

        @Override
        public BusinessAdoptionResult adopt(
                FileParseBusinessContext context,
                FileParseBusinessReference reference,
                FileParseReviewedCandidate candidate
        ) {
            return new BusinessAdoptionResult(DemoFileParseBusinessHandler.RESULT_TYPE, reference.bizId(), "demo:" + reference.bizId());
        }
    }
}
