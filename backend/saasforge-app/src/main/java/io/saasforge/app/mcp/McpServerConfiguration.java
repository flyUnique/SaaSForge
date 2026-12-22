package io.saasforge.app.mcp;

import io.saasforge.iam.port.IamAccessRepository;
import io.saasforge.security.AuthorizationPort;
import org.springframework.context.annotation.Bean;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.json.JsonMapper;

import java.time.Clock;
import java.util.List;

class McpServerConfiguration {

    @Bean
    SaaSForgeAddMcpTool saasforgeAddMcpTool() {
        return new SaaSForgeAddMcpTool();
    }

    @Bean
    McpToolRegistry mcpToolRegistry(List<McpTool> tools, AuthorizationPort authorization, IamAccessRepository iam) {
        return new McpToolRegistry(tools, authorization, iam);
    }

    @Bean
    McpServerProtocol mcpServerProtocol(McpToolRegistry registry, JsonMapper mapper) {
        return new McpServerProtocol(registry, mapper);
    }

    @Bean
    McpServerRepository mcpServerRepository(JdbcTemplate jdbc) {
        return new McpServerRepository(jdbc);
    }

    @Bean
    McpServerManagement mcpServerManagement(McpServerRepository servers, McpToolRegistry registry, Clock clock) {
        return new McpServerManagement(servers, registry, clock);
    }
}
