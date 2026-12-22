package io.saasforge.fileparsing.adapter.toolflow.remote;

import io.saasforge.common.json.JsonContractSupport;
import io.saasforge.fileparsing.application.toolflow.runtime.FileParseRemoteToolCompletionService;
import io.saasforge.fileparsing.core.crypto.CanonicalJson;
import io.saasforge.fileparsing.core.toolflow.nativecall.NativeCallOutcome;
import io.saasforge.fileparsing.core.toolflow.remote.VerifiedRemoteExecution;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords.NativeReference;
import io.saasforge.fileparsing.port.toolflow.FileParseRemoteToolSourcePort;
import java.util.Optional;

/** Preserve the original authenticated completion; only the Flow observation's DISPATCH/REUSE use may differ. */
public final class FileParseRemoteToolOutcomes {
    private FileParseRemoteToolOutcomes() {
    }

    public static NativeCallOutcome accept(FileParseRemoteToolSourcePort.Stored source,
            VerifiedRemoteExecution.Producer producer, NativeReference observation) {
        var original = source.invocation().nativeReference();
        if (!original.kind().equals(observation.kind()) || !original.id().equals(observation.id())
                || !original.slot().equals(observation.slot()) || !original.targetBindingDigest().equals(observation.targetBindingDigest())) {
            throw new IllegalArgumentException("REMOTE_TOOL_NATIVE_SOURCE_DRIFT");
        }
        NativeCallOutcome outcome = source.outcome();
        if (!(outcome instanceof NativeCallOutcome.Unknown)) {
            var locator = new VerifiedRemoteExecution(producer, source.invocation().owner().scope(), original.id(),
                    CanonicalJson.sha256Hex(JsonContractSupport.strictMapper().valueToTree(source.completion())));
            outcome = new FileParseRemoteToolCompletionService(ignored -> Optional.of(source)).accept(locator, source.completion());
        }
        return outcome.observeAs(observation);
    }
}
