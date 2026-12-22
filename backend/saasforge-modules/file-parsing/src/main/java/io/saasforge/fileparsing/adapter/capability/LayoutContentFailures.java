package io.saasforge.fileparsing.adapter.capability;

import io.saasforge.fileparsing.core.layout.FileParseLayoutContentPolicy;
import io.saasforge.fileparsing.core.layout.LayoutFieldExtractionEngine;
import io.saasforge.fileparsing.core.quality.FileParseContentFailureException;
import tools.jackson.databind.ObjectMapper;
import java.util.List;
import java.util.Optional;

/** Production adds actual durable artifact identities to the shared pure classification. */
final class LayoutContentFailures {
    private LayoutContentFailures() { }
    static LayoutFieldExtractionEngine.Issue primaryIssue(List<LayoutFieldExtractionEngine.Issue> issues) {
        return FileParseLayoutContentPolicy.primaryIssue(issues);
    }
    static Optional<FileParseContentFailureException> classify(DocumentOcrExtractProcessor.OcrPageResult page,
            List<LayoutFieldExtractionEngine.Issue> issues, String code, ObjectMapper mapper) {
        return FileParseLayoutContentPolicy.classify(page.result(),issues,mapper).map(problems ->
                new FileParseContentFailureException(code,problems,List.of(page.sourceArtifact().artifactId()),List.of(page.rawArtifact().artifactId())));
    }
}
