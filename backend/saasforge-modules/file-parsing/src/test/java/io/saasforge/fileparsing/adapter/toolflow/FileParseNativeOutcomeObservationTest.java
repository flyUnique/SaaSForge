package io.saasforge.fileparsing.adapter.toolflow;

import io.saasforge.common.json.JsonContractSupport;
import io.saasforge.fileparsing.core.toolflow.nativecall.NativeCallOutcome;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords.NativeReference;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords.NativeUse;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolResult;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class FileParseNativeOutcomeObservationTest {
    private static final String HASH="a".repeat(64);
    private static NativeReference ref(long id,NativeUse use) {return new NativeReference("MANAGED_FUNCTION_INVOCATION",id,use,"call:1",HASH);}
    @Test void aReuseObservationPreservesTheOriginalKnownOrUnknownFactAndCannotReplaceItsNativeIdentity() {
        for(NativeCallOutcome original:List.of(
                new NativeCallOutcome.KnownReturned(ref(100,NativeUse.DISPATCH),JsonContractSupport.strictMapper().readTree("{\"original\":true}")),
                new NativeCallOutcome.KnownFailure(ref(100,NativeUse.DISPATCH),new FileParseToolResult.Failure(FileParseToolResult.FailureKind.TEMPORARY,"KNOWN_RETRY",Set.of(),List.of())),
                new NativeCallOutcome.Unknown(ref(100,NativeUse.DISPATCH),"NATIVE_UNKNOWN"))) {
            var reused=original.observeAs(ref(100,NativeUse.REUSE));
            assertThat(reused.reference()).isEqualTo(ref(100,NativeUse.REUSE));
            assertThat(reused.getClass()).isEqualTo(original.getClass());
            assertThatThrownBy(()->original.observeAs(ref(101,NativeUse.REUSE))).isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(()->reused.observeAs(ref(100,NativeUse.DISPATCH))).isInstanceOf(IllegalArgumentException.class);
            if(original instanceof NativeCallOutcome.KnownReturned returned)assertThat(((NativeCallOutcome.KnownReturned)reused).value()).isEqualTo(returned.value());
            if(original instanceof NativeCallOutcome.KnownFailure failed)assertThat(((NativeCallOutcome.KnownFailure)reused).failure()).isEqualTo(failed.failure());
            if(original instanceof NativeCallOutcome.Unknown unknown)assertThat(((NativeCallOutcome.Unknown)reused).safeCode()).isEqualTo(unknown.safeCode());
        }
    }
}
