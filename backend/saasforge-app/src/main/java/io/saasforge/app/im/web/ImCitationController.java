package io.saasforge.app.im.web;

import io.saasforge.app.im.agent.ImAgentSourceAccess;
import io.saasforge.app.im.security.ImApplicationPolicy;
import io.saasforge.agent.port.context.AgentOutputReferencePort;
import io.saasforge.app.web.response.WebResponse;
import io.saasforge.app.web.security.AllowAuthenticationMethods;
import io.saasforge.app.web.security.RequirePermission;
import io.saasforge.app.web.security.RequirePrincipal;
import io.saasforge.im.application.ImAccess;
import io.saasforge.im.core.ImActor;
import io.saasforge.im.core.ImException;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContextHolder;

import jakarta.servlet.http.HttpServletResponse;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/im/conversations/{conversationId}/citations")
@RequirePrincipal(PrincipalType.SYS_USER)
@AllowAuthenticationMethods(AuthenticationMethod.BEARER)
public final class ImCitationController {
    private final ObjectProvider<ImAgentSourceAccess> sources;
    private final ObjectProvider<ImAccess> access;
    private final ObjectProvider<ImApplicationPolicy> policy;

    public ImCitationController(
            ObjectProvider<ImAgentSourceAccess> sources,
            ObjectProvider<ImAccess> access,
            ObjectProvider<ImApplicationPolicy> policy) {
        this.sources = sources;
        this.access = access;
        this.policy = policy;
    }

    @GetMapping("/{id}")
    @RequirePermission(
            permissionCode = "im:conversation:read",
            resourceCode = "im",
            scope = DataScopeType.ALL)
    public WebResponse<AgentOutputReferencePort.AgentOutputReference> get(
            @PathVariable String conversationId,
            @PathVariable String id,
            HttpServletResponse response) {
        response.setHeader("Cache-Control", "no-store");
        var service = sources.getIfAvailable();
        if (service == null) {
            throw new ImException("IM_CITATION_UNAVAILABLE");
        }
        var context = SecurityContextHolder.requireContext();
        Long conversation = ImRequestCodec.id(conversationId);
        policy.getObject().require(context, "im:conversation:read");
        access.getObject().member(ImActor.from(context), conversation);
        return WebResponse.success(service.read(context, conversation, ImRequestCodec.id(id)));
    }
}
