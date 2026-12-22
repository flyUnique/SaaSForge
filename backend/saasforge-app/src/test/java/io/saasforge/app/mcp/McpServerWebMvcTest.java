package io.saasforge.app.mcp;

import io.saasforge.app.web.AbstractWebMvcSliceTest;
import io.saasforge.iam.port.IamAccessRepository;
import io.saasforge.security.PermissionDecision;
import org.junit.jupiter.api.Test;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(
        useDefaultFilters = false,
        includeFilters = @org.springframework.context.annotation.ComponentScan.Filter(
                type = org.springframework.context.annotation.FilterType.REGEX,
                pattern = "io[.]saasforge[.]app[.]mcp[.]McpServerController"
        ),
        properties = "saasforge.auth.token-secret=mcp-web-test-secret-with-enough-length"
)
class McpServerWebMvcTest extends AbstractWebMvcSliceTest {

    @MockitoBean
    private IamAccessRepository iamAccessRepository;
    @MockitoBean
    private McpServerRepository serverRepository;

    private static final String PATH = "/api/v1/mcp";
    private static final String LIST = """
            {"jsonrpc":"2.0","id":1,"method":"tools/list"}
            """;
    private static final String ADD = """
            {"jsonrpc":"2.0","id":9007199254740993,"method":"tools/call",
             "params":{"name":"saasforge_add","arguments":{"a":17,"b":25}}}
            """;

    @Test
    void discoversAndExecutesWithoutSessionAndPreservesRpcId() throws Exception {
        String authorization = bearer();
        mockMvc.perform(request("""
                {"jsonrpc":"2.0","id":"init","method":"initialize","params":{
                    "protocolVersion":"2025-06-18","capabilities":{},"clientInfo":{"name":"test","version":"1"}}}
                """).header("Authorization", authorization))
                .andExpect(status().isOk())
                .andExpect(header().doesNotExist("Mcp-Session-Id"))
                .andExpect(jsonPath("$.id").value("init"))
                .andExpect(jsonPath("$.result.protocolVersion").value("2025-06-18"));
        rpc(authorization, """
                {"jsonrpc":"2.0","method":"notifications/initialized"}
                """).andExpect(status().isAccepted());
        rpc(authorization, LIST).andExpect(status().isOk())
                .andExpect(jsonPath("$.result.tools[0].name").value("saasforge_add"))
                .andExpect(jsonPath("$.result.tools[0].inputSchema.required.length()").value(2));
        rpc(authorization, ADD).andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(9007199254740993L))
                .andExpect(jsonPath("$.result.structuredContent.sum").value(42))
                .andExpect(jsonPath("$.result.content[0].type").value("text"))
                .andExpect(header().string("Cache-Control", "no-store"));
    }

    @Test
    void requiresAuthenticationAndHidesToolsWithoutCurrentPermission() throws Exception {
        mockMvc.perform(request(LIST)).andExpect(status().isUnauthorized());
        rpc(bearer(customerContext()), LIST).andExpect(status().isForbidden());
        when(authorizationPort.authorize(any(), argThat(value ->
                value != null && value.permissionCode().equals("mcp:tool:add"))))
                .thenReturn(PermissionDecision.denied("AUTH_FORBIDDEN", "permission revoked"));
        String authorization = bearer();
        rpc(authorization, LIST).andExpect(jsonPath("$.result.tools").isEmpty());
        rpc(authorization, ADD).andExpect(jsonPath("$.error.code").value(-32602))
                .andExpect(jsonPath("$.error.message").value("Tool unavailable"));
        rpc(authorization, ADD.replace("saasforge_add", "unknown"))
                .andExpect(jsonPath("$.error.message").value("Tool unavailable"));
    }

    @Test
    void rejectsBrowserOriginUnsupportedVersionAndOversizedBody() throws Exception {
        String authorization = bearer();
        mockMvc.perform(request(LIST).header("Authorization", authorization)
                        .header("Origin", "https://example.invalid"))
                .andExpect(status().isForbidden());
        mockMvc.perform(request(LIST).header("Authorization", authorization)
                        .header("MCP-Protocol-Version", "2099-01-01"))
                .andExpect(status().isBadRequest());
        mockMvc.perform(get(PATH).header("Authorization", authorization)
                        .header("MCP-Protocol-Version", "2025-03-26"))
                .andExpect(status().isBadRequest());
        mockMvc.perform(request(LIST).header("Authorization", authorization)
                        .header("MCP-Protocol-Version", "2025-03-26"))
                .andExpect(status().isBadRequest());
        mockMvc.perform(request(LIST).header("Authorization", authorization)
                        .header("MCP-Protocol-Version", "2025-11-25"))
                .andExpect(status().isOk());
        rpc(authorization, " ".repeat(65537)).andExpect(status().isPayloadTooLarge());
        mockMvc.perform(get(PATH).header("Authorization", authorization))
                .andExpect(status().isMethodNotAllowed())
                .andExpect(header().string("Allow", "POST"));
    }

    @Test
    void negotiatesHttpMediaTypesAfterAuthentication() throws Exception {
        mockMvc.perform(post(PATH).contentType(MediaType.APPLICATION_JSON).accept(MediaType.TEXT_EVENT_STREAM)
                        .content(LIST))
                .andExpect(status().isUnauthorized());
        String authorization = bearer();
        mockMvc.perform(post(PATH).header("Authorization", authorization)
                        .contentType(MediaType.APPLICATION_JSON).accept(MediaType.TEXT_EVENT_STREAM).content(LIST))
                .andExpect(status().isNotAcceptable());
        mockMvc.perform(post(PATH).header("Authorization", authorization)
                        .contentType(MediaType.TEXT_PLAIN).accept(MediaType.APPLICATION_JSON, MediaType.TEXT_EVENT_STREAM)
                        .content(LIST))
                .andExpect(status().isUnsupportedMediaType());
        mockMvc.perform(post(PATH).header("Authorization", authorization)
                        .contentType(MediaType.APPLICATION_JSON).header("Accept", "not-a-media-type").content(LIST))
                .andExpect(status().isNotAcceptable());
    }

    @Test
    void rejectsExtraArgumentsAndMalformedEnvelopes() throws Exception {
        String authorization = bearer();
        rpc(authorization, ADD.replace("\"b\":25", "\"b\":25,\"tenantId\":999"))
                .andExpect(jsonPath("$.result.isError").value(true));
        rpc(authorization, "[" + LIST + "]").andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value(-32600));
        rpc(authorization, LIST + LIST).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value(-32700));
    }

    private ResultActions rpc(String authorization, String body) throws Exception {
        return mockMvc.perform(request(body).header("Authorization", authorization)
                .header("MCP-Protocol-Version", "2025-06-18"));
    }

    private static MockHttpServletRequestBuilder request(String body) {
        return post(PATH).contentType(MediaType.APPLICATION_JSON)
                .accept(MediaType.APPLICATION_JSON, MediaType.TEXT_EVENT_STREAM).content(body);
    }
}
