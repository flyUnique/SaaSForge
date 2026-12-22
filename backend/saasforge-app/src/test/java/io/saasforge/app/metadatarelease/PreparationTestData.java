package io.saasforge.app.metadatarelease;

import io.saasforge.metadata.MetadataScope;

import io.saasforge.common.id.MybatisPlusIdGenerator;
import io.saasforge.metadata.installation.NativeMetadataOwner;
import io.saasforge.metadata.installation.NativeMetadataRevision;
import io.saasforge.metadatarelease.core.model.ArtifactRef;
import io.saasforge.metadatarelease.core.model.GateEvidence;
import io.saasforge.metadatarelease.core.model.InstallInput;
import io.saasforge.metadatarelease.core.model.InstallScope;
import io.saasforge.metadatarelease.core.model.InstalledArtifact;
import io.saasforge.metadatarelease.core.model.InstallationMaterial;
import io.saasforge.metadatarelease.core.model.MetadataTypeDescriptor.PreparationMode;
import io.saasforge.metadatarelease.core.model.MetadataValidationInput;
import io.saasforge.metadatarelease.core.model.NativeCandidateRef;
import io.saasforge.metadatarelease.core.model.PreparedArtifact;
import io.saasforge.metadatarelease.core.model.ValidationReport;
import java.time.Clock;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/** Explicit fixtures for protocol/adapter tests. These do not establish native runtime acceptance. */
public final class PreparationTestData {
    private PreparationTestData() { }
    public static io.saasforge.asynctask.core.AsyncJob runningJob(org.springframework.context.ApplicationContext context,
            io.saasforge.metadatarelease.core.model.ReleaseAccess access,Long installationId,long planRevision) {
        var now = context.getBean(Clock.class).instant();
        Long jobId = MybatisPlusIdGenerator.nextId();
        var job = io.saasforge.asynctask.core.AsyncJob.create(access.operationTenantId(),access.appId(),jobId,
                new io.saasforge.asynctask.core.AsyncJobRequester(access.actor().type(),access.actor().id()),
                io.saasforge.metadatarelease.adapter.async.MetadataReleaseInstallJobHandler.JOB_TYPE,
                io.saasforge.metadatarelease.adapter.async.MetadataReleaseInstallJobHandler.BIZ_TYPE,installationId.toString(),
                Map.of("planRevision",Long.toString(planRevision), "requesterSessionId",
                        java.util.Objects.requireNonNull(access.securityContext().sessionId(), "Actual requester session is required").toString()),
                3,"preparation-fixture-"+jobId,
                io.saasforge.asynctask.core.AsyncJobTriggerMode.SCHEDULED,0,java.time.Duration.ofMinutes(5),"protocol-test",now);
        job.markRunning(now);
        context.getBean(io.saasforge.asynctask.port.AsyncJobRepository.class).insert(job);
        return job;
    }
    public static InstalledArtifact installed(Long appId,Long installationId,long plan,ArtifactRef source,Long resourceId,Long versionId,String digest) {
        Long materialId = MybatisPlusIdGenerator.nextId();
        var owner = new NativeMetadataOwner(MetadataScope.APP,appId,null);
        var candidate = new NativeCandidateRef(materialId,installationId,plan,source,owner,"e".repeat(64),resourceId,versionId,
                new NativeMetadataRevision.StateDigest(digest),digest);
        return new InstalledArtifact(new PreparedArtifact.Reference(materialId,installationId,plan,source,owner,
                candidate.materialDigest(),PreparationMode.NATIVE_CANDIDATE,candidate));
    }
    public static InstallInput input(InstallScope scope,MetadataValidationInput input,Clock clock) {
        Map<ArtifactRef,PreparedArtifact.Reference> dependencies = new LinkedHashMap<>();
        input.dependencies().forEach((source,installed) -> dependencies.put(source,installed.preparation()));
        Map<String,io.saasforge.metadatarelease.core.model.BindingSnapshot> bindings = new LinkedHashMap<>();
        input.artifact().environmentRequirements().forEach(requirement -> bindings.put(requirement.logicalKey(),input.bindings().get(requirement.logicalKey())));
        var material = InstallationMaterial.create(MybatisPlusIdGenerator.nextId(),scope.access().appId(),scope.access().operationTenantId(),
                scope.installationId(),scope.planRevision(),input.artifact(),new NativeMetadataOwner(MetadataScope.APP,scope.access().appId(),null),
                dependencies,bindings,Map.of(),scope.access().actor(),scope.executor(),clock.instant());
        return new InstallInput(material,Optional.empty());
    }
    public static PreparedArtifact prepared(InstallScope scope,InstallInput input,Long resourceId,Long versionId,
            NativeMetadataRevision revision,String nativeDigest,ValidationReport validation,Clock clock) {
        var material = input.material();
        var candidate = new NativeCandidateRef(material.id(),material.installationId(),material.planRevision(),material.artifact().ref(),
                material.owner(),material.materialDigest(),resourceId,versionId,revision,nativeDigest);
        var initial = new PreparedArtifact(material,PreparationMode.NATIVE_CANDIDATE,candidate,Set.of(GateEvidence.Kind.VALIDATION),List.of(),validation);
        var now = clock.instant();
        var proof = new GateEvidence(MybatisPlusIdGenerator.nextId(),GateEvidence.Kind.VALIDATION,initial.subject(),
                validation.valid() ? GateEvidence.Outcome.PASSED : GateEvidence.Outcome.REJECTED,
                "fixture-owned-v1",scope.executor(),now,now.plusSeconds(600),validation.evidenceDigest());
        return new PreparedArtifact(material,initial.mode(),candidate,initial.requiredGates(),List.of(proof),validation);
    }
}
