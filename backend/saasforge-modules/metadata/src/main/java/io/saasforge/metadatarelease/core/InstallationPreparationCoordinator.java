package io.saasforge.metadatarelease.core;

import io.saasforge.metadata.installation.NativeExecutionFence;
import io.saasforge.metadata.MetadataScope;

import io.saasforge.metadatarelease.core.model.ArtifactRef;
import io.saasforge.metadatarelease.core.model.BindingScope;
import io.saasforge.metadatarelease.core.model.BindingSnapshot;
import io.saasforge.metadatarelease.core.model.EnvironmentRequirement;
import io.saasforge.metadata.installation.NativeMetadataOwner;
import io.saasforge.metadatarelease.core.model.InstallScope;
import io.saasforge.metadatarelease.core.model.InstallationMaterial;
import io.saasforge.metadatarelease.core.model.InstallationState;
import io.saasforge.metadatarelease.core.model.PortableArtifact;
import io.saasforge.metadatarelease.core.model.PreparedArtifact;
import io.saasforge.metadatarelease.core.model.ReleaseAccess;
import io.saasforge.metadatarelease.core.model.ReleaseActor;
import io.saasforge.metadatarelease.core.model.TargetFileReference;
import io.saasforge.metadatarelease.port.EnvironmentBindingRepository;
import io.saasforge.metadatarelease.port.InstallationMaterialRepository;
import io.saasforge.metadatarelease.port.MetadataContributor;
import io.saasforge.metadatarelease.port.ReleaseInstallationRepository;
import io.saasforge.metadatarelease.port.PreparationExecutionPort;
import io.saasforge.security.PrincipalType;
import org.springframework.transaction.support.TransactionOperations;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.Clock;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.Collectors;

/** Short database fences surround independently authorized file and native preparation work. */
public final class InstallationPreparationCoordinator {
    private final Map<String,MetadataContributor> contributors;
    private final ReleaseInstallationRepository installations;
    private final EnvironmentBindingRepository bindings;
    private final InstallationMaterialRepository materials;
    private final InstallationOwnerResolver owners;
    private final EnvironmentBindingRegistry registry;
    private final ReleaseAttachmentService attachments;
    private final ReleaseBundleService bundleService;
    private final PreparationExecutionPort executionPort;
    private final Clock clock;
    private final Supplier<Long> ids;
    private final TransactionOperations transactions;

    public InstallationPreparationCoordinator(Collection<? extends MetadataContributor> contributors,
            ReleaseInstallationRepository installations,EnvironmentBindingRepository bindings,InstallationMaterialRepository materials,
            InstallationOwnerResolver owners,EnvironmentBindingRegistry registry,ReleaseAttachmentService attachments,
            ReleaseBundleService bundleService,PreparationExecutionPort executionPort,Clock clock,Supplier<Long> ids,TransactionOperations transactions) {
        Map<String,MetadataContributor> indexed = new LinkedHashMap<>();
        for (var contributor : Objects.requireNonNull(contributors,"contributors")) {
            if (indexed.putIfAbsent(contributor.descriptor().resourceType(),contributor) != null)
                throw new IllegalArgumentException("DUPLICATE_METADATA_PREPARATION_CONTRIBUTOR");
        }
        this.contributors = Map.copyOf(indexed);
        this.installations = Objects.requireNonNull(installations,"installations");
        this.bindings = Objects.requireNonNull(bindings,"bindings");
        this.materials = Objects.requireNonNull(materials,"materials");
        this.owners = Objects.requireNonNull(owners,"owners");
        this.registry = Objects.requireNonNull(registry,"registry");
        this.attachments = Objects.requireNonNull(attachments,"attachments");
        this.bundleService = Objects.requireNonNull(bundleService,"bundleService");
        this.executionPort = Objects.requireNonNull(executionPort,"executionPort");
        this.clock = Objects.requireNonNull(clock,"clock");
        this.ids = Objects.requireNonNull(ids,"ids");
        this.transactions = Objects.requireNonNull(transactions,"transactions");
    }

