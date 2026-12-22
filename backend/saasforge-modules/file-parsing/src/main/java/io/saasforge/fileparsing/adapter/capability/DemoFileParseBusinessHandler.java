package io.saasforge.fileparsing.adapter.capability;

import io.saasforge.fileparsing.core.business.BusinessAdoptionResult;
import io.saasforge.fileparsing.core.business.BusinessMatchResult;
import io.saasforge.fileparsing.core.business.BusinessValidationResult;
import io.saasforge.fileparsing.core.business.FileParseBusinessAction;
import io.saasforge.fileparsing.core.business.FileParseBusinessContext;
import io.saasforge.fileparsing.core.business.FileParseBusinessHandler;
import io.saasforge.fileparsing.core.business.FileParseBusinessReadCriteria;
import io.saasforge.fileparsing.core.business.FileParseBusinessReadScope;
import io.saasforge.fileparsing.core.business.FileParseBusinessReference;
import io.saasforge.fileparsing.core.business.FileParseCandidateView;
import io.saasforge.fileparsing.core.business.FileParseReviewedCandidate;
import io.saasforge.fileparsing.core.business.FileParseSourceBinding;
import io.saasforge.fileparsing.core.business.FileParseSubmissionAuthorization;

import java.util.Objects;

public class DemoFileParseBusinessHandler implements FileParseBusinessHandler {

    public static final String HANDLER_CODE = "file-parsing.demo-batch-v1";
    public static final String BIZ_TYPE = "FILE_PARSE_DEMO_BATCH";
    public static final String BIZ_ROLE = "DEMO_INPUT";
    public static final String RESULT_TYPE = "FILE_PARSE_DEMO_RESULT";

    @Override
    public String handlerCode() {
        return HANDLER_CODE;
    }

    @Override
    public FileParseSubmissionAuthorization authorizeSubmission(
            FileParseBusinessContext context,
            FileParseBusinessReference reference,
            String fileCode
    ) {
        requireDemoReference(reference);
        return new FileParseSubmissionAuthorization(
                fileCode,
                reference,
                new FileParseSourceBinding(reference.bizType(), reference.bizId(), BIZ_ROLE)
        );
    }

    @Override
    public FileParseBusinessReadScope resolveReadScope(
            FileParseBusinessContext context,
            FileParseBusinessAction action,
            FileParseBusinessReadCriteria criteria
    ) {
        Objects.requireNonNull(context, "context must not be null");
        Objects.requireNonNull(action, "action must not be null");
        return FileParseBusinessReadScope.all();
    }

    @Override
    public void requireAccess(
            FileParseBusinessContext context,
            FileParseBusinessReference reference,
            FileParseBusinessAction action
    ) {
        Objects.requireNonNull(context, "context must not be null");
        Objects.requireNonNull(action, "action must not be null");
        requireDemoReference(reference);
    }

    @Override
    public BusinessMatchResult match(
            FileParseBusinessContext context,
            FileParseBusinessReference reference,
            FileParseCandidateView candidate
    ) {
        requireDemoReference(reference);
        Objects.requireNonNull(context, "context must not be null");
        Objects.requireNonNull(candidate, "candidate must not be null");
        return BusinessMatchResult.matched();
    }

    @Override
    public BusinessValidationResult validate(
            FileParseBusinessContext context,
            FileParseBusinessReference reference,
            FileParseCandidateView candidate
    ) {
        requireDemoReference(reference);
        Objects.requireNonNull(context, "context must not be null");
        Objects.requireNonNull(candidate, "candidate must not be null");
        return BusinessValidationResult.valid();
    }

    @Override
    public BusinessAdoptionResult adopt(
            FileParseBusinessContext context,
            FileParseBusinessReference reference,
            FileParseReviewedCandidate candidate
    ) {
        requireDemoReference(reference);
        Objects.requireNonNull(context, "context must not be null");
        Objects.requireNonNull(candidate, "candidate must not be null");
        return new BusinessAdoptionResult(RESULT_TYPE, reference.bizId(), "demo:" + reference.bizId());
    }

    private static void requireDemoReference(FileParseBusinessReference reference) {
        Objects.requireNonNull(reference, "reference must not be null");
        if (!BIZ_TYPE.equals(reference.bizType())) {
            throw new IllegalArgumentException("unsupported demo file parse bizType: " + reference.bizType());
        }
    }
}
