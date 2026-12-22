package io.saasforge.app.im.web;

import io.saasforge.app.im.stream.ImEventService;
import io.saasforge.app.im.stream.ImSseService;
import io.saasforge.app.web.response.WebResponse;
import io.saasforge.app.web.security.AllowAuthenticationMethods;
import io.saasforge.app.web.security.RequirePermission;
import io.saasforge.app.web.security.RequirePrincipal;
import io.saasforge.im.core.ImException;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContextHolder;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import java.io.IOException;

@RestController
@RequestMapping("/api/v1/im/conversations/{id}")
@RequirePrincipal(PrincipalType.SYS_USER)
@AllowAuthenticationMethods(AuthenticationMethod.BEARER)
public final class ImStreamController {
    private final ObjectProvider<ImEventService> events;
    private final ObjectProvider<ImSseService> streams;
    public ImStreamController(ObjectProvider<ImEventService> events,ObjectProvider<ImSseService> streams) { this.events=events;this.streams=streams; }
    @GetMapping("/events")
    @RequirePermission(permissionCode="im:conversation:read",resourceCode="im",scope=DataScopeType.ALL)
    public WebResponse<ImEventService.Page> replay(@PathVariable String id,@RequestParam(defaultValue="0") String after,
            @RequestParam(defaultValue="50") int limit,HttpServletResponse response) {
        response.setHeader("Cache-Control","no-store");
        var service=events.getIfAvailable(); if(service==null) { throw new ImException("IM_FEATURE_UNAVAILABLE"); }
        return WebResponse.success(service.replay(SecurityContextHolder.requireContext(),ImRequestCodec.id(id),ImRequestCodec.cursor(after),limit));
    }
    @GetMapping(value="/stream",produces="text/event-stream")
    @RequirePermission(permissionCode="im:conversation:read",resourceCode="im",scope=DataScopeType.ALL)
    public void stream(@PathVariable String id,@RequestHeader(value="Last-Event-ID",required=false) String lastId,
            @RequestParam(defaultValue="0") String after,HttpServletRequest request,HttpServletResponse response) throws IOException {
        var service=streams.getIfAvailable(); if(service==null) { throw new ImException("IM_FEATURE_UNAVAILABLE"); }
        service.connect(SecurityContextHolder.requireContext(),ImRequestCodec.id(id),ImRequestCodec.cursor(lastId==null?after:lastId),request,response);
    }
}
