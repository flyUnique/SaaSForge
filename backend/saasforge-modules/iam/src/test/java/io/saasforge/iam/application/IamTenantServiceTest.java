package io.saasforge.iam.application;

import io.saasforge.iam.core.tenant.IamTenant;
import io.saasforge.iam.core.tenant.IamTenantIsolationMode;
import io.saasforge.iam.core.tenant.IamTenantStatus;
import io.saasforge.iam.core.tenant.IamTenantType;
import io.saasforge.iam.port.IamTenantRepository;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class IamTenantServiceTest {
    private final IamTenantRepository repository = mock(IamTenantRepository.class);
    private final IamTenantService service = new IamTenantService(repository);

    @Test
    void missingTenantIsRejectedBeforeRepositoryAccess() {
        assertThatThrownBy(() -> service.requireActiveTenantContext(null))
                .isInstanceOf(IamAuthenticationException.class).hasMessage("tenant is required");
        verifyNoInteractions(repository);
    }

    @Test
    void explicitTenantsAreResolvedIndependently() {
        for (long id : new long[]{11L, 22L}) {
            when(repository.findById(id)).thenReturn(Optional.of(new IamTenant(
                    id, "tenant-" + id, "Tenant " + id, IamTenantType.ORGANIZATION,
                    IamTenantStatus.ACTIVE, IamTenantIsolationMode.SHARED_SCHEMA,
                    Instant.parse("2026-10-01T00:00:00Z"), Instant.parse("2026-10-01T00:00:00Z"))));
            assertThat(service.requireActiveTenantContext(id).tenantId()).isEqualTo(id);
            verify(repository).findById(id);
        }
    }
}
