package io.saasforge.fileparsing.adapter.preprocess;

import io.saasforge.fileparsing.adapter.capability.FileParseZipInspector;
import io.saasforge.fileparsing.port.FileParseArchiveInspector;
import io.saasforge.fileparsing.port.FileParsePreprocessOperation;
import io.saasforge.fileparsing.core.preprocess.FileParsePreprocessIdentity;
import io.saasforge.fileparsing.core.transform.FileParseImplementationDigests;
import java.util.Map;
import java.util.Set;

public final class ZipMemberPreprocessOperation implements FileParsePreprocessOperation {
    private final FileParseZipInspector inspector;
    public ZipMemberPreprocessOperation(FileParseZipInspector inspector) { this.inspector = inspector; }
    public static FileParsePreprocessIdentity descriptor() { return new FileParsePreprocessIdentity("local.zip-member", "1",
            FileParseImplementationDigests.of(ZipMemberPreprocessOperation.class, FileParseZipInspector.class, PreprocessParameters.class,FileParseArchivePolicies.class)); }
    @Override public FileParsePreprocessIdentity identity() { return descriptor(); }
    @Override public Output execute(Input input, Map<String, Object> parameters) {
        if(!Set.of("application/zip","application/octet-stream").contains(input.contentType()) || input.bytes().length>67108864)
            throw new io.saasforge.fileparsing.core.preprocess.FileParsePreprocessFailure(
                    io.saasforge.fileparsing.core.preprocess.FileParsePreprocessFailure.Kind.SOURCE,"FILE_PARSE_ARCHIVE_INPUT_INVALID",null);
        PreprocessParameters.keys(parameters, "memberOrder", "maxMembers", "maxMemberBytes", "maxTotalBytes", "maxDepth", "allowedContentTypes");
        var policy = new FileParseArchiveInspector.Policy((int) PreprocessParameters.number(parameters, "maxMembers", 200, 10000),
                PreprocessParameters.number(parameters, "maxMemberBytes", 67108864, 67108864),
                PreprocessParameters.number(parameters, "maxTotalBytes", 268435456, 536870912),
                ((Number) parameters.getOrDefault("maxDepth", 0)).intValue(),
                FileParseArchivePolicies.allowedTypes(parameters.get("allowedContentTypes"),Set.of("application/pdf", "image/jpeg", "image/png", "image/webp", "text/plain", "application/json", "text/csv")));
        int order = ((Number) parameters.get("memberOrder")).intValue();
        var member = inspector.inspect(input.bytes(), policy).members().stream().filter(value -> value.memberOrder() == order).findFirst().orElseThrow();
        return new Output(member.bytes(), member.contentType(), null, Map.of("memberPath", member.safePath(), "safeFilename", member.safeFilename(), "memberOrder", order));
    }
}
