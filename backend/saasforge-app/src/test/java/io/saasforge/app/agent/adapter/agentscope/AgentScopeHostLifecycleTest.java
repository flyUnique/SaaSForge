package io.saasforge.app.agent.adapter.agentscope;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.saasforge.agent.adapter.persistence.mybatis.runtime.AgentRunResultMapper;
import io.saasforge.agent.adapter.persistence.mybatis.runtime.MybatisAgentRunResultRepository;
import io.saasforge.agent.application.AgentRunSubmissionService;
import io.saasforge.agent.application.SubmitAgentRunCommand;
import io.saasforge.agent.application.runtime.AgentRunHostService;
import io.saasforge.agent.application.thread.AgentThreadService;
import io.saasforge.agent.core.thread.AgentDataClassification;
import io.saasforge.error.ApplicationException;
import io.saasforge.agent.core.run.AgentRunStatus;
import io.saasforge.agent.core.session.AgentScopeInvocation;
import io.saasforge.agent.port.execution.AgentExecutionCommand;
import io.saasforge.agent.port.execution.AgentExecutionResult;
import io.saasforge.agent.port.governance.AgentApprovalRepository;
import io.saasforge.agent.port.runtime.AgentAsyncJobStatusPort;
import io.saasforge.agent.port.runtime.AgentRunEventRepository;
import io.saasforge.agent.port.runtime.AgentToolCallRepository;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.time.Clock;

class AgentScopeHostLifecycleTest extends AgentScopeRuntimeFixture {
    @Autowired AgentRunResultMapper resultMapper;
    @Autowired io.saasforge.agent.port.context.AgentSessionSourcePolicy sources;
    @Autowired AgentAsyncJobStatusPort jobStatus;
    @Autowired AgentApprovalRepository approvals;
    @Autowired AgentToolCallRepository toolCalls;
    @Autowired AgentRunEventRepository events;
    @Autowired AgentRunSubmissionService submissions;
    @Autowired AgentThreadService threadService;

    @Test
    void onlyOneWorkerCanStartAndDurableCancellationFencesThePreviousOwner() {
        var original = invocation(5);
        ready(original);
        var host = host(original);
        var command =
                new AgentExecutionCommand(
                        original.run().scope(),
                        original.run().id(),
                        original.run().asyncJobId(),
                        1);
        var claimed = host.admit(command);
        assertThat(claimed.outcome()).isNull();
        var running = host.start(claimed.invocation());
        assertThat(running.run().status()).isEqualTo(AgentRunStatus.RUNNING);
        assertThat(host(original).admit(command).outcome())
                .isInstanceOf(AgentExecutionResult.RetryableFailure.class);
        host.cancel(original.run().scope(), original.run().id(), "AGENT_RUN_CANCELLED");
        assertThatThrownBy(() -> leases.requireActive(running.lease()))
                .hasMessageContaining("AGENT_SESSION_CONFLICT");
        assertThat(
                        runs.findById(original.run().scope(), original.run().id())
                                .orElseThrow()
                                .status())
                .isEqualTo(AgentRunStatus.CANCELLED);
        long count = events.listAfter(original.run().scope(), original.run().id(), 0, 100).size();
        host.cancel(original.run().scope(), original.run().id(), "AGENT_RUN_CANCELLED");
        assertThat(events.listAfter(original.run().scope(), original.run().id(), 0, 100))
                .hasSize((int) count);
        assertThat(host(original).admit(command).outcome())
                .isInstanceOf(AgentExecutionResult.Cancelled.class);
    }

    @Test
    void crossAppJobCannotClaimOrMutateTheRun() {
        var first = invocation(5);
        var second = invocation(5);
        ready(first);
        ready(second);
        var bad =
                host(first)
                        .admit(
                                new AgentExecutionCommand(
                                        first.run().scope(),
                                        first.run().id(),
                                        second.run().asyncJobId(),
                                        1));
        assertThat(bad.outcome()).isInstanceOf(AgentExecutionResult.PermanentFailure.class);
        assertThat(runs.findById(first.run().scope(), first.run().id()).orElseThrow().status())
                .isEqualTo(AgentRunStatus.QUEUED);
        var good =
                host(first)
                        .admit(
                                new AgentExecutionCommand(
                                        first.run().scope(),
                                        first.run().id(),
                                        first.run().asyncJobId(),
                                        1));
        assertThat(good.invocation()).isNotNull();
        leases.release(good.invocation().lease());
    }

