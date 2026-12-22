package io.saasforge.app.auth.external;

import io.saasforge.app.auth.client.AppClientContext;
import io.saasforge.app.auth.client.AppClientResolver;
import io.saasforge.app.auth.token.AuthTokenException;
import io.saasforge.app.auth.web.AuthController;
import io.saasforge.app.web.response.WebResponse;
import io.saasforge.app.web.security.PublicApi;
import io.saasforge.authsession.domain.RefreshClientType;
import io.saasforge.common.json.JsonContractSupport;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;

import java.net.URI;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

@RestController
@RequestMapping("/api/v1/auth/external/{provider}")
public class ExternalLoginController {
    private static final Set<RefreshClientType> WEB = Set.of(RefreshClientType.ADMIN_WEB, RefreshClientType.BUSINESS_WEB);
    private final ExternalLoginProviderRegistry providers;
    private final AppClientResolver clients;

    public ExternalLoginController(ExternalLoginProviderRegistry providers, AppClientResolver clients) {
        this.providers = providers;
        this.clients = clients;
    }

    @PostMapping("/start")
    @PublicApi
    public ResponseEntity<WebResponse<ExternalLoginStart>> start(@PathVariable String provider,
            @RequestBody JsonNode body, HttpServletRequest request) {
        var input = read(body, StartRequest.class);
        var resolved = provider(provider, input.clientCode(), request);
        rejectQuery(request, Set.of());
        return ResponseEntity.ok().headers(privateHeaders()).body(WebResponse.success(
                resolved.provider().start(resolved.client(), input.challengeDigest(), input.loginEntryCode())));
    }

    @GetMapping("/callback/{attemptCode}")
    @PublicApi
    public ResponseEntity<Void> callback(@PathVariable String provider, @PathVariable String attemptCode,
            HttpServletRequest request) {
        // The callback is provider-originated and may not carry the browser Origin header.
        // The provider must bind the opaque attempt code to its persisted App/client policy.
        var login = providers.require(provider);
        var allowed = login.callbackQueryParameters();
        rejectQuery(request, allowed);
        URI redirect = login.callback(attemptCode, queryParameters(request));
        return ResponseEntity.status(HttpStatus.SEE_OTHER).headers(privateHeaders()).location(redirect).build();
    }

    @PostMapping("/exchange")
    @PublicApi
    public ResponseEntity<WebResponse<AuthController.LoginResponse>> exchange(@PathVariable String provider,
            @RequestBody JsonNode body, HttpServletRequest request) {
        var input = read(body, ExchangeRequest.class);
        var resolved = provider(provider, input.clientCode(), request);
        rejectQuery(request, Set.of());
        return ResponseEntity.ok().headers(privateHeaders()).body(WebResponse.success(
                AuthController.LoginResponse.from(resolved.provider().exchange(
                        resolved.client(), input.code(), input.verifier()))));
    }

    private ResolvedProvider provider(String code, String clientCode, HttpServletRequest request) {
        var login = providers.require(code);
        var client = resolve(clientCode, request);
        if (!login.available(client) || !login.acceptsOrigin(client, request.getHeader("Origin"))) {
            throw new AuthTokenException("External login provider is unavailable for this client");
        }
        return new ResolvedProvider(login, client);
    }

    private AppClientContext resolve(String code, HttpServletRequest request) {
        return clients.resolve(code, WEB, request.getHeader("Origin"));
    }

    private static <T> T read(JsonNode body, Class<T> type) {
        return JsonContractSupport.readContract(body, type);
    }

    private static void rejectQuery(HttpServletRequest request, Set<String> allowed) {
        if (!allowed.containsAll(request.getParameterMap().keySet())
                || request.getParameterMap().values().stream().anyMatch(values -> values.length != 1)) {
            throw new IllegalArgumentException("Unsupported or duplicate authentication query parameter");
        }
    }

    private static Map<String, String> queryParameters(HttpServletRequest request) {
        var parameters = new LinkedHashMap<String, String>();
        request.getParameterMap().forEach((name, values) -> parameters.put(name, values[0]));
        return parameters;
    }

    private static HttpHeaders privateHeaders() {
        var headers = new HttpHeaders();
        headers.setCacheControl("no-store");
        headers.set("Referrer-Policy", "no-referrer");
        return headers;
    }

    public record StartRequest(String clientCode, String challengeDigest, String loginEntryCode) {
    }

    public record ExchangeRequest(String clientCode, String code, String verifier) {
    }

    private record ResolvedProvider(ExternalLoginProvider provider, AppClientContext client) {
    }
}
