package io.saasforge.fileparsing.application.debug;

import io.saasforge.fileparsing.core.debug.FileParseDebugOutcome;
import io.saasforge.fileparsing.core.debug.FileParseDebugPlan;
import java.util.List;

/** Actual worker boundary: current Run/Job/Case lease, source closure, current requester and target access. */
public final class FileParseRuleReplayService {
    private final FileParseDebugExecutionOwner owners;
    private final FileParseDebugSourceService sources;
    private final FileParseDebugPlanFactory plans;
    private final FileParseRuleReplayEngine engine;
    public FileParseRuleReplayService(FileParseDebugExecutionOwner owners, FileParseDebugSourceService sources,
            FileParseDebugPlanFactory plans, FileParseRuleReplayEngine engine) {
        this.owners=owners; this.sources=sources; this.plans=plans; this.engine=engine;
    }
    public FileParseDebugOutcome execute(FileParseDebugExecution execution, FileParseDebugPlan.Selection selection) {
        return evaluate(execution,selection,true);
    }
    public FileParseDebugOutcome extract(FileParseDebugExecution execution,FileParseDebugPlan.Selection selection) {
        return evaluate(execution,selection,false);
    }
    private FileParseDebugOutcome evaluate(FileParseDebugExecution execution,FileParseDebugPlan.Selection selection,boolean project) {
        var accepted=owners.requireReplay(execution,selection);
        var targets=List.of(accepted.plan().target());
        var source=sources.revalidateExecution(execution.scope(),accepted.run().requestedBy(),execution.executionReference(),accepted.source(),targets);
        var technical=plans.verifyTechnical(source,accepted.plan());
        java.util.function.Function<Long,io.saasforge.fileparsing.port.FileParseArtifactContent> reader=id -> {
            owners.requireReplay(execution,selection);
            return sources.readExecution(execution.scope(),accepted.run().requestedBy(),execution.executionReference(),source,targets,id);
        };
        var result=project?engine.evaluate(technical,source,reader):engine.extract(technical,source,reader);
        owners.requireReplay(execution,selection);
        plans.verifyTechnical(source,accepted.plan());
        return result;
    }
}
