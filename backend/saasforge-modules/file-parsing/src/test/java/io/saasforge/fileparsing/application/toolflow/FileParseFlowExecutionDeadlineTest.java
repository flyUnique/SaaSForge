package io.saasforge.fileparsing.application.toolflow;

import io.saasforge.fileparsing.application.toolflow.compile.FileParseFlowExpressionAdapter;
import io.saasforge.fileparsing.application.toolflow.runtime.FileParseFlowAdvanceResult;
import io.saasforge.fileparsing.application.toolflow.runtime.FileParseFlowExecutionService;
import io.saasforge.fileparsing.application.toolflow.runtime.FileParseFlowReducer;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRunRef;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowScope;
import io.saasforge.fileparsing.core.toolflow.runtime.FlowExecutionAuthority;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowPlanResolver;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowRunRepository;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowRuntimeRepository;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

class FileParseFlowExecutionDeadlineTest {
    static final Instant NOW=Instant.parse("2026-10-31T00:00:00Z");
    static final String HASH="a".repeat(64);
    final MutableClock clock=new MutableClock();
    final FileParseFlowRunRepository runs=mock(FileParseFlowRunRepository.class);
    final FileParseFlowRuntimeRepository runtime=mock(FileParseFlowRuntimeRepository.class);
    final FileParseFlowPlanResolver plans=mock(FileParseFlowPlanResolver.class);
    final FileParseFlowExpressionAdapter expressions=mock(FileParseFlowExpressionAdapter.class);
    final FileParseFlowReducer reducer=mock(FileParseFlowReducer.class);
    final FileParseFlowRunRef ref=new FileParseFlowRunRef(new FileParseFlowScope(7L,10L),100L);
    final FlowExecutionAuthority authority=new FlowExecutionAuthority(1,1,900L,1,NOW.plusSeconds(600),900L,2,1L,1,HASH,HASH,NOW.plusSeconds(30));
    @Test void nativeRecoveryConsumesTheSameTwoSecondCoordinationBudget() {
        var calls=new AtomicInteger();
        var service=new FileParseFlowExecutionService(runs,runtime,plans,expressions,reducer,clock,(run,current) -> {
            calls.incrementAndGet(); clock.now=NOW.plusSeconds(3);
        });
        assertThat(service.advance(ref,authority)).isInstanceOf(FileParseFlowAdvanceResult.Pending.class);
        assertThat(calls).hasValue(1);
        verifyNoInteractions(runtime,plans,expressions,reducer);
    }
    @Test void anExpiredSharedCaseBudgetStartsNoAdditionalRecoveryOrControl() {
        var calls=new AtomicInteger();
        var service=new FileParseFlowExecutionService(runs,runtime,plans,expressions,reducer,clock,(run,current) -> calls.incrementAndGet());
        assertThat(service.advanceUntil(ref,authority,NOW)).isInstanceOf(FileParseFlowAdvanceResult.Pending.class);
        assertThat(calls).hasValue(0);
        verifyNoInteractions(runtime,plans,expressions,reducer);
    }
    static final class MutableClock extends Clock {
        Instant now=NOW;
        public ZoneId getZone() {return ZoneOffset.UTC;}
        public Clock withZone(ZoneId zone) {return this;}
        public Instant instant() {return now;}
    }
}
