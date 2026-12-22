package io.saasforge.app.web.security;

import io.saasforge.security.AuthenticationMethod;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.web.method.HandlerMethod;

import java.lang.annotation.Annotation;
import java.util.Arrays;
import java.util.Set;

public final class EndpointSecurityPolicyResolver {

    public EndpointSecurityPolicy resolve(Object handler) {
        if (!(handler instanceof HandlerMethod handlerMethod)) {
            return new EndpointSecurityPolicy(false, Set.of(), Set.of(AuthenticationMethod.BEARER), null, null, null);
        }
        PublicApi publicApi = find(handlerMethod, PublicApi.class);
        RequirePrincipal principal = find(handlerMethod, RequirePrincipal.class);
        AllowAuthenticationMethods methods = find(handlerMethod, AllowAuthenticationMethods.class);
        AllowAsyncJobWriteback writeback = AnnotatedElementUtils.findMergedAnnotation(
                handlerMethod.getMethod(),
                AllowAsyncJobWriteback.class
        );
        return new EndpointSecurityPolicy(
                publicApi != null,
                principal == null ? Set.of() : Set.copyOf(Arrays.asList(principal.value())),
                methods == null
                        ? Set.of(AuthenticationMethod.BEARER)
                        : Set.copyOf(Arrays.asList(methods.value())),
                writeback == null ? null : writeback.value(),
                find(handlerMethod, RequireTenantType.class),
                find(handlerMethod, RequirePermission.class)
        );
    }

    private static <A extends Annotation> A find(HandlerMethod handlerMethod, Class<A> annotationType) {
        A methodAnnotation = AnnotatedElementUtils.findMergedAnnotation(
                handlerMethod.getMethod(),
                annotationType
        );
        if (methodAnnotation != null) {
            return methodAnnotation;
        }
        return AnnotatedElementUtils.findMergedAnnotation(handlerMethod.getBeanType(), annotationType);
    }
}
