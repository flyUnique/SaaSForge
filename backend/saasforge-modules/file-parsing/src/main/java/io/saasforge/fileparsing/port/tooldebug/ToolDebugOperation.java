package io.saasforge.fileparsing.port.tooldebug;

import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolDescriptor;
import io.saasforge.security.SecurityContext;
import java.util.List;
import java.util.Set;
import tools.jackson.databind.JsonNode;

/** Exact registered implementation. Qualification never sends a supplier request. */
public interface ToolDebugOperation {
    record NativeReconciliation(Set<String> knownCallIdentities,Set<String> returnedCallIdentities,RuntimeException pendingFailure) {
        public NativeReconciliation {knownCallIdentities=Set.copyOf(knownCallIdentities);returnedCallIdentities=Set.copyOf(returnedCallIdentities);
            if(!knownCallIdentities.containsAll(returnedCallIdentities))throw new IllegalArgumentException("returned calls must be known");}
        public boolean knownOutcome(){return !knownCallIdentities.isEmpty();}
        public boolean returned(){return !returnedCallIdentities.isEmpty();}
        public static NativeReconciliation none(){return new NativeReconciliation(Set.of(),Set.of(),null);}
    }
    record Capability(String toolCode, String toolVersion, String implementationDigest, boolean supported,
            String unavailableReason, String inputKind, Set<String> contentTypes, long maximumInputBytes,
            JsonNode inputSchema, JsonNode parameterSchema, boolean requiresOutputSchema, Set<String> targetKinds) { }
    record Target(String kind, String targetId, String label, JsonNode execution) { }
    FileParseToolDescriptor descriptor();
    Capability capability();
    default JsonNode freeze(SecurityContext current, JsonNode input, JsonNode parameters, JsonNode execution) { return execution.deepCopy(); }
    JsonNode execute(ToolDebugContext context, JsonNode input, JsonNode parameters, JsonNode execution);
    default NativeReconciliation reconcileNative(ToolDebugContext context){return NativeReconciliation.none();}
    default java.time.Duration executionTimeout(JsonNode frozenExecution) {
        long millis=frozenExecution.path("_frozenLimits").path("timeoutMillis").asLong(descriptor().resourceLimits().timeoutSeconds()*1000L);
        if(millis<1 || millis>descriptor().resourceLimits().timeoutSeconds()*1000L)throw new IllegalArgumentException("TOOL_DEBUG_TIMEOUT_INVALID");
        return java.time.Duration.ofMillis(millis);
    }
    default List<Target> targets(SecurityContext current, String kind) { return List.of(); }
}
