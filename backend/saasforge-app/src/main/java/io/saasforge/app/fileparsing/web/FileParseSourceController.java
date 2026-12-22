package io.saasforge.app.fileparsing.web;

import io.saasforge.app.web.response.WebResponse;
import io.saasforge.app.web.security.AllowAuthenticationMethods;
import io.saasforge.app.web.security.RequirePermission;
import io.saasforge.app.web.security.RequirePrincipal;
import io.saasforge.fileparsing.application.source.FileParseUrlSubmissionService;
import io.saasforge.fileparsing.application.source.SubmitUrlFileParseCommand;
import io.saasforge.fileparsing.core.business.FileParseBusinessReference;
import io.saasforge.security.SecurityContextHolder;
import java.net.URI;
import io.saasforge.fileparsing.application.request.SubmitFileParseRequestResult;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.PrincipalType;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import java.util.Objects;

@RestController
@RequestMapping("/api/v1/file-parsing/requests")
@RequirePrincipal(PrincipalType.SYS_USER)
@AllowAuthenticationMethods(AuthenticationMethod.BEARER)
public class FileParseSourceController {
    private final ObjectProvider<FileParseUrlSubmissionService> submissions;
    public FileParseSourceController(ObjectProvider<FileParseUrlSubmissionService> submissions) {
        this.submissions = Objects.requireNonNull(submissions);
    }
    @PostMapping("/from-url")
    @RequirePermission(permissionCode = "file-parsing:request:submit", resourceCode = "file-parsing:request", scope = DataScopeType.ALL)
    public WebResponse<SubmitFileParseRequestResult> submit(@RequestBody SubmitUrlFileParseRequest request) {
        URI source;
        try { source = URI.create(Objects.requireNonNull(request.sourceUrl())); }
        catch (RuntimeException invalid) { throw new IllegalArgumentException("source URL is invalid"); }
        return WebResponse.success(submissions.getObject().submit(new SubmitUrlFileParseCommand(
                SecurityContextHolder.requireContext(), request.profileCode(), new FileParseBusinessReference(request.bizType(), request.bizId()),
                request.idempotencyKey(), request.safeFilename(), source)));
    }
}
