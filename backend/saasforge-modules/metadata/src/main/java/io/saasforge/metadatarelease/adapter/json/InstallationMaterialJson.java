package io.saasforge.metadatarelease.adapter.json;

import io.saasforge.metadata.json.NativeMetadataRevisionJsonModule;

import io.saasforge.metadatarelease.core.json.BindingValueJson;

import tools.jackson.core.JsonParser;
import tools.jackson.core.JsonToken;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.DeserializationContext;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.ValueDeserializer;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.module.SimpleModule;
import tools.jackson.databind.ser.std.ToStringSerializer;
import io.saasforge.metadata.installation.NativeMetadataOwner;
import io.saasforge.metadatarelease.core.ReleaseDependencyGraph;
import io.saasforge.metadatarelease.core.model.ArtifactRef;
import io.saasforge.metadatarelease.core.model.BindingSnapshot;
import io.saasforge.metadatarelease.core.model.InstallationMaterial;
import io.saasforge.metadatarelease.core.model.PortableArtifact;
import io.saasforge.metadatarelease.core.model.PreparedArtifact;
import io.saasforge.metadatarelease.core.model.ReleaseActor;
import io.saasforge.metadatarelease.core.model.ResolvedBinding;
import io.saasforge.metadatarelease.core.model.TargetFileReference;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/** Technical persistence codec. Exact references use an array; binding values reuse the strict typed codec. */
public final class InstallationMaterialJson {
    private static final int MAX_BYTES = 32 * 1024 * 1024;
    private final BindingValueJson bindings = new BindingValueJson();
    private final ObjectMapper mapper;

    public InstallationMaterialJson() {
        var ids = new SimpleModule();
        ids.addSerializer(Long.class,ToStringSerializer.instance);
        ids.addSerializer(Long.TYPE,ToStringSerializer.instance);
        var reader = new ValueDeserializer<Long>() {
            @Override public Long deserialize(JsonParser parser,DeserializationContext context) {
                if (parser.currentToken() != JsonToken.VALUE_STRING || !parser.getText().matches("0|[1-9][0-9]{0,18}"))
                    throw context.weirdStringException("invalid",Long.class,"Expected canonical string ID/revision");
                try { return Long.parseLong(parser.getText()); }
                catch (NumberFormatException invalid) { throw context.weirdStringException("invalid",Long.class,"ID/revision out of range"); }
            }
        };
        ids.addDeserializer(Long.class,reader);
        ids.addDeserializer(Long.TYPE,reader);
        mapper = JsonMapper.builder().addModule(ids).addModule(new NativeMetadataRevisionJsonModule())
                .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
                .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
                .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
                .enable(DeserializationFeature.FAIL_ON_NULL_FOR_PRIMITIVES)
                .enable(tools.jackson.databind.cfg.EnumFeature.FAIL_ON_NUMBERS_FOR_ENUMS)
                .disable(tools.jackson.databind.cfg.DateTimeFeature.WRITE_DATES_AS_TIMESTAMPS).build();
    }

    public String write(InstallationMaterial material) {
        try {
            Map<String,BoundSnapshot> snapshots = new LinkedHashMap<>();
            material.bindings().entrySet().stream().sorted(Map.Entry.comparingByKey()).forEach(entry -> {
                var snapshot = entry.getValue();
                snapshots.put(entry.getKey(),new BoundSnapshot(snapshot.id(),snapshot.revision(),snapshot.logicalKey(),bindings.write(snapshot.value()),
                        snapshot.targetConfigRevision(),snapshot.targetEvidenceDigest(),snapshot.bindingDigest()));
            });
            var document = new MaterialDocument(1,material.id(),material.appId(),material.operationTenantId(),material.installationId(),material.planRevision(),
                    material.artifact(),material.owner(),material.dependencies().values().stream()
                            .sorted(Comparator.comparing(PreparedArtifact.Reference::source,ArtifactRef.IDENTITY_COMPARATOR)).toList(),
                    snapshots,material.files(),material.requestedBy(),material.preparedBy(),material.createdAt(),material.materialDigest());
            String json = mapper.writeValueAsString(document);
            requireBounded(json);
            return json;
        } catch (RuntimeException invalid) { throw invalid(); }
    }

