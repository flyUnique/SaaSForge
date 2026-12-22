package io.saasforge.app.credential.oauth;

import io.saasforge.app.web.security.AllowAuthenticationMethods;
import io.saasforge.app.web.security.PublicApi;
import io.saasforge.common.http.UriQueryParameters;
import io.saasforge.credential.core.oauth.model.OAuthBrowserPolicy;
import io.saasforge.credential.core.oauth.model.OAuthCallbackParameters;
import io.saasforge.credential.core.oauth.model.OAuthClientConfiguration;
import io.saasforge.credential.core.service.OAuthAuthorizationService;
import io.saasforge.security.AuthenticationMethod;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/** Public only for the explicitly registered OAuth protocol, never a platform authentication entry. */
@RestController
@RequestMapping("/api/v1/credential-oauth")
@AllowAuthenticationMethods(AuthenticationMethod.ANONYMOUS)
public class CredentialOAuthPublicController {
    private static final int MAX_CALLBACK_BYTES = 32768;
    private final OAuthAuthorizationService authorization;
    private final OAuthBrowserPolicy browser;
    private final Clock clock;
    public CredentialOAuthPublicController(OAuthAuthorizationService authorization, OAuthBrowserPolicy browser, Clock clock) {
        this.authorization = authorization; this.browser = browser; this.clock = clock;
    }
    @GetMapping("/callback/{registrationId}")
    @PublicApi
    public ResponseEntity<Void> queryCallback(@PathVariable Long registrationId, HttpServletRequest request) {
        OAuthBrowserResponses.secure(request);
        try {
            if (request.getContentLengthLong() > 0 || request.getInputStream().read() != -1) throw new IllegalArgumentException();
            return callback(registrationId, OAuthCallbackParameters.from(OAuthClientConfiguration.ResponseMode.QUERY, parameters(request.getQueryString()), Map.of()));
        } catch (RuntimeException | IOException rejected) { return rejected(); }
    }
    @PostMapping(value="/callback/{registrationId}", consumes=MediaType.APPLICATION_FORM_URLENCODED_VALUE)
    @PublicApi
    public ResponseEntity<Void> formCallback(@PathVariable Long registrationId, HttpServletRequest request) {
        OAuthBrowserResponses.secure(request);
        try {
            OAuthBrowserResponses.noQuery(request);
            byte[] body = request.getInputStream().readNBytes(MAX_CALLBACK_BYTES + 1);
            if (body.length > MAX_CALLBACK_BYTES) throw new IllegalArgumentException();
            return callback(registrationId, OAuthCallbackParameters.from(OAuthClientConfiguration.ResponseMode.FORM_POST, Map.of(),
                    parameters(new String(body, StandardCharsets.UTF_8))));
        } catch (RuntimeException | IOException rejected) { return rejected(); }
    }
    @GetMapping("/authorizations/{attemptId}/complete")
    @PublicApi
    public ResponseEntity<Void> complete(@PathVariable Long attemptId, HttpServletRequest request) {
        OAuthBrowserResponses.secure(request);
        var headers = OAuthBrowserResponses.headers();
        try {
            OAuthBrowserResponses.noQuery(request);
            var completed = authorization.complete(attemptId, OAuthBrowserResponses.proof(request, OAuthBrowserResponses.initial(attemptId)),
                    OAuthBrowserResponses.proof(request, OAuthBrowserResponses.candidate(attemptId)));
            if (completed.clearProofCookies()) OAuthBrowserResponses.clear(headers, attemptId);
            return ResponseEntity.status(HttpStatus.SEE_OTHER).headers(headers).location(completed.resultUri()).build();
        } catch (RuntimeException rejected) { return ResponseEntity.status(HttpStatus.SEE_OTHER).headers(headers).location(browser.resultUri()).build(); }
    }
    @GetMapping(value="/result", produces=MediaType.TEXT_HTML_VALUE)
    @PublicApi
    public ResponseEntity<String> result(HttpServletRequest request) {
        OAuthBrowserResponses.secure(request); OAuthBrowserResponses.noQuery(request);
        return ResponseEntity.ok().headers(OAuthBrowserResponses.headers()).body("<!doctype html><html lang=\"zh-CN\"><meta charset=\"utf-8\"><meta name=\"viewport\" content=\"width=device-width,initial-scale=1\"><title>授权处理完成</title><body><main><h1>授权处理完成</h1><p>请回到凭据管理页面查看结果。若授权未完成，可在原页面重新发起。</p></main></body></html>");
    }
    private ResponseEntity<Void> callback(Long registrationId, OAuthCallbackParameters parameters) {
        var received = authorization.receiveCallback(registrationId, parameters);
        var headers = OAuthBrowserResponses.headers();
        OAuthBrowserResponses.set(headers, OAuthBrowserResponses.candidate(received.attemptId()), received.callbackProof(), received.deadline(), clock.instant());
        return ResponseEntity.status(HttpStatus.SEE_OTHER).headers(headers).location(received.completionUri()).build();
    }
    private ResponseEntity<Void> rejected() { return ResponseEntity.status(HttpStatus.SEE_OTHER).headers(OAuthBrowserResponses.headers()).location(browser.resultUri()).build(); }
    private static Map<String,List<String>> parameters(String encoded) {
        if (encoded != null && encoded.getBytes(StandardCharsets.UTF_8).length > MAX_CALLBACK_BYTES) throw new IllegalArgumentException("OAUTH_CALLBACK_TOO_LARGE");
        return UriQueryParameters.singleEncodedValues(encoded).entrySet().stream().collect(Collectors.toUnmodifiableMap(Map.Entry::getKey, entry -> List.of(entry.getValue())));
    }
}
