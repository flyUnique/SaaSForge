package io.saasforge.app.metadatarelease.adapter;

import io.saasforge.iam.port.IamTenantRepository;
import io.saasforge.metadatachange.core.MetadataIdentity;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.metadatarelease.core.ReleaseAdmissionService;
import io.saasforge.metadatarelease.core.routing.RouteModels;
import io.saasforge.metadatarelease.port.ReleaseInstallationRepository;
import io.saasforge.reporting.application.common.ReportAccessPolicy;
import io.saasforge.reporting.application.common.ReportingPermissionCodes;
import io.saasforge.reporting.application.port.ReportDefinitionRepository;
import io.saasforge.reporting.application.port.ReportVersionRepository;
import io.saasforge.security.AppContext;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityActor;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class ReportRouteResourceTest {
    private final IamTenantRepository tenants=mock(IamTenantRepository.class);
    private final ReportRouteResource resource=new ReportRouteResource(mock(ReportDefinitionRepository.class),mock(ReportVersionRepository.class),mock(ReportNativeRouteAdapter.class),mock(ReleaseInstallationRepository.class),mock(ReleaseAdmissionService.class),new ReportAccessPolicy(),tenants);
    private final MetadataIdentity owner=new MetadataIdentity(MetadataScope.APP,1L,"REPORT_VERSION","sales");

    @Test void reportVersionIdsRejectNoncanonicalAliasesBeforeLoadingNativeResources() {
        var allowed=context(1L,"ADMIN",Set.of(ReportingPermissionCodes.EXECUTION_RUN));
        for(String version : List.of("01","+1","9223372036854775808","0","-1")) {
            assertThatThrownBy(()->resource.exactVersion(allowed,owner,RouteModels.VersionReference.nativeVersion(version),RouteModels.Purpose.EXECUTE))
                    .as(version).isInstanceOfSatisfying(io.saasforge.error.ApplicationException.class,
                            failure->assertThat(failure.errorCode()).isEqualTo("METADATA_ROUTE_INVALID"));
        }
    }

    @Test void audienceRequiresActiveMembershipInTheTrustedAppForRulesAndExclusion() {
        when(tenants.findActiveTenantIdsByAppId(1L)).thenReturn(Set.of(11L,12L));
        resource.validatePolicy(context(1L,"ADMIN",Set.of(ReportingPermissionCodes.DEFINITION_READ)),owner,policy("11",null),Map.of());
        assertThatThrownBy(()->resource.validatePolicy(context(1L,"ADMIN",Set.of(ReportingPermissionCodes.DEFINITION_READ)),owner,policy("99",null),Map.of())).hasMessageContaining("REPORT_AUDIENCE_NOT_ACTIVE_IN_APP");
        assertThatThrownBy(()->resource.validatePolicy(context(1L,"ADMIN",Set.of(ReportingPermissionCodes.DEFINITION_READ)),owner,policy("11",condition("99")),Map.of())).hasMessageContaining("REPORT_AUDIENCE_NOT_ACTIVE_IN_APP");
        verify(tenants,org.mockito.Mockito.times(3)).findActiveTenantIdsByAppId(1L);
    }
    @Test void frozenFullAudienceIsValidatedWithoutReadingASecondRoster() {
        resource.validatePolicy(context(1L,"ADMIN",Set.of(ReportingPermissionCodes.DEFINITION_READ)),owner,policy("11",null),Map.of("tenant",List.of("11")));
        verifyNoInteractions(tenants);
        assertThatThrownBy(()->resource.validatePolicy(context(1L,"ADMIN",Set.of(ReportingPermissionCodes.DEFINITION_READ)),owner,policy("12",null),Map.of("tenant",List.of("11")))).hasMessageContaining("REPORT_AUDIENCE_NOT_ACTIVE_IN_APP");
    }
    @Test void maintenanceRequiresCurrentModuleAuthorityButDoesNotInventABrowserSession() {
        var allowed=context(1L,"ADMIN",Set.of(ReportingPermissionCodes.DEFINITION_READ));
        assertThat(allowed.sessionId()).isNull();
        resource.requireAccess(allowed,owner,RouteModels.Action.READ);
        assertThatThrownBy(()->resource.requireAccess(context(1L,"ADMIN",Set.of()),owner,RouteModels.Action.SAVE)).hasMessageContaining("REPORT_FORBIDDEN");
        assertThatThrownBy(()->resource.requireAccess(context(1L,"ORG",Set.of(ReportingPermissionCodes.DEFINITION_READ)),owner,RouteModels.Action.SAVE)).hasMessageContaining("REPORT_FORBIDDEN");
        assertThatThrownBy(()->resource.requireExecute(allowed,owner)).isInstanceOfSatisfying(io.saasforge.error.ApplicationException.class,failure->assertThat(failure.errorCode()).isEqualTo("METADATA_ROUTE_REPORT_EXECUTION_DENIED"));
    }
    @Test void registeredReportAuthoritySupportsOnlyItsActualAppOwnership() {
        var allowed=context(1L,"ADMIN",Set.of(ReportingPermissionCodes.DEFINITION_READ,ReportingPermissionCodes.EXECUTION_RUN));
        assertThat(resource.descriptor().scopes()).containsExactly(MetadataScope.APP);
        assertThatThrownBy(()->resource.requireAccess(allowed,new MetadataIdentity(MetadataScope.APP,2L,"REPORT_VERSION","sales"),RouteModels.Action.READ)).isInstanceOfSatisfying(io.saasforge.error.ApplicationException.class,failure->assertThat(failure.errorCode()).isEqualTo("METADATA_ROUTE_APP_MISMATCH"));
        assertThatThrownBy(()->resource.requireAccess(allowed,new MetadataIdentity(MetadataScope.GLOBAL,null,"REPORT_VERSION","sales"),RouteModels.Action.READ)).isInstanceOfSatisfying(io.saasforge.error.ApplicationException.class,failure->assertThat(failure.errorCode()).isEqualTo("METADATA_ROUTE_REPORT_OWNER_UNSUPPORTED"));
        assertThatThrownBy(()->resource.requireAccess(allowed,new MetadataIdentity(MetadataScope.TENANT,1L,11L,"REPORT_VERSION","sales"),RouteModels.Action.READ)).isInstanceOfSatisfying(io.saasforge.error.ApplicationException.class,failure->assertThat(failure.errorCode()).isEqualTo("METADATA_ROUTE_REPORT_OWNER_UNSUPPORTED"));
        assertThatThrownBy(()->resource.requireAccess(allowed,new MetadataIdentity(MetadataScope.APP,1L,"BI_DATASET_VERSION","sales"),RouteModels.Action.READ)).isInstanceOfSatisfying(io.saasforge.error.ApplicationException.class,failure->assertThat(failure.errorCode()).isEqualTo("METADATA_ROUTE_REPORT_OWNER_UNSUPPORTED"));
    }
    private static RouteModels.Policy policy(String tenant,RouteModels.Condition excluded) {
        return new RouteModels.Policy(RouteModels.VersionReference.nativeVersion("21"),"tenant","salt",excluded,List.of(new RouteModels.Rule("pilot",condition(tenant),List.of(new RouteModels.Candidate(RouteModels.VersionReference.nativeVersion("22"),10000)))),null);
    }
    private static RouteModels.Condition condition(String tenant) {return new RouteModels.Condition(RouteModels.Kind.PREDICATE,List.of(),"tenant",RouteModels.Operator.IN,List.of(tenant));}
    private static SecurityContext context(long app,String tenantType,Set<String> permissions) {return new SecurityContext(new TenantContext(11L,"tenant",tenantType,"Tenant",0),new AppContext(app,"app","App",0),new SecurityActor(PrincipalType.SYS_USER,91L,"User","INTERNAL"),Set.of(),permissions,List.of(),"route-test");}
}
