package io.saasforge.metadatarelease.core;

import io.saasforge.metadatarelease.core.model.BindingValue;
import io.saasforge.metadatarelease.core.model.EnvironmentRequirement;
import io.saasforge.metadatarelease.core.model.InstallationState;
import io.saasforge.metadatarelease.core.model.ResolvedBinding;
import io.saasforge.metadatarelease.port.EnvironmentBindingRepository;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.AbstractPlatformTransactionManager;
import org.springframework.transaction.support.DefaultTransactionStatus;
import org.springframework.transaction.TransactionDefinition;

import java.time.Clock;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class EnvironmentBindingAuthorizationTest {
    private final EnvironmentBindingRepository repository = mock(EnvironmentBindingRepository.class);
    private final EnvironmentBindingRegistry registry = new EnvironmentBindingRegistry(List.of(new TypedEnvironmentBindingTest.TenantResolver()), org.mockito.Mockito.mock(io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort.class));
    private final EnvironmentBindingService service = new EnvironmentBindingService(repository, Clock.systemUTC(), registry, new io.saasforge.metadatarelease.core.InstallationOwnerResolver(org.mockito.Mockito.mock(io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort.class), registry), new TestTransactions(), org.mockito.Mockito.mock(io.saasforge.metadatarelease.port.LiveReleaseAuthorizationPort.class, org.mockito.Mockito.CALLS_REAL_METHODS));

    @org.junit.jupiter.api.BeforeEach void scope() {
        when(repository.operationTenantId(21L, 101L)).thenReturn(java.util.Optional.of(11L));
        when(repository.requirementOwners(eq(21L), eq(101L), anyString())).thenAnswer(call -> java.util.List.of(
                new EnvironmentBindingRepository.RequirementOwner(new io.saasforge.metadatarelease.core.model.ArtifactKey("WORKFLOW_TEMPLATE", "APP", "saasforge", null, "workflow"), repository.requirements(21L,101L,call.getArgument(2)))));
    }

    @Test
    void inventedLogicalKeyCannotResolveOrWriteTargetResources() {
        when(repository.requirements(21L, 101L, "invented")).thenReturn(List.of());
        assertThatThrownBy(() -> service.bind(TypedEnvironmentBindingTest.access(), 101L, "invented",
                new BindingValue.Tenant(17L), 0)).hasMessage("ENVIRONMENT_BINDING_REQUIREMENT_NOT_FOUND");
        verify(repository, never()).lockInstallation(anyLong(), anyLong());
    }

    @Test
    void requestedKindMustMatchAllImmutableRequirementsBeforeLocking() {
        when(repository.requirements(21L, 101L, "tenant:source")).thenReturn(List.of(TypedEnvironmentBindingTest.requirement()));
        assertThatThrownBy(() -> service.bind(TypedEnvironmentBindingTest.access(), 101L, "tenant:source",
                new BindingValue.DataSource(1L, 2L), 0)).hasMessage("ENVIRONMENT_BINDING_KIND_MISMATCH");
        verify(repository, never()).lockInstallation(anyLong(), anyLong());
    }

    @Test
    void staleExpectedRevisionCannotForkAnAlreadyReadyInstallation() {
        when(repository.requirements(21L, 101L, "tenant:source")).thenReturn(List.of(TypedEnvironmentBindingTest.requirement()));
        when(repository.lockInstallation(21L, 101L)).thenReturn(new EnvironmentBindingRepository.InstallationBindingState(
                101L, InstallationState.READY, true, 3, "a".repeat(64)));
        when(repository.currentBindings(21L, 101L)).thenReturn(List.of(new io.saasforge.metadatarelease.core.model.BindingSnapshot(
                201L, 2, "tenant:source", new ResolvedBinding(new BindingValue.Tenant(17L), "revision-1", "c".repeat(64)), "d".repeat(64))));
        assertThatThrownBy(() -> service.bind(TypedEnvironmentBindingTest.access(), 101L, "tenant:source",
                new BindingValue.Tenant(17L), 1)).hasMessage("ENVIRONMENT_BINDING_REVISION_CONFLICT");
        verify(repository, never()).createVariant(any(), anyLong(), anyString(), anyString(), any(), any());
    }

    @Test
    void candidateCannotAppearWhenOneLogicalKeyResolvesToDifferentTargetRevisions() {
        var first = TypedEnvironmentBindingTest.requirement();
        String secondContract = "{\"tenantCode\":\"source\"}";
        var second = new EnvironmentRequirement(first.logicalKey(), first.kind(), secondContract,
                new io.saasforge.metadatarelease.core.json.PortableArtifactJson().digest(secondContract));
        when(repository.requirements(21L, 101L, first.logicalKey())).thenReturn(List.of(first, second));
        var resolver = mock(io.saasforge.metadatarelease.port.EnvironmentBindingResolver.class);
        when(resolver.kind()).thenReturn(BindingValue.Kind.TENANT);
        var value = new BindingValue.Tenant(17L);
        when(resolver.candidates(any(), any(), any())).thenReturn(new io.saasforge.metadatarelease.port.EnvironmentBindingResolver.BindingCandidatePage(
                List.of(new io.saasforge.metadatarelease.port.EnvironmentBindingResolver.BindingCandidate(value, "Tenant", "revision-1")), 20));
        when(resolver.resolve(any(), any(), any())).thenAnswer(invocation -> new ResolvedBinding(value,
                invocation.getArgument(1).equals(first) ? "revision-1" : "revision-2", "a".repeat(64)));
        when(resolver.revalidate(any(), any(), any())).thenReturn(new io.saasforge.metadatarelease.core.model.ValidationReport(List.of(), "a".repeat(64)));
        var candidateService = new EnvironmentBindingService(repository, Clock.systemUTC(),
                new EnvironmentBindingRegistry(List.of(resolver), org.mockito.Mockito.mock(io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort.class)), new io.saasforge.metadatarelease.core.InstallationOwnerResolver(org.mockito.Mockito.mock(io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort.class), new EnvironmentBindingRegistry(List.of(resolver), org.mockito.Mockito.mock(io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort.class))), new TestTransactions(), org.mockito.Mockito.mock(io.saasforge.metadatarelease.port.LiveReleaseAuthorizationPort.class, org.mockito.Mockito.CALLS_REAL_METHODS));
        var original = TypedEnvironmentBindingTest.access();
        var context = original.securityContext();
        var readContext = new io.saasforge.security.SecurityContext(context.tenantContext(), context.appContext(), context.actor(),
                context.roleCodes(), java.util.Set.of(EnvironmentBindingService.READ_PERMISSION), context.dataScopes(), context.traceId());
        var readAccess = new io.saasforge.metadatarelease.core.model.ReleaseAccess(original.appId(), original.appCode(), original.operationTenantId(), original.actor(), readContext);
        var page = candidateService.candidates(readAccess, 101L, first.logicalKey(),
                new io.saasforge.metadatarelease.port.EnvironmentBindingResolver.CandidateQuery(0, 20, ""));
        assertThat(page.items()).isEmpty();
        assertThat(page.nextOffset()).isEqualTo(20);
    }

    static final class TestTransactions extends AbstractPlatformTransactionManager {
        @Override protected Object doGetTransaction() { return new Object(); }
        @Override protected void doBegin(Object transaction, TransactionDefinition definition) { }
        @Override protected void doCommit(DefaultTransactionStatus status) { }
        @Override protected void doRollback(DefaultTransactionStatus status) { }
    }
}
