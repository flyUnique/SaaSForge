package io.saasforge.fileparsing.adapter.file;

import io.saasforge.file.port.InternalArtifactBindingPolicy;

import java.util.Set;

public final class FileParsingInternalArtifactBindingPolicy implements InternalArtifactBindingPolicy {

    public static final String BIZ_TYPE = "FILE_PARSE_REQUEST";
    private static final Set<String> OUTPUT_ROLES = Set.of(
            "ARCHIVE_MEMBER",
            "PREPROCESS_PAGE",
            "NATIVE_TEXT",
            "OCR_RAW",
            "AI_RAW",
            "EXTRACTED_JSON",
            "EVIDENCE"
    );

    @Override
    public String bizType() {
        return BIZ_TYPE;
    }

    @Override
    public Set<String> creatableRoles() {
        return OUTPUT_ROLES;
    }

    @Override
    public Set<String> deletableRoles() {
        return OUTPUT_ROLES;
    }
}
