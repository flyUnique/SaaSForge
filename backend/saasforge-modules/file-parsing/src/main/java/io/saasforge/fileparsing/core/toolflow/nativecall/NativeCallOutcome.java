package io.saasforge.fileparsing.core.toolflow.nativecall;

import io.saasforge.fileparsing.core.toolflow.FileParseFlowContracts;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords.NativeReference;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolResult;
import tools.jackson.databind.JsonNode;
import java.util.Objects;

/** The owning capability confirms its effect independently of whether the Flow accepts a result. */
public sealed interface NativeCallOutcome {
    NativeReference reference();
    /** A current receipt may observe an original fact as REUSE; its actual native identity and value are immutable. */
    default NativeCallOutcome observeAs(NativeReference observation) {
        Objects.requireNonNull(observation);var original=reference();
        if(!original.kind().equals(observation.kind()) || !original.id().equals(observation.id()) || !original.slot().equals(observation.slot())
                || !original.targetBindingDigest().equals(observation.targetBindingDigest())
                || original.use()==io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords.NativeUse.REUSE
                    && observation.use()!=io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords.NativeUse.REUSE)
            throw new IllegalArgumentException("NATIVE_OBSERVATION_REFERENCE_DRIFT");
        return switch(this) {
            case KnownReturned returned -> new KnownReturned(observation,returned.value());
            case KnownFailure failed -> new KnownFailure(observation,failed.failure());
            case Unknown unknown -> new Unknown(observation,unknown.safeCode());
        };
    }
    record KnownReturned(NativeReference reference, JsonNode value) implements NativeCallOutcome {
        public KnownReturned { Objects.requireNonNull(reference); value = FileParseFlowContracts.json(value,20971520); }
        @Override public JsonNode value() { return value.deepCopy(); }
    }
    record KnownFailure(NativeReference reference, FileParseToolResult.Failure failure) implements NativeCallOutcome {
        public KnownFailure {
            Objects.requireNonNull(reference); Objects.requireNonNull(failure);
            if (failure.kind()!=FileParseToolResult.FailureKind.TEMPORARY && failure.kind()!=FileParseToolResult.FailureKind.HARD)
                throw new IllegalArgumentException("native failure requires a confirmed technical failure");
        }
    }
    record Unknown(NativeReference reference, String safeCode) implements NativeCallOutcome {
        public Unknown {
            Objects.requireNonNull(reference);
            if (safeCode == null || !safeCode.matches("[A-Z][A-Z0-9_]{0,127}")) throw new IllegalArgumentException("safe uncertainty code required");
        }
    }
}
