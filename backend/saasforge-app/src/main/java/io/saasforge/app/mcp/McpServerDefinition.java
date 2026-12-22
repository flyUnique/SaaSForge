package io.saasforge.app.mcp;

import io.saasforge.metadata.MetadataOwner;

import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.regex.Pattern;

record McpServerDefinition(Long id, MetadataOwner owner, String code, Settings settings, long version,
                           Long createdBy, Instant createdAt, Long updatedBy, Instant updatedAt) {
    static final String ENDPOINT_PATH = "/api/v1/mcp";
    private static final Pattern CODE = Pattern.compile("[a-z0-9][a-z0-9-]{0,63}");
    private static final Pattern TOOL_NAME = Pattern.compile("[a-zA-Z0-9_.-]{1,128}");
    private static final int MAX_TOOLS = 100;

    static boolean validCode(String code) {
        return code != null && CODE.matcher(code).matches();
    }

    static boolean validToolName(String name) {
        return name != null && TOOL_NAME.matcher(name).matches();
    }

    enum Action { CREATE, ENABLE, DISABLE, RECONFIGURE, DELETE }

    record Settings(String name, String description, Boolean enabled, List<String> toolNames) {
        Settings {
            name = name == null ? "" : name.strip();
            description = description == null ? "" : description.strip();
            if (name.isEmpty() || name.length() > 128 || description.length() > 1024
                    || name.indexOf('\0') >= 0 || description.indexOf('\0') >= 0 || enabled == null) {
                throw new IllegalArgumentException("Provide a server name, a valid description and the enabled state");
            }
            if (toolNames == null || toolNames.size() > MAX_TOOLS
                    || toolNames.stream().anyMatch(tool -> !validToolName(tool))
                    || new HashSet<>(toolNames).size() != toolNames.size()) {
                throw new IllegalArgumentException("Select at most 100 distinct MCP tools");
            }
            toolNames = toolNames.stream().sorted().toList();
        }
    }
}
