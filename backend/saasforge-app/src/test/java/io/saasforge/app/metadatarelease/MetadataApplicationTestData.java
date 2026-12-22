package io.saasforge.app.metadatarelease;

import io.saasforge.metadata.MetadataScope;

import io.saasforge.metadata.installation.NativeMetadataOwner;
import io.saasforge.metadata.installation.NativeMetadataRevision;
import io.saasforge.metadatarelease.core.json.PortableArtifactJson;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.Action;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.ExistingHead;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.ItemPlan;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.NativeVersion;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.ResourceKey;
import io.saasforge.metadatarelease.core.model.ArtifactKey;
import io.saasforge.metadatarelease.core.model.ArtifactRef;
import io.saasforge.metadatarelease.core.model.GateEvidence;
import io.saasforge.metadatarelease.core.model.InstallationMaterial;
import io.saasforge.metadatarelease.core.model.MetadataTypeDescriptor.PreparationMode;
import io.saasforge.metadatarelease.core.model.NativeCandidateRef;
import io.saasforge.metadatarelease.core.model.PortableArtifact;
import io.saasforge.metadatarelease.core.model.PreparedArtifact;
import io.saasforge.metadatarelease.core.model.ReleaseActor;
import io.saasforge.metadatarelease.core.model.ValidationReport;
import io.saasforge.security.PrincipalType;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Generic protocol/storage fixtures only, separate from the native module acceptance fixtures. */
public final class MetadataApplicationTestData {
    private static final PortableArtifactJson JSON = new PortableArtifactJson();
    private static final String NATIVE_DIGEST = "a".repeat(64);
    private MetadataApplicationTestData() { }
    public static PreparedArtifact prepared(long app,long tenant,long installation,String type,String code,
            long materialId,long resourceId,long versionId,Map<ArtifactRef,PreparedArtifact.Reference> dependencies,Instant now) {
        return prepared(app,tenant,installation,type,code,"1",materialId,resourceId,versionId,dependencies,now);
    }
    public static PreparedArtifact prepared(long app,long tenant,long installation,String type,String code,String sourceVersion,
            long materialId,long resourceId,long versionId,Map<ArtifactRef,PreparedArtifact.Reference> dependencies,Instant now) {
        var key = new ArtifactKey(type,"APP","app-"+app,null,code);
        var refs = dependencies.keySet().stream().sorted(ArtifactRef.IDENTITY_COMPARATOR).toList();
        var ref = new ArtifactRef(key,"reporting",sourceVersion,JSON.artifactDigest(key,"reporting",sourceVersion,1,"{}",refs,List.of(),List.of(),List.of()));
        var artifact = new PortableArtifact(ref,1,"{}",refs,List.of(),List.of(),List.of());
        var actor = new ReleaseActor(PrincipalType.SYS_USER,91L,null);
        var material = InstallationMaterial.create(materialId,app,tenant,installation,1,artifact,new NativeMetadataOwner(MetadataScope.APP,app,null),
                dependencies,Map.of(),Map.of(),actor,actor,now);
        var candidate = new NativeCandidateRef(materialId,installation,1,ref,material.owner(),material.materialDigest(),resourceId,versionId,
                new NativeMetadataRevision.Counter(0),NATIVE_DIGEST);
        var base = new PreparedArtifact(material,PreparationMode.NATIVE_CANDIDATE,candidate,Set.of(GateEvidence.Kind.VALIDATION),
                List.of(),new ValidationReport(List.of(),NATIVE_DIGEST));
        var proof = new GateEvidence(materialId+10000,GateEvidence.Kind.VALIDATION,base.subject(),GateEvidence.Outcome.PASSED,
                "protocol-fixture-v2",actor,now,now.plusSeconds(3600),NATIVE_DIGEST);
        return new PreparedArtifact(material,base.mode(),candidate,base.requiredGates(),List.of(proof),base.validation());
    }
    public static ItemPlan plan(PreparedArtifact prepared,ExistingHead head) {
        var dependencies = prepared.material().dependencies().values().stream().sorted(java.util.Comparator.comparing(
                PreparedArtifact.Reference::source,ArtifactRef.IDENTITY_COMPARATOR)).toList();
        return new ItemPlan(prepared.reference(),dependencies,head,Action.PUBLISH,NATIVE_DIGEST,
                prepared.material().dependenciesDigest(),null,dependencies.stream().map(PreparedArtifact.Reference::source).toList(),null,List.of());
    }
    public static ExistingHead head(ResourceKey key,long resourceId,Long published,long revision,boolean enabled) {
        var facts = new LinkedHashMap<String,Object>(); facts.put("currentPublishedVersionId",published==null?null:published.toString());
        facts.put("enabled",enabled); facts.put("draftDigest",NATIVE_DIGEST);
        String state = JSON.canonicalJson(facts);
        return new ExistingHead(key,resourceId,new NativeMetadataRevision.Counter(revision),state,JSON.digest(state));
    }
    public static NativeVersion version(ItemPlan plan,long resourceId,long versionId,long nativeCounter) {
        return new NativeVersion(plan.source(),plan.key(),resourceId,versionId,new NativeMetadataRevision.Counter(nativeCounter),
                NATIVE_DIGEST,plan.dependenciesDigest(),null);
    }
}
