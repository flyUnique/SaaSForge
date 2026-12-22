package io.saasforge.fileparsing.application.toolflow;

import io.saasforge.asynctask.adapter.trigger.CompositeAsyncJobTrigger;
import io.saasforge.asynctask.adapter.trigger.SpringTransactionAwareAsyncJobTrigger;
import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobService;
import io.saasforge.asynctask.core.AsyncJobTriggerMode;
import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.asynctask.port.AsyncJobTrigger;
import io.saasforge.fileparsing.adapter.asynctask.FileParseFlowNodeJobSubmission;
import java.time.Clock;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import static io.saasforge.fileparsing.support.FileParseToolFlowTestRuntime.node;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class FileParseFlowNodeJobSubmissionTest {
    @Test
    void dispatchesTheDurableChildAfterCommitWithoutAScannerAndReusesItsIdentity() {
        try (var fixture = new FileParseFlowControlHarness(node("inspect", "inspect", "{}"))) {
            fixture.tick();
            var child = fixture.nodes.values().iterator().next().node();
            var saved = new AtomicReference<AsyncJob>();
            var dispatched = new ArrayList<AsyncJob>();
            var repository = mock(AsyncJobRepository.class);
            doAnswer(call -> { saved.set(call.getArgument(0)); return null; }).when(repository).insert(any());
            when(repository.findByIdempotencyKey(any(), anyLong(), anyLong(), anyString()))
                    .thenAnswer(call -> Optional.ofNullable(saved.get()));
            var immediate = new AsyncJobTrigger() {
                @Override public boolean supports(AsyncJobTriggerMode mode) { return mode == AsyncJobTriggerMode.THREAD; }
                @Override public void trigger(AsyncJob job) { dispatched.add(job); }
            };
            var trigger = new SpringTransactionAwareAsyncJobTrigger(new CompositeAsyncJobTrigger(List.of(AsyncJobTrigger.scheduled(), immediate)));
            var clock = Clock.fixed(FileParseFlowControlHarness.NOW, ZoneOffset.UTC);
            var jobs = new AsyncJobService(repository, () -> 9001L, clock, trigger);
            var submission = new FileParseFlowNodeJobSubmission(jobs, clock);
            TransactionSynchronizationManager.initSynchronization();
            try {
                assertThat(submission.ensureNodeJob(fixture.run, child)).isEqualTo(9001L);
                assertThat(submission.ensureNodeJob(fixture.run, child)).isEqualTo(9001L);
                assertThat(dispatched).isEmpty();
                assertThat(saved.get().sourceAppId()).isEqualTo(21L);
                assertThat(saved.get().tenantId()).isEqualTo(7L);
                assertThat(saved.get().timeoutAt()).isEqualTo(FileParseFlowControlHarness.NOW.plusSeconds(600));
                assertThat(saved.get().requestedBy().actorId()).isEqualTo(8L);
                assertThat(saved.get().idempotencyKey()).isEqualTo("fp-flow-node:100/1/1/" + child.id() + "/1");
                TransactionSynchronizationManager.getSynchronizations().forEach(TransactionSynchronization::afterCommit);
                assertThat(dispatched).extracting(AsyncJob::jobId).containsExactly(9001L);
                assertThat(dispatched.getFirst().payload()).containsEntry("flowRunId", "100").containsEntry("nodeId", child.id().toString());
            } finally { TransactionSynchronizationManager.clearSynchronization(); }
        }
    }
}
