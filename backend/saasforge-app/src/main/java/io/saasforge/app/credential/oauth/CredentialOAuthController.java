package io.saasforge.app.credential.oauth;

import com.fasterxml.jackson.annotation.JsonAnySetter;
import io.saasforge.app.web.response.WebResponse;
import io.saasforge.app.web.security.AllowAuthenticationMethods;
import io.saasforge.app.web.security.RequirePermission;
import io.saasforge.app.web.security.RequirePrincipal;
import io.saasforge.common.json.LongValueContract;
import io.saasforge.credential.core.service.OAuthAuthorizationService;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContextHolder;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import java.time.Clock;
import java.time.Instant;
import java.util.Set;

@RestController
@RequestMapping("/api/v1/credential-oauth")
@RequirePrincipal(PrincipalType.SYS_USER)
@AllowAuthenticationMethods(AuthenticationMethod.BEARER)
@RequirePermission(permissionCode="credential:oauth:authorize", resourceCode="credential:record", scope=DataScopeType.ALL)
public class CredentialOAuthController {
    private final OAuthAuthorizationService authorization;
    private final Clock clock;
    public CredentialOAuthController(OAuthAuthorizationService authorization, Clock clock) { this.authorization = authorization; this.clock = clock; }

    @PostMapping("/connections/{connectionId}/authorizations")
    public ResponseEntity<WebResponse<StartedView>> start(@PathVariable Long connectionId, @RequestBody StartRequest input, HttpServletRequest request) {
        OAuthBrowserResponses.secure(request); OAuthBrowserResponses.noQuery(request);
        var started = authorization.start(SecurityContextHolder.requireContext(), connectionId, LongValueContract.nonNegativeString(input.versionNo(), "versionNo"),
                input.scopes(), input.audiences(), input.primaryAudience(), request.getHeader("Origin"));
        var headers = OAuthBrowserResponses.headers();
        started.replacedAttemptIds().forEach(id -> OAuthBrowserResponses.clear(headers, id));
        OAuthBrowserResponses.set(headers, OAuthBrowserResponses.initial(started.attemptId()), started.browserProof(), started.expiresAt(), clock.instant());
        return ResponseEntity.ok().headers(headers).body(WebResponse.success(new StartedView(started.attemptId().toString(), started.authorizationUri().toString(), started.expiresAt())));
    }
    @GetMapping("/authorizations/{attemptId}")
    public ResponseEntity<WebResponse<StatusView>> status(@PathVariable Long attemptId, HttpServletRequest request) {
        OAuthBrowserResponses.secure(request); OAuthBrowserResponses.noQuery(request);
        var attempt = authorization.status(SecurityContextHolder.requireContext(), attemptId);
        var headers = OAuthBrowserResponses.headers();
        if (attempt.terminal()) OAuthBrowserResponses.clear(headers, attempt.id());
        return ResponseEntity.ok().headers(headers).body(WebResponse.success(new StatusView(attempt.id().toString(), attempt.connectionId().toString(),
                attempt.status().name(), attempt.expiresAt(), attempt.errorCode())));
    }
    @PostMapping("/connections/{connectionId}/revoke")
    public ResponseEntity<WebResponse<RevokedView>> revoke(@PathVariable Long connectionId, @RequestBody RevokeRequest input, HttpServletRequest request) {
        OAuthBrowserResponses.secure(request); OAuthBrowserResponses.noQuery(request);
        var result = authorization.revoke(SecurityContextHolder.requireContext(), connectionId,
                LongValueContract.nonNegativeString(input.versionNo(), "versionNo"), Boolean.TRUE.equals(input.requestRemote()));
        return ResponseEntity.ok().headers(OAuthBrowserResponses.headers()).body(WebResponse.success(new RevokedView(result.connectionId().toString(),
                Long.toString(result.versionNo()), result.remoteOperationId() == null ? null : result.remoteOperationId().toString(), result.remoteStatus())));
    }
    public record RevokeRequest(@Schema(type="string", pattern="0|[1-9][0-9]*") Object versionNo, Boolean requestRemote) {
        @JsonAnySetter public void rejectUnknown(String name, Object value) { throw new IllegalArgumentException("OAUTH_REVOKE_UNKNOWN_FIELD"); }
    }
    public record RevokedView(String connectionId, String versionNo, String remoteOperationId, String remoteStatus) { }
    public record StartRequest(@Schema(type="string", pattern="0|[1-9][0-9]*") Object versionNo, Set<String> scopes, Set<String> audiences, String primaryAudience) {
        @JsonAnySetter public void rejectUnknown(String name, Object value) { throw new IllegalArgumentException("OAUTH_START_UNKNOWN_FIELD"); }
    }
    public record StartedView(String attemptId, String authorizationUrl, Instant expiresAt) { }
    public record StatusView(String attemptId, String connectionId, String status, Instant expiresAt, String errorCode) { }
}
