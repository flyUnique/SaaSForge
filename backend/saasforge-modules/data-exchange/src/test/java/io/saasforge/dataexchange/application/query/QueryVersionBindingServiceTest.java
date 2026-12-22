package io.saasforge.dataexchange.application.query;

import io.saasforge.dataexchange.application.datasource.DataSourceConfigurationRevisionService;
import io.saasforge.dataexchange.application.port.ExchangeQueryRepository;
import io.saasforge.dataexchange.application.port.QueryVersionBinding;
import io.saasforge.dataexchange.application.port.QueryVersionBindingRepository;
import io.saasforge.dataexchange.domain.query.ExchangeQueryVersion;
import io.saasforge.security.AppContext;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class QueryVersionBindingServiceTest {
    private final QueryVersionBindingRepository bindings = mock(QueryVersionBindingRepository.class);
    private final ExchangeQueryRepository queries = mock(ExchangeQueryRepository.class);
    private final DataSourceConfigurationRevisionService revisions = mock(DataSourceConfigurationRevisionService.class);
    private final QueryVersionBindingService service = new QueryVersionBindingService(bindings, queries, revisions);

    @Test
    void resolvesOnlyExactBindingInCurrentAppAndRechecksConfiguration() {
        SecurityContext context = context(2L);
        when(bindings.find(2L, 111L)).thenReturn(Optional.of(binding()));
        ExchangeQueryVersion version = mock(ExchangeQueryVersion.class);
        when(version.dataSourceVersionId()).thenReturn(211L);
        when(queries.findVersion(2L, 41L, 111L)).thenReturn(Optional.of(version));
        var result = service.resolve(context, 111L).orElseThrow();
        assertThat(result.configRevisionId()).isEqualTo(311L);
        assertThat(result.bindingDigest()).isEqualTo("a".repeat(64));
        verify(revisions).verifyBound(context, 311L, 211L);
        assertThat(service.resolve(context(3L), 111L)).isEmpty();
        verify(bindings).find(3L, 111L);
    }

    @Test
    void aTenantQueryBindingUsesTheTrustedRuntimeTenantAndRejectsTheSameAppOtherTenant() {
        var caller = context(2L);
        var version = ExchangeQueryVersion.draft(111L, 101L, 1,
                io.saasforge.dataexchange.domain.common.ExchangeConfigSource.ONLINE, "select 1 as count",
                io.saasforge.dataexchange.domain.query.QueryDataScope.PLATFORM, 201L, 211L, "b".repeat(64),
                null, "{}", "[]", 31, 23, 701L, Instant.EPOCH);
        when(bindings.find(2L, 111L)).thenReturn(Optional.of(binding()));
        when(queries.findVersion(2L, 41L, 111L)).thenReturn(Optional.of(version));
        assertThat(service.resolve(caller, 111L).orElseThrow().configRevisionId()).isEqualTo(311L);
        var otherTenant = new SecurityContext(new TenantContext(42L, "other", "ORGANIZATION", "Other", 1L),
                caller.appContext(), caller.actor(), caller.roleCodes(), caller.permissionCodes(), caller.dataScopes(), caller.traceId());
        assertThatThrownBy(() -> service.resolve(otherTenant, 111L)).hasMessage("QUERY_VERSION_BINDING_MISMATCH");
    }

    @Test
    void rejectsMismatchedSourceAndDriftRatherThanFallingBackToCurrent() {
        SecurityContext context = context(2L);
        when(bindings.find(2L, 111L)).thenReturn(Optional.of(binding()));
        ExchangeQueryVersion version = mock(ExchangeQueryVersion.class);
        when(version.dataSourceVersionId()).thenReturn(999L);
        when(queries.findVersion(2L, 41L, 111L)).thenReturn(Optional.of(version));
        assertThatThrownBy(() -> service.resolve(context, 111L)).hasMessage("QUERY_VERSION_BINDING_MISMATCH");
        verifyNoInteractions(revisions);
        when(version.dataSourceVersionId()).thenReturn(211L);
        doThrow(new IllegalStateException("DATA_SOURCE_CONFIG_REVISION_DRIFT"))
                .when(revisions).verifyBound(context, 311L, 211L);
        assertThatThrownBy(() -> service.resolve(context, 111L)).hasMessage("DATA_SOURCE_CONFIG_REVISION_DRIFT");
    }

    @Test
    void preservesUnboundQueriesAndRejectsInvalidIdentity() {
        assertThat(service.resolve(context(2L), 111L)).isEmpty();
        verifyNoInteractions(queries, revisions);
        assertThatThrownBy(() -> service.resolve(context(2L), 0L)).isInstanceOf(IllegalArgumentException.class);
    }

    private static QueryVersionBinding binding() {
        return new QueryVersionBinding(111L, 211L, 311L, "a".repeat(64), 701L, Instant.EPOCH);
    }

    private static SecurityContext context(Long appId) {
        return new SecurityContext(new TenantContext(41L, "tenant", "INTERNAL", "Tenant", 1L),
                new AppContext(appId, "app" + appId, "App", 1L),
                new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, 701L, "User", "INTERNAL"),
                Set.of(), Set.of(), List.of(), "1".repeat(32));
    }
}
