package io.saasforge.fileparsing.application.toolflow.compile;

import io.saasforge.fileparsing.application.toolflow.runtime.FileParseFlowDefinitionIndex;
import io.saasforge.fileparsing.core.toolflow.definition.FileParseFlowNodeDefinition;
import io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowCompileRequest;
import io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowPlan;
import io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowToolTargetBinding;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolDescriptor;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolRegistry;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowNativeTargetSource;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowTargetBindingPort;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** Qualifies every static native branch, independently of which branch will be selected at runtime. */
public final class FileParseFlowNativeTargetBindings implements FileParseFlowTargetBindingPort {
    private final FileParseToolRegistry tools;
    private final List<FileParseFlowNativeTargetSource> sources;
    public FileParseFlowNativeTargetBindings(FileParseToolRegistry tools,List<FileParseFlowNativeTargetSource> sources) {
        this.tools=Objects.requireNonNull(tools);this.sources=List.copyOf(sources);
        for(var tool:tools.list())if(this.sources.stream().filter(source->source.supports(tool)).limit(2).count()>1)
            throw new IllegalArgumentException("FLOW_NATIVE_TARGET_AMBIGUOUS");
    }
    @Override public Map<String,FileParseFlowToolTargetBinding> qualify(FileParseFlowCompileRequest request,FileParseFlowPlan plan) {
        return qualify(request, plan, false);
    }

    @Override public boolean matchesPinned(FileParseFlowCompileRequest request, FileParseFlowPlan plan) {
        return qualify(request, plan, true).equals(plan.targetBindings());
    }

    private Map<String, FileParseFlowToolTargetBinding> qualify(FileParseFlowCompileRequest request,
            FileParseFlowPlan plan, boolean pinned) {
        if (!request.definition().digest().equals(plan.definition().digest()) || request.stageCode() != plan.stageCode()
                || !request.inputSchema().equals(plan.inputSchema()))
            throw new IllegalArgumentException("FLOW_NATIVE_TARGET_PLAN_DRIFT");
        var result = new LinkedHashMap<String, FileParseFlowToolTargetBinding>();
        FileParseFlowDefinitionIndex.of(plan.definition().body()).entrySet().stream().sorted(Map.Entry.comparingByKey()).forEach(entry -> {
            if (!(entry.getValue() instanceof FileParseFlowNodeDefinition.Tool definition)) return;
            var tool = tools.require(definition.tool().code(), definition.tool().version());
            if (tool.descriptor().effectClass() == FileParseToolDescriptor.EffectClass.PURE) return;
            var matched = sources.stream().filter(source -> source.supports(tool)).toList();
            if (matched.size() != 1)
                throw new IllegalArgumentException(matched.isEmpty() ? "FLOW_NATIVE_TARGET_UNAVAILABLE" : "FLOW_NATIVE_TARGET_AMBIGUOUS");
            var source = matched.getFirst();
            var expected = plan.targetBindings().get(definition.id());
            var current = Objects.requireNonNull(source.qualify(request, definition, tool));
            if (pinned && expected != null && !expected.equals(current)
                    && source.matchesPinned(request, definition, tool, expected)) {
                current = expected;
            }
            result.put(definition.id(), current);
        });
        return Map.copyOf(result);
    }
}
