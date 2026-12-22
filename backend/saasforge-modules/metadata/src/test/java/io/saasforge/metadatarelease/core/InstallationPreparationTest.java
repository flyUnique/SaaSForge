package io.saasforge.metadatarelease.core;

import io.saasforge.metadata.MetadataScope;

import io.saasforge.metadata.installation.NativeMetadataOwner;
import io.saasforge.metadatarelease.core.json.PortableArtifactJson;
import io.saasforge.metadatarelease.core.model.ArtifactKey;
import io.saasforge.metadatarelease.core.model.ArtifactRef;
import io.saasforge.metadatarelease.core.model.GateEvidence;
import io.saasforge.metadatarelease.core.model.InstallationMaterial;
import io.saasforge.metadatarelease.core.model.MetadataTypeDescriptor.PreparationMode;
import io.saasforge.metadatarelease.core.model.NativeCandidateRef;
import io.saasforge.metadatarelease.core.model.PortableArtifact;
import io.saasforge.metadatarelease.core.model.PreparedArtifact;
import io.saasforge.metadatarelease.core.model.PreparationState;
import io.saasforge.metadatarelease.core.model.ReleaseActor;
import io.saasforge.metadatarelease.core.model.ValidationReport;
import io.saasforge.security.PrincipalType;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class InstallationPreparationTest {
    private final PortableArtifactJson json = new PortableArtifactJson();
    private final Instant now = Instant.parse("2026-10-03T05:00:00Z");
    private final NativeMetadataOwner owner = new NativeMetadataOwner(MetadataScope.APP,11L,null);
    private final ReleaseActor requester = new ReleaseActor(PrincipalType.SYS_USER,31L,null);
    private final ReleaseActor worker = new ReleaseActor(PrincipalType.SYSTEM,null,"async-job:81");

    @Test void preparationInputKeepsTheEntireMaterialAndRejectsAnotherRetrySubject() {
        var material = material(101L,1L,Map.of());
        var input = new io.saasforge.metadatarelease.core.model.InstallInput(material,java.util.Optional.empty());
        assertThat(input.material()).isEqualTo(material);
        var foreign = prepared(material(102L,1L,Map.of()),PreparationMode.PORTABLE_MATERIAL,null,List.of(),Set.of(GateEvidence.Kind.VALIDATION));
        assertThatThrownBy(() -> new io.saasforge.metadatarelease.core.model.InstallInput(material,java.util.Optional.of(foreign)))
                .hasMessage("RELEASE_PREPARATION_SUBJECT_CHANGED");
    }

    @Test void portableMaterialDoesNotInventNativeIdsAndWorkerSuccessDoesNotSatisfyApproval() {
        var material = material(101L,1L,Map.of());
        var prepared = prepared(material,PreparationMode.PORTABLE_MATERIAL,null,List.of(),Set.of(GateEvidence.Kind.VALIDATION,GateEvidence.Kind.APPROVAL));
        assertThat(prepared.reference().candidate()).isNull();
        assertThat(prepared.material().preparedBy().id()).isNull();
        assertThat(prepared.material().requestedBy().id()).isEqualTo(31L);
        var valid = evidence(1L,GateEvidence.Kind.VALIDATION,prepared.subject(),worker,now.plusSeconds(600));
        prepared = prepared(material,PreparationMode.PORTABLE_MATERIAL,null,List.of(valid),Set.of(GateEvidence.Kind.VALIDATION,GateEvidence.Kind.APPROVAL));
        assertThat(prepared.state(now)).isEqualTo(PreparationState.APPROVAL_REQUIRED);
        var subject = prepared.subject();
        assertThatThrownBy(() -> evidence(2L,GateEvidence.Kind.APPROVAL,subject,worker,now.plusSeconds(600)))
                .hasMessage("RELEASE_APPROVAL_ACTOR_REQUIRED");
    }

    @Test void allExactUnexpiredGateEvidenceIsRequiredForReady() {
        var material = material(101L,1L,Map.of());
        var candidate = candidate(material,501L,601L,3L);
        var prepared = prepared(material,PreparationMode.NATIVE_CANDIDATE,candidate,List.of(),Set.of(GateEvidence.Kind.VALIDATION,GateEvidence.Kind.PREVIEW));
        var checks = List.of(evidence(1L,GateEvidence.Kind.VALIDATION,prepared.subject(),worker,now.plusSeconds(600)),
                evidence(2L,GateEvidence.Kind.PREVIEW,prepared.subject(),worker,now.plusSeconds(600)));
        var ready = prepared(material,PreparationMode.NATIVE_CANDIDATE,candidate,checks,prepared.requiredGates());
        assertThat(ready.state(now)).isEqualTo(PreparationState.READY);
        assertThat(ready.state(now.plusSeconds(600))).isEqualTo(PreparationState.CHECK_REQUIRED);
        var changed = prepared(material,PreparationMode.NATIVE_CANDIDATE,candidate(material,501L,601L,4L),checks,prepared.requiredGates());
        assertThat(changed.state(now)).isEqualTo(PreparationState.CHECK_REQUIRED);
        var variant = material(102L,2L,Map.of());
        assertThat(prepared(variant,PreparationMode.NATIVE_CANDIDATE,candidate(variant,501L,601L,3L),checks,prepared.requiredGates()).state(now))
                .isEqualTo(PreparationState.CHECK_REQUIRED);
    }

    @Test void exactCurrentRejectionBlocksEvenWhenAnotherRequiredGateIsMissing() {
        var material = material(101L, 1L, Map.of());
        var initial = prepared(material, PreparationMode.PORTABLE_MATERIAL, null, List.of(),
                Set.of(GateEvidence.Kind.VALIDATION, GateEvidence.Kind.APPROVAL));
        var rejection = new GateEvidence(7L, GateEvidence.Kind.APPROVAL, initial.subject(), GateEvidence.Outcome.REJECTED,
                "native-approval-v1", requester, now, now.plusSeconds(600), "f".repeat(64));
        assertThat(prepared(material, PreparationMode.PORTABLE_MATERIAL, null, List.of(rejection), initial.requiredGates()).state(now))
                .isEqualTo(PreparationState.BLOCKED);
    }

    @Test void nativeCandidateMustBelongToTheExactMaterialAndCannotUseItsTechnicalId() {
        var material = material(101L,1L,Map.of());
        assertThat(prepared(material,PreparationMode.NATIVE_CANDIDATE,null,List.of(),Set.of(GateEvidence.Kind.VALIDATION)).state(now))
                .isEqualTo(PreparationState.PREPARING);
        assertThatThrownBy(() -> prepared(material,PreparationMode.PORTABLE_MATERIAL,candidate(material,501L,601L,0L),List.of(),Set.of(GateEvidence.Kind.VALIDATION)))
                .hasMessage("RELEASE_PREPARATION_MODE_MISMATCH");
        assertThatThrownBy(() -> prepared(material,PreparationMode.NATIVE_CANDIDATE,candidate(material,101L,601L,0L),List.of(),Set.of(GateEvidence.Kind.VALIDATION)))
                .hasMessage("RELEASE_NATIVE_CANDIDATE_MATERIAL_MISMATCH");
        var other = material(102L,1L,Map.of());
        assertThatThrownBy(() -> prepared(material,PreparationMode.NATIVE_CANDIDATE,candidate(other,501L,601L,0L),List.of(),Set.of(GateEvidence.Kind.VALIDATION)))
                .hasMessage("RELEASE_NATIVE_CANDIDATE_MATERIAL_MISMATCH");
    }

    @Test void dependenciesKeepMultipleExactVersionsAndRejectAnotherInstallation() {
        var first = prepared(material(201L,1L,Map.of()),PreparationMode.PORTABLE_MATERIAL,null,List.of(),Set.of(GateEvidence.Kind.VALIDATION)).reference();
        var second = prepared(material(202L,2L,Map.of()),PreparationMode.PORTABLE_MATERIAL,null,List.of(),Set.of(GateEvidence.Kind.VALIDATION)).reference();
        var dependencies = Map.of(first.source(),first,second.source(),second);
        var material = material(101L,3L,dependencies);
        assertThat(material.dependencies()).hasSize(2);
        var validation = new io.saasforge.metadatarelease.core.model.InstallInput(material, java.util.Optional.empty()).nativeValidationInput();
        assertThat(validation.dependencies()).hasSize(2);
        assertThat(validation.dependencies().values()).allSatisfy(dependency -> {
            assertThat(dependency.localResourceId()).isNull();
            assertThat(dependency.localVersionId()).isNull();
        });
        assertThat(material.dependencies().keySet().stream().map(ArtifactRef::key).distinct()).hasSize(1);
        var foreign = new PreparedArtifact.Reference(first.materialId(),999L,first.planRevision(),first.source(),first.owner(),first.materialDigest(),first.mode(),first.candidate());
        assertThatThrownBy(() -> material(101L,3L,Map.of(first.source(),foreign)))
                .hasMessage("RELEASE_MATERIAL_DEPENDENCY_SCOPE_MISMATCH");
    }

    @Test void immutableMaterialCodecPreservesExactDependencyVersionsAndRejectsInjectedFields() {
        var first = prepared(material(201L,1L,Map.of()),PreparationMode.PORTABLE_MATERIAL,null,List.of(),Set.of(GateEvidence.Kind.VALIDATION)).reference();
        var second = prepared(material(202L,2L,Map.of()),PreparationMode.PORTABLE_MATERIAL,null,List.of(),Set.of(GateEvidence.Kind.VALIDATION)).reference();
        var material = material(9007199254740993L,3L,Map.of(first.source(),first,second.source(),second));
        var codec = new io.saasforge.metadatarelease.adapter.json.InstallationMaterialJson();
        String encoded = codec.write(material);
        assertThat(encoded).contains("\"id\":\"9007199254740993\"");
        assertThat(codec.read(encoded)).isEqualTo(material);
        assertThatThrownBy(() -> codec.read(encoded.replace("\"id\":\"9007199254740993\"","\"id\":9007199254740993")))
                .hasMessage("RELEASE_MATERIAL_JSON_INVALID");
        assertThatThrownBy(() -> codec.read(encoded.replaceFirst("\\{","{\"actorId\":\"2\",")))
                .hasMessage("RELEASE_MATERIAL_JSON_INVALID");
        assertThatThrownBy(() -> codec.read(encoded.replace("\"appId\":\"11\"","\"appId\":\"12\"")))
                .hasMessage("RELEASE_MATERIAL_JSON_INVALID");
    }

    @Test void materialCodecKeepsTypedBindingsAndTargetFilesUnderTheirAuthorizedOwner() throws Exception {
        var owner = new NativeMetadataOwner(MetadataScope.TENANT,11L,9L);
        String contract = "{\"sourceTenantCode\":\"source-tenant\"}";
        var requirement = new io.saasforge.metadatarelease.core.model.EnvironmentRequirement("owner","TENANT",contract,json.digest(contract));
        var attachment = new io.saasforge.metadatarelease.core.model.PortableAttachment("source","STATIC_ATTACHMENT","source.pdf",
                "application/pdf",3,"a".repeat(64));
        var key = new ArtifactKey("MESSAGE_TEMPLATE","TENANT","app-a","source-tenant","message");
        var digest = json.artifactDigest(key,"source","1",1,"{}",List.of(),List.of(requirement),List.of(),List.of(attachment));
        var artifact = new PortableArtifact(new ArtifactRef(key,"source","1",digest),1,"{}",List.of(),List.of(requirement),List.of(),List.of(attachment));
        var snapshot = new io.saasforge.metadatarelease.core.model.BindingSnapshot(9007199254740995L,1,"owner",
                new io.saasforge.metadatarelease.core.model.ResolvedBinding(new io.saasforge.metadatarelease.core.model.BindingValue.Tenant(9L),"grant-1","b".repeat(64)),"c".repeat(64));
        var file = new io.saasforge.metadatarelease.core.model.TargetFileReference(9007199254740997L,"target-file",9L,11L,attachment);
        var material = InstallationMaterial.create(101L,11L,7L,81L,1,artifact,owner,Map.of(),Map.of("owner",snapshot),Map.of("source",file),requester,worker,now);
        var codec = new io.saasforge.metadatarelease.adapter.json.InstallationMaterialJson();
        var encoded = codec.write(material);
        assertThat(codec.read(encoded)).isEqualTo(material);
        var tree = new tools.jackson.databind.json.JsonMapper().readTree(encoded);
        var binding = (tools.jackson.databind.node.ObjectNode) tree.path("bindings").path("owner");
        binding.put("valueJson",binding.get("valueJson").textValue().replace("{","{\"password\":\"fixture-private\","));
        assertThatThrownBy(() -> codec.read(tree.toString())).hasMessage("RELEASE_MATERIAL_JSON_INVALID");
    }

    @Test void materialKeepsARegisteredRequestersExecutionReference() {
        var original = material(101L,1L,Map.of());
        var actor = new ReleaseActor(PrincipalType.SYS_USER,31L,"trace:request");
        var material = InstallationMaterial.create(original.id(),original.appId(),original.operationTenantId(),original.installationId(),original.planRevision(),
                original.artifact(),original.owner(),original.dependencies(),original.bindings(),original.files(),actor,worker,now);
        var codec = new io.saasforge.metadatarelease.adapter.json.InstallationMaterialJson();
        assertThat(codec.read(codec.write(material)).requestedBy()).isEqualTo(actor);
    }

    @Test void plannedDependencyRequiresCurrentNativeChecksWhileApprovalRemainsASeparateGate() {
        var material = material(101L,1L,Map.of());
        var pending = prepared(material,PreparationMode.PORTABLE_MATERIAL,null,List.of(),
                Set.of(GateEvidence.Kind.VALIDATION,GateEvidence.Kind.COMPILATION,GateEvidence.Kind.APPROVAL));
        assertThat(pending.validatedForPlanning(now)).isFalse();
        var checks = List.of(evidence(501L,GateEvidence.Kind.VALIDATION,pending.subject(),worker,now.plusSeconds(600)),
                evidence(502L,GateEvidence.Kind.COMPILATION,pending.subject(),worker,now.plusSeconds(600)));
        var checked = prepared(material,pending.mode(),null,checks,pending.requiredGates());
        assertThat(checked.validatedForPlanning(now)).isTrue();
        assertThat(checked.state(now)).isEqualTo(PreparationState.APPROVAL_REQUIRED);
        assertThat(checked.validatedForPlanning(now.plusSeconds(600))).isFalse();
    }

    private InstallationMaterial material(Long id,Long version,Map<ArtifactRef,PreparedArtifact.Reference> dependencies) {
        var key = new ArtifactKey("BI_DATASET_VERSION","APP","app-a",null,"dataset");
        var deps = dependencies.keySet().stream().sorted(ArtifactRef.IDENTITY_COMPARATOR).toList();
        var digest = json.artifactDigest(key,"source",version.toString(),1,"{\"fullContent\":true}",deps,List.of(),List.of(),List.of());
        var source = new ArtifactRef(key,"source",version.toString(),digest);
        var artifact = new PortableArtifact(source,1,"{\"fullContent\":true}",deps,List.of(),List.of(),List.of());
        return InstallationMaterial.create(id,11L,7L,81L,1L,artifact,owner,dependencies,Map.of(),Map.of(),requester,worker,now);
    }
    private NativeCandidateRef candidate(InstallationMaterial material,Long resource,Long version,long revision) {
        return new NativeCandidateRef(material.id(),material.installationId(),material.planRevision(),material.artifact().ref(),material.owner(),
                material.materialDigest(),resource,version,new io.saasforge.metadata.installation.NativeMetadataRevision.Counter(revision),"d".repeat(64));
    }
    private PreparedArtifact prepared(InstallationMaterial material,PreparationMode mode,NativeCandidateRef candidate,
            List<GateEvidence> checks,Set<GateEvidence.Kind> gates) {
        return new PreparedArtifact(material,mode,candidate,gates,checks,new ValidationReport(List.of(),"e".repeat(64)));
    }
    private GateEvidence evidence(Long id,GateEvidence.Kind kind,GateEvidence.Subject subject,ReleaseActor actor,Instant expires) {
        return new GateEvidence(id,kind,subject,GateEvidence.Outcome.PASSED,"native-validator-v1",actor,now,expires,"f".repeat(64));
    }
}
