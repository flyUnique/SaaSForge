package io.saasforge.fileparsing.adapter.capability;

import io.saasforge.fileparsing.core.business.BusinessAdoptionResult;
import io.saasforge.fileparsing.core.business.BusinessMatchResult;
import io.saasforge.fileparsing.core.business.BusinessValidationResult;
import io.saasforge.fileparsing.core.business.FileParseBusinessAction;
import io.saasforge.fileparsing.core.business.FileParseBusinessContext;
import io.saasforge.fileparsing.core.business.FileParseBusinessReadCriteria;
import io.saasforge.fileparsing.core.business.FileParseBusinessReadScope;
import io.saasforge.fileparsing.core.business.FileParseBusinessReference;
import io.saasforge.fileparsing.core.business.FileParseCandidateIdentity;
import io.saasforge.fileparsing.core.business.FileParseCandidateView;
import io.saasforge.fileparsing.core.business.FileParseReviewedCandidate;
import io.saasforge.fileparsing.core.business.FileParseSubmissionAuthorization;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class DemoFileParseBusinessHandlerTest {

    private final DemoFileParseBusinessHandler handler = new DemoFileParseBusinessHandler();
    private final FileParseBusinessContext context = new FileParseBusinessContext(1L, 7L, 501L, "session-1", "trace-1");
    private final FileParseBusinessReference reference = new FileParseBusinessReference(
            DemoFileParseBusinessHandler.BIZ_TYPE,
            "debug-batch-1"
    );

    @Test
    void authorizesDemoBatchSubmissionAndBindsFileToDemoInputRole() {
        FileParseSubmissionAuthorization authorization = handler.authorizeSubmission(context, reference, "file-001");

        assertThat(handler.handlerCode()).isEqualTo(DemoFileParseBusinessHandler.HANDLER_CODE);
        assertThat(authorization.fileCode()).isEqualTo("file-001");
        assertThat(authorization.businessReference()).isEqualTo(reference);
        assertThat(authorization.sourceBinding().bizType()).isEqualTo(DemoFileParseBusinessHandler.BIZ_TYPE);
        assertThat(authorization.sourceBinding().bizId()).isEqualTo("debug-batch-1");
        assertThat(authorization.sourceBinding().bizRole()).isEqualTo(DemoFileParseBusinessHandler.BIZ_ROLE);
    }

    @Test
    void exposesGlobalReadScopeForDemoRequestsOnly() {
        FileParseBusinessReadScope scope = handler.resolveReadScope(
                context,
                FileParseBusinessAction.READ,
                new FileParseBusinessReadCriteria("demo-batch-document", null)
        );

        assertThat(scope.global()).isTrue();
        assertThat(scope.allowedBizIds()).isEmpty();
        handler.requireAccess(context, reference, FileParseBusinessAction.REVIEW);
        assertThatThrownBy(() -> handler.requireAccess(
                context,
                new FileParseBusinessReference("INVOICE", "invoice-1"),
                FileParseBusinessAction.REVIEW
        ))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("unsupported demo file parse bizType");
    }

    @Test
    void passesMatchAndValidationWithoutEmbeddingConcreteBusinessRules() {
        FileParseCandidateView candidate = new FileParseCandidateView(
                identity(),
                Map.of("groups", List.of(Map.of("groupCode", "group-1"))),
                List.of(),
                90
        );

        BusinessMatchResult matchResult = handler.match(context, reference, candidate);
        BusinessValidationResult validationResult = handler.validate(context, reference, candidate);

        assertThat(matchResult.businessMatched()).isTrue();
        assertThat(matchResult.issues()).isEmpty();
        assertThat(validationResult.validationPassed()).isTrue();
        assertThat(validationResult.issues()).isEmpty();
    }

    @Test
    void adoptsReviewedCandidateAsDemoResultReference() {
        BusinessAdoptionResult result = handler.adopt(
                context,
                reference,
                new FileParseReviewedCandidate(identity(), Map.of("ok", true), List.of("$.ok"))
        );

        assertThat(result.resultType()).isEqualTo(DemoFileParseBusinessHandler.RESULT_TYPE);
        assertThat(result.resultId()).isEqualTo("debug-batch-1");
        assertThat(result.resultCode()).isEqualTo("demo:debug-batch-1");
    }

    @Test
    void rejectsNonDemoBusinessReferenceAtSubmissionBoundary() {
        assertThatThrownBy(() -> handler.authorizeSubmission(
                context,
                new FileParseBusinessReference("BANK_STATEMENT", "statement-1"),
                "file-001"
        ))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("unsupported demo file parse bizType");
    }

    private static FileParseCandidateIdentity identity() {
        return new FileParseCandidateIdentity(
                7L, 1L, 301L, 901L, null, 201L,
                DemoFileParseBusinessHandler.BIZ_TYPE, "debug-batch-1", "file-001",
                List.of(), List.of()
        );
    }
}
