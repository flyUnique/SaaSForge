package io.saasforge.iam.application;

import io.saasforge.iam.port.IamAccessRepository;
import io.saasforge.iam.port.IamAppRepository;
import io.saasforge.iam.port.IamOrganizationRepository;
import io.saasforge.iam.port.IamTenantCandidate;
import io.saasforge.iam.port.IamTenantCandidatePage;
import io.saasforge.iam.port.IamTenantRepository;
import io.saasforge.iam.port.IamUserRepository;
import io.saasforge.iam.port.IamUserTenantRepository;
import io.saasforge.security.AppContext;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.Test;

import java.util.Collections;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class IamTenantCandidatesServiceTest {
    private final IamTenantRepository repository = mock(IamTenantRepository.class);
    private final IamTenantManagementService service = new IamTenantManagementService(repository,
                mock(IamAppRepository.class),
                mock(IamUserTenantRepository.class),
                mock(IamUserRepository.class),
                mock(IamOrganizationRepository.class),
                mock(IamAccessRepository.class),
                mock(IamAccessManagementService.class),
                mock(IamOrganizationManagementService.class),
                org.mockito.Mockito.mock(io.saasforge.iam.port.IamTenantAppInitializationTrigger.class),
                List.of(),
                () -> 9001L,
                java.time.Clock.systemUTC());

    @Test
    void usesTrustedCurrentAppAndNormalizesSearchAndHydrationIds() {
        var candidate = new IamTenantCandidate(2098227000000000002L, "acme", "Acme", true);
        when(repository.pageCandidates(22L, "Acme", List.of(candidate.tenantId()), 20L, 20))
                .thenReturn(new IamTenantCandidatePage(List.of(candidate), 1));
        assertThat(service.searchTenantCandidates(context("ADMIN", 22L), " Acme ",
                List.of(candidate.tenantId(), candidate.tenantId()), 2, 20).items()).containsExactly(candidate);
    }

    @Test
    void rejectsNonAdminAndUnboundedQueriesBeforeReadingTenants() {
        assertThatThrownBy(() -> service.searchTenantCandidates(context("PLATFORM", 22L), null, null, 1, 20))
                .isInstanceOf(IamTenantManagementException.class);
        assertThatThrownBy(() -> service.searchTenantCandidates(context("ADMIN", 22L), null, null, 1, 101))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.searchTenantCandidates(context("ADMIN", 22L), null, Collections.nCopies(101, 1L), 1, 20))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.searchTenantCandidates(context("ADMIN", 22L), null, List.of(0L), 1, 20))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.searchTenantCandidates(context("ADMIN", 22L), "a".repeat(101), null, 1, 20))
                .isInstanceOf(IllegalArgumentException.class);
        verifyNoInteractions(repository);
    }

    private SecurityContext context(String tenantType, Long appId) {
        return new SecurityContext(new TenantContext(1L, "admin", tenantType, "Admin", 0L),
                new AppContext(appId, "app", "App", 0L), new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, 50L, "User", "INTERNAL"),
                Set.of(), Set.of("iam:tenant:read"), List.of(), "tenant-candidate-test");
    }
}
