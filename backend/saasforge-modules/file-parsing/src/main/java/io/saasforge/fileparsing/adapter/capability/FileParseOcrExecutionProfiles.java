package io.saasforge.fileparsing.adapter.capability;

import io.saasforge.fileparsing.core.crypto.CanonicalJson;
import io.saasforge.fileparsing.core.stage.FileParseArtifactWrite;
import io.saasforge.fileparsing.core.stage.FileParseProcessorContext;
import io.saasforge.fileparsing.core.stage.FileParseStageExecutionException;
import io.saasforge.fileparsing.core.stage.FileParseStorageProof;
import io.saasforge.fileparsing.core.workspace.FileParseArtifact;
import io.saasforge.fileparsing.core.workspace.FileParseArtifactRole;
import io.saasforge.fileparsing.port.FileParseArtifactPort;
import io.saasforge.fileparsing.port.ReadFileParseArtifactContentCommand;
import io.saasforge.fileparsing.port.StoreFileParseArtifactCommand;
import io.saasforge.ocr.application.OcrCapabilityException;
import io.saasforge.ocr.application.OcrExecutionProfileRegistry;
import io.saasforge.ocr.application.OcrProfileSelection;
import io.saasforge.ocr.domain.OcrExecutionProfile;
import tools.jackson.databind.ObjectMapper;

import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/** Request-scoped server acceptance evidence prevents profile drift across retries and stage attempts. */
public final class FileParseOcrExecutionProfiles {
    private static final String KIND = FileParseStorageProof.PROFILE_EVIDENCE_KIND;
    private static final String ACTOR_PREFIX = FileParseStorageProof.PROFILE_EVIDENCE_PREFIX;
    private FileParseOcrExecutionProfiles() { }

    public record Frozen(OcrExecutionProfile profile, Long createdArtifactId) { }

    public static Frozen freeze(FileParseProcessorContext context, Object selection, OcrExecutionProfileRegistry profiles,
            ObjectMapper mapper, FileParseArtifactPort port) {
        return freeze(context, selection, profiles, mapper, port, null);
    }

    public static Frozen freeze(FileParseProcessorContext context, Object selection, OcrExecutionProfileRegistry profiles,
            ObjectMapper mapper, FileParseArtifactPort port, FileParseArtifact acceptanceSource) {
        return freeze(context, selection, profiles, mapper, port, acceptanceSource, acceptanceSource);
    }

    static Frozen freezeForExtraction(FileParseProcessorContext context, Object selection, OcrExecutionProfileRegistry profiles,
            ObjectMapper mapper, FileParseArtifactPort port, FileParseArtifact page) {
        // The page authorizes this write without changing extraction's established idempotency key.
        return freeze(context, selection, profiles, mapper, port, null, page);
    }

    private static Frozen freeze(FileParseProcessorContext context, Object selection, OcrExecutionProfileRegistry profiles,
            ObjectMapper mapper, FileParseArtifactPort port, FileParseArtifact acceptanceSource, FileParseArtifact proofSource) {
        if (selection == null) return new Frozen(null, null);
        var selected = selection(selection);
        try {
            OcrExecutionProfile accepted = accepted(context,selected,mapper,port);
            if (accepted != null) return new Frozen(profiles.requireFrozen(context.sourceAppId(),accepted),null);
            OcrExecutionProfile current = profiles.freeze(context.sourceAppId(),selected);
            context.requireWorkspaceWriter();
            var payload = mapper.valueToTree(current);
            byte[] bytes = CanonicalJson.toCanonicalBytes(payload);
            if (bytes.length > 65_536) throw invalid();
            String storageKey = storageKey(context, current, mapper, acceptanceSource);
            FileParseStorageProof.OcrOutput proof = null;
            if (context.storageProof() != null) {
                FileParseOcrPageAccess.requireScope(context, Objects.requireNonNull(proofSource));
                proof = context.storageProof().ocrOutput(FileParseStorageProof.OcrArtifact.PROFILE,
                        List.of(proofSource.artifactId()), storageKey, bytes);
            }
            var stored = port.storeArtifact(new StoreFileParseArtifactCommand(context.tenantId(), context.sourceAppId(), context.requestId(),
                    FileParseArtifactRole.EVIDENCE, "application/json", bytes, storageKey, proof));
            var artifact = context.requireWorkspaceWriter().addArtifact(new FileParseArtifactWrite(context.tenantId(), context.sourceAppId(),
                    context.requestId(), null, context.stageReceiptId(), FileParseArtifactRole.EVIDENCE, stored.fileCode(), stored.contentType(),
                    stored.sizeBytes(), stored.checksumSha256(), null, null, null, null, false, true,
                    Map.of("kind", KIND, "code", selected.code(), "version", selected.version(), "digest", current.digest()), "SYSTEM", null,
                    ACTOR_PREFIX + context.requestId() + ":" + context.stageReceiptId()));
            return new Frozen(current, artifact.artifactId());
        } catch (OcrCapabilityException exception) {
            throw new FileParseStageExecutionException(exception.errorCode(), exception.retryable(), exception);
        }
    }

    public static OcrExecutionProfile accepted(FileParseProcessorContext context, Object selection, ObjectMapper mapper,
            FileParseArtifactPort port) {
        return selection == null ? null : accepted(context,selection(selection),mapper,port);
    }

    public static void requireCurrent(FileParseProcessorContext context, OcrExecutionProfile accepted, OcrExecutionProfileRegistry profiles) {
        try {
            profiles.requireFrozen(context.sourceAppId(), accepted);
        } catch (OcrCapabilityException failure) {
            throw new FileParseStageExecutionException(failure.errorCode(), failure.retryable(), failure);
        }
    }

