package io.saasforge.app.mcp;

import io.saasforge.app.web.security.AllowAuthenticationMethods;
import io.saasforge.app.web.security.RequirePrincipal;
import io.saasforge.app.web.support.BoundedRequestBodyReader;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.SecurityContextHolder;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.context.annotation.Import;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.InvalidMediaTypeException;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.Set;

@RestController
@RequestMapping(McpServerDefinition.ENDPOINT_PATH)
@RequirePrincipal(PrincipalType.SYS_USER)
@AllowAuthenticationMethods({AuthenticationMethod.BEARER, AuthenticationMethod.API_KEY})
@Import(McpServerConfiguration.class)
public class McpServerController {

    private static final int MAX_REQUEST_BYTES = 64 * 1024;
    private static final String PROTOCOL_HEADER = "MCP-Protocol-Version";
    private static final McpServerProtocol.ServerIdentity EXAMPLE_SERVER =
            new McpServerProtocol.ServerIdentity("saasforge", null, Set.of(SaaSForgeAddMcpTool.NAME));
    private final McpServerProtocol protocol;
    private final McpServerRepository servers;

    McpServerController(McpServerProtocol protocol, McpServerRepository servers) {
        this.protocol = protocol;
        this.servers = servers;
    }

    @PostMapping({"", "/{code}"})
    ResponseEntity<byte[]> exchange(HttpServletRequest request, @PathVariable(required = false) String code) throws IOException {
        HttpStatus rejection = rejectHeaders(request);
        if (rejection != null) {
            return empty(rejection);
        }
        if (!isJson(request.getContentType())) {
            return empty(HttpStatus.UNSUPPORTED_MEDIA_TYPE);
        }
        if (!acceptsMcp(request)) {
            return empty(HttpStatus.NOT_ACCEPTABLE);
        }
        var caller = SecurityContextHolder.requireContext();
        var server = findServer(caller, code);
        if (server.isEmpty()) {
            return empty(HttpStatus.NOT_FOUND);
        }
        var reply = protocol.exchange(BoundedRequestBodyReader.read(request, MAX_REQUEST_BYTES), caller, server.get());
        var response = ResponseEntity.status(reply.status()).cacheControl(CacheControl.noStore());
        return reply.body() == null ? response.build() : response.contentType(MediaType.APPLICATION_JSON).body(reply.body());
    }

    @RequestMapping(path = {"", "/{code}"}, method = {RequestMethod.GET, RequestMethod.DELETE})
    ResponseEntity<Void> stream(HttpServletRequest request, @PathVariable(required = false) String code) {
        HttpStatus rejection = rejectHeaders(request);
        if (rejection != null) {
            return empty(rejection);
        }
        if (findServer(SecurityContextHolder.requireContext(), code).isEmpty()) {
            return empty(HttpStatus.NOT_FOUND);
        }
        return ResponseEntity.status(HttpStatus.METHOD_NOT_ALLOWED).cacheControl(CacheControl.noStore())
                .allow(HttpMethod.POST).build();
    }

    private Optional<McpServerProtocol.ServerIdentity> findServer(SecurityContext caller, String code) {
        if (code == null) {
            return Optional.of(EXAMPLE_SERVER);
        }
        if (!McpServerDefinition.validCode(code)) {
            return Optional.empty();
        }
        return servers.findEnabled(McpServerManagement.owner(caller), code).map(server ->
                new McpServerProtocol.ServerIdentity(server.code(), server.settings().name(),
                        Set.copyOf(server.settings().toolNames())));
    }

    private HttpStatus rejectHeaders(HttpServletRequest request) {
        if (request.getHeader(HttpHeaders.ORIGIN) != null) {
            return HttpStatus.FORBIDDEN;
        }
        var versions = Collections.list(request.getHeaders(PROTOCOL_HEADER));
        return versions.size() > 1 || !versions.isEmpty() && !protocol.protocolVersions().contains(versions.getFirst())
                ? HttpStatus.BAD_REQUEST : null;
    }

    private static boolean isJson(String contentType) {
        try {
            return contentType != null && MediaType.parseMediaType(contentType)
                    .equalsTypeAndSubtype(MediaType.APPLICATION_JSON);
        } catch (InvalidMediaTypeException malformed) {
            return false;
        }
    }

    private static boolean acceptsMcp(HttpServletRequest request) {
        try {
            List<MediaType> accept = MediaType.parseMediaTypes(Collections.list(request.getHeaders(HttpHeaders.ACCEPT)));
            return accepts(accept, MediaType.APPLICATION_JSON) && accepts(accept, MediaType.TEXT_EVENT_STREAM);
        } catch (InvalidMediaTypeException malformed) {
            return false;
        }
    }

    private static boolean accepts(List<MediaType> accepted, MediaType required) {
        return accepted.stream().anyMatch(type -> type.equalsTypeAndSubtype(required) && type.getQualityValue() > 0);
    }

    private static <T> ResponseEntity<T> empty(HttpStatus status) {
        return ResponseEntity.status(status).cacheControl(CacheControl.noStore()).build();
    }
}
