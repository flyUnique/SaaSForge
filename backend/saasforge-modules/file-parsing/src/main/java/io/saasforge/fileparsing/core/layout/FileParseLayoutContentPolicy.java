package io.saasforge.fileparsing.core.layout;

import io.saasforge.fileparsing.core.quality.FileParseContentFailureReason;
import io.saasforge.fileparsing.core.quality.FileParseContentProblem;
import io.saasforge.ocr.domain.OcrProviderResult;
import tools.jackson.databind.ObjectMapper;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** Pure closed classification shared by normal execution and debug evaluation. No execution proof is manufactured. */
public final class FileParseLayoutContentPolicy {
    private static final Map<String, FileParseContentFailureReason> REASONS = Map.of(
            "REQUIRED_FIELD_MISSING", FileParseContentFailureReason.FIELD_MISSING,
            "MISSING_TABLE_HEADER", FileParseContentFailureReason.FIELD_MISSING,
            "REQUIRED_TABLE_CELL_MISSING", FileParseContentFailureReason.FIELD_MISSING,
            "AMBIGUOUS_ANCHOR", FileParseContentFailureReason.AMBIGUOUS_LAYOUT,
            "AMBIGUOUS_TABLE_HEADER", FileParseContentFailureReason.AMBIGUOUS_LAYOUT,
            "AMBIGUOUS_SCOPE_ANCHOR", FileParseContentFailureReason.AMBIGUOUS_LAYOUT);

    private FileParseLayoutContentPolicy() { }
    public static LayoutFieldExtractionEngine.Issue primaryIssue(List<LayoutFieldExtractionEngine.Issue> issues) {
        var blocking = issues.stream().filter(LayoutFieldExtractionEngine.Issue::blocking).toList();
        return blocking.stream().filter(issue -> !REASONS.containsKey(issue.code())).findFirst().orElseGet(blocking::getFirst);
    }
    public static Optional<List<FileParseContentProblem>> classify(OcrProviderResult result,
            List<LayoutFieldExtractionEngine.Issue> issues, ObjectMapper mapper) {
        var problems = new ArrayList<FileParseContentProblem>();
        for (var issue : issues) {
            if (!issue.blocking()) continue;
            var reason = REASONS.get(issue.code());
            if (reason == null) return Optional.empty();
            problems.add(new FileParseContentProblem(reason, issue.code(), issue.target()));
        }
        if (problems.isEmpty()) return Optional.empty();
        try {requireVerifiedSource(result,mapper);}
        catch(RuntimeException invalidSource) {return Optional.empty();}
        return Optional.of(List.copyOf(problems));
    }
    /** Checks every actual native block before a content reason may authorize a fallback. */
    public static void requireVerifiedSource(OcrProviderResult result,ObjectMapper mapper) {
        if(result.layout()==null || result.nativeEvidence()==null)throw new IllegalArgumentException("FILE_PARSE_LAYOUT_NATIVE_EVIDENCE_UNAVAILABLE");
        var raw=mapper.readTree(result.nativeEvidence().payload());
        io.saasforge.fileparsing.core.quality.QualityJsonBounds.requireBounded(raw,64,200000,20*1024*1024);
        for(var page:result.layout().pages())for(var block:page.blocks()) {
            if(OcrLayoutBounds.from(page,block.region()).isEmpty() || raw.at(block.providerPath()).isMissingNode())
                throw new IllegalArgumentException("FILE_PARSE_LAYOUT_SOURCE_UNVERIFIED");
        }
    }

}
