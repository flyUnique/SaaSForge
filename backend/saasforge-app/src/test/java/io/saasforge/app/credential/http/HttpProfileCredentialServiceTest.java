package io.saasforge.app.credential.http;

import io.saasforge.credential.core.service.CredentialBindingService;
import io.saasforge.credential.port.CredentialBindingRepository;
import io.saasforge.credential.port.CredentialRepository;
import io.saasforge.httpclient.core.model.HttpAuthOptions;
import io.saasforge.httpclient.core.model.HttpAuthType;
import io.saasforge.httpclient.core.model.HttpEndpointProfile;
import io.saasforge.httpclient.core.service.HttpEndpointProfileService;
import io.saasforge.httpclient.port.HttpEndpointProfileRepository;
import io.saasforge.security.AppContext;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityActor;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.Test;

import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class HttpProfileCredentialServiceTest {
    private final HttpEndpointProfileService profiles = mock(HttpEndpointProfileService.class);
    private final HttpEndpointProfileRepository profileRepository = mock(HttpEndpointProfileRepository.class);
    private final CredentialRepository credentials = mock(CredentialRepository.class);
    private final CredentialBindingRepository bindings = mock(CredentialBindingRepository.class);
    private final CredentialBindingService bindingService = mock(CredentialBindingService.class);
    private final HttpProfileCredentialService service = new HttpProfileCredentialService(profiles, profileRepository,
            credentials, bindings, bindingService);

    @Test
    void profileReadPermissionCannotCreateOrChangeAuthentication() {
        assertThatThrownBy(() -> service.create(context(Set.of("http-client:profile:read")), command(0L)))
                .hasMessageContaining("CREDENTIAL_PERMISSION_DENIED");
        verifyNoInteractions(profiles, profileRepository, credentials, bindings, bindingService);
    }

    @Test
    void selectingACredentialRequiresUseAndBindingGrantsBeforeAnyLookup() {
        var command = new SaveHttpProfileCommand("test","Test",URI.create("https://example.com"),List.of("/*"),Set.of("POST"),
                Set.of(),false,HttpAuthType.API_KEY,HttpAuthOptions.empty(),new HttpCredentialSelection(11L,null,null,Set.of(),null),
                Duration.ofSeconds(30),null);
        assertThatThrownBy(() -> service.create(context(Set.of("http-client:profile:write")),command))
                .hasMessageContaining("CREDENTIAL_PERMISSION_DENIED");
        verifyNoInteractions(profiles,profileRepository,credentials,bindings,bindingService);
    }

    @Test
    void aStaleProfileVersionCannotUnbindOrCreateCredentials() {
        var user = context(Set.of("http-client:profile:write"));
        var profile = HttpEndpointProfile.create(3L, 10L, 20L, "test", "Test", URI.create("https://example.com"),
                List.of("/*"), Set.of("POST"), Set.of(), false, HttpAuthType.NONE, null, Duration.ofSeconds(30), Instant.EPOCH, 8L);
        when(profiles.get(10L, 20L, 3L)).thenReturn(profile);
        assertThatThrownBy(() -> service.update(user, 3L, command(1L)))
                .isInstanceOf(io.saasforge.httpclient.core.service.HttpProfileConflictException.class);
        verifyNoInteractions(profileRepository, credentials, bindings, bindingService);
    }

    private SaveHttpProfileCommand command(Long version) {
        return new SaveHttpProfileCommand("test", "Test", URI.create("https://example.com"), List.of("/*"),
                Set.of("POST"), Set.of(), false, HttpAuthType.NONE, HttpAuthOptions.empty(),
                HttpCredentialSelection.empty(), Duration.ofSeconds(30), version);
    }

    private SecurityContext context(Set<String> permissions) {
        return new SecurityContext(new TenantContext(20L, "tenant", "ORGANIZATION", "Tenant", 20L),
                new AppContext(10L, "app", "Application", 0L), new SecurityActor(PrincipalType.SYS_USER, 8L, "User", "INTERNAL"),
                Set.of(), permissions, List.of(), "trace").withSessionId(9L);
    }
}
