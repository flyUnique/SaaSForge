package io.saasforge.iam.core.directory;

import io.saasforge.event.model.EventContext;
import io.saasforge.event.model.StandardEventContext;
import io.saasforge.metadata.installation.MetadataMaintenanceActor;
import io.saasforge.security.AppContext;

import java.util.Objects;

/** Recovered by the app bridge from the actual job and run, never from employee payload fields. */
public record DirectorySyncExecution(Long runId, Long jobId, int attempt, AppContext sourceApp,
        Long operationTenantId, long fenceNo) {
    public DirectorySyncExecution {
        Objects.requireNonNull(sourceApp, "sourceApp");
        if (runId == null || runId <= 0 || jobId == null || jobId <= 0 || attempt <= 0
                || operationTenantId == null || operationTenantId <= 0 || fenceNo <= 0) {
            throw new IllegalArgumentException("Directory execution requires persisted job/run and explicit scope");
        }
    }

    public MetadataMaintenanceActor actor() {
        return MetadataMaintenanceActor.system("async-job:" + jobId + ":attempt:" + attempt);
    }

    public EventContext eventContext() {
        var values = new java.util.LinkedHashMap<>(
                new StandardEventContext(operationTenantId, sourceApp, "directory-run:" + runId).toEventContext().values());
        values.put("actorType", "SYSTEM");
        values.put("executionReference", actor().executionReference());
        return new EventContext(values);
    }
}
