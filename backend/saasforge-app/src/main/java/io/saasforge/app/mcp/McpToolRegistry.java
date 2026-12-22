package io.saasforge.app.mcp;

import io.saasforge.iam.core.access.IamPermission;
import io.saasforge.iam.port.IamAccessRepository;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.AuthorizationPort;
import io.saasforge.security.AuthorizationRequest;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.SecurityRoles;
import io.saasforge.security.TraceContext;
import io.modelcontextprotocol.common.McpTransportContext;
import io.modelcontextprotocol.server.McpStatelessServerFeatures;
import io.modelcontextprotocol.spec.McpSchema;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;

final class McpToolRegistry {

    static final String CALLER = McpToolRegistry.class.getName() + ".caller";
    private static final String SELECTED_TOOLS = McpToolRegistry.class.getName() + ".selectedTools";
    private static final Logger LOG = LoggerFactory.getLogger(McpToolRegistry.class);

    private final Map<String, RegisteredTool> tools;
    private final AuthorizationPort authorization;
    private final IamAccessRepository iam;

    McpToolRegistry(List<McpTool> contributions, AuthorizationPort authorization, IamAccessRepository iam) {
        this.authorization = Objects.requireNonNull(authorization);
        this.iam = Objects.requireNonNull(iam);
        Map<String, RegisteredTool> registered = new TreeMap<>();
        for (McpTool contribution : contributions) {
            McpSchema.Tool descriptor = Objects.requireNonNull(contribution.descriptor());
            if (!McpServerDefinition.validToolName(descriptor.name())
                    || descriptor.inputSchema() == null || !"object".equals(descriptor.inputSchema().get("type"))
                    || descriptor.outputSchema() == null || !"object".equals(descriptor.outputSchema().get("type"))) {
                throw new IllegalArgumentException("MCP tools require a valid name and object input/output schemas");
            }
            RegisteredTool tool = new RegisteredTool(descriptor, Objects.requireNonNull(contribution.access()), contribution);
            if (registered.putIfAbsent(descriptor.name(), tool) != null) {
                throw new IllegalArgumentException("Duplicate MCP tool: " + descriptor.name());
            }
        }
        tools = Collections.unmodifiableMap(registered);
    }

    List<McpStatelessServerFeatures.SyncToolSpecification> specifications() {
        return tools.values().stream().map(tool -> new McpStatelessServerFeatures.SyncToolSpecification(
                tool.descriptor(), (context, request) -> execute(tool, context, request.arguments()))).toList();
    }

    List<CatalogEntry> catalog() {
        return tools.values().stream().map(tool -> new CatalogEntry(tool.descriptor().name(), tool.descriptor().title(),
                tool.descriptor().description(), tool.descriptor().inputSchema(), tool.descriptor().outputSchema(),
                tool.access().permissionCode(), tool.access().authenticationMethods().stream().sorted().toList())).toList();
    }

    boolean contains(String toolName) {
        return tools.containsKey(toolName);
    }

    static McpTransportContext transportContext(SecurityContext caller, Set<String> selectedTools) {
        // The Key's grants and data scopes stay explicit, including inside the owning service.
        if (caller.authMethod() == AuthenticationMethod.API_KEY && caller.isSuperAdmin()) {
            var roles = new LinkedHashSet<>(caller.roleCodes());
            roles.remove(SecurityRoles.SUPER_ADMIN);
            caller = new SecurityContext(caller.tenantContext(), caller.appContext(), caller.tenantIds(), caller.actor(),
                    roles, caller.permissionCodes(), caller.dataScopes(), caller.primaryOrgId(), caller.orgIds(),
                    caller.positionIds(), caller.traceId(), caller.authMethod(), caller.sessionId(), caller.executionReference());
        }
        return McpTransportContext.create(Map.of(CALLER, caller, SELECTED_TOOLS, selectedTools));
    }

    boolean allows(McpTransportContext context, String name) {
        RegisteredTool tool = tools.get(name);
        if (tool == null || !(context.get(SELECTED_TOOLS) instanceof Set<?> selected) || !selected.contains(name)
                || !(context.get(CALLER) instanceof SecurityContext caller)
                || caller.actor().actorType() != PrincipalType.SYS_USER
                || !tool.access().authenticationMethods().contains(caller.authMethod())) {
            return false;
        }
        McpTool.Access access = tool.access();
        if (caller.authMethod() == AuthenticationMethod.API_KEY
                && (!caller.permissionCodes().contains(access.permissionCode())
                || !iam.findPermissionForMetadataOwner(MetadataScope.TENANT, caller.appId(), caller.tenantId(),
                        access.permissionCode()).map(IamPermission::apiKeyEnabled)
                        .orElse(false))) {
            return false;
        }
        return authorization.authorize(caller, new AuthorizationRequest(
                access.permissionCode(), access.resourceCode(), access.requiredScope(), caller.tenantId())).isAllowed();
    }

    private McpSchema.CallToolResult execute(RegisteredTool tool, McpTransportContext context,
                                            Map<String, Object> arguments) {
        SecurityContext caller = (SecurityContext) context.get(CALLER);
        try {
            var output = TraceContext.callWithTraceId(caller.traceId(),
                    () -> tool.handler().execute(caller, arguments == null ? Map.of() : arguments));
            return McpSchema.CallToolResult.builder()
                    .structuredContent(Objects.requireNonNull(output))
                    .build();
        } catch (RuntimeException failure) {
            LOG.warn("mcpToolFailed tool={} traceId={} errorType={}", tool.descriptor().name(),
                    caller.traceId(), failure.getClass().getSimpleName());
            return McpSchema.CallToolResult.builder().isError(true).addTextContent("Tool execution failed").build();
        }
    }

    private record RegisteredTool(McpSchema.Tool descriptor, McpTool.Access access, McpTool handler) { }

    record CatalogEntry(String name, String title, String description, Map<String, Object> inputSchema,
                        Map<String, Object> outputSchema, String permissionCode,
                        List<AuthenticationMethod> authenticationMethods) { }
}