    @Test
    void interruptedSdkStateCannotBeRestoredByANewRunOnTheSameThread() {
        var original = invocation(5);
        ready(original);
        var host = host(original);
        var running =
                host.start(
                        host.admit(
                                        new AgentExecutionCommand(
                                                original.run().scope(),
                                                original.run().id(),
                                                original.run().asyncJobId(),
                                                1))
                                .invocation());
        store(running.lease())
                .save(
                        running.lease().key().userKey(),
                        running.lease().key().sessionKey(),
                        "agent_state",
                        state("unfinished-tool-intent"));
        host.cancel(running.run().scope(), running.run().id(), "AGENT_RUN_CANCELLED");
        var thread = threads.findById(running.run().scope(), running.run().threadId()).orElseThrow();
        assertThat(threadService.get(original.securityContext(), thread.id()).continuationBlockCode())
                .isEqualTo("AGENT_SESSION_EXECUTION_BLOCKED");
        assertThat(submissions.findThreadReceipt(
                original.securityContext(), thread.id(), running.run().idempotencyKey()))
                .get().satisfies(receipt -> {
                    assertThat(receipt.runId()).isEqualTo(running.run().id());
                    assertThat(receipt.status()).isEqualTo(AgentRunStatus.CANCELLED);
                });
        var anotherApp = invocation(5);
        assertThat(anotherApp.run().scope().sourceAppId()).isNotEqualTo(thread.scope().sourceAppId());
        assertThat(submissions.findThreadReceipt(
                anotherApp.securityContext(), thread.id(), running.run().idempotencyKey())).isEmpty();
        assertThatThrownBy(() -> submissions.submitInteractive(continuation(original)))
                .isInstanceOfSatisfying(ApplicationException.class, failure ->
                        assertThat(failure.errorCode()).isEqualTo("AGENT_SESSION_EXECUTION_BLOCKED"));
        assertThat(threads.findById(thread.scope(), thread.id()).orElseThrow().lastMessageSequence())
                .isEqualTo(thread.lastMessageSequence());
        assertThat(runs.findByThreadAndIdempotencyKey(thread.scope(), thread.id(), "continue"))
                .isEmpty();
        var next = nextRun(original);
        assertThat(leases.claim(AgentRunHostService.key(next), next.id(), next.asyncJobId(), TTL))
                .isEmpty();
        sources.requireAccessible(
                original.securityContext(), AgentRunHostService.key(original.run()));
    }

    @Test
    void cancellingBeforeExecutionDoesNotDiscardThePreviousConversation() {
        var original = invocation(5);
        ready(original);
        host(original).cancel(original.run().scope(), original.run().id(), "AGENT_RUN_CANCELLED");
        var accepted = submissions.submitInteractive(continuation(original));
        assertThat(accepted.threadId()).isEqualTo(original.run().threadId());
        assertThat(accepted.status()).isEqualTo(AgentRunStatus.QUEUED);
    }

    private SubmitAgentRunCommand continuation(AgentScopeInvocation invocation) {
        var run = invocation.run();
        var identity = run.identitySnapshot();
        var thread = threads.findById(run.scope(), run.threadId()).orElseThrow();
        var now = Clock.systemUTC().instant();
        return new SubmitAgentRunCommand(
                run.scope(), thread.id(), thread.agentDefinitionId(), run.agentReleaseId(),
                identity.principalType(), identity.principalId(), identity.authenticationMethod(),
                identity.sessionId(), identity.appCode(), identity.appName(), identity.appVersion(),
                identity.traceId(), java.util.Map.of(), identity.roleDigest(),
                identity.permissionDigest(), identity.dataScopeDigest(), identity.orgContextDigest(),
                "continue", HASH, new tools.jackson.databind.json.JsonMapper().createObjectNode().put("text", "follow-up"),
                AgentDataClassification.INTERNAL, "follow-up", now.plusSeconds(600), now.plusSeconds(300));
    }

    private io.saasforge.agent.core.run.AgentRun nextRun(AgentScopeInvocation original) {
        var old = original.run();
        Long runId = IDS.incrementAndGet(), jobId = IDS.incrementAndGet();
        var now = Clock.systemUTC().instant();
        jobs.insert(
                io.saasforge.asynctask.core.AsyncJob.create(
                        old.scope().tenantId(),
                        old.scope().sourceAppId(),
                        jobId,
                        new io.saasforge.asynctask.core.AsyncJobRequester(
                                old.identitySnapshot().principalType(),
                                old.identitySnapshot().principalId()),
                        io.saasforge.agent.core.run.AgentRunJobConstants.JOB_TYPE,
                        "AGENT_RUN",
                        runId.toString(),
                        java.util.Map.of(),
                        1,
                        "job-" + jobId,
                        io.saasforge.asynctask.core.AsyncJobTriggerMode.SCHEDULED,
                        0,
                        java.time.Duration.ofMinutes(10),
                        "test",
                        now));
        var next =
                io.saasforge.agent.core.run.AgentRun.queue(
                        runId,
                        old.scope(),
                        old.threadId(),
                        old.agentReleaseId(),
                        old.inputMessageId(),
                        jobId,
                        "next-" + runId,
                        HASH,
                        old.identitySnapshot(),
                        now,
                        now.plusSeconds(600));
        runs.insert(next);
        return next;
    }

    private void ready(AgentScopeInvocation invocation) {
        leases.release(invocation.lease());
        var job =
                jobs.findById(invocation.run().scope().tenantId(), invocation.run().asyncJobId())
                        .orElseThrow();
        long version = job.versionNo();
        job.markRunning(Clock.systemUTC().instant());
        assertThat(jobs.updateIfVersionMatches(job, version)).isTrue();
    }

    private AgentRunHostService host(AgentScopeInvocation invocation) {
        return new AgentRunHostService(
                runs,
                new MybatisAgentRunResultRepository(resultMapper),
                leases,
                jobStatus,
                snapshot -> invocation.securityContext(),
                steps,
                toolCalls,
                approvals,
                budgets,
                events,
                IDS::incrementAndGet,
                Clock.systemUTC(),
                new io.saasforge.agent.application.telemetry.AgentRunTelemetry(io.saasforge.agent.port.AgentMetrics.noop())
        );
    }
}
