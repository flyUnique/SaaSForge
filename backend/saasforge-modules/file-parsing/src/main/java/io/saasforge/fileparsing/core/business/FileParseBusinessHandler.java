package io.saasforge.fileparsing.core.business;

public interface FileParseBusinessHandler extends FileParseCandidateBuilder {

    String handlerCode();

    /** Read-only quality decision. Adoption, notifications and business writes belong to the formal acceptance flow. */
    default io.saasforge.fileparsing.core.quality.FileParseQualityAssessment assessQuality(
            FileParseBusinessContext context, FileParseBusinessReference reference,
            io.saasforge.fileparsing.core.quality.FileParseQualityView view) {
        return io.saasforge.fileparsing.core.quality.FileParseQualityAssessment.accepted();
    }

    default FileParseSummaryProjection summaryProjection() {
        return FileParseSummaryProjection.empty();
    }

    default FileParseSafeSummaryContributor safeSummaryContributor() {
        return FileParseSafeSummaryContributor.empty();
    }

    /** Authorizes acquisition before any network I/O and chooses a trusted business binding for the imported File. */
    default FileParseSourceBinding authorizeSourceImport(FileParseBusinessContext context, FileParseBusinessReference reference) {
        requireAccess(context, reference, FileParseBusinessAction.OPERATE);
        return new FileParseSourceBinding(reference.bizType(), reference.bizId(), "FILE_PARSE_SOURCE");
    }

    FileParseSubmissionAuthorization authorizeSubmission(
            FileParseBusinessContext context,
            FileParseBusinessReference reference,
            String fileCode);

    FileParseBusinessReadScope resolveReadScope(
            FileParseBusinessContext context,
            FileParseBusinessAction action,
            FileParseBusinessReadCriteria criteria);

    void requireAccess(
            FileParseBusinessContext context,
            FileParseBusinessReference reference,
            FileParseBusinessAction action);

    default void validateCheckpoint(FileParseBusinessContext context, FileParseBusinessReference reference,
                                    java.util.Map<String, Object> summary, java.util.List<String> acknowledgements) {
    }

    BusinessMatchResult match(
            FileParseBusinessContext context,
            FileParseBusinessReference reference,
            FileParseCandidateView candidate);

    BusinessValidationResult validate(
            FileParseBusinessContext context,
            FileParseBusinessReference reference,
            FileParseCandidateView candidate);

    BusinessAdoptionResult adopt(
            FileParseBusinessContext context,
            FileParseBusinessReference reference,
            FileParseReviewedCandidate candidate);
}
