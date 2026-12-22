package io.saasforge.app.metadatarelease.adapter;

import io.saasforge.metadatachange.core.MetadataIdentity;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.ResourceKey;
import io.saasforge.metadatarelease.core.model.ReleaseAccess;
import io.saasforge.metadatarelease.core.routing.RouteRegistry;
import io.saasforge.metadatarelease.core.routing.RouteService;
import io.saasforge.metadatarelease.port.MetadataApplicationRoutePort;
import java.util.List;

public final class MetadataApplicationRouteAdapter implements MetadataApplicationRoutePort {
    private final RouteRegistry registry;
    private final RouteService routes;
    public MetadataApplicationRouteAdapter(RouteRegistry registry,RouteService routes) { this.registry=registry;this.routes=routes; }
    public List<RootVersion> versions(ReleaseAccess access,List<ResourceKey> roots) {
        return identities(access,roots).stream().map(i->new RootVersion(i,routes.rootVersion(i))).toList();
    }
    public void lockRoots(ReleaseAccess access,List<ResourceKey> roots,List<RootVersion> expected) {
        var actual=identities(access,roots);
        if(!actual.equals(expected.stream().map(RootVersion::identity).toList())) throw MetadataApplicationSupport.conflict("ROUTE_ROOT_CHANGED");
        actual.forEach(routes::lockRoot);
        expected.forEach(v->{if(routes.rootVersion(v.identity())!=v.version()) throw MetadataApplicationSupport.conflict("ROUTE_VERSION_CHANGED");});
    }
    public void nativeCurrent(ReleaseAccess access,List<RootVersion> expected,Long applicationId) {
        expected.forEach(v->routes.nativeCurrent(access.securityContext(),v.identity(),v.version(),"metadata-application:"+applicationId));
    }
    private List<MetadataIdentity> identities(ReleaseAccess access,List<ResourceKey> roots) {
        return roots.stream().filter(r->registry.registered(r.resourceType())).map(r->new MetadataIdentity(r.owner().scope(),r.owner().appId(),r.owner().tenantId(),r.resourceType(),r.resourceCode()))
                .distinct().sorted(java.util.Comparator.comparing(MetadataIdentity::toString)).toList();
    }
}
