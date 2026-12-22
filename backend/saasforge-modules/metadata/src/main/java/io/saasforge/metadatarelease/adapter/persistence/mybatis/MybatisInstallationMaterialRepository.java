package io.saasforge.metadatarelease.adapter.persistence.mybatis;

import io.saasforge.common.id.MybatisPlusIdGenerator;
import io.saasforge.metadatarelease.adapter.json.InstallationMaterialJson;
import io.saasforge.metadatarelease.core.json.PortableArtifactJson;
import io.saasforge.metadatarelease.core.model.ArtifactRef;
import io.saasforge.metadatarelease.core.model.GateEvidence;
import io.saasforge.metadatarelease.core.model.InstallationMaterial;
import io.saasforge.metadatarelease.core.model.MetadataTypeDescriptor.PreparationMode;
import io.saasforge.metadatarelease.core.model.NativeCandidateRef;
import io.saasforge.metadatarelease.core.model.PreparedArtifact;
import io.saasforge.metadatarelease.core.model.ValidationReport;
import io.saasforge.metadatarelease.core.model.ReleaseActor;
import io.saasforge.security.PrincipalType;
import java.time.Instant;
import io.saasforge.metadatarelease.port.InstallationMaterialRepository;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

public final class MybatisInstallationMaterialRepository implements InstallationMaterialRepository {
    private final InstallationMaterialMapper mapper;
    private final InstallationMaterialJson codec = new InstallationMaterialJson();
    private final PortableArtifactJson canonical = new PortableArtifactJson();

    public MybatisInstallationMaterialRepository(InstallationMaterialMapper mapper) { this.mapper = Objects.requireNonNull(mapper); }

    @Override public void create(InstallationMaterial material, PreparationMode mode) {
        requireTransaction(); Objects.requireNonNull(mode);
        var scope = Scope.of(material);
        requireInstallation(scope);
        var previous = find(scope, material.artifact().ref());
        if (previous.isPresent()) {
            if (!previous.get().equals(material) || mode(scope, material.id()) != mode) throw conflict();
            return;
        }
        for (var reference : material.dependencies().values()) requireDependency(scope, reference);
        requireOne(mapper.insert(material, mode, codec.write(material)));
        for (var reference : material.dependencies().values())
            requireOne(mapper.dependency(material, reference.materialId(), codec.writeReference(reference)));
        for (var file : material.files().entrySet()) requireOne(mapper.file(material, file.getKey(), file.getValue().fileId()));
    }

    @Override public Optional<InstallationMaterial> find(Scope scope, ArtifactRef source) {
        return mapper.find(scope, source.portableDigest()).stream().map(codec::read).filter(value -> value.artifact().ref().equals(source)).findFirst();
    }
    @Override public Optional<InstallationMaterial> findByNativeReference(Scope scope, io.saasforge.metadata.installation.NativeInstallationReference reference) {
        Objects.requireNonNull(scope); Objects.requireNonNull(reference);
        if (!scope.installationId().equals(reference.installationId()) || scope.planRevision() != reference.planRevision()) throw conflict();
        var rows = mapper.byNativeReference(scope, reference);
        if (rows.size() > 1) throw conflict();
        var material = rows.stream().map(codec::read).findFirst();
        if (material.isPresent() && (!Scope.of(material.get()).equals(scope) || !material.get().nativeReference().equals(reference))) throw conflict();
        return material;
    }
    @Override public Optional<InstallationMaterial> findById(Scope scope, Long id) {
        if (id == null || id <= 0) throw new IllegalArgumentException("RELEASE_MATERIAL_ID_INVALID");
        return Optional.ofNullable(mapper.byId(scope, id)).map(codec::read);
    }
    @Override public List<InstallationMaterial> list(Scope scope) { return mapper.list(scope).stream().map(codec::read).toList(); }
    @Override public PreparationMode mode(Scope scope, Long id) {
        return PreparationMode.valueOf(Optional.ofNullable(mapper.mode(scope, id)).orElseThrow(MybatisInstallationMaterialRepository::conflict));
    }