    static OcrExecutionProfile resolveSelection(FileParseProcessorContext context, Object selection,
            OcrExecutionProfileRegistry profiles) {
        try {
            return profiles.freeze(context.sourceAppId(), selection(selection));
        } catch (OcrCapabilityException failure) {
            throw new FileParseStageExecutionException(failure.errorCode(), failure.retryable(), failure);
        }
    }

    private static OcrProfileSelection selection(Object selection) {
        if (!(selection instanceof Map<?, ?> map) || !map.keySet().equals(Set.of("code", "version"))
                || !(map.get("code") instanceof String code) || !(map.get("version") instanceof String version))
            throw new IllegalArgumentException("executionProfile requires only explicit code and version strings");
        return new OcrProfileSelection(code,version);
    }

    private static OcrExecutionProfile accepted(FileParseProcessorContext context, OcrProfileSelection selected,
            ObjectMapper mapper, FileParseArtifactPort port) {
        if (context.workspace() == null) return null;
        Objects.requireNonNull(port,"Profile acceptance requires artifact storage");
        OcrExecutionProfile accepted = null;
        var snapshots = FileParseOcrPageAccess.sourceEvidenceArtifacts(context).stream()
                .filter(artifact -> artifact.artifactRole() == FileParseArtifactRole.EVIDENCE
                        && KIND.equals(artifact.safeSummary().get("kind")))
                .sorted(Comparator.comparing(FileParseArtifact::artifactId)).toList();
        for (var artifact : snapshots) {
            FileParseOcrPageAccess.requireScope(context,artifact);
            if (!selected.code().equals(artifact.safeSummary().get("code"))
                    || !selected.version().equals(artifact.safeSummary().get("version"))) continue;
            var frozen = read(context,artifact,mapper,port);
            if (accepted != null && !accepted.equals(frozen)) throw invalid();
            accepted = frozen;
        }
        return accepted;
    }

    /** Each independently leased unit/source can accept the same request profile without sharing a File upload key. */
    private static String storageKey(FileParseProcessorContext context, OcrExecutionProfile profile, ObjectMapper mapper,
            FileParseArtifact acceptanceSource) {
        var identity = mapper.createObjectNode();
        identity.put("tenantId", context.tenantId().toString());
        identity.put("sourceAppId", context.sourceAppId().toString());
        identity.put("requestId", context.requestId().toString());
        if (context.stageReceiptId() == null) identity.putNull("stageReceiptId");
        else identity.put("stageReceiptId", context.stageReceiptId().toString());
        Object unit = context.safeInputs().get("executionUnitCode");
        if (unit == null) identity.putNull("executionUnitCode");
        else if (unit instanceof String code && code.matches("[A-Za-z0-9_.:-]{1,160}")) identity.put("executionUnitCode", code);
        else throw new IllegalArgumentException("Profile acceptance requires a canonical execution unit code");
        identity.put("profileDigest", profile.digest());
        if (acceptanceSource == null) identity.putNull("acceptanceSourceReference");
        else {
            FileParseOcrPageAccess.requireScope(context, acceptanceSource);
            if (acceptanceSource.artifactRole() != FileParseArtifactRole.PREPROCESS_PAGE) {
                throw new IllegalArgumentException("Profile acceptance source must be a trusted preprocessed page");
            }
            identity.put("acceptanceSourceReference", "artifact:" + acceptanceSource.artifactId());
        }
        return ACTOR_PREFIX + CanonicalJson.sha256Hex(identity);
    }

    private static OcrExecutionProfile read(FileParseProcessorContext context, FileParseArtifact artifact, ObjectMapper mapper,
            FileParseArtifactPort port) {
        if (!"SYSTEM".equals(artifact.producedByType()) || artifact.producedById() != null || artifact.producedByRef() == null
                || !artifact.producedByRef().startsWith(ACTOR_PREFIX) || !"application/json".equals(artifact.contentType())
                || artifact.sizeBytes() > 65_536) throw invalid();
        var content = port.readContent(new ReadFileParseArtifactContentCommand(context.tenantId(), context.sourceAppId(), context.requestId(),
                artifact.fileCode(), FileParseArtifactRole.EVIDENCE, FileParseStorageProof.PROFILE_READ_PURPOSE,
                Set.of("application/json"), context.storageProof(), context.storageProof() == null ? null : artifact.artifactId()));
        if (content == null || content.bytes().length > 65_536 || !artifact.fileCode().equals(content.fileCode())
                || !artifact.contentType().equals(content.contentType()) || artifact.sizeBytes() != content.bytes().length
                || !artifact.checksumSha256().equals(FileParseContentDigests.sha256Hex(content.bytes()))) throw invalid();
        try {
            var payload = mapper.readTree(content.bytes());
            if (!payload.isObject() || !Set.copyOf(payload.propertyNames()).equals(
                    Set.of("sourceAppId", "code", "version", "providerCode", "options", "digest"))) throw invalid();
            OcrExecutionProfile frozen = mapper.treeToValue(payload, OcrExecutionProfile.class);
            if (!context.sourceAppId().equals(frozen.sourceAppId()) || !frozen.code().equals(artifact.safeSummary().get("code"))
                    || !frozen.version().equals(artifact.safeSummary().get("version"))
                    || !frozen.digest().equals(artifact.safeSummary().get("digest"))) throw invalid();
            return frozen;
        } catch (RuntimeException exception) {
            throw invalid();
        }
    }

    private static FileParseStageExecutionException invalid() {
        return new FileParseStageExecutionException("OCR_EXECUTION_PROFILE_EVIDENCE_INVALID", false,
                new IllegalArgumentException("Accepted OCR profile evidence is unavailable or conflicting"));
    }
}
