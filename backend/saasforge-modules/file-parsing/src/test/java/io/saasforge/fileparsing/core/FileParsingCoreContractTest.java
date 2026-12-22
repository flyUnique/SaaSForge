package io.saasforge.fileparsing.core;

import io.saasforge.fileparsing.core.business.BusinessAdoptionResult;
import io.saasforge.fileparsing.core.business.BusinessMatchResult;
import io.saasforge.fileparsing.core.business.BusinessValidationResult;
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
import io.saasforge.fileparsing.core.request.FileParseRequest;
import io.saasforge.fileparsing.core.request.FileParseRequestStatus;
import io.saasforge.fileparsing.core.stage.FileParseExecutionTarget;
import io.saasforge.fileparsing.core.stage.FileParseInputAdapterRegistry;
import io.saasforge.fileparsing.core.stage.FileParseProcessorContext;
import io.saasforge.fileparsing.core.stage.FileParseProcessorDescriptor;
import io.saasforge.fileparsing.core.stage.FileParseProcessorRegistry;
import io.saasforge.fileparsing.core.stage.FileParseProcessorResult;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.stage.FileParseStageOutcome;
import io.saasforge.fileparsing.core.stage.FileParseExecutionPolicyRegistry;
import io.saasforge.fileparsing.port.FileParseExecutionPolicy;
import io.saasforge.fileparsing.port.FileParseInputAdapter;
import io.saasforge.fileparsing.port.FileParseStageProcessor;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class FileParsingCoreContractTest {

    @Test
    void requestOnlyAllowsCandidateReviewAndPreCandidateCancelTransitions() {
        FileParseRequest accepted = FileParseRequest.created(1001L);
        accepted.markCandidateReady();
        accepted.accept();
        assertThat(accepted.status()).isEqualTo(FileParseRequestStatus.ACCEPTED);
        assertThat(accepted.versionNo()).isEqualTo(2);

        FileParseRequest rejected = FileParseRequest.created(1002L);
        rejected.markCandidateReady();
        rejected.reject();
        assertThat(rejected.status()).isEqualTo(FileParseRequestStatus.REJECTED);

        FileParseRequest cancelled = FileParseRequest.created(1003L);
        cancelled.cancel();
        assertThat(cancelled.status()).isEqualTo(FileParseRequestStatus.CANCELLED);
    }

    @Test
    void rejectsInvalidAndTerminalRequestTransitions() {
        assertThatThrownBy(() -> FileParseRequest.created(2001L).accept())
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("CANDIDATE_READY");
        assertThatThrownBy(() -> FileParseRequest.created(2002L).reject())
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("CANDIDATE_READY");

        FileParseRequest candidate = FileParseRequest.created(2003L);
        candidate.markCandidateReady();
        candidate.cancel();
        assertThat(candidate.status()).isEqualTo(FileParseRequestStatus.CANCELLED);
        assertThatThrownBy(candidate::reject)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("terminal");
        assertThatThrownBy(candidate::markCandidateReady)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("terminal");
    }

    @Test
    void canonicalStageDependencyOrderIsCompleteAndImmutable() {
        assertThat(FileParseStageCode.orderedStages()).containsExactly(
                FileParseStageCode.INPUT_VALIDATE,
                FileParseStageCode.PREPROCESS,
                FileParseStageCode.INITIALIZE,
                FileParseStageCode.PREPARSE,
                FileParseStageCode.ROUTE,
                FileParseStageCode.EXTRACT,
                FileParseStageCode.CLEAN,
                FileParseStageCode.NORMALIZE,
                FileParseStageCode.MAP,
                FileParseStageCode.AGGREGATE,
                FileParseStageCode.BUSINESS_MATCH,
                FileParseStageCode.BUSINESS_VALIDATE,
                FileParseStageCode.BUILD_CANDIDATE
        );

        assertThatThrownBy(() -> FileParseStageCode.orderedStages().add(FileParseStageCode.EXTRACT))
                .isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    void businessActionContainsOnlyReadSensitiveReviewAndOperateActions() {
        assertThat(FileParseBusinessAction.values())
                .containsExactly(
                        FileParseBusinessAction.READ,
                        FileParseBusinessAction.READ_SENSITIVE,
                        FileParseBusinessAction.REVIEW,
                        FileParseBusinessAction.OPERATE
                );
    }

    @Test
    void handlerRegistryRejectsDuplicateCodesAndResolvesRegisteredHandler() {
        FileParseBusinessHandler handler = handler("kyc-document");

        FileParseBusinessHandlerRegistry registry = new FileParseBusinessHandlerRegistry(List.of(handler));

        assertThat(registry.require("kyc-document")).isSameAs(handler);
        assertThatThrownBy(() -> new FileParseBusinessHandlerRegistry(List.of(handler, handler("kyc-document"))))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("duplicate business handler");
    }

    @Test
    void processorRegistryRejectsDuplicateCodeVersionAndRequiresSandboxExecutorForSandboxTarget() {
        FileParseStageProcessor sandboxProcessor = processor(
                "extractor",
                "v1",
                FileParseStageCode.EXTRACT,
                Set.of(FileParseExecutionTarget.SANDBOX)
        );
        FileParseProcessorRegistry withoutSandbox = new FileParseProcessorRegistry(List.of(sandboxProcessor), Optional.empty());

        assertThat(withoutSandbox.resolve("extractor", "v1", FileParseExecutionTarget.SANDBOX)).isEmpty();

        FileParseProcessorRegistry withSandbox = new FileParseProcessorRegistry(
                List.of(sandboxProcessor),
                Optional.of(invocation -> FileParseProcessorResult.success(Map.of("ok", true)))
        );
        assertThat(withSandbox.resolve("extractor", "v1", FileParseExecutionTarget.SANDBOX))
                .containsSame(sandboxProcessor);
        assertThatThrownBy(() -> new FileParseProcessorRegistry(
                List.of(sandboxProcessor, processor("extractor", "v1", FileParseStageCode.EXTRACT, Set.of(FileParseExecutionTarget.IN_PROCESS))),
                Optional.empty()
        ))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("duplicate stage processor");
    }

    @Test
    void processorRegistryRequiresDeclaredProcessorDescriptor() {
        FileParseStageProcessor processor = new FileParseStageProcessor() {
            @Override
            public FileParseProcessorDescriptor descriptor() {
                return null;
            }

            @Override
            public long maximumInputBytes() {
                return 1024;
            }

            @Override
            public long maximumOutputBytes() {
                return 1024;
            }

            @Override
            public FileParseProcessorResult execute(FileParseProcessorContext context) {
                return FileParseProcessorResult.success(Map.of());
            }
        };

        assertThatThrownBy(() -> new FileParseProcessorRegistry(List.of(processor), Optional.empty()))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("processor descriptor");
    }

    @Test
    void policyRegistryRejectsDuplicateCodes() {
        FileParseExecutionPolicy policy = policy("local-only-v1");

        FileParseExecutionPolicyRegistry registry = new FileParseExecutionPolicyRegistry(List.of(policy));

        assertThat(registry.require("local-only-v1")).isSameAs(policy);
        assertThatThrownBy(() -> new FileParseExecutionPolicyRegistry(List.of(policy, policy("local-only-v1"))))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("duplicate execution policy");
    }

    @Test
    void inputAdapterRegistryRejectsDuplicateMimeTypes() {
        FileParseInputAdapter pngAdapter = inputAdapter("image-adapter", Set.of("image/png", "image/jpeg"));

        FileParseInputAdapterRegistry registry = new FileParseInputAdapterRegistry(List.of(pngAdapter));

        assertThat(registry.require("IMAGE/PNG")).isSameAs(pngAdapter);
        assertThatThrownBy(() -> new FileParseInputAdapterRegistry(List.of(
                pngAdapter,
                inputAdapter("other-image-adapter", Set.of("image/png"))
        )))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("duplicate input adapter MIME");
    }

    private static FileParseBusinessHandler handler(String code) {
        return new FileParseBusinessHandler() {
            @Override
            public String handlerCode() {
                return code;
            }

            @Override
            public FileParseSubmissionAuthorization authorizeSubmission(
                    FileParseBusinessContext context,
                    FileParseBusinessReference reference,
                    String fileCode
            ) {
                return new FileParseSubmissionAuthorization(
                        fileCode,
                        reference,
                        new FileParseSourceBinding("DOCUMENT_CASE", reference.bizId(), "IDENTITY_DOCUMENT")
                );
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
                return new BusinessAdoptionResult("document_case", reference.bizId(), "DOC-001");
            }
        };
    }

    private static FileParseStageProcessor processor(
            String code,
            String version,
            FileParseStageCode stage,
            Set<FileParseExecutionTarget> targets
    ) {
        return new FileParseStageProcessor() {
            @Override
            public FileParseProcessorDescriptor descriptor() {
                return FileParseProcessorDescriptor.builder(code, version, stage)
                        .supportedTargets(targets)
                        .build();
            }

            @Override
            public String processorCode() {
                return code;
            }

            @Override
            public String processorVersion() {
                return version;
            }

            @Override
            public FileParseStageCode stageCode() {
                return stage;
            }

            @Override
            public Set<FileParseExecutionTarget> allowedTargets() {
                return targets;
            }

            @Override
            public boolean skippable() {
                return false;
            }

            @Override
            public long maximumInputBytes() {
                return 1024;
            }

            @Override
            public long maximumOutputBytes() {
                return 1024;
            }

            @Override
            public FileParseProcessorResult execute(FileParseProcessorContext context) {
                return new FileParseProcessorResult(FileParseStageOutcome.SUCCEEDED, Map.of("processor", code), List.of());
            }
        };
    }

    private static FileParseExecutionPolicy policy(String code) {
        return new FileParseExecutionPolicy() {
            @Override
            public Set<FileParseExecutionTarget> targetsForDefinition(
                    io.saasforge.fileparsing.core.stage.FileParseDefinitionRoutingContext definition
            ) {
                return Set.of(FileParseExecutionTarget.IN_PROCESS);
            }

            @Override
            public String policyCode() {
                return code;
            }

            @Override
            public io.saasforge.fileparsing.core.stage.FileParseExecutionPlan resolve(FileParseProcessorContext context) {
                return new io.saasforge.fileparsing.core.stage.FileParseExecutionPlan(
                        code,
                        FileParseExecutionTarget.IN_PROCESS,
                        Map.of()
                );
            }
        };
    }

    private static FileParseInputAdapter inputAdapter(String code, Set<String> contentTypes) {
        return new FileParseInputAdapter() {
            @Override
            public String adapterCode() {
                return code;
            }

            @Override
            public Set<String> supportedContentTypes() {
                return contentTypes;
            }

            @Override
            public io.saasforge.fileparsing.core.stage.FileParseInputInspection inspect(
                    String contentType,
                    byte[] header
            ) {
                return new io.saasforge.fileparsing.core.stage.FileParseInputInspection(
                        contentType.toLowerCase(),
                        1,
                        100,
                        true
                );
            }
        };
    }
}
