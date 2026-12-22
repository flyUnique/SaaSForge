package io.saasforge.fileparsing.support;

import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobTriggerMode;
import io.saasforge.asynctask.port.AsyncJobTrigger;
import io.saasforge.common.json.JsonContractSupport;
import io.saasforge.fileparsing.core.debug.FileParseDebugRecords;
import io.saasforge.fileparsing.core.stage.FileParseExecutionTarget;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.toolflow.definition.FileParseFlowDefinition;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowScope;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolDescriptor;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolInput;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolResult;
import io.saasforge.fileparsing.port.toolflow.FileParseTool;
import io.saasforge.fileparsing.port.toolflow.FileParseToolExecutionContext;

import java.util.Set;
import java.util.function.Consumer;

public final class FileParseToolFlowFixtures {
    private FileParseToolFlowFixtures() { }

    /** Observe dispatch while leaving actual durable claims under the test's control. */
    public static AsyncJobTrigger controlledThreadTrigger(Consumer<AsyncJob> dispatch) {
        return new AsyncJobTrigger() {
            @Override public boolean supports(AsyncJobTriggerMode mode) { return mode == AsyncJobTriggerMode.THREAD; }
            @Override public void trigger(AsyncJob job) {
                requireSupported(job.triggerMode());
                dispatch.accept(job);
            }
        };
    }

    public static FileParseFlowScope appScope(long appId, long tenantId) {
        return new FileParseFlowScope(tenantId, appId);
    }
    public static FileParseFlowDefinition definition(String json) { return FileParseFlowDefinition.parse(json); }
    public static FileParseToolDescriptor descriptor(String code, String version, FileParseToolDescriptor.EffectClass effect,
            FileParseStageCode stage, FileParseToolDescriptor.ReplayContract replay) {
        var schema = JsonContractSupport.strictMapper().readTree("{\"type\":\"object\"}");
        return new FileParseToolDescriptor(code, version, "a".repeat(64), Set.of(stage), Set.of(FileParseExecutionTarget.IN_PROCESS),
                schema, schema, schema, effect, FileParseToolDescriptor.ResourceLimits.defaults(), Set.of(), replay,
                Set.of(FileParseDebugRecords.Mode.RULE_REPLAY, FileParseDebugRecords.Mode.PARSE_COMPARE), Set.of(), "pure-value/v1",
                new FileParseToolDescriptor.RetryContract(Set.of(io.saasforge.fileparsing.core.toolflow.tool.FileParseToolResult.FailureKind.TEMPORARY),3,
                        effect == FileParseToolDescriptor.EffectClass.EXTERNAL_CALL,effect == FileParseToolDescriptor.EffectClass.EXTERNAL_CALL),
                effect == FileParseToolDescriptor.EffectClass.EXTERNAL_CALL ? Set.of(FileParseToolDescriptor.PortGrant.AI) : Set.of());
    }
    public static FileParseTool tool(String code, String version) {
        var descriptor = descriptor(code, version, FileParseToolDescriptor.EffectClass.PURE,
                FileParseStageCode.EXTRACT, FileParseToolDescriptor.ReplayContract.PURE_RECOMPUTE);
        return new FileParseTool() {
            @Override public FileParseToolDescriptor descriptor() { return descriptor; }
            @Override public FileParseToolResult execute(FileParseToolInput input, FileParseToolExecutionContext execution) {
                return FileParseToolResult.success(JsonContractSupport.strictMapper().valueToTree(input.values()));
            }
        };
    }
}