    public InstallationMaterial read(String json) {
        requireBounded(json);
        try {
            var document = mapper.readValue(json,MaterialDocument.class);
            if (document.schemaVersion() != 1 || document.dependencies().size() > ReleaseDependencyGraph.MAX_ARTIFACTS
                    || document.bindings().size() > ReleaseDependencyGraph.MAX_ARTIFACTS) throw invalid();
            Map<String,BindingSnapshot> snapshots = new LinkedHashMap<>();
            document.bindings().forEach((key,value) -> snapshots.put(key,new BindingSnapshot(value.id(),value.revision(),value.logicalKey(),
                    new ResolvedBinding(bindings.read(value.valueJson()),value.targetConfigRevision(),value.targetEvidenceDigest()),value.bindingDigest())));
            Map<ArtifactRef,PreparedArtifact.Reference> dependencies = document.dependencies().stream()
                    .collect(Collectors.toMap(PreparedArtifact.Reference::source,value -> value));
            return new InstallationMaterial(document.id(),document.appId(),document.operationTenantId(),document.installationId(),document.planRevision(),
                    document.artifact(),document.owner(),dependencies,snapshots,document.files(),document.requestedBy(),document.preparedBy(),
                    document.createdAt(),document.materialDigest());
        } catch (RuntimeException invalid) { throw invalid(); }
    }

    public String writeCandidate(io.saasforge.metadatarelease.core.model.NativeCandidateRef candidate) { return writeFact(candidate); }
    public String writeRevision(io.saasforge.metadata.installation.NativeMetadataRevision revision) { return writeFact(revision); }
    public String writeReference(PreparedArtifact.Reference reference) { return writeFact(reference); }
    public PreparedArtifact.Reference readReference(String json) { return readFact(json,PreparedArtifact.Reference.class); }
    public io.saasforge.metadatarelease.core.model.NativeCandidateRef readCandidate(String json) {
        return readFact(json, io.saasforge.metadatarelease.core.model.NativeCandidateRef.class);
    }
    public String writeEvidence(io.saasforge.metadatarelease.core.model.GateEvidence evidence) { return writeFact(evidence); }
    public io.saasforge.metadatarelease.core.model.GateEvidence readEvidence(String json) {
        return readFact(json, io.saasforge.metadatarelease.core.model.GateEvidence.class);
    }
    public String writePreparation(PreparedArtifact prepared) {
        return writeFact(new PreparationDocument(1,prepared.material().id(),prepared.mode(),prepared.candidate(),prepared.requiredGates(),prepared.validation()));
    }
    public PreparedArtifact readPreparation(InstallationMaterial material,String json,List<io.saasforge.metadatarelease.core.model.GateEvidence> evidence) {
        var document = readFact(json,PreparationDocument.class);
        if (document.schemaVersion() != 1 || !document.materialId().equals(material.id())) throw invalid();
        return new PreparedArtifact(material,document.mode(),document.candidate(),document.requiredGates(),evidence,document.validation());
    }
    private record PreparationDocument(int schemaVersion,Long materialId,
            io.saasforge.metadatarelease.core.model.MetadataTypeDescriptor.PreparationMode mode,
            io.saasforge.metadatarelease.core.model.NativeCandidateRef candidate,
            java.util.Set<io.saasforge.metadatarelease.core.model.GateEvidence.Kind> requiredGates,
            io.saasforge.metadatarelease.core.model.ValidationReport validation) { }
    private String writeFact(Object value) {
        try { String json = mapper.writeValueAsString(value); requireBounded(json); return json; }
        catch (RuntimeException invalid) { throw invalid(); }
    }
    private <T> T readFact(String json, Class<T> type) {
        requireBounded(json);
        try { return mapper.readValue(json, type); }
        catch (RuntimeException invalid) { throw invalid(); }
    }

    private static void requireBounded(String json) {
        if (json == null || json.length() > MAX_BYTES || json.getBytes(StandardCharsets.UTF_8).length > MAX_BYTES) throw invalid();
    }
    private static IllegalArgumentException invalid() { return new IllegalArgumentException("RELEASE_MATERIAL_JSON_INVALID"); }

    private record BoundSnapshot(Long id,long revision,String logicalKey,String valueJson,String targetConfigRevision,String targetEvidenceDigest,String bindingDigest) { }
    private record MaterialDocument(int schemaVersion,Long id,Long appId,Long operationTenantId,Long installationId,long planRevision,
            PortableArtifact artifact,NativeMetadataOwner owner,List<PreparedArtifact.Reference> dependencies,Map<String,BoundSnapshot> bindings,
            Map<String,TargetFileReference> files,ReleaseActor requestedBy,ReleaseActor preparedBy,Instant createdAt,String materialDigest) { }
}
