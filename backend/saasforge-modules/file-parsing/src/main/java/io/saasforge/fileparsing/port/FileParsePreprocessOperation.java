package io.saasforge.fileparsing.port;

import io.saasforge.fileparsing.core.preprocess.FileParseAffineGeometry;
import io.saasforge.fileparsing.core.preprocess.FileParsePreprocessIdentity;
import java.util.Map;

/** Server registered, exact implementation; parameters never contain executable commands or addresses. */
public interface FileParsePreprocessOperation {
    FileParsePreprocessIdentity identity();
    default void requireAvailable() { }
    Output execute(Input input, Map<String, Object> parameters);
    /** Called only after durable CPU admission, on the existing child execution lane. */
    default Output executeAdmitted(Input input, Map<String, Object> parameters) { return execute(input,parameters); }
    record Input(byte[] bytes, String contentType, Integer pageIndex) {
        public Input { bytes = bytes.clone(); }
        @Override public byte[] bytes() { return bytes.clone(); }
    }
    record Output(byte[] bytes, String contentType, FileParseAffineGeometry geometry, Map<String, Object> metadata) {
        public Output { bytes = bytes.clone(); metadata = Map.copyOf(metadata); }
        @Override public byte[] bytes() { return bytes.clone(); }
    }
}
