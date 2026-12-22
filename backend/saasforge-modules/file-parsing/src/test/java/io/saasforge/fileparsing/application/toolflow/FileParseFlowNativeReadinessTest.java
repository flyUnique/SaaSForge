package io.saasforge.fileparsing.application.toolflow;

import io.saasforge.fileparsing.application.toolflow.runtime.FileParseFlowNativeReadinessService;
import io.saasforge.fileparsing.core.toolflow.nativecall.NativeCallOutcome;
import io.saasforge.fileparsing.core.toolflow.nativecall.NativeCallPlan;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowScope;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowRecoveryRepository;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class FileParseFlowNativeReadinessTest {
    @Test void confirmingTheFirstPageMustNotSkipAnUnknownCallInTheShrinkingNextPage() {
        var scope=new FileParseFlowScope(7L,10L);var remaining=new ArrayList<FileParseFlowRecoveryRepository.Candidate>();
        var plan=new NativeCallPlan("PREPROCESS_UNIT","pdfbox.inspect","1","a".repeat(64),"b".repeat(64),"preprocess",1,Instant.parse("2026-10-31T00:00:00Z"));
        for(long id=1;id<=101;id++) {
            var attempt=mock(FileParseFlowRuntimeRecords.AttemptSnapshot.class);when(attempt.id()).thenReturn(id);
            var ref=new FileParseFlowRuntimeRecords.NativeReference(plan.nativeKind(),id,FileParseFlowRuntimeRecords.NativeUse.DISPATCH,plan.slot(),plan.targetBindingDigest());
            remaining.add(new FileParseFlowRecoveryRepository.Candidate(null,null,attempt,List.of(new FileParseFlowRecoveryRepository.NativePreparation(id,plan,ref,"call:"+id))));
        }
        var repository=mock(FileParseFlowRecoveryRepository.class);
        when(repository.nativeCallsForRequest(eq(scope),eq(100L),anyLong(),eq(100))).thenAnswer(invocation -> {
            long after=invocation.getArgument(2);return remaining.stream().filter(candidate -> candidate.attempt().id()>after).limit(100).toList();
        });
        var service=new FileParseFlowNativeReadinessService(repository,(candidate,preparation) -> {
            if(candidate.attempt().id()==101L)return new NativeCallOutcome.Unknown(preparation.reference(),"CONTROLLED_NATIVE_UNKNOWN");
            remaining.remove(candidate);return new NativeCallOutcome.KnownReturned(preparation.reference(),new JsonMapper().readTree("{}"));
        });
        assertThat(service.isReady(scope,100L)).isFalse();
    }
}
