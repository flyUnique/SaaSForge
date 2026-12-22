package io.saasforge.fileparsing.port.tooldebug;

import io.saasforge.fileparsing.core.tooldebug.ToolDebugJson;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import tools.jackson.databind.JsonNode;

/** No fallback to another version; the runtime separately authorizes the scoped requester. */
public final class ToolDebugOperationRegistry {
    private final Map<String, ToolDebugOperation> operations;
    private final io.saasforge.fileparsing.core.toolflow.tool.FileParseToolRegistry catalog;
    private final java.util.function.Function<ToolDebugContext,Optional<ToolDebugOperation.NativeReconciliation>> nativeFacts;
    public ToolDebugOperationRegistry(Collection<ToolDebugOperation> values) {
        this(values,null);
    }
    public ToolDebugOperationRegistry(Collection<ToolDebugOperation> values,io.saasforge.fileparsing.core.toolflow.tool.FileParseToolRegistry catalog) {
        this(values,catalog,context -> Optional.empty());
    }
    public ToolDebugOperationRegistry(Collection<ToolDebugOperation> values,io.saasforge.fileparsing.core.toolflow.tool.FileParseToolRegistry catalog,
            java.util.function.Function<ToolDebugContext,Optional<ToolDebugOperation.NativeReconciliation>> nativeFacts) {
        this.catalog=catalog;this.nativeFacts=java.util.Objects.requireNonNull(nativeFacts);
        var found = new LinkedHashMap<String, ToolDebugOperation>();
        for (var operation : values) {
            var d = operation.descriptor();
            requireCapabilityIdentity(d,operation.capability());
            if (catalog != null && !catalog.require(d.code(), d.version()).descriptor().equals(d))
                throw new IllegalArgumentException("TOOL_DEBUG_CATALOG_BINDING_MISMATCH");
            if (found.putIfAbsent(d.code() + "@" + d.version(), operation) != null) throw new IllegalArgumentException("TOOL_DEBUG_DUPLICATE_OPERATION");
        }
        operations = Map.copyOf(found);
    }
    public Optional<ToolDebugOperation> find(String code, String version) { return Optional.ofNullable(operations.get(code + "@" + version)); }
    public List<ToolDebugOperation> list() { return operations.values().stream().sorted(Comparator.comparing(value -> value.descriptor().code())).toList(); }
    public ToolDebugOperation.Capability capability(SecurityContext current, String code, String version) {
        requireUser(current);
        var qualified=find(code,version);if(qualified.isPresent()) {
            var operation=qualified.get();var value=operation.capability();requireCapabilityIdentity(operation.descriptor(),value);
            if(value.supported())for(String kind:value.targetKinds())if(operation.targets(current,kind).isEmpty())return new ToolDebugOperation.Capability(value.toolCode(),value.toolVersion(),value.implementationDigest(),false,
                    "TOOL_DEBUG_"+kind+"_TARGET_UNAVAILABLE",value.inputKind(),value.contentTypes(),value.maximumInputBytes(),value.inputSchema(),value.parameterSchema(),value.requiresOutputSchema(),value.targetKinds());
            return value;
        }
        if(catalog==null)throw new IllegalArgumentException("TOOL_DEBUG_EXACT_VERSION_UNAVAILABLE");
        var known=catalog.require(code,version).descriptor();
        return new ToolDebugOperation.Capability(known.code(),known.version(),known.implementationDigest(),false,"TOOL_DEBUG_VERSION_NOT_ADAPTED","JSON",java.util.Set.of(),
                known.resourceLimits().maximumInputBytes(),known.inputSchema(),known.parameterSchema(),false,java.util.Set.of());
    }
    public JsonNode freeze(SecurityContext current, String code, String version, JsonNode input, JsonNode parameters, JsonNode execution) {
        requireUser(current); var operation = required(code, version); var capability = capability(current,code,version);
        if (!capability.supported()) throw new IllegalArgumentException(capability.unavailableReason());
        validate(capability.inputSchema(), input); validate(capability.parameterSchema(), parameters);
        if (!execution.isObject() || execution.has("_frozen") || execution.has("_frozenLimits")) throw new IllegalArgumentException("TOOL_DEBUG_EXECUTION_INVALID");
        return operation.freeze(current, input, parameters, execution);
    }
    public JsonNode execute(ToolDebugContext context, JsonNode input, JsonNode parameters, JsonNode execution) {
        context.requireCurrent(); var run = context.run(); var operation = requireExecutable(run.toolCode(),run.toolVersion(),run.implementationDigest());
        validate(operation.capability().inputSchema(), input); validate(operation.capability().parameterSchema(), parameters);
        var result = operation.execute(context, input, parameters, execution);
        validate(operation.descriptor().outputSchema(), result);
        if (ToolDebugJson.canonicalBytes(result,262144).length > operation.descriptor().resourceLimits().maximumOutputBytes()) throw new IllegalArgumentException("TOOL_DEBUG_OUTPUT_LIMIT");
        context.requireCurrent(); return result;
    }
    public List<ToolDebugOperation.Target> targets(SecurityContext current, String kind) {
        requireUser(current);
        if (!java.util.Set.of("OCR", "AI").contains(kind)) throw new IllegalArgumentException("TOOL_DEBUG_TARGET_KIND_INVALID");
        return list().stream().filter(value -> value.capability().targetKinds().contains(kind)).findFirst()
                .map(value -> value.targets(current, kind)).orElseGet(List::of);
    }
    public ToolDebugOperation.NativeReconciliation reconcileNative(ToolDebugContext context) {
        var known=nativeFacts.apply(context);
        return known.orElseGet(()->find(context.run().toolCode(),context.run().toolVersion()).map(operation->operation.reconcileNative(context)).orElseGet(ToolDebugOperation.NativeReconciliation::none));
    }
    public java.time.Duration executionTimeout(String code,String version,JsonNode frozenExecution){return required(code,version).executionTimeout(frozenExecution);}
    public ToolDebugOperation requireExecutable(String code,String version,String digest) {
        var operation=required(code,version);
        if(!operation.descriptor().implementationDigest().equals(digest))throw new IllegalArgumentException("TOOL_DEBUG_IMPLEMENTATION_CHANGED");
        if(catalog!=null && !catalog.require(code,version).descriptor().equals(operation.descriptor()))throw new IllegalArgumentException("TOOL_DEBUG_CATALOG_BINDING_MISMATCH");
        return operation;
    }
    public boolean executable(String code,String version,String digest) {
        try {requireExecutable(code,version,digest);return true;}catch(IllegalArgumentException unavailable){return false;}
    }
    private static void requireCapabilityIdentity(io.saasforge.fileparsing.core.toolflow.tool.FileParseToolDescriptor descriptor,ToolDebugOperation.Capability capability) {
        if(capability==null || !descriptor.code().equals(capability.toolCode()) || !descriptor.version().equals(capability.toolVersion())
                || !descriptor.implementationDigest().equals(capability.implementationDigest()))throw new IllegalArgumentException("TOOL_DEBUG_CAPABILITY_IDENTITY_MISMATCH");
    }
    private ToolDebugOperation required(String code, String version) { return find(code, version).orElseThrow(() -> new IllegalArgumentException("TOOL_DEBUG_EXACT_VERSION_UNAVAILABLE")); }
    private static void validate(JsonNode schema, JsonNode value) {
        io.saasforge.fileparsing.core.tooldebug.ToolDebugSchema.requireLocal(schema);
        if (value == null || !com.networknt.schema.SchemaRegistry.withDialect(com.networknt.schema.dialect.Draft202012.getInstance()).getSchema(schema).validate(value).isEmpty())
            throw new IllegalArgumentException("TOOL_DEBUG_SCHEMA_INVALID");
    }
    private static void requireUser(SecurityContext current) {
        if (current == null || current.actor().actorType() != PrincipalType.SYS_USER || current.actor().actorId() == null || current.appId() == null || current.tenantId() == null)
            throw new SecurityException("TOOL_DEBUG_TRUSTED_REQUESTER_REQUIRED");
    }
}
