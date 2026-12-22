package io.saasforge.app.web.security;

import io.saasforge.app.SaaSForgeApplication;
import org.springframework.beans.factory.support.DefaultListableBeanFactory;
import org.springframework.beans.factory.support.RootBeanDefinition;
import org.springframework.core.MethodIntrospector;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.springframework.core.type.classreading.CachingMetadataReaderFactory;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.mvc.method.RequestMappingInfo;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/** Inspect production MVC declarations including conditional providers, without creating their beans. */
public final class ApiEndpointCatalog extends RequestMappingHandlerMapping {

    public record Endpoint(String route, HandlerMethod handler, EndpointSecurityPolicy policy) {
    }

    public static List<Endpoint> discover() throws IOException, ClassNotFoundException {
        return new ApiEndpointCatalog().scan();
    }

    private List<Endpoint> scan() throws IOException, ClassNotFoundException {
        var endpoints = new ArrayList<Endpoint>();
        var resolver = new EndpointSecurityPolicyResolver();
        var beans = new DefaultListableBeanFactory();
        var resources = new PathMatchingResourcePatternResolver();
        var readers = new CachingMetadataReaderFactory(resources);
        var location = SaaSForgeApplication.class.getProtectionDomain().getCodeSource().getLocation();
        for (var resource : resources.getResources(location + "io/saasforge/app/**/*.class")) {
            var metadata = readers.getMetadataReader(resource).getAnnotationMetadata();
            if (!metadata.isAnnotated(Controller.class.getName())) {
                continue;
            }
            var name = metadata.getClassName();
            var controller = Class.forName(name, false, getClass().getClassLoader());
            beans.registerBeanDefinition(name, new RootBeanDefinition(controller));
            var mappings = MethodIntrospector.selectMethods(controller,
                    (MethodIntrospector.MetadataLookup<RequestMappingInfo>) method -> getMappingForMethod(method, controller));
            mappings.forEach((method, mapping) -> {
                var handler = new HandlerMethod(name, beans, null, method);
                var policy = resolver.resolve(handler);
                var verbs = mapping.getMethodsCondition().getMethods();
                if (verbs.isEmpty() || verbs.contains(RequestMethod.OPTIONS) || mapping.getPatternValues().isEmpty()) {
                    throw new AssertionError("Declare a route and explicit business HTTP method for " + handler);
                }
                for (String path : mapping.getPatternValues()) {
                    if (!path.startsWith("/api/v1/")) {
                        throw new AssertionError("Route outside authentication interceptor: " + path);
                    }
                    for (var verb : verbs) {
                        endpoints.add(new Endpoint(verb + " " + path, handler, policy));
                    }
                }
            });
        }
        return List.copyOf(endpoints);
    }
}
