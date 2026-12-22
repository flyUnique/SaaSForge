package io.saasforge.app.credential.http;

import io.saasforge.app.credential.security.CurrentCredentialUser;

import io.saasforge.credential.core.model.CredentialAuthenticationScheme;
import io.saasforge.credential.core.model.CredentialBinding;
import io.saasforge.credential.core.model.CredentialConsumerRef;
import io.saasforge.credential.core.model.CredentialKind;
import io.saasforge.credential.core.model.CredentialRecord;
import io.saasforge.credential.core.model.CredentialScope;
import io.saasforge.credential.core.model.CredentialStatus;
import io.saasforge.credential.port.CredentialBindingRepository;
import io.saasforge.credential.port.CredentialRepository;
import io.saasforge.httpclient.core.model.HttpAuthenticationBinding;
import io.saasforge.httpclient.core.model.HttpAuthType;
import io.saasforge.metadata.installation.MetadataMaintenanceActor;
import io.saasforge.security.AppContext;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityActor;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.Test;

import java.net.URI;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ManagedHttpProfilePolicyTest {
    private final CredentialScope scope = new CredentialScope(10L, 20L);
    private final SecurityContext user = new SecurityContext(new TenantContext(20L,"t","ORGANIZATION","T",20L),
            new AppContext(10L,"app","App",0L),new SecurityActor(PrincipalType.SYS_USER,8L,"U","INTERNAL"),
            Set.of(),Set.of("http-client:profile:write","credential:material:use"),List.of(),"trace").withSessionId(9L);
    private final CredentialRepository credentials = mock(CredentialRepository.class);
    private final CredentialBindingRepository bindings = mock(CredentialBindingRepository.class);
    private final CurrentCredentialUser authority = mock(CurrentCredentialUser.class);
    private final ManagedHttpProfilePolicy policy = new ManagedHttpProfilePolicy(credentials,bindings,authority,Clock.systemUTC());

    @Test
    void locksAllOwnersInAscendingOrderBeforeAnyBinding() {
        var first = binding(7L, 11L, 3L);
        var old = binding(9L, 55L, 3L);
        when(bindings.find(scope,7L)).thenReturn(Optional.of(first));
        when(bindings.find(scope,9L)).thenReturn(Optional.of(old));
        when(bindings.findForUpdate(scope,7L)).thenReturn(Optional.of(first));
        when(bindings.findForUpdate(scope,9L)).thenReturn(Optional.of(old));
        when(credentials.findForUpdate(scope,11L)).thenReturn(Optional.of(root(11L)));
        when(credentials.findForUpdate(scope,55L)).thenReturn(Optional.of(root(55L)));
        policy.lockCredentialOwners(user,new HttpAuthenticationBinding(9L,null,null),new HttpAuthenticationBinding(7L,null,null));
        var order = inOrder(credentials,bindings);
        order.verify(credentials).findForUpdate(scope,11L);
        order.verify(credentials).findForUpdate(scope,55L);
        order.verify(bindings).findForUpdate(scope,7L);
        order.verify(bindings).findForUpdate(scope,9L);
    }

    @Test
    void refusesABindingOwnedByAnotherProfileOrOrigin() {
        when(authority.require(any(),any(String[].class))).thenReturn(user);
        when(credentials.find(scope,11L)).thenReturn(Optional.of(root(11L)));
        when(bindings.find(scope,7L)).thenReturn(Optional.of(binding(7L,11L,4L)));
        var selected = new HttpAuthenticationBinding(7L,null,null);
        assertThatThrownBy(() -> policy.validateBindings(user,3L,URI.create("https://example.com"),HttpAuthType.API_KEY,selected))
                .hasMessageContaining("CREDENTIAL_BINDING_MISMATCH");
        when(bindings.find(scope,7L)).thenReturn(Optional.of(binding(7L,11L,3L)));
        assertThatThrownBy(() -> policy.validateBindings(user,3L,URI.create("https://example.com:8443"),HttpAuthType.API_KEY,selected))
                .hasMessageContaining("CREDENTIAL_BINDING_MISMATCH");
    }

    private CredentialBinding binding(Long id,Long owner,Long profile) {
        return new CredentialBinding(id,scope,owner,new CredentialConsumerRef(HttpProfileCredentialService.CONSUMER_TYPE,profile),
                HttpProfileCredentialService.AUTH_PURPOSE,"https://example.com:443",CredentialAuthenticationScheme.API_KEY,1,1,null,
                Set.of(),null,CredentialBinding.Status.ACTIVE,0,MetadataMaintenanceActor.from(user),Instant.EPOCH,null,null);
    }
    private CredentialRecord root(Long id) {
        var actor = MetadataMaintenanceActor.from(user);
        return new CredentialRecord(id,scope,"key"+id,"Key",CredentialKind.API_KEY,CredentialStatus.ACTIVE,1,1,0,null,actor,Instant.EPOCH,actor,Instant.EPOCH);
    }
}
