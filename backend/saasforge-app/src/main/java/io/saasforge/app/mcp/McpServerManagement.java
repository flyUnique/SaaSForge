package io.saasforge.app.mcp;

import io.saasforge.app.web.page.PageRequest;
import io.saasforge.app.web.page.PageResult;
import io.saasforge.common.id.MybatisPlusIdGenerator;
import io.saasforge.error.ApplicationException;
import io.saasforge.error.ErrorType;
import io.saasforge.metadata.MetadataOwner;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.util.List;

class McpServerManagement {
    static final String RESOURCE_CODE = "mcp:server";
    static final String READ = RESOURCE_CODE + ":read";
    static final String MANAGE = RESOURCE_CODE + ":manage";

    private final McpServerRepository servers;
    private final McpToolRegistry registry;
    private final Clock clock;

    McpServerManagement(McpServerRepository servers, McpToolRegistry registry, Clock clock) {
        this.servers = servers;
        this.registry = registry;
        this.clock = clock;
    }

    List<McpToolRegistry.CatalogEntry> tools() {
        return registry.catalog();
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public PageResult<McpServerDefinition> list(SecurityContext caller, String toolName, PageRequest page) {
        if (toolName != null && !McpServerDefinition.validToolName(toolName)) {
            throw new IllegalArgumentException("Invalid MCP tool name");
        }
        return servers.list(owner(caller), toolName, page);
    }

    @Transactional
    public McpServerDefinition create(SecurityContext caller, String code, McpServerDefinition.Settings settings) {
        if (!McpServerDefinition.validCode(code)) {
            throw new IllegalArgumentException("Invalid MCP Server code");
        }
        validateTools(settings, List.of());
        Long actor = maintainer(caller);
        var owner = owner(caller);
        requireActiveOwner(owner);
        var now = clock.instant();
        var definition = new McpServerDefinition(MybatisPlusIdGenerator.nextId(), owner, code, settings, 0L,
                actor, now, actor, now);
        if (!servers.insert(definition)) {
            throw new ApplicationException(ErrorType.CONFLICT, "MCP_SERVER_CODE_IN_USE", "MCP Server code is already in use");
        }
        servers.recordAction(definition, McpServerDefinition.Action.CREATE);
        return definition;
    }

    @Transactional
    public McpServerDefinition update(SecurityContext caller, Long id, long version, McpServerDefinition.Settings settings) {
        Long actor = maintainer(caller);
        var owner = owner(caller);
        requireActiveOwner(owner);
        var current = find(owner, id);
        validateTools(settings, current.settings().toolNames());
        var now = clock.instant();
        if (version != current.version() || !servers.update(owner, current.id(), version, settings, actor, now)) {
            throw versionConflict();
        }
        var definition = new McpServerDefinition(current.id(), owner, current.code(), settings, version + 1,
                current.createdBy(), current.createdAt(), actor, now);
        if (!settings.enabled().equals(current.settings().enabled())) {
            servers.recordAction(definition, settings.enabled() ? McpServerDefinition.Action.ENABLE : McpServerDefinition.Action.DISABLE);
        } else if (!settings.toolNames().equals(current.settings().toolNames())) {
            servers.recordAction(definition, McpServerDefinition.Action.RECONFIGURE);
        }
        return definition;
    }

    @Transactional
    public void delete(SecurityContext caller, Long id, long version) {
        Long actor = maintainer(caller);
        var owner = owner(caller);
        requireActiveOwner(owner);
        var current = find(owner, id);
        if (version != current.version()) {
            throw versionConflict();
        }
        if (current.settings().enabled()) {
            throw new ApplicationException(ErrorType.CONFLICT, "MCP_SERVER_ENABLED", "Disable the MCP Server before deleting it");
        }
        if (!servers.delete(owner, id, version)) {
            throw versionConflict();
        }
        servers.recordAction(new McpServerDefinition(id, owner, current.code(), current.settings(), version + 1,
                current.createdBy(), current.createdAt(), actor, clock.instant()), McpServerDefinition.Action.DELETE);
    }

    private McpServerDefinition find(MetadataOwner owner, Long id) {
        return servers.findById(owner, id).orElseThrow(() ->
                new ApplicationException(ErrorType.NOT_FOUND, "MCP_SERVER_NOT_FOUND", "MCP Server was not found"));
    }

    private static ApplicationException versionConflict() {
        return new ApplicationException(ErrorType.CONFLICT, "MCP_SERVER_VERSION_CONFLICT", "MCP Server has changed");
    }

    private void validateTools(McpServerDefinition.Settings settings, List<String> currentNames) {
        for (String name : settings.toolNames()) {
            if (!registry.contains(name) && !currentNames.contains(name)) {
                throw new ApplicationException(ErrorType.BAD_REQUEST, "MCP_TOOL_NOT_REGISTERED", "MCP tool is not registered");
            }
        }
    }

    private void requireActiveOwner(MetadataOwner owner) {
        if (!servers.lockActiveOwner(owner)) {
            throw new ApplicationException(ErrorType.FORBIDDEN, "MCP_SERVER_SCOPE_UNAVAILABLE", "MCP Server scope is unavailable");
        }
    }

    static MetadataOwner owner(SecurityContext caller) {
        return MetadataOwner.tenant(caller.appId(), caller.tenantId());
    }

    private static Long maintainer(SecurityContext caller) {
        if (caller.actor().actorType() != PrincipalType.SYS_USER || caller.authMethod() != AuthenticationMethod.BEARER) {
            throw new ApplicationException(ErrorType.FORBIDDEN, "AUTH_FORBIDDEN", "MCP Server maintenance requires a signed-in user");
        }
        return caller.actor().actorId();
    }
}
