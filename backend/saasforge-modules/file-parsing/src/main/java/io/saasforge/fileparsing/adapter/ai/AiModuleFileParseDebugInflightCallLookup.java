package io.saasforge.fileparsing.adapter.ai;

import io.saasforge.ai.core.AiInvocationStatus;
import io.saasforge.ai.core.AiInvocationType;
import io.saasforge.ai.port.AiInvocationRepository;
import io.saasforge.fileparsing.core.debug.FileParseDebugRecords.Scope;
import io.saasforge.fileparsing.port.FileParseDebugInflightCallLookup;
import java.util.List;
import java.util.Objects;

/** Reads real provider call state through the AI capability port; never replays or resolves UNKNOWN. */
public final class AiModuleFileParseDebugInflightCallLookup implements FileParseDebugInflightCallLookup {
    private final AiInvocationRepository invocations;
    public AiModuleFileParseDebugInflightCallLookup(AiInvocationRepository invocations) {
        this.invocations=Objects.requireNonNull(invocations);
    }
    @Override public boolean hasInflight(Scope scope,Long runId) {
        if(!invocations.findByBusinessReference(scope.sourceAppId(),scope.tenantId(),AiInvocationType.AGENT_MODEL_TURN,
                "FILE_PARSE_DEBUG_RUN",runId.toString(),List.of(AiInvocationStatus.PENDING,AiInvocationStatus.RUNNING),1).isEmpty()) return true;
        var criteria=new io.saasforge.ai.port.AiInvocationSearchCriteria(AiInvocationType.AGENT_MODEL_TURN,AiInvocationStatus.FAILED,null,null,"FILE_PARSE_DEBUG_RUN",runId.toString(),null,null);
        // UNKNOWN is terminal in the native invocation lifecycle, but its external effect is still unresolved.
        for(int offset=0;offset<10000;offset+=100) {
            var failed=invocations.findPage(scope.sourceAppId(),scope.tenantId(),criteria,offset,100);
            if(failed.stream().anyMatch(v -> "AI_STREAM_OUTCOME_UNKNOWN".equals(v.providerErrorCode()))) return true;
            if(failed.size()<100) return false;
        }
        return true;
    }
}
