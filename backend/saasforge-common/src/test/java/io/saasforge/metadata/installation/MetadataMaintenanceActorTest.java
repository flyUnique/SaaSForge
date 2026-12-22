package io.saasforge.metadata.installation;

import io.saasforge.security.AppContext;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityActor;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class MetadataMaintenanceActorTest {
    private static final TenantContext TENANT = new TenantContext(31L, "tenant", "BUSINESS", "Tenant", 1);
    private static final AppContext APP = new AppContext(11L, "app", "App", 1);

    @Test
    void registeredMaintainerRequiresItsPositiveIdentityAndNoSystemExecutionSource() {
        assertThat(new MetadataMaintenanceActor(PrincipalType.SYS_USER, Long.MAX_VALUE, null).id()).isEqualTo(Long.MAX_VALUE);
        for (Long id : Arrays.asList(null, 0L, -1L)) {
            assertThatThrownBy(() -> new MetadataMaintenanceActor(PrincipalType.SYS_USER, id, null))
                    .isInstanceOf(IllegalArgumentException.class);
        }
        assertThatThrownBy(() -> new MetadataMaintenanceActor(PrincipalType.SYS_USER, 71L, "job:72"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void unregisteredSystemHasNoIdentityAndRequiresAnExplicitRealSource() {
        var actor = MetadataMaintenanceActor.system("migration:fixture:metadata-maintenance");
        assertThat(actor.type()).isEqualTo(PrincipalType.SYSTEM);
        assertThat(actor.id()).isNull();
        assertThat(actor.executionReference()).isEqualTo("migration:fixture:metadata-maintenance");
        for (String source : Arrays.asList(null, "", " ", " job:72", "job:72 ", "job:\n72", "x".repeat(201))) {
            assertThatThrownBy(() -> MetadataMaintenanceActor.system(source)).isInstanceOf(IllegalArgumentException.class);
        }
        assertThatThrownBy(() -> new MetadataMaintenanceActor(PrincipalType.SYSTEM, 71L, "job:72"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void resourceOwnersAndPublicActorsCannotBecomeMetadataMaintainers() {
        for (PrincipalType type : List.of(PrincipalType.CUSTOMER, PrincipalType.ANONYMOUS, PrincipalType.GRANT)) {
            assertThatThrownBy(() -> new MetadataMaintenanceActor(type, 71L, null)).isInstanceOf(IllegalArgumentException.class);
        }
        assertThatThrownBy(() -> MetadataMaintenanceActor.from(SecurityContext.anonymousRequest(TENANT, APP, "trace", "request:test", Set.of())))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> MetadataMaintenanceActor.from(context(PrincipalType.CUSTOMER, AuthenticationMethod.BEARER, null)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void trustedAuthorContextKeepsRequestExecutionProvenanceSeparateFromCurrentMaintainer() {
        var context = context(PrincipalType.SYS_USER, AuthenticationMethod.BEARER, "request:authenticated-author");
        assertThat(MetadataMaintenanceActor.from(context))
                .isEqualTo(new MetadataMaintenanceActor(PrincipalType.SYS_USER, 71L, null));
        assertThat(context.executionReference()).isEqualTo("request:authenticated-author");
    }

    @Test
    void systemFactoryRequiresTheDedicatedTrustedUnregisteredExecutionContext() {
        var context = SecurityContext.systemExecution(TENANT, APP, "trace", "job:72");
        assertThat(MetadataMaintenanceActor.fromSystemExecution(context)).isEqualTo(MetadataMaintenanceActor.system("job:72"));
        assertThatThrownBy(() -> MetadataMaintenanceActor.from(context)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> MetadataMaintenanceActor.fromSystemExecution(context(PrincipalType.SYS_USER, AuthenticationMethod.BEARER, "job:72")))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> MetadataMaintenanceActor.fromSystemExecution(context(PrincipalType.SYSTEM, AuthenticationMethod.BEARER, "job:72")))
                .isInstanceOf(IllegalArgumentException.class);
    }

    private static SecurityContext context(PrincipalType type, AuthenticationMethod authentication, String source) {
        return new SecurityContext(TENANT, APP, Set.of(TENANT.tenantId()),
                new SecurityActor(type, 71L, "Actor", type == PrincipalType.SYS_USER ? "INTERNAL" : null),
                Set.of(), Set.of(), List.of(), null, Set.of(), Set.of(), "trace", authentication, 81L, source);
    }
}
