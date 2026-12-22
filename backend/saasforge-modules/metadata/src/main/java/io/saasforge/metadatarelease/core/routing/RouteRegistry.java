package io.saasforge.metadatarelease.core.routing;

import io.saasforge.metadatarelease.port.routing.RouteResource;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** An empty registry is valid and enables no business resources. Duplicate authorities fail at startup. */
public final class RouteRegistry {
    private final Map<String, RouteResource> resources;
    public RouteRegistry(List<RouteResource> resources) {
        Map<String, RouteResource> registered = new LinkedHashMap<>();
        for (RouteResource resource : List.copyOf(resources)) {
            var descriptor = Objects.requireNonNull(resource.descriptor(), "descriptor");
            if (registered.putIfAbsent(descriptor.resourceType(), resource) != null) throw RouteChecks.bad("Duplicate routing resource registration");
        }
        this.resources = Map.copyOf(registered);
    }
    public boolean registered(String type) { return resources.containsKey(type); }
    public RouteResource require(String type) {
        RouteResource resource = resources.get(type);
        if (resource == null) throw RouteChecks.unavailable("RESOURCE_UNREGISTERED");
        return resource;
    }
}
