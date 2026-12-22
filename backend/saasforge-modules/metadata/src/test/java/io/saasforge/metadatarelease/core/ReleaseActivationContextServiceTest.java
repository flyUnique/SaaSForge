package io.saasforge.metadatarelease.core;

import io.saasforge.metadatarelease.core.model.ArtifactKey;
import io.saasforge.metadatarelease.core.model.ArtifactRef;
import io.saasforge.metadatarelease.core.model.EnvironmentRequirement;
import io.saasforge.metadatarelease.core.model.InstallationState;
import io.saasforge.metadatarelease.core.model.PortableArtifact;
import io.saasforge.metadatarelease.core.model.ReleaseAccess;
import io.saasforge.metadatarelease.core.model.ReleaseActor;
import io.saasforge.metadatarelease.core.model.ReleaseBundle;
import io.saasforge.metadatarelease.core.routing.RouteModels;
import io.saasforge.metadatarelease.core.routing.RouteRegistry;
import io.saasforge.metadatarelease.port.ReleaseInstallationRepository;
import io.saasforge.metadatarelease.port.routing.RouteResource;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.security.AppContext;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.Test;
import java.util.List;
import java.util.Map;
import java.util.Set;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.doThrow;

class ReleaseActivationContextServiceTest {
    private final ReleasePreflightService preflights=mock(ReleasePreflightService.class);
    private final ReleaseInstallationRepository installations=mock(ReleaseInstallationRepository.class);
    private final RouteResource resource=mock(RouteResource.class);
    @Test void onlyRegisteredResourcesExposeARealRouteTargetAndRunNativeReadAuthorization() {
        when(resource.descriptor()).thenReturn(new RouteModels.Descriptor("REPORT_VERSION","Report",true,List.of(),List.of(),Set.of(MetadataScope.APP)));
        var service=new ReleaseActivationContextService(preflights,installations,new RouteRegistry(List.of(resource)),"test");
        var access=access(11L);seed(access,"REPORT_VERSION");
        var result=service.get(access,101L);
        assertThat(result.routes()).hasSize(1);
        assertThat(result.routes().getFirst().identity().appId()).isEqualTo(11L);
        assertThat(result.routes().getFirst().candidate()).isNull();
        verify(resource).requireAccess(eq(access.securityContext()),eq(result.routes().getFirst().identity()),eq(RouteModels.Action.READ));
        doThrow(new IllegalStateException("native denied")).when(resource).requireAccess(any(),any(),any());
        assertThatThrownBy(()->service.get(access,101L)).hasMessage("native denied");
    }
    @Test void nonRoutingRootsKeepNativeApplicationAndDoNotInventAnExecutableCurrent() {
        var service=new ReleaseActivationContextService(preflights,installations,new RouteRegistry(List.of()),"test");
        for(var app:List.of(11L,12L)) {var access=access(app);seed(access,"WORKFLOW_TEMPLATE");var result=service.get(access,101L);assertThat(result.routes()).isEmpty();assertThat(result.roots()).hasSize(1);assertThat(result.installation().appId()).isEqualTo(app);}
    }

    @Test
    void preservesTheSourceResourceCodeSeparatelyFromTheOpaqueDependencyKey() {
        var service = new ReleaseActivationContextService(preflights, installations, new RouteRegistry(List.of()), "test");
        var access = access(11L);
        seed(access, "REPORT_VERSION");
        var report = new ArtifactRef(new ArtifactKey("REPORT_VERSION", "APP", access.appCode(), null, "sales"),
                "dev", "v1", "d".repeat(64));
        var source = new ArtifactRef(new ArtifactKey("EXCHANGE_DATA_SOURCE", "APP", access.appCode(), null, "sales-db"),
                "dev", "v1", "e".repeat(64));
        String logicalKey = "configuration:" + "f".repeat(64);
        var requirement = new EnvironmentRequirement(logicalKey, "EXCHANGE_DATA_SOURCE", "{}", "a".repeat(64));
        var artifact = new PortableArtifact(source, 1, "{}", List.of(), List.of(requirement), List.of(), List.of());
        when(installations.loadBundle(access.appId(), 201L)).thenReturn(
                new ReleaseBundle(2, "bundle", List.of(report), List.of(artifact), "b".repeat(64)));

        assertThat(service.get(access, 101L).environmentRequirements())
                .extracting("logicalKey", "kind", "sourceResourceCode")
                .containsExactly(tuple(logicalKey, "EXCHANGE_DATA_SOURCE", "sales-db"));
    }
    private void seed(ReleaseAccess access,String type) {
        when(preflights.installation(access,101L)).thenReturn(new ReleaseInstallationRepository.InstallationRecord(101L,access.appId(),201L,InstallationState.RECEIVED,1,"a".repeat(64),"b".repeat(64),"c".repeat(64),1,7L));
        var root=new ArtifactRef(new ArtifactKey(type,"APP",access.appCode(),null,"sales"),"dev","v1","d".repeat(64));
        when(installations.loadBundle(access.appId(),201L)).thenReturn(new ReleaseBundle(2,"bundle",List.of(root),List.of(),"e".repeat(64)));
        when(installations.findPublicationSummaries(eq(access.appId()),any(),eq("test"),eq(false))).thenReturn(Map.of());
    }
    private static ReleaseAccess access(long app) {
        var context=new SecurityContext(new TenantContext(7L,"tenant7","INTERNAL","Tenant",1),new AppContext(app,"app"+app,"App",1),new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER,31L,"operator","INTERNAL"),Set.of(),Set.of(ReleasePreflightService.READ_PERMISSION),List.of(),"trace");
        return new ReleaseAccess(app,"app"+app,7L,new ReleaseActor(PrincipalType.SYS_USER,31L,null),context);
    }
}
