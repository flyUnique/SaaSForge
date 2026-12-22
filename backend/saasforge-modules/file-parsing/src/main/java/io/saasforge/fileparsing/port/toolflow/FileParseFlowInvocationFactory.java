package io.saasforge.fileparsing.port.toolflow;

import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolRegistry;
import java.util.List;

/** Bootstrap-only factories bind actual owner adapters to registered software coordinates, without opening an invocation. */
@FunctionalInterface
public interface FileParseFlowInvocationFactory {
    List<Registration> registrations(FileParseToolRegistry tools);
    record Registration(String code,java.util.Set<io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowOwner.Kind> owners,java.util.Set<io.saasforge.fileparsing.core.toolflow.definition.FileParseFlowNodeDefinition.ToolRef> tools,FileParseFlowToolInvocationPort executor) {
        public Registration {
            code=io.saasforge.fileparsing.core.toolflow.FileParseFlowContracts.code(code);
            owners=java.util.Set.copyOf(owners);tools=java.util.Set.copyOf(tools);java.util.Objects.requireNonNull(executor);
            if(owners.isEmpty() || tools.isEmpty())throw new IllegalArgumentException("FLOW_INVOCATION_REGISTRATION_EMPTY");
        }
    }
}
