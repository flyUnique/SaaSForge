package io.saasforge.fileparsing.adapter.asynctask;

import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobResult;
import io.saasforge.asynctask.port.AsyncJobHandler;
import io.saasforge.fileparsing.application.toolflow.runtime.FileParseFlowNodeExecutionService;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowNodeJobPayload;
import java.util.Objects;

public final class FileParseFlowNodeAsyncJobHandler implements AsyncJobHandler {
    public static final String JOB_TYPE="file-parsing.flow-node";
    private final FileParseFlowNodeExecutionService service;
    public FileParseFlowNodeAsyncJobHandler(FileParseFlowNodeExecutionService service) { this.service=Objects.requireNonNull(service); }
    @Override public String jobType() { return JOB_TYPE; }
    @Override public AsyncJobResult handle(AsyncJob job) {
        FileParseFlowNodeJobPayload payload;
        try {if(!JOB_TYPE.equals(job.jobType()))return AsyncJobResult.permanentFailure("FLOW_NODE_JOB_TYPE_INVALID");payload=FileParseFlowNodeJobPayload.parse(job.payload());}
        catch(IllegalArgumentException invalid) {return AsyncJobResult.permanentFailure("FLOW_NODE_PAYLOAD_INVALID");}
        try {return service.execute(job.tenantId(),job.sourceAppId(),payload.nodeId(),job);}
        catch(RuntimeException rejected) {return AsyncJobResult.permanentFailure("FLOW_NODE_EXECUTION_REJECTED");}
    }
}
