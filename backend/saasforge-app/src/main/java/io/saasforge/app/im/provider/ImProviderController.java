package io.saasforge.app.im.provider;

import io.saasforge.app.im.web.ImRequestCodec;
import io.saasforge.app.web.response.WebResponse;
import io.saasforge.app.web.security.AllowAuthenticationMethods;
import io.saasforge.app.web.security.RequirePermission;
import io.saasforge.app.web.security.RequirePrincipal;
import io.saasforge.app.web.support.BoundedRequestBodyReader;
import io.saasforge.im.core.ImException;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.SecurityContextHolder;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;
import java.util.List;

@RestController
@RequestMapping("/api/v1/im")
@RequirePrincipal(PrincipalType.SYS_USER)
@AllowAuthenticationMethods(AuthenticationMethod.BEARER)
final class ImProviderController {
    private final ObjectProvider<ImProviderControl> control;
    private final ObjectProvider<ImProviderEnrollmentService> enrollments;
    private final ImRequestCodec codec = new ImRequestCodec();

    ImProviderController(ObjectProvider<ImProviderControl> control, ObjectProvider<ImProviderEnrollmentService> enrollments) {
        this.control = control;
        this.enrollments = enrollments;
    }

    @ModelAttribute void noCache(HttpServletResponse response) { response.setHeader("Cache-Control", "no-store"); }

    @GetMapping("/providers")
    @RequirePermission(permissionCode = "im:channel:manage", resourceCode = "im", scope = DataScopeType.ALL)
    WebResponse<List<ImProviderRegistry.ProviderView>> catalog() {
        return WebResponse.success(service().catalog(context()));
    }

    @GetMapping("/provider-channels")
    @RequirePermission(permissionCode = "im:channel:manage", resourceCode = "im", scope = DataScopeType.ALL)
    WebResponse<List<ImProviderControl.View>> channels(@RequestParam(defaultValue = "0") String after,
            @RequestParam(defaultValue = "20") int limit) {
        return WebResponse.success(service().channels(context(), ImRequestCodec.cursor(after), limit));
    }

    @PostMapping("/provider-channels")
    @RequirePermission(permissionCode = "im:channel:manage", resourceCode = "im", scope = DataScopeType.ALL)
    WebResponse<ImProviderControl.View> create(HttpServletRequest request) throws IOException {
        return WebResponse.success(service().create(context(), codec.read(BoundedRequestBodyReader.read(request, 65536),
                ImProviderControl.Create.class)));
    }

    @PostMapping("/provider-channels/{id}/configuration")
    @RequirePermission(permissionCode = "im:channel:manage", resourceCode = "im", scope = DataScopeType.ALL)
    WebResponse<ImProviderControl.View> update(@PathVariable String id, HttpServletRequest request) throws IOException {
        return WebResponse.success(service().update(context(), ImRequestCodec.id(id),
                codec.read(BoundedRequestBodyReader.read(request, 65536), ImProviderControl.Update.class)));
    }

    @GetMapping("/provider-enrollments")
    @RequirePermission(permissionCode = "im:channel:manage", resourceCode = "im", scope = DataScopeType.ALL)
    WebResponse<ImProviderEnrollmentService.View> pending(@RequestParam String provider) {
        return WebResponse.success(enrollment().pending(context(), provider));
    }

    @PostMapping("/provider-enrollments")
    @RequirePermission(permissionCode = "im:channel:manage", resourceCode = "im", scope = DataScopeType.ALL)
    WebResponse<ImProviderEnrollmentService.View> start(HttpServletRequest request) throws IOException {
        return WebResponse.success(enrollment().start(context(), codec.read(BoundedRequestBodyReader.read(request, 4096),
                ImProviderEnrollmentService.Start.class)));
    }

    @PostMapping("/provider-enrollments/{id}/poll")
    @RequirePermission(permissionCode = "im:channel:manage", resourceCode = "im", scope = DataScopeType.ALL)
    WebResponse<ImProviderEnrollmentService.View> poll(@PathVariable String id, HttpServletRequest request) throws IOException {
        return WebResponse.success(enrollment().poll(context(), ImRequestCodec.id(id),
                codec.read(BoundedRequestBodyReader.read(request, 4096), ImProviderEnrollmentService.Poll.class)));
    }

    @PostMapping("/provider-enrollments/{id}/cancel")
    @RequirePermission(permissionCode = "im:channel:manage", resourceCode = "im", scope = DataScopeType.ALL)
    WebResponse<ImProviderEnrollmentService.View> cancel(@PathVariable String id) {
        return WebResponse.success(enrollment().cancel(context(), ImRequestCodec.id(id)));
    }

    private ImProviderEnrollmentService enrollment() {
        var service = enrollments.getIfAvailable();
        if (service == null) { throw new ImException("IM_FEATURE_UNAVAILABLE"); }
        return service;
    }

    private ImProviderControl service() {
        var service = control.getIfAvailable();
        if (service == null) { throw new ImException("IM_FEATURE_UNAVAILABLE"); }
        return service;
    }

    private static SecurityContext context() { return SecurityContextHolder.requireContext(); }
}
