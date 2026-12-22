package io.saasforge.fileparsing.core.toolflow.runtime;

public record FileParseFlowInputSnapshot(FileParseFlowRuntimeRecords.DefinitionReference definition, FileParseFlowRuntimeRecords.Payload input) {
    public FileParseFlowInputSnapshot { java.util.Objects.requireNonNull(definition); java.util.Objects.requireNonNull(input); }
    public String digest() { return io.saasforge.fileparsing.core.crypto.CanonicalJson.sha256Hex(input.json()); }
}
