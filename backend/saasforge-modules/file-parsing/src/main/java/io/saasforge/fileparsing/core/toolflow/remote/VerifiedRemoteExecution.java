package io.saasforge.fileparsing.core.toolflow.remote;

import io.saasforge.fileparsing.core.toolflow.FileParseFlowContracts;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowScope;
import java.util.Objects;

/** Locator emitted by the authenticated native result chain. This value alone grants no outcome or node authority. */
public record VerifiedRemoteExecution(Producer producer,FileParseFlowScope scope,Long nativeId,String completionDigest) {
    public enum Producer {
        MANAGED_FUNCTION("MANAGED_FUNCTION_INVOCATION"),SANDBOX("SANDBOX_EXECUTION");
        private final String nativeKind;
        Producer(String nativeKind){this.nativeKind=nativeKind;}
        public String nativeKind(){return nativeKind;}
    }
    public VerifiedRemoteExecution {
        Objects.requireNonNull(producer);Objects.requireNonNull(scope);nativeId=FileParseFlowContracts.positiveId(nativeId);
        completionDigest=FileParseFlowContracts.digest(completionDigest);
    }
}
