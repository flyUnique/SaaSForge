package io.saasforge.agent.adapter.asynctask;

import io.saasforge.agent.port.runtime.AgentAsyncJobStatusPort;
import io.saasforge.agent.port.runtime.AgentAsyncJobStatusView;
import io.saasforge.asynctask.port.AsyncJobRepository;

import java.util.Objects;
import java.util.Optional;

public final class AsyncTaskAgentAsyncJobStatusAdapter implements AgentAsyncJobStatusPort {

    private final AsyncJobRepository jobs;

    public AsyncTaskAgentAsyncJobStatusAdapter(AsyncJobRepository jobs) {
        this.jobs = Objects.requireNonNull(jobs, "jobs must not be null");
    }

    @Override
    public Optional<AgentAsyncJobStatusView> find(Long tenantId, Long asyncJobId) {
        return jobs.findById(tenantId, asyncJobId)
                .map(job -> new AgentAsyncJobStatusView(
                        job.tenantId(),
                        job.sourceAppId(),
                        job.jobId(),
                        job.jobType(),
                        job.bizType(),
                        job.bizId(),
                        job.status(),
                        job.timeoutAt()
                ));
    }
}
