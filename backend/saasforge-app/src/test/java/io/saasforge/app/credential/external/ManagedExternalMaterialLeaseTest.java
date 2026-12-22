package io.saasforge.app.credential.external;

import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.credential.core.model.CredentialBinding;
import io.saasforge.credential.core.model.CredentialMaterial;
import io.saasforge.credential.core.model.CredentialUseContext;
import io.saasforge.credential.core.service.CredentialAccessService;
import io.saasforge.credential.core.service.CredentialMaterialLease;
import io.saasforge.credential.core.service.CredentialUsePermit;
import io.saasforge.externalautomation.core.CredentialIdentity;
import io.saasforge.externalautomation.core.ExternalSiteAccount;
import org.junit.jupiter.api.Test;
import java.time.Clock;
import java.time.Instant;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ManagedExternalMaterialLeaseTest {
    @Test void closingTheLeaseReleasesEveryDirectPlaintextReferenceIncludingCompilerGeneratedCaptures() throws Exception {
        var authority = mock(ExternalCredentialAuthority.class);
        var access = mock(CredentialAccessService.class);
        var account = mock(ExternalSiteAccount.class);
        var identity = new CredentialIdentity(41L,1,1);
        var binding = mock(CredentialBinding.class);
        var use = mock(CredentialUseContext.class);
        var owner = mock(CredentialMaterialLease.class);
        var permit = mock(CredentialUsePermit.class);
        when(authority.current(account)).thenReturn(identity); when(authority.requireUsable(account)).thenReturn(binding);
        when(authority.use(any(),eq(account),any())).thenReturn(use);
        when(binding.id()).thenReturn(61L); when(binding.scheme()).thenReturn(io.saasforge.credential.core.model.CredentialAuthenticationScheme.USERNAME_PASSWORD);
        when(access.openMaterial(eq(use),eq(61L),any())).thenReturn(owner);
        when(owner.material()).thenReturn(new CredentialMaterial.UsernamePassword("fixture-user","synthetic-private-marker"));
        when(owner.permit()).thenReturn(permit); when(permit.expiresAt()).thenReturn(Instant.now().plusSeconds(60));
        var bridge = new ManagedExternalAccountCredentials(authority,mock(io.saasforge.credential.port.CredentialRepository.class),
                mock(io.saasforge.credential.port.CredentialBindingRepository.class),mock(io.saasforge.credential.core.service.CredentialBindingService.class),
                access,mock(io.saasforge.credential.core.service.OAuthTokenService.class),new io.saasforge.credential.adapter.crypto.CredentialMaterialCodec(new tools.jackson.databind.json.JsonMapper()),
                mock(io.saasforge.credential.port.CredentialUnitOfWork.class),new tools.jackson.databind.json.JsonMapper(),Clock.systemUTC());
        var lease = bridge.openForJob(mock(AsyncJob.class),account,identity);
        assertThat(lease.credentialJson()).contains("synthetic-private-marker");
        lease.close();
        assertThatThrownBy(lease::credentialJson).isInstanceOf(RuntimeException.class);
        verify(owner).close();
        for (var field : lease.getClass().getDeclaredFields()) {
            if (field.getType()==String.class) {
                field.setAccessible(true);
                assertThat((String)field.get(lease)).satisfies(value -> assertThat(value==null || !value.contains("synthetic-private-marker")).isTrue());
            }
        }
    }
}
