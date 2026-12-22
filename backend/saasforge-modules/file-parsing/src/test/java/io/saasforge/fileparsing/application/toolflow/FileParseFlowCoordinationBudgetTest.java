package io.saasforge.fileparsing.application.toolflow;

import io.saasforge.fileparsing.application.toolflow.runtime.FileParseFlowAdvanceResult;
import io.saasforge.fileparsing.application.toolflow.runtime.FileParseFlowExecutionService;
import io.saasforge.fileparsing.application.toolflow.runtime.FileParseFlowReducer;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRunRef;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowCoordinationExpiredException;
import io.saasforge.fileparsing.core.toolflow.runtime.FlowExecutionAuthority;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowPlanResolver;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowRunRepository;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowRuntimeRepository;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import static io.saasforge.fileparsing.support.FileParseToolFlowTestRuntime.node;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.when;

/** A real reducer proposes a Tool; an exhausted short tick must not publish its activation. */
class FileParseFlowCoordinationBudgetTest {
    enum SlowBoundary { LOAD, PLAN, REDUCER }
    @ParameterizedTest @EnumSource(SlowBoundary.class)
    void crossingTheControlStopLeavesTheToolUndispatched(SlowBoundary boundary) {
        try (var fixture = new FileParseFlowControlHarness(node("inspect", "inspect", "{}"))) {
            var clock = new MutableClock();
            var runtime = mock(FileParseFlowRuntimeRepository.class);
            var plans = mock(FileParseFlowPlanResolver.class);
            var reducer = spy(new FileParseFlowReducer());
            var commits = new AtomicInteger();
            var run = fixture.run;
            var ref = new FileParseFlowRunRef(run.owner().scope(), run.id());
            var stop = clock.instant().plusSeconds(2);
            var authority = new FlowExecutionAuthority(run.ownerGeneration(), run.generation(), run.parentJobId(),
                    run.executionWindowNo(), run.deadline(), run.parentJobId(), 1, null, null,
                    run.inputDigest(), run.planDigest(), stop);
            when(runtime.load(ref, authority)).thenAnswer(call -> {
                if (boundary == SlowBoundary.LOAD) clock.now = stop;
                return new FileParseFlowRuntimeRepository.Loaded(run, fixture.facts());
            });
            when(plans.resolve(run)).thenAnswer(call -> {
                if (boundary == SlowBoundary.PLAN) clock.now = stop;
                return new FileParseFlowPlanResolver.Resolved(fixture.plan, false, false);
            });
            doAnswer(call -> {
                var result = call.callRealMethod();
                if (boundary == SlowBoundary.REDUCER) clock.now = stop;
                return result;
            }).when(reducer).advance(any(), any(), any());
            when(runtime.commit(any(), any(), anyLong(), any())).thenAnswer(call -> {
                commits.incrementAndGet();
                throw new IllegalStateException("FLOW_COORDINATOR_STALE");
            });
            var service = new FileParseFlowExecutionService(mock(FileParseFlowRunRepository.class), runtime, plans,
                    fixture.nativeRuntime.expressions, reducer, clock, (selected, current) -> { });
            assertThatCode(() -> assertThat(service.advanceUntil(ref, authority, stop))
                    .isInstanceOfSatisfying(FileParseFlowAdvanceResult.Pending.class, pending -> {
                        assertThat(pending.reason()).isEqualTo("CONTROL");
                    })).doesNotThrowAnyException();
            assertThat(commits).hasValue(0);
        }
    }
    enum RejectedExpiry { BEFORE_EXPIRY, DIFFERENT_RUN, DIFFERENT_CLAIM }
    @ParameterizedTest @EnumSource(RejectedExpiry.class)
    void anUnrelatedOrUnexpiredSignalCannotHideAStaleCoordinator(RejectedExpiry rejection) {
        try (var fixture = new FileParseFlowControlHarness(node("inspect", "inspect", "{}"))) {
            var clock = new MutableClock(); var run = fixture.run;
            var ref = new FileParseFlowRunRef(run.owner().scope(), run.id());
            var stop = clock.instant().plusSeconds(2);
            var authority = new FlowExecutionAuthority(run.ownerGeneration(), run.generation(), run.parentJobId(),
                    run.executionWindowNo(), run.deadline(), run.parentJobId(), 1, null, null,
                    run.inputDigest(), run.planDigest(), stop);
            var signalledRef = rejection == RejectedExpiry.DIFFERENT_RUN ? new FileParseFlowRunRef(ref.scope(), 101L) : ref;
            var signalledAuthority = rejection == RejectedExpiry.DIFFERENT_CLAIM ? new FlowExecutionAuthority(
                    run.ownerGeneration(), run.generation(), run.parentJobId(), run.executionWindowNo(), run.deadline(),
                    run.parentJobId(), 2, null, null, run.inputDigest(), run.planDigest(), stop) : authority;
            var signal = new FileParseFlowCoordinationExpiredException(signalledRef, signalledAuthority);
            var runtime = mock(FileParseFlowRuntimeRepository.class);
            when(runtime.load(ref, authority)).thenAnswer(call -> {
                if (rejection != RejectedExpiry.BEFORE_EXPIRY) clock.now = stop;
                throw signal;
            });
            var service = new FileParseFlowExecutionService(mock(FileParseFlowRunRepository.class), runtime,
                    mock(FileParseFlowPlanResolver.class), fixture.nativeRuntime.expressions, new FileParseFlowReducer(), clock,
                    (selected, current) -> { });
            assertThatThrownBy(() -> service.advanceUntil(ref, authority, stop)).isSameAs(signal);
        }
    }

    static final class MutableClock extends Clock {
        Instant now = FileParseFlowControlHarness.NOW;
        @Override public ZoneId getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(ZoneId zone) { return this; }
        @Override public Instant instant() { return now; }
    }
}