    public PreparedArtifact prepare(ReleaseAccess access,Long installationId,long planRevision,Long jobId,int jobAttempt,ArtifactRef source) {
        requireOutsideTransaction();
        Objects.requireNonNull(access,"access"); Objects.requireNonNull(source,"source");
        if (access.actor().type() != PrincipalType.SYS_USER || !access.securityContext().hasPermission(ReleasePreflightService.INSTALL_PERMISSION)
                || jobId == null || jobId <= 0) throw new IllegalArgumentException("METADATA_RELEASE_INSTALL_ACCESS_DENIED");
        var execution = new PreparationExecutionPort.Execution(access,installationId,planRevision,jobId,jobAttempt);
        executionPort.requireCurrent(execution,false);
        var installation = requireInstallation(access,installationId,planRevision);
        var bundle = installations.loadBundle(access.appId(),installation.bundleId());
        bundleService.verify(access,bundle);
        PortableArtifact artifact = bundle.artifacts().stream().filter(value -> value.ref().equals(source)).findFirst()
                .orElseThrow(() -> new IllegalArgumentException("METADATA_RELEASE_STEP_ARTIFACT_MISSING"));
        var contributor = Optional.ofNullable(contributors.get(source.key().resourceType()))
                .orElseThrow(() -> new IllegalArgumentException("RELEASE_METADATA_PREPARATION_UNAVAILABLE"));
        var descriptor = contributor.descriptor();
        if (!descriptor.scopes().contains(source.key().metadataScope()) || descriptor.portableSchemaVersion() != artifact.schemaVersion())
            throw new IllegalArgumentException("RELEASE_ARTIFACT_SCHEMA_UNSUPPORTED");
        var currentBindings = List.copyOf(bindings.currentBindings(access.appId(),installationId));
        Map<String,BindingSnapshot> snapshots = currentBindings.stream().collect(Collectors.toUnmodifiableMap(BindingSnapshot::logicalKey,Function.identity()));
        String bindingSetDigest = EnvironmentBindingService.bindingSetDigest(currentBindings);
        if (!bindingSetDigest.equals(installation.bindingSetDigest())) throw new IllegalStateException("METADATA_RELEASE_BINDING_SET_DRIFT");
        var guarded = access.withExecutionFence(
                NativeExecutionFence.identified(execution.reference(), lock -> {
                    if (lock) fence(execution, bindingSetDigest);
                    else {
                        executionPort.requireCurrent(execution, false);
                        requireInstallation(access, installationId, planRevision);
                        if (!bindingSetDigest.equals(EnvironmentBindingService.bindingSetDigest(bindings.currentBindings(access.appId(), installationId))))
                            throw new IllegalStateException("METADATA_RELEASE_BINDING_SET_DRIFT");
                    }
                }));
        var owner = owners.resolve(access,artifact,snapshots);
        Map<String,BindingSnapshot> artifactBindings = new LinkedHashMap<>();
        for (var requirement : artifact.environmentRequirements()) {
            var snapshot = Optional.ofNullable(snapshots.get(requirement.logicalKey()))
                    .orElseThrow(() -> new IllegalArgumentException("METADATA_RELEASE_BINDING_REQUIRED"));
            guarded.requireExecutionFence().probe(() -> revalidateBinding(guarded,owner,requirement,snapshot));
            artifactBindings.put(requirement.logicalKey(),snapshot);
        }
        var scope = new InstallationMaterialRepository.Scope(access.appId(),access.operationTenantId(),installationId,planRevision);
        Map<ArtifactRef,PreparedArtifact.Reference> dependencies = new LinkedHashMap<>();
        for (var dependency : artifact.dependencies()) {
            var material = materials.find(scope,dependency).orElseThrow(() -> new IllegalStateException("METADATA_RELEASE_DEPENDENCY_NOT_PREPARED"));
            var prepared = materials.prepared(scope,material.id()).orElseThrow(() -> new IllegalStateException("METADATA_RELEASE_DEPENDENCY_NOT_PREPARED"));
            if (!prepared.validatedForPlanning(clock.instant()) || !prepared.material().equals(material)
                    || (prepared.mode() == io.saasforge.metadatarelease.core.model.MetadataTypeDescriptor.PreparationMode.NATIVE_CANDIDATE && prepared.candidate() == null))
                throw new IllegalStateException("METADATA_RELEASE_DEPENDENCY_NOT_PREPARED");
            dependencies.put(dependency,prepared.reference());
        }
        guarded.requireExecutionFence().probe(() -> attachments.inheritVariantAttachments(guarded,installationId));
        Map<String,TargetFileReference> files = new LinkedHashMap<>();
        for (var attachment : artifact.attachments()) files.put(attachment.logicalKey(),guarded.requireExecutionFence().probe(() -> attachments.materialize(
                guarded,installationId,source.portableDigest(),attachment.logicalKey(),owner)));
        var executor = new ReleaseActor(PrincipalType.SYSTEM,null,execution.reference());
        InstallationMaterial material = materials.find(scope,source).orElseGet(() -> InstallationMaterial.create(ids.get(),access.appId(),
                access.operationTenantId(),installationId,planRevision,artifact,owner,dependencies,artifactBindings,files,access.actor(),executor,clock.instant()));
        if (!material.artifact().equals(artifact) || !material.owner().equals(owner) || !material.dependencies().equals(dependencies)
                || !material.bindings().equals(artifactBindings) || !material.files().equals(files))
            throw new IllegalStateException("RELEASE_MATERIAL_INPUT_CHANGED");
        transactions.executeWithoutResult(ignored -> {
            fence(execution,bindingSetDigest);
            materials.create(material,descriptor.preparationMode());
        });
        Optional<PreparedArtifact> previous = materials.prepared(scope,material.id());
        var result = guarded.requireExecutionFence().probe(() -> Objects.requireNonNull(contributor.prepare(new InstallScope(guarded,installationId,planRevision,executor),new io.saasforge.metadatarelease.core.model.InstallInput(material,previous)),"prepared"));
        if (!result.material().equals(material) || result.mode() != descriptor.preparationMode())
            throw new IllegalStateException("RELEASE_PREPARATION_SUBJECT_CHANGED");
        executionPort.requireCurrent(execution,false);
        // Repeat live owner checks after native work; never change the original session context.
        if (!owners.resolve(access,artifact,snapshots).equals(owner)) throw new IllegalStateException("RELEASE_PREPARATION_OWNER_CHANGED");
        for (var requirement : artifact.environmentRequirements()) guarded.requireExecutionFence().probe(() -> revalidateBinding(guarded,owner,requirement,artifactBindings.get(requirement.logicalKey())));
        transactions.executeWithoutResult(ignored -> {
            fence(execution,bindingSetDigest);
            materials.recordPreparation(result,executor,clock.instant());
        });
        return result;
    }

