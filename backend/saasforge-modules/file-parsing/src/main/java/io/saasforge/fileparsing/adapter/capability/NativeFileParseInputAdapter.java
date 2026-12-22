package io.saasforge.fileparsing.adapter.capability;

import io.saasforge.fileparsing.core.stage.FileParseInputInspection;
import io.saasforge.fileparsing.port.FileParseInputAdapter;
import java.util.Set;

public final class NativeFileParseInputAdapter implements FileParseInputAdapter {
    @Override public String adapterCode() { return "builtin.native-input"; }
    @Override public Set<String> supportedContentTypes() { return FileParseNativeContent.CONTENT_TYPES; }
    @Override public FileParseInputInspection inspect(String contentType, byte[] header) {
        String type = FileParseNativeContent.canonicalType(contentType);
        if (!supportedContentTypes().contains(type)) throw new IllegalArgumentException("unsupported native content type");
        // Header reads can stop mid-codepoint; full strict validation occurs during preprocessing.
        if (header == null || header.length > FileParseNativeContent.MAX_BYTES) throw new IllegalArgumentException("native header exceeds limits");
        for (byte value : header) if (value == 0) throw new IllegalArgumentException("native input contains binary null characters");
        return new FileParseInputInspection(type, 1, 0, true);
    }
}