    @Override public void associateCandidate(InstallationMaterial material, NativeCandidateRef candidate) {
        requireMaterial(material);
        if (mode(Scope.of(material), material.id()) != PreparationMode.NATIVE_CANDIDATE || !candidate.belongsTo(material)) throw conflict();
        String digest = canonical.digestValue(candidate);
        mapper.candidate(MybatisPlusIdGenerator.nextId(), material, candidate, digest, codec.writeCandidate(candidate),codec.writeRevision(candidate.revision()));
        if (!candidates(Scope.of(material), material.id()).contains(candidate)) throw conflict();
    }
    @Override public List<NativeCandidateRef> candidates(Scope scope, Long id) {
        return mapper.candidates(scope, id).stream().map(codec::readCandidate).toList();
    }

    @Override public void appendEvidence(InstallationMaterial material, GateEvidence evidence) {
        requireMaterial(material);
        var storedMode = mode(Scope.of(material), material.id());
        var targets = storedMode == PreparationMode.PORTABLE_MATERIAL
                ? List.of(subject(material, storedMode, null))
                : candidates(Scope.of(material), material.id()).stream().map(value -> subject(material, storedMode, value)).toList();
        if (!targets.contains(evidence.subject())) throw conflict();
        mapper.insertEvidence(material, evidence, codec.writeEvidence(evidence));
        if (!evidence(Scope.of(material), material.id()).contains(evidence)) throw conflict();
    }
    @Override public List<GateEvidence> evidence(Scope scope, Long id) {
        return mapper.evidence(scope, id).stream().map(codec::readEvidence).toList();
    }

    @Override public void recordPreparation(PreparedArtifact prepared,ReleaseActor executor,Instant preparedAt) {
        var material = prepared.material();
        requireMaterial(material);
        if (mode(Scope.of(material),material.id()) != prepared.mode() || executor == null
                || !Set.of(PrincipalType.SYS_USER,PrincipalType.SYSTEM).contains(executor.type()) || preparedAt == null) throw conflict();
        if (prepared.candidate() != null) associateCandidate(material,prepared.candidate());
        for (var proof : prepared.evidence()) appendEvidence(material,proof);
        String json = codec.writePreparation(prepared);
        requireOne(mapper.preparation(MybatisPlusIdGenerator.nextId(),material,
                prepared.candidate() == null ? null : canonical.digestValue(prepared.candidate()),canonical.digest(json),json,executor,preparedAt));
    }

    @Override public Optional<PreparedArtifact> prepared(Scope scope,Long id) {
        return Optional.ofNullable(mapper.preparationByMaterial(scope,id)).map(value -> {
            var material = findById(scope,id).orElseThrow(MybatisInstallationMaterialRepository::conflict);
            var prepared = codec.readPreparation(material,value,evidence(scope,id));
            if (mode(scope,id) != prepared.mode() || (prepared.candidate() != null && !candidates(scope,id).contains(prepared.candidate()))) throw conflict();
            return prepared;
        });
    }

    private void requireDependency(Scope scope, PreparedArtifact.Reference reference) {
        var dependency = findById(scope, reference.materialId()).orElseThrow(MybatisInstallationMaterialRepository::conflict);
        if (!dependency.artifact().ref().equals(reference.source()) || !dependency.owner().equals(reference.owner())
                || !dependency.materialDigest().equals(reference.materialDigest()) || mode(scope, dependency.id()) != reference.mode()
                || (reference.candidate() != null && !candidates(scope, dependency.id()).contains(reference.candidate()))) throw conflict();
    }
    private static GateEvidence.Subject subject(InstallationMaterial material, PreparationMode mode, NativeCandidateRef candidate) {
        return new PreparedArtifact(material, mode, candidate, Set.of(GateEvidence.Kind.VALIDATION), List.of(),
                new ValidationReport(List.of(), material.materialDigest())).subject();
    }
    private void requireMaterial(InstallationMaterial material) {
        requireTransaction(); requireInstallation(Scope.of(material));
        if (!findById(Scope.of(material), material.id()).filter(material::equals).isPresent()) throw conflict();
    }
    private void requireInstallation(Scope scope) { if (mapper.lockInstallation(scope) == null) throw conflict(); }
    private static void requireOne(int count) { if (count != 1) throw conflict(); }
    private static IllegalStateException conflict() { return new IllegalStateException("RELEASE_MATERIAL_REFERENCE_CONFLICT"); }
    private static void requireTransaction() {
        if (!TransactionSynchronizationManager.isActualTransactionActive()) throw new IllegalStateException("RELEASE_MATERIAL_TRANSACTION_REQUIRED");
    }
}