    private void revalidateBinding(ReleaseAccess access,NativeMetadataOwner owner,EnvironmentRequirement requirement,BindingSnapshot snapshot) {
        var bindingOwner = requirement.kind().equals("TENANT") ? new NativeMetadataOwner(MetadataScope.APP,access.appId(),null) : owner;
        if (!registry.revalidate(new BindingScope(access,bindingOwner,ReleasePreflightService.INSTALL_PERMISSION),requirement,snapshot.target()).valid())
            throw new IllegalArgumentException("METADATA_RELEASE_BINDING_CHANGED");
    }

    private void fence(PreparationExecutionPort.Execution execution,String digest) {
        executionPort.requireCurrent(execution,true);
        var access = execution.access();
        Long installationId = execution.installationId();
        long revision = execution.planRevision();
        var locked = bindings.lockInstallation(access.appId(),installationId);
        requireInstallation(access,installationId,revision);
        if (locked.planRevision() != revision) throw new IllegalStateException("METADATA_RELEASE_PLAN_REVISION_CONFLICT");
        if (!EnvironmentBindingService.bindingSetDigest(bindings.currentBindings(access.appId(),installationId)).equals(digest))
            throw new IllegalStateException("METADATA_RELEASE_BINDING_SET_DRIFT");
    }

    private ReleaseInstallationRepository.InstallationRecord requireInstallation(ReleaseAccess access,Long installationId,long revision) {
        if (installationId == null || installationId <= 0 || revision <= 0) throw new IllegalArgumentException("METADATA_RELEASE_PREPARATION_SCOPE_INVALID");
        var value = installations.findInstallation(access.appId(),installationId)
                .orElseThrow(() -> new IllegalArgumentException("METADATA_RELEASE_INSTALLATION_NOT_FOUND"));
        value.requireScope(access);
        if (value.planRevision() != revision) throw new IllegalStateException("METADATA_RELEASE_PLAN_REVISION_CONFLICT");
        if (value.state() != InstallationState.READY_TO_INSTALL && value.state() != InstallationState.INSTALLING
                && value.state() != InstallationState.CHECK_REQUIRED && value.state() != InstallationState.APPROVAL_REQUIRED
                && value.state() != InstallationState.PREVIEW_REQUIRED)
            throw new IllegalStateException("METADATA_RELEASE_INSTALLATION_IMMUTABLE");
        return value;
    }

    private static void requireOutsideTransaction() {
        if (TransactionSynchronizationManager.isActualTransactionActive()) throw new IllegalStateException("RELEASE_PREPARATION_IN_TRANSACTION");
    }
}
