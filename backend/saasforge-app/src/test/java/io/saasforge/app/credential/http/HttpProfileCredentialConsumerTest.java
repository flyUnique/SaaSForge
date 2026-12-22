package io.saasforge.app.credential.http;

import io.saasforge.app.credential.security.CurrentCredentialUser;

import io.saasforge.credential.core.model.CredentialAuthenticationScheme;
import io.saasforge.credential.core.model.CredentialBinding;
import io.saasforge.credential.core.model.CredentialConsumerRef;
import io.saasforge.credential.core.model.CredentialScope;
import io.saasforge.credential.core.model.CredentialUseContext;
import io.saasforge.credential.core.service.BindCredentialCommand;
import io.saasforge.httpclient.core.model.HttpAuthenticationBinding;
import io.saasforge.httpclient.core.model.HttpAuthType;
import io.saasforge.httpclient.core.model.HttpEndpointProfile;
import io.saasforge.httpclient.port.HttpEndpointProfileRepository;
import io.saasforge.metadata.installation.MetadataMaintenanceActor;
import io.saasforge.security.AppContext;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.Test;

import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class HttpProfileCredentialConsumerTest {
    @Test
    void ordinaryHttpProfileDoesNotAuthorizeNativeSigningScheme() {
        var profiles = mock(HttpEndpointProfileRepository.class);
        var provider = new HttpProfileCredentialConsumer(profiles, mock(CurrentCredentialUser.class), mock(HttpCredentialExecutionAuthority.class));
        var context = SecurityContext.systemExecution(new TenantContext(20L, "t", "ORGANIZATION", "T", 20L),
                new AppContext(10L, "app", "App", 0L), "trace", "async-job:37");
        var endpoint = URI.create("https://example.com");
        var profile = HttpEndpointProfile.create(3L, 10L, 20L, "test", "Test", endpoint, List.of("/*"),
                Set.of("POST"), Set.of(), false, HttpAuthType.NONE, HttpAuthenticationBinding.empty(),
                Duration.ofSeconds(30), Instant.EPOCH, 8L);
        when(profiles.findByIdForUpdate(10L, 20L, 3L)).thenReturn(Optional.of(profile));
        var command = new BindCredentialCommand(new CredentialScope(10L, 20L), 11L,
                new CredentialConsumerRef(provider.consumerType(), 3L), HttpProfileCredentialService.AUTH_PURPOSE,
                endpoint, CredentialAuthenticationScheme.NATIVE_HMAC_SHA256, null, Set.of(), null);

        assertThatThrownBy(() -> provider.authorizeBinding(context, command)).hasMessage("CREDENTIAL_BINDING_MISMATCH");
    }

    @Test
    void rechecksTheActualProfileBindingAndSameOriginPolicyVersion() {
        var profiles = mock(HttpEndpointProfileRepository.class);
        var authority = mock(HttpCredentialExecutionAuthority.class);
        var users = mock(CurrentCredentialUser.class);
        var provider = new HttpProfileCredentialConsumer(profiles,users,authority);
        var scope = new CredentialScope(10L,20L);
        var system = SecurityContext.systemExecution(new TenantContext(20L,"t","ORGANIZATION","T",20L),
                new AppContext(10L,"app","App",0L),"trace","async-job:37");
        var profile = HttpEndpointProfile.create(3L,10L,20L,"test","Test",URI.create("https://example.com"),List.of("/*"),
                Set.of("POST"),Set.of(),false,HttpAuthType.API_KEY,new HttpAuthenticationBinding(7L,null,null),Duration.ofSeconds(30),Instant.EPOCH,8L);
        when(profiles.findByIdForUpdate(10L,20L,3L)).thenReturn(Optional.of(profile));
        var binding = new CredentialBinding(7L,scope,11L,new CredentialConsumerRef(HttpProfileCredentialService.CONSUMER_TYPE,3L),
                HttpProfileCredentialService.AUTH_PURPOSE,"https://example.com:443",CredentialAuthenticationScheme.API_KEY,1,1,null,
                Set.of(),null,CredentialBinding.Status.ACTIVE,0,MetadataMaintenanceActor.system("import:test"),Instant.EPOCH,null,null);
        var use = new CredentialUseContext(system,binding.consumer(),binding.purpose(),URI.create("https://example.com/run"),
                Instant.now().plusSeconds(30),"async-job:37",0L);
        provider.authorizeUse(use,binding);
        verify(authority).authorize(use);
        profile.updateDetails("Changed policy",profile.baseUrl(),profile.allowedPathPatterns(),profile.allowedMethods(),
                profile.allowedHeaderNames(),false,HttpAuthType.API_KEY,profile.authentication(),profile.timeout(),Instant.now(),8L);
        assertThatThrownBy(() -> provider.authorizeUse(use,binding)).hasMessageContaining("CREDENTIAL_CONSUMER_CHANGED");
    }
}
