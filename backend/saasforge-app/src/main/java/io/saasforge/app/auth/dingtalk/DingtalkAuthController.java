package io.saasforge.app.auth.dingtalk;

import io.saasforge.app.auth.client.AppClientResolver;
import io.saasforge.app.auth.client.AppClientContext;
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
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;
import java.net.URI;
import java.util.Map;
import java.util.Set;

@RestController
@RequestMapping("/api/v1/auth/dingtalk")
public class DingtalkAuthController {
    private static final Set<RefreshClientType> WEB = Set.of(RefreshClientType.ADMIN_WEB, RefreshClientType.BUSINESS_WEB);
    private final DingtalkLoginApplicationService login;
    private final AppClientResolver clients;
    private final DingtalkSsoPolicyRegistry policies;
    public DingtalkAuthController(DingtalkLoginApplicationService login, AppClientResolver clients, DingtalkSsoPolicyRegistry policies) {
        this.login = login; this.clients = clients; this.policies = policies;
    }
    @PostMapping("/start")
    @PublicApi
    public ResponseEntity<WebResponse<StartedExternalLogin>> start(@RequestBody JsonNode body, HttpServletRequest request) {
        rejectQuery(request, Set.of());
        var input = JsonContractSupport.readContract(body, StartRequest.class);
        var client = resolve(input.clientCode(), request);
        return ResponseEntity.ok().headers(privateHeaders()).body(WebResponse.success(login.start(client, input.challengeDigest())));
    }
    @GetMapping("/callback/{attemptCode}")
    @PublicApi
    public ResponseEntity<Void> callback(@PathVariable String attemptCode, @RequestParam("access_token") String accessToken,
            HttpServletRequest request) {
        // Company SSO also appends refresh_token/token_prefix; local authentication uses only access_token.
        rejectQuery(request, Set.of("access_token", "refresh_token", "token_prefix"));
        URI redirect = login.callback(attemptCode, accessToken);
        return ResponseEntity.status(HttpStatus.SEE_OTHER).headers(privateHeaders()).location(redirect).build();
    }
    @PostMapping("/exchange")
    @PublicApi
    public ResponseEntity<WebResponse<AuthController.LoginResponse>> exchange(@RequestBody JsonNode body, HttpServletRequest request) {
        rejectQuery(request, Set.of());
        var input = JsonContractSupport.readContract(body, ExchangeRequest.class);
        var client = resolve(input.clientCode(), request);
        return ResponseEntity.ok().headers(privateHeaders())
                .body(WebResponse.success(AuthController.LoginResponse.from(login.exchange(client, input.code(), input.verifier()))));
    }
    private AppClientContext resolve(String code, HttpServletRequest request) {
        String origin = request.getHeader("Origin");
        var client = clients.resolve(code, WEB, origin);
        var policy = policies.require(client);
        if (origin == null || !origin.equals(DingtalkSsoUris.origin(policy.frontendCallbackUri()))) {
            throw new AuthTokenException("SSO browser origin is not registered for this client");
        }
        return client;
    }
    private static void rejectQuery(HttpServletRequest request, Set<String> allowed) {
        if (!allowed.containsAll(request.getParameterMap().keySet()) || request.getParameterMap().values().stream().anyMatch(values -> values.length != 1)) {
            throw new IllegalArgumentException("Unsupported or duplicate authentication query parameter");
        }
    }
    private static HttpHeaders privateHeaders() {
        var headers = new HttpHeaders(); headers.setCacheControl("no-store"); headers.set("Referrer-Policy", "no-referrer"); return headers;
    }
    public record StartRequest(String clientCode, String challengeDigest) { }
    public record ExchangeRequest(String clientCode, String code, String verifier) { }
}
