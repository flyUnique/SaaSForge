package io.saasforge.app.httpclient.web;

import com.fasterxml.jackson.annotation.JsonAnySetter;
import io.saasforge.app.web.response.WebResponse;
import io.saasforge.app.web.security.AllowAuthenticationMethods;
import io.saasforge.app.web.security.RequirePermission;
import io.saasforge.app.web.security.RequirePrincipal;
import io.saasforge.httpclient.core.model.HttpCallRequest;
import io.saasforge.httpclient.core.service.HttpCallbackService;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContextHolder;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.nio.charset.StandardCharsets;
import java.util.Map;

@RestController
@RequestMapping("/api/v1/http-endpoint-profiles")
@RequirePrincipal(PrincipalType.SYS_USER)
@AllowAuthenticationMethods(AuthenticationMethod.BEARER)
public class HttpCallbackController {
    private final HttpCallbackService callbacks;
    public HttpCallbackController(HttpCallbackService callbacks) { this.callbacks = callbacks; }

    @PostMapping("/{profileId}/async-invocations")
    @RequirePermission(permissionCode = "http-client:profile:write", resourceCode = "http-client:profile", scope = DataScopeType.ALL)
    public WebResponse<SubmissionView> submit(@PathVariable Long profileId, @RequestBody CallbackRequest request) {
        var job = callbacks.submit(SecurityContextHolder.requireContext(), new HttpCallRequest(profileId, request.path(), request.method(),
                request.headers() == null ? Map.of() : request.headers(), (request.body() == null ? "" : request.body()).getBytes(StandardCharsets.UTF_8)), request.idempotencyKey());
        return WebResponse.success(new SubmissionView(job.jobId().toString()));
    }

    public record SubmissionView(String jobId) { }
    public record CallbackRequest(String path, String method, Map<String, String> headers, String body, String idempotencyKey) {
        @JsonAnySetter public void rejectUnknown(String name, Object value) { throw new IllegalArgumentException("HTTP_CALLBACK_UNKNOWN_FIELD"); }
        @Override public String toString() { return "CallbackRequest[content=REDACTED]"; }
    }
}
