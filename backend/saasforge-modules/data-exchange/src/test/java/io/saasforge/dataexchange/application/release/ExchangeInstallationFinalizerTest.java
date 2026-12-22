package io.saasforge.dataexchange.application.release;

import io.saasforge.metadata.MetadataScope;

import io.saasforge.dataexchange.application.common.ExchangeResourceType;
import io.saasforge.dataexchange.application.port.ExchangeDataSourceRepository;
import io.saasforge.dataexchange.application.port.ExchangeInstallationCandidateRepository;
import io.saasforge.dataexchange.application.port.ExchangeQueryRepository;
import io.saasforge.dataexchange.application.port.ExchangeTemplateRepository;
import io.saasforge.dataexchange.application.port.QueryVersionBindingRepository;
import io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort;
import io.saasforge.metadata.installation.NativeInstallationReference;
import io.saasforge.metadata.installation.NativeMetadataOwner;
import io.saasforge.security.AppContext;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityActor;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.time.Clock;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class ExchangeInstallationFinalizerTest {
    @ParameterizedTest
    @EnumSource(ExchangeResourceType.class)
    void updatingACandidateDoesNotGrantNativePublicationAuthority(ExchangeResourceType type) {
        var owner = new NativeMetadataOwner(MetadataScope.TENANT, 11L, 7L);
        var ref = new ExchangeCandidateRef(owner, type, 101L, 111L, new NativeInstallationReference(201L, 3, "a".repeat(64)), 7L, "root");
        var permissions = switch (type) {
            case DATA_SOURCE -> Set.of("data-exchange:data-source:update");
            case QUERY -> Set.of("data-exchange:query:update");
            case TEMPLATE -> Set.of("data-exchange:template:update");
        };
        var caller = new SecurityContext(new TenantContext(7L, "tenant", "ORGANIZATION", "Tenant", 1L),
                new AppContext(11L, "app", "App", 1L), new SecurityActor(PrincipalType.SYS_USER, 701L, "Editor", "INTERNAL"),
                Set.of(), permissions, List.of(), "editor");
        var authority = mock(MetadataOwnerAuthorizationPort.class);
        when(authority.requireAllowed(any(), any(), any())).thenReturn(new MetadataOwnerAuthorizationPort.Authorization(owner, "tenant", false));
        var candidates = mock(ExchangeInstallationCandidateRepository.class);
        var validation = mock(ExchangeInstallationValidationService.class);
        var service = new ExchangeInstallationFinalizer(candidates, validation, mock(ExchangeDataSourceRepository.class),
                mock(ExchangeQueryRepository.class), mock(ExchangeTemplateRepository.class), mock(QueryVersionBindingRepository.class), authority, Clock.systemUTC());
        assertThatThrownBy(() -> service.finalizeApprovedCandidate(caller, ref, "b".repeat(64),
                new ExchangeInstallationFinalizer.Head(null, false, "c".repeat(64), "d".repeat(64), false),
                ExchangeInstallationFinalizer.Disposition.CURRENT, false)).hasMessage("EXCHANGE_INSTALLATION_CONTEXT_DENIED");
        verifyNoInteractions(candidates, validation);
    }
}
