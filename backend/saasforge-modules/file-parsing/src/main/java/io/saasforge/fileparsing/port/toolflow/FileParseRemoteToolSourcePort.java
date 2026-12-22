package io.saasforge.fileparsing.port.toolflow;

import io.saasforge.common.json.JsonContractSupport;
import io.saasforge.fileparsing.core.crypto.CanonicalJson;
import io.saasforge.fileparsing.core.stage.FileParseOutputUpload;
import io.saasforge.fileparsing.core.toolflow.nativecall.NativeCallOutcome;
import io.saasforge.fileparsing.core.toolflow.nativecall.NativeCallPlan;
import io.saasforge.fileparsing.core.toolflow.remote.FileParseToolCompletion;
import io.saasforge.fileparsing.core.toolflow.remote.FileParseToolInvocation;
import io.saasforge.fileparsing.core.toolflow.remote.VerifiedRemoteExecution;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/** Reads actual protected Managed Function/Sandbox records. An echo, Java type, or current Job state is not a native source. */
@FunctionalInterface
public interface FileParseRemoteToolSourcePort {
    Optional<Stored> find(VerifiedRemoteExecution execution);
    interface ProducerSource extends FileParseRemoteToolSourcePort {
        VerifiedRemoteExecution.Producer producer();
    }
    /** Persistable reservation metadata; transient upload URLs and credential headers belong only to dispatch. */
    record Reservation(String slotCode,String fileCode,String artifactRole,List<String> allowedContentTypes,long maximumBytes,boolean required) {
        public Reservation {
            slotCode=io.saasforge.fileparsing.core.toolflow.FileParseFlowContracts.id(slotCode);
            fileCode=io.saasforge.fileparsing.core.toolflow.FileParseFlowContracts.text(fileCode,"reserved file");
            artifactRole=io.saasforge.fileparsing.core.toolflow.FileParseFlowContracts.text(artifactRole,"reserved role");
            allowedContentTypes=List.copyOf(allowedContentTypes);
            if(maximumBytes<1 || allowedContentTypes.isEmpty())throw new IllegalArgumentException("invalid native output reservation");
        }
        public static Reservation of(FileParseOutputUpload value) {
            return new Reservation(value.slotCode(),value.fileCode(),value.artifactRole(),value.allowedContentTypes(),value.maximumBytes(),value.required());
        }
    }
    record Stored(FileParseToolInvocation.Identity invocation,NativeCallPlan nativePlan,List<Reservation> reservations,
            NativeCallOutcome outcome,FileParseToolCompletion completion) {
        public Stored {
            Objects.requireNonNull(invocation);Objects.requireNonNull(nativePlan);Objects.requireNonNull(outcome);reservations=List.copyOf(reservations);
            var reference=invocation.nativeReference();
            if(!reference.equals(outcome.reference()) || !nativePlan.nativeKind().equals(reference.kind()) || !nativePlan.slot().equals(reference.slot())
                    || !nativePlan.inputDigest().equals(invocation.inputDigest()) || !nativePlan.targetBindingDigest().equals(reference.targetBindingDigest())
                    || !nativePlan.deadline().equals(invocation.deadline()))throw new IllegalArgumentException("REMOTE_TOOL_STORED_SOURCE_DRIFT");
            if(!(outcome instanceof NativeCallOutcome.Unknown)) {
                if(completion==null || !invocation.equals(completion.identity()))throw new IllegalArgumentException("REMOTE_TOOL_STORED_SOURCE_DRIFT");
                if(outcome instanceof NativeCallOutcome.KnownReturned returned && !CanonicalJson.sha256Hex(returned.value())
                        .equals(CanonicalJson.sha256Hex(JsonContractSupport.strictMapper().valueToTree(completion))))
                    throw new IllegalArgumentException("REMOTE_TOOL_STORED_RESULT_DRIFT");
                if(outcome instanceof NativeCallOutcome.KnownFailure failed && (completion.result().failure()==null
                        || completion.result().failure().kind()!=failed.failure().kind() || !completion.result().failure().code().equals(failed.failure().code())))
                    throw new IllegalArgumentException("REMOTE_TOOL_STORED_RESULT_DRIFT");
            }
        }
    }
}
