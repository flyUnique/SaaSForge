package io.saasforge.iam.application;

import io.saasforge.metadata.MetadataScope;

import io.saasforge.metadata.installation.MetadataMaintenanceActor;
import io.saasforge.iam.core.app.IamApp;
import io.saasforge.iam.port.IamAppRepository;
import io.saasforge.metadata.installation.NativeMetadataOwner;
import io.saasforge.security.AppContext;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityActor;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class MetadataOwnerAuthorizationServiceTest {
    private static final String PERMISSION = "metadata-release:installation:install";
    private final IamAuthenticationService authentication = mock(IamAuthenticationService.class);
    private final IamAppRepository apps = mock(IamAppRepository.class);
    private final io.saasforge.iam.port.IamAccessRepository permissions = mock(io.saasforge.iam.port.IamAccessRepository.class);
    private final MetadataOwnerAuthorizationService service = new MetadataOwnerAuthorizationService(authentication,apps,permissions);
    private final AppContext app = new AppContext(11L,"app-a","App A",1L);

    @BeforeEach void registeredApp() {
        when(apps.findByIds(List.of(11L))).thenReturn(List.of(new IamApp(11L,"app-a","App A","ACTIVE")));
        when(permissions.findPermissionForMetadataOwner(org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.anyString())).thenAnswer(call -> java.util.Optional.of(permission(call.getArgument(3), io.saasforge.iam.core.access.IamPermissionStatus.ACTIVE)));
    }
    @Test void disabledCatalogActionCannotBeBypassedBySuperAdministratorRole() {
        var original = context(7L,true,Set.of());
        when(permissions.findPermissionForMetadataOwner(io.saasforge.metadata.MetadataScope.APP,11L,null,PERMISSION))
                .thenReturn(java.util.Optional.of(permission(PERMISSION,io.saasforge.iam.core.access.IamPermissionStatus.DISABLED)));
        assertThatThrownBy(() -> service.requireAllowed(original,new NativeMetadataOwner(MetadataScope.APP,11L,null),PERMISSION))
                .hasMessage("METADATA_OWNER_ACCESS_DENIED");
        verifyNoInteractions(authentication);
    }
    private static io.saasforge.iam.core.access.IamPermission permission(String code, io.saasforge.iam.core.access.IamPermissionStatus status) {
        return new io.saasforge.iam.core.access.IamPermission(null,null,io.saasforge.metadata.MetadataScope.GLOBAL,
                901L,code,"Action",io.saasforge.iam.core.access.IamPermissionType.API,io.saasforge.security.PermissionCode.parse(code).resourceCode(),io.saasforge.security.PermissionCode.parse(code).action(),status,false,
                io.saasforge.iam.core.access.IamApiKeyPermissionRiskLevel.FORBIDDEN,"",java.time.Instant.EPOCH,java.time.Instant.EPOCH, MetadataMaintenanceActor.system("fixture:MetadataOwnerAuthorizationServiceTest"), MetadataMaintenanceActor.system("fixture:MetadataOwnerAuthorizationServiceTest"), 0L);
    }

    @Test void sameTenantAuthorityIsLoadedOncePerCheckAndRevocationAppliesOnTheNextCheck() {
        var original = context(7L, false, Set.of(PERMISSION));
        var owner = new NativeMetadataOwner(MetadataScope.TENANT, 11L, 7L);
        when(authentication.createSecurityContext(31L, 7L, app)).thenReturn(original);
        assertThat(service.requireAllowed(original, owner, PERMISSION).tenantCode()).isEqualTo("tenant-7");
        verify(authentication).createSecurityContext(31L, 7L, app);
        when(authentication.createSecurityContext(31L, 7L, app)).thenReturn(context(7L, false, Set.of()));
        assertThatThrownBy(() -> service.requireAllowed(original, owner, PERMISSION))
                .hasMessage("METADATA_OWNER_ACCESS_DENIED");
        verify(authentication, times(2)).createSecurityContext(31L, 7L, app);
    }

    @Test void sameTenantDataScopeComesFromTheFreshlyAuthorizedProfile() {
        var original = context(7L, true, Set.of());
        var owner = new NativeMetadataOwner(MetadataScope.TENANT, 11L, 7L);
        when(authentication.createSecurityContext(31L, 7L, app))
                .thenReturn(context(7L, false, Set.of("iam:role:read")));
        assertThat(service.hasDataScope(original, owner, "report", io.saasforge.security.DataScopeType.ALL)).isFalse();
        verify(authentication).createSecurityContext(31L, 7L, app);
    }

    @Test void targetTenantRightsAreCheckedIndependentlyWithoutReplacingOriginalContext() {
        var original = context(7L,false,Set.of(PERMISSION));
        when(authentication.createSecurityContext(31L,7L,app)).thenReturn(context(7L,false,Set.of(PERMISSION)));
        when(authentication.createSecurityContext(31L,9L,app)).thenReturn(context(9L,false,Set.of(PERMISSION)));
        var owner = new NativeMetadataOwner(MetadataScope.TENANT,11L,9L);
        var authorized = service.requireAllowed(original,owner,PERMISSION);
        assertThat(authorized.owner()).isEqualTo(owner);
        assertThat(authorized.tenantCode()).isEqualTo("tenant-9");
        verify(authentication).createSecurityContext(31L,9L,app);
        assertThat(original.tenantId()).isEqualTo(7L);
        when(authentication.createSecurityContext(31L,9L,app)).thenReturn(context(9L,false,Set.of()));
        assertThatThrownBy(() -> service.requireAllowed(original,new NativeMetadataOwner(MetadataScope.TENANT,11L,9L),PERMISSION))
                .hasMessage("METADATA_OWNER_ACCESS_DENIED");
    }

    @Test void currentSuperAdministratorAuthorityIsReturnedInsteadOfTheStaleSessionRole() {
        var original = context(7L,true,Set.of());
        var owner = new NativeMetadataOwner(MetadataScope.APP,11L,null);
        when(authentication.createSecurityContext(31L,7L,app)).thenReturn(context(7L,false,Set.of(PERMISSION)));
        assertThat(service.requireAllowed(original,owner,PERMISSION).superAdministrator()).isFalse();
        when(authentication.createSecurityContext(31L,7L,app)).thenReturn(context(7L,true,Set.of()));
        assertThat(service.requireAllowed(original,owner,PERMISSION).superAdministrator()).isTrue();
    }

    @Test void dataScopeSelectionUsesFreshTargetTenantGrantsRatherThanTheOperationTenant() {
        var original = context(7L,false,Set.of("iam:role:read"));
        var target = context(9L,false,Set.of("iam:role:read"));
        target = new SecurityContext(target.tenantContext(),target.appContext(),target.actor(),target.roleCodes(),target.permissionCodes(),
                List.of(new io.saasforge.security.SecurityDataScope("report",io.saasforge.security.DataScopeType.ALL,null)),target.traceId());
        when(authentication.createSecurityContext(31L,7L,app)).thenReturn(original);
        when(authentication.createSecurityContext(31L,9L,app)).thenReturn(target);
        var owner = new NativeMetadataOwner(MetadataScope.TENANT,11L,9L);
        assertThat(service.hasDataScope(original,owner,"report",io.saasforge.security.DataScopeType.ALL)).isTrue();
        assertThat(service.hasDataScope(original,owner,"other",io.saasforge.security.DataScopeType.ALL)).isFalse();
        when(authentication.createSecurityContext(31L,9L,app)).thenReturn(context(9L,false,Set.of("iam:role:read")));
        assertThat(service.hasDataScope(original,owner,"report",io.saasforge.security.DataScopeType.ALL)).isFalse();
        assertThat(original.tenantId()).isEqualTo(7L);
        verify(authentication, times(3)).createSecurityContext(31L, 7L, app);
        verify(authentication, times(3)).createSecurityContext(31L, 9L, app);
    }

    @Test void globalAccessRequiresCurrentAndOriginalSuperAdministratorRights() {
        var original = context(7L,true,Set.of());
        when(authentication.createSecurityContext(31L,7L,app)).thenReturn(context(7L,false,Set.of(PERMISSION)));
        assertThatThrownBy(() -> service.requireAllowed(original,new NativeMetadataOwner(MetadataScope.GLOBAL,null,null),PERMISSION))
                .hasMessage("METADATA_OWNER_ACCESS_DENIED");
        when(authentication.createSecurityContext(31L,7L,app)).thenReturn(context(7L,true,Set.of()));
        service.requireAllowed(original,new NativeMetadataOwner(MetadataScope.GLOBAL,null,null),PERMISSION);
    }

    @Test void nativeRightsNeverExpandTheOriginalCredentialCapabilitiesOrAnotherApp() {
        assertThatThrownBy(() -> service.requireAllowed(context(7L,false,Set.of()),new NativeMetadataOwner(MetadataScope.APP,11L,null),PERMISSION))
                .hasMessage("METADATA_OWNER_ACCESS_DENIED");
        assertThatThrownBy(() -> service.requireAllowed(context(7L,true,Set.of()),new NativeMetadataOwner(MetadataScope.APP,12L,null),PERMISSION))
                .hasMessage("METADATA_OWNER_ACCESS_DENIED");
        verifyNoInteractions(authentication);
    }

    private SecurityContext context(Long tenant,boolean admin,Set<String> permissions) {
        return new SecurityContext(new TenantContext(tenant,"tenant-"+tenant,"ORGANIZATION","Tenant",1L),app,
                new SecurityActor(PrincipalType.SYS_USER,31L,"User","INTERNAL"),admin ? Set.of("SUPER_ADMIN") : Set.of(),permissions,List.of(),"owner-authority");
    }
}
