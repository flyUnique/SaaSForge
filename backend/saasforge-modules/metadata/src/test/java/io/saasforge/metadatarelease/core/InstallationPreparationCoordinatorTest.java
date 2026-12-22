package io.saasforge.metadatarelease.core;

import io.saasforge.metadata.MetadataScope;

import io.saasforge.metadata.installation.NativeMetadataOwner;
import io.saasforge.metadatarelease.core.json.PortableArtifactJson;
import io.saasforge.metadatarelease.core.model.ArtifactKey;
import io.saasforge.metadatarelease.core.model.ArtifactRef;
import io.saasforge.metadatarelease.core.model.GateEvidence;
import io.saasforge.metadatarelease.core.model.InstallScope;
import io.saasforge.metadatarelease.core.model.InstallationMaterial;
import io.saasforge.metadatarelease.core.model.InstallationState;
import io.saasforge.metadatarelease.core.model.MetadataTypeDescriptor;
import io.saasforge.metadatarelease.core.model.PortableArtifact;
import io.saasforge.metadatarelease.core.model.PreparationState;
import io.saasforge.metadatarelease.core.model.PreparedArtifact;
import io.saasforge.metadatarelease.core.model.ReleaseAccess;
import io.saasforge.metadatarelease.core.model.ReleaseActor;
import io.saasforge.metadatarelease.core.model.ReleaseBundle;
import io.saasforge.metadatarelease.core.model.ValidationReport;
import io.saasforge.metadatarelease.port.EnvironmentBindingRepository;
import io.saasforge.metadatarelease.port.InstallationMaterialRepository;
import io.saasforge.metadatarelease.port.MetadataContributor;
import io.saasforge.metadatarelease.port.ReleaseInstallationRepository;
import io.saasforge.security.AppContext;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityActor;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionOperations;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class InstallationPreparationCoordinatorTest {
    private final Instant now = Instant.parse("2026-10-03T06:00:00Z");
    private final PortableArtifactJson json = new PortableArtifactJson();
    private final ReleaseInstallationRepository installations = mock(ReleaseInstallationRepository.class);
    private final EnvironmentBindingRepository bindings = mock(EnvironmentBindingRepository.class);
    private final InstallationMaterialRepository materials = mock(InstallationMaterialRepository.class);
    private final InstallationOwnerResolver owners = mock(InstallationOwnerResolver.class);
    private final EnvironmentBindingRegistry registry = mock(EnvironmentBindingRegistry.class);
    private final ReleaseAttachmentService attachments = mock(ReleaseAttachmentService.class);
    private final io.saasforge.metadatarelease.port.PreparationExecutionPort executionPort = mock(io.saasforge.metadatarelease.port.PreparationExecutionPort.class);
    private final ReleaseBundleService bundleService = mock(ReleaseBundleService.class);
    private final MetadataContributor contributor = mock(MetadataContributor.class);
    private final AtomicBoolean inTransaction = new AtomicBoolean();
    private final AtomicReference<InstallationMaterial> stored = new AtomicReference<>();
    private final NativeMetadataOwner owner = new NativeMetadataOwner(MetadataScope.APP, 11L, null);
    private final SecurityContext security = new SecurityContext(new TenantContext(7L,"operation","INTERNAL","Operation",0),
            new AppContext(11L,"app-a","App A",0),new SecurityActor(PrincipalType.SYS_USER,31L,"Operator","INTERNAL"),
            Set.of(),Set.of(ReleasePreflightService.INSTALL_PERMISSION),List.of(),"prepare-test");
    private final ReleaseAccess access = new ReleaseAccess(11L,"app-a",7L,new ReleaseActor(PrincipalType.SYS_USER,31L,null),security);
    private PortableArtifact artifact;
    private InstallationPreparationCoordinator coordinator;

    @BeforeEach void setUp() {
        var key = new ArtifactKey("WORKFLOW_TEMPLATE","APP","app-a",null,"flow");
        String digest = json.artifactDigest(key,"source","1",1,"{}",List.of(),List.of(),List.of(),List.of());
        artifact = new PortableArtifact(new ArtifactRef(key,"source","1",digest),1,"{}",List.of(),List.of(),List.of(),List.of());
        var roots = List.of(artifact.ref());
        String originKey = json.digestValue(roots);
        var bundle = new ReleaseBundle(2,originKey,roots,List.of(artifact),json.digestValue(Map.of(
                "schemaVersion",2,"originBundleKey",originKey,"roots",roots,"artifacts",List.of(artifact))));
        when(installations.findInstallation(11L,81L)).thenReturn(Optional.of(record(7L,1)));
        when(installations.loadBundle(11L,91L)).thenReturn(bundle);
        when(bindings.currentBindings(11L,81L)).thenReturn(List.of());
        when(bindings.lockInstallation(11L,81L)).thenReturn(new EnvironmentBindingRepository.InstallationBindingState(81L,InstallationState.INSTALLING,false,1,bundle.bundleDigest()));
        when(owners.resolve(eq(access),eq(artifact),any())).thenReturn(owner);
        when(contributor.descriptor()).thenReturn(new MetadataTypeDescriptor("WORKFLOW_TEMPLATE","WORKFLOW_TEMPLATE",Set.of("APP"),1,"1",
                MetadataTypeDescriptor.PreparationMode.PORTABLE_MATERIAL,MetadataTypeDescriptor.RollbackMode.NATIVE_GUARDED));
        when(materials.find(any(),eq(artifact.ref()))).thenAnswer(ignored -> Optional.ofNullable(stored.get()));
        org.mockito.Mockito.doAnswer(invocation -> { assertThat(inTransaction).isTrue(); stored.set(invocation.getArgument(0)); return null; })
                .when(materials).create(any(),any());
        TransactionOperations transactions = new TransactionOperations() {
            @Override public <T> T execute(TransactionCallback<T> action) {
                assertThat(inTransaction.compareAndSet(false,true)).isTrue();
                try { return action.doInTransaction(new SimpleTransactionStatus()); }
                finally { inTransaction.set(false); }
            }
        };
        coordinator = new InstallationPreparationCoordinator(List.of(contributor),installations,bindings,materials,owners,registry,
                attachments,bundleService,executionPort,Clock.fixed(now,ZoneOffset.UTC),() -> 101L,transactions);
    }

    @Test void revocationDuringFirstNativeProbeStopsSecondProbeAndNativeWriteBack() {
        var revoked = new AtomicBoolean();
        var secondProbe = new java.util.concurrent.atomic.AtomicInteger();
        var nativeWrite = new java.util.concurrent.atomic.AtomicInteger();
        org.mockito.Mockito.doAnswer(call -> {
            if (revoked.get()) throw new IllegalStateException("METADATA_RELEASE_EXECUTION_NO_LONGER_CURRENT");
            return null;
        }).when(executionPort).requireCurrent(any(), org.mockito.ArgumentMatchers.anyBoolean());
        when(contributor.prepare(any(), any())).thenAnswer(call -> {
            InstallScope scope = call.getArgument(0);
            var fence = scope.access().requireExecutionFence();
            fence.probe(() -> revoked.set(true));
            fence.probe(() -> secondProbe.incrementAndGet());
            fence.requireCurrent(true);
            nativeWrite.incrementAndGet();
            throw new AssertionError("Revoked native execution continued");
        });
        assertThatThrownBy(() -> coordinator.prepare(access, 81L, 1, 801L, 1, artifact.ref()))
                .hasMessage("METADATA_RELEASE_EXECUTION_NO_LONGER_CURRENT");
        assertThat(secondProbe).hasValue(0);
        assertThat(nativeWrite).hasValue(0);
        verify(materials, never()).recordPreparation(any(), any(), any());
    }

    @Test void successfulWorkerPreparationPreservesOriginalActorAndDoesNotInventApprovalOrNativeIds() {
        when(contributor.prepare(any(),any())).thenAnswer(invocation -> {
            assertThat(inTransaction).isFalse();
            InstallScope scope = invocation.getArgument(0);
            InstallationMaterial material = ((io.saasforge.metadatarelease.core.model.InstallInput)invocation.getArgument(1)).material();
            assertThat(scope.executor()).isEqualTo(new ReleaseActor(PrincipalType.SYSTEM,null,"async-job:801:attempt:1"));
            assertThat(scope.access().securityContext()).isSameAs(security);
            assertThat(material.requestedBy()).isEqualTo(access.actor());
            var pending = new PreparedArtifact(material,MetadataTypeDescriptor.PreparationMode.PORTABLE_MATERIAL,null,
                    Set.of(GateEvidence.Kind.VALIDATION,GateEvidence.Kind.APPROVAL),List.of(),new ValidationReport(List.of(),"e".repeat(64)));
            var evidence = new GateEvidence(301L,GateEvidence.Kind.VALIDATION,pending.subject(),GateEvidence.Outcome.PASSED,"workflow-compiler-v1",
                    scope.executor(),now,now.plusSeconds(600),"f".repeat(64));
            return new PreparedArtifact(material,pending.mode(),null,pending.requiredGates(),List.of(evidence),pending.validation());
        });
        var result = coordinator.prepare(access,81L,1,801L,1,artifact.ref());
        assertThat(result.state(now)).isEqualTo(PreparationState.APPROVAL_REQUIRED);
        assertThat(result.candidate()).isNull();
        verify(materials).recordPreparation(result,new ReleaseActor(PrincipalType.SYSTEM,null,"async-job:801:attempt:1"),now);
    }

    @Test void anotherOperationTenantOrStalePlanIsRejectedBeforeFileOrNativeWork() {
        when(installations.findInstallation(11L,81L)).thenReturn(Optional.of(record(8L,1)));
        assertThatThrownBy(() -> coordinator.prepare(access,81L,1,801L,1,artifact.ref())).hasMessage("METADATA_RELEASE_INSTALLATION_SCOPE_DENIED");
        when(installations.findInstallation(11L,81L)).thenReturn(Optional.of(record(7L,2)));
        assertThatThrownBy(() -> coordinator.prepare(access,81L,1,801L,1,artifact.ref())).hasMessage("METADATA_RELEASE_PLAN_REVISION_CONFLICT");
        verify(contributor,never()).prepare(any(),any());
        verify(attachments,never()).inheritVariantAttachments(any(),any());
    }

    @Test void concurrentPlanChangeCannotPersistNativePreparationProofs() {
        when(contributor.prepare(any(),any())).thenAnswer(invocation -> {
            when(installations.findInstallation(11L,81L)).thenReturn(Optional.of(record(7L,2)));
            return new PreparedArtifact(((io.saasforge.metadatarelease.core.model.InstallInput)invocation.getArgument(1)).material(),MetadataTypeDescriptor.PreparationMode.PORTABLE_MATERIAL,null,
                    Set.of(GateEvidence.Kind.VALIDATION),List.of(),new ValidationReport(List.of(),"e".repeat(64)));
        });
        assertThatThrownBy(() -> coordinator.prepare(access,81L,1,801L,1,artifact.ref())).hasMessage("METADATA_RELEASE_PLAN_REVISION_CONFLICT");
        verify(materials,never()).recordPreparation(any(),any(),any());
    }

    @Test void nativeBindingRevocationDuringPreparationCannotBecomePersistedEvidence() {
        var requirement = FixtureEnvironmentBindings.requirement("data-source");
        var key = artifact.ref().key();
        String digest = json.artifactDigest(key,"source","1",1,"{}",List.of(),List.of(requirement),List.of(),List.of());
        artifact = new PortableArtifact(new ArtifactRef(key,"source","1",digest),1,"{}",List.of(),List.of(requirement),List.of(),List.of());
        var binding = new io.saasforge.metadatarelease.core.model.BindingSnapshot(701L,1,"data-source",
                new io.saasforge.metadatarelease.core.model.ResolvedBinding(new io.saasforge.metadatarelease.core.model.BindingValue.DataSource(501L,601L),
                        "revision-1","d".repeat(64)),"e".repeat(64));
        var installation = record(7L,1);
        when(installations.findInstallation(11L,81L)).thenReturn(Optional.of(new ReleaseInstallationRepository.InstallationRecord(
                installation.id(),installation.appId(),installation.bundleId(),installation.state(),installation.planRevision(),installation.planDigest(),
                EnvironmentBindingService.bindingSetDigest(List.of(binding)),installation.contentDigest(),installation.versionNo(),7L)));
        when(bindings.currentBindings(11L,81L)).thenReturn(List.of(binding));
        when(installations.loadBundle(11L,91L)).thenReturn(new ReleaseBundle(2,"a".repeat(64),List.of(artifact.ref()),List.of(artifact),"b".repeat(64)));
        when(owners.resolve(eq(access),eq(artifact),any())).thenReturn(owner);
        when(materials.find(any(),eq(artifact.ref()))).thenAnswer(ignored -> Optional.ofNullable(stored.get()));
        when(registry.revalidate(any(),eq(requirement),eq(binding.target()))).thenReturn(new ValidationReport(List.of(),"f".repeat(64)),
                new ValidationReport(List.of(new io.saasforge.metadatarelease.core.model.ValidationIssue("REVOKED","data-source","$.binding")),"f".repeat(64)));
        when(contributor.prepare(any(),any())).thenAnswer(invocation -> new PreparedArtifact(((io.saasforge.metadatarelease.core.model.InstallInput)invocation.getArgument(1)).material(),
                MetadataTypeDescriptor.PreparationMode.PORTABLE_MATERIAL,null,Set.of(GateEvidence.Kind.VALIDATION),List.of(),new ValidationReport(List.of(),"f".repeat(64))));
        assertThatThrownBy(() -> coordinator.prepare(access,81L,1,801L,1,artifact.ref())).hasMessage("METADATA_RELEASE_BINDING_CHANGED");
        verify(materials,never()).recordPreparation(any(),any(),any());
    }

    @Test void losingTheNativeTaskAttemptAtTheFinalDatabaseFenceDoesNotCommitPreparation() {
        when(contributor.prepare(any(),any())).thenAnswer(invocation -> {
            org.mockito.Mockito.doThrow(new IllegalStateException("METADATA_RELEASE_EXECUTION_NO_LONGER_CURRENT"))
                    .when(executionPort).requireCurrent(any(),eq(true));
            return new PreparedArtifact(((io.saasforge.metadatarelease.core.model.InstallInput)invocation.getArgument(1)).material(),MetadataTypeDescriptor.PreparationMode.PORTABLE_MATERIAL,null,
                    Set.of(GateEvidence.Kind.VALIDATION),List.of(),new ValidationReport(List.of(),"f".repeat(64)));
        });
        assertThatThrownBy(() -> coordinator.prepare(access,81L,1,801L,1,artifact.ref())).hasMessage("METADATA_RELEASE_EXECUTION_NO_LONGER_CURRENT");
        verify(materials,never()).recordPreparation(any(),any(),any());
    }

    private ReleaseInstallationRepository.InstallationRecord record(Long operationTenant,long revision) {
        return new ReleaseInstallationRepository.InstallationRecord(81L,11L,91L,InstallationState.INSTALLING,revision,"a".repeat(64),
                EnvironmentBindingService.bindingSetDigest(List.of()),"b".repeat(64),0,operationTenant);
    }
}
