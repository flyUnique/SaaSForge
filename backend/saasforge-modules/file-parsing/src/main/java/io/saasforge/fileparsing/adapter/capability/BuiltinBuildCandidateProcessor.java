package io.saasforge.fileparsing.adapter.capability;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.fileparsing.core.business.FileParseBusinessHandlerRegistry;
import io.saasforge.fileparsing.core.business.FileParseCandidateContext;
import io.saasforge.fileparsing.core.business.FileParseCandidateDraft;
import io.saasforge.fileparsing.core.business.FileParseCandidateIdentity;
import io.saasforge.fileparsing.core.business.FileParseCandidateSourceReference;
import io.saasforge.fileparsing.core.business.FileParseSummaryProjection;
import io.saasforge.fileparsing.core.business.FileParseSafeSummaryContributor;
import io.saasforge.fileparsing.core.crypto.CanonicalJson;
import io.saasforge.fileparsing.core.stage.FileParseCandidateItemWrite;
import io.saasforge.fileparsing.core.stage.FileParseExecutionTarget;
import io.saasforge.fileparsing.core.stage.FileParseProcessorContext;
import io.saasforge.fileparsing.core.stage.FileParseProcessorResult;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.workspace.FileParseCandidateItem;
import io.saasforge.fileparsing.core.workspace.FileParseCandidateItemState;
import io.saasforge.fileparsing.core.workspace.FileParseIssue;
import io.saasforge.fileparsing.port.FileParseStageProcessor;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

public class BuiltinBuildCandidateProcessor implements FileParseStageProcessor {

    private final ObjectMapper objectMapper;
    private final FileParseBusinessHandlerRegistry handlers;
    private final io.saasforge.fileparsing.port.FileParseDocumentProfilePort profiles;
    private final BusinessHandlerProcessorSupport businessSupport;
    private final io.saasforge.fileparsing.application.quality.FileParseQualityProofVerifier qualityProof;

    public BuiltinBuildCandidateProcessor(ObjectMapper objectMapper) {
        this(objectMapper, new FileParseBusinessHandlerRegistry(List.of()));
    }

    public BuiltinBuildCandidateProcessor(ObjectMapper objectMapper, FileParseBusinessHandlerRegistry handlers) {
        this(objectMapper, handlers, null);
    }

    public BuiltinBuildCandidateProcessor(ObjectMapper mapper, FileParseBusinessHandlerRegistry handlers,
            io.saasforge.fileparsing.port.FileParseDocumentProfilePort profiles) {
        this(mapper, handlers, profiles, null);
    }

    public BuiltinBuildCandidateProcessor(ObjectMapper mapper, FileParseBusinessHandlerRegistry handlers,
            io.saasforge.fileparsing.port.FileParseDocumentProfilePort profiles,
            io.saasforge.fileparsing.port.FileParseAiExecutionContextResolver contexts) {
        this(mapper, handlers, profiles, contexts, null);
    }

    public BuiltinBuildCandidateProcessor(ObjectMapper mapper, FileParseBusinessHandlerRegistry handlers,
            io.saasforge.fileparsing.port.FileParseDocumentProfilePort profiles,
            io.saasforge.fileparsing.port.FileParseAiExecutionContextResolver contexts,
            io.saasforge.fileparsing.application.quality.FileParseQualityProofVerifier qualityProof) {
        this.qualityProof = qualityProof;
        this.businessSupport = contexts == null ? null : new BusinessHandlerProcessorSupport(handlers, mapper, profiles, contexts);
        this.handlers = Objects.requireNonNull(handlers);
        this.objectMapper = Objects.requireNonNull(mapper);
        this.profiles = profiles;
    }

    private Map<String, Object> candidateSummary(
            FileParseProcessorContext context,
            JsonNode candidate,
            FileParseCandidateItemState state,
            int qualityScore,
            String profileCode,
            String handlerCode
    ) {
        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("requestId", context.requestId().toString());
        summary.put("profileCode", profileCode);
        summary.put("status", state.name());
        summary.put("qualityScore", qualityScore);
        handlers.find(handlerCode)
                .ifPresentOrElse(handler -> {
                    Map<String, Object> business = new LinkedHashMap<>(handler.summaryProjection().project(candidate));
                    FileParseSafeSummaryContributor contributor = handler.safeSummaryContributor();
                    Map<String, Object> contributed = contributor == null ? Map.of() : contributor.contribute(candidate);
                    for (Map.Entry<String, Object> entry : contributed.entrySet()) {
                        if (business.putIfAbsent(entry.getKey(), entry.getValue()) != null) {
                            throw new IllegalArgumentException("business summary field is declared more than once: " + entry.getKey());
                        }
                    }
                    summary.put("business", FileParseSafeSummaryContributor.validate(objectMapper, business));
                }, () -> FileParseSummaryProjection.empty().project(candidate).forEach(summary::putIfAbsent));
        return Map.copyOf(summary);
    }

    @Override
    public io.saasforge.fileparsing.core.stage.FileParseProcessorDescriptor descriptor() {
        return io.saasforge.fileparsing.core.stage.FileParseProcessorDescriptor.builder(
                        "builtin.build-candidate", "1", FileParseStageCode.BUILD_CANDIDATE)
                .supportedTargets(Set.of(FileParseExecutionTarget.IN_PROCESS))
                .inputRoles(Set.of(io.saasforge.fileparsing.core.workspace.FileParseArtifactRole.EXTRACTED_JSON))
                .candidateItems(true)
                .build();
    }

    @Override
    public String processorCode() {
        return "builtin.build-candidate";
    }

    @Override
    public String processorVersion() {
        return "1";
    }

    @Override
    public FileParseStageCode stageCode() {
        return FileParseStageCode.BUILD_CANDIDATE;
    }

    @Override
    public Set<FileParseExecutionTarget> allowedTargets() {
        return Set.of(FileParseExecutionTarget.IN_PROCESS);
    }

    @Override
    public boolean skippable() {
        return false;
    }

    @Override
    public long maximumInputBytes() {
        return 1024L * 1024L;
    }

    @Override
    public long maximumOutputBytes() {
        return 1024L * 1024L;
    }

    @Override
    public FileParseProcessorResult execute(FileParseProcessorContext context) {
        if (context.stageCode() != stageCode()) {
            throw new IllegalArgumentException("build-candidate processor received wrong stage");
        }
        Map<String, Object> output = new LinkedHashMap<>(context.safeInputs());
        output.putIfAbsent("schemaVersion", "v1");
        output.put("qualityScore", qualityScore(output.get("qualityScore")));
        List<CandidateBuildInput> buildInputs = candidateBuildInputs(context.safeInputs());
        if (buildInputs.size() == 1 && buildInputs.getFirst().groupId() == null) {
            output.put("candidate", buildInputs.getFirst().candidate());
        }
        List<FileParseCandidateDraft> candidates = new ArrayList<>();
        Map<Long, io.saasforge.fileparsing.core.profile.FileParseProfileVersion> groupProfiles = profiles == null ? java.util.Collections.emptyMap()
                : profiles.resolveForGroups(new io.saasforge.fileparsing.core.flow.FileParseExecutionScope(
                        context.tenantId(), context.sourceAppId(), context.requestId()),
                        buildInputs.stream().map(CandidateBuildInput::groupId).distinct().toList(),
                        context.requireWorkspace().request().profileVersionId());
        var businessContext = businessSupport == null ? null : businessSupport.businessContext(context, context.safeInputs());
        var authorized = new java.util.HashSet<String>();
        for (CandidateBuildInput buildInput : buildInputs) {
            requireKnownGroup(context, buildInput.groupId());
            var profile = groupProfiles.get(buildInput.groupId());
            if (profiles != null && profile == null) throw new IllegalStateException("document Profile binding is unavailable");
            if (qualityProof != null) qualityProof.verifyForBuild(context, buildInput.groupId(), buildInput.candidate(), profile);
            else {
                var rootProfile = profiles == null ? null : profiles.resolve(
                        new io.saasforge.fileparsing.core.flow.FileParseExecutionScope(context.tenantId(), context.sourceAppId(), context.requestId()),
                        null, context.requireWorkspace().request().profileVersionId());
                if (profile != null && io.saasforge.fileparsing.core.quality.PostQualityConfiguration.required(profile)
                        || profile != null && io.saasforge.fileparsing.application.quality.FileParseStrategyProofVerifier.required(profile, objectMapper)
                        || rootProfile != null && io.saasforge.fileparsing.core.quality.PostQualityConfiguration.required(rootProfile)
                        || profiles == null && (context.safeInputs().containsKey(io.saasforge.fileparsing.application.quality.FileParseQualityProofVerifier.PROOF_KEY)
                            || context.safeInputs().containsKey(io.saasforge.fileparsing.application.quality.FileParseQualityProofVerifier.PENDING_KEY)
                            || context.safeInputs().containsKey(io.saasforge.fileparsing.application.quality.FileParseStrategyProofVerifier.PROOF_KEY))) {
                    throw new IllegalStateException("file parse quality proof verifier is required before candidate construction");
                }
            }
            if (businessSupport != null) businessSupport.handlerForProfile(context, profile, businessContext, authorized);
            var handler = handlers.find(profile == null ? context.requireWorkspace().request().businessHandlerCode() : profile.businessHandlerCode());
            if (profiles != null && handler.isEmpty()) throw new IllegalStateException("document business handler is unavailable");
            FileParseCandidateIdentity identity = io.saasforge.fileparsing.core.business.FileParseCandidateIdentities.from(
                    context.requireWorkspace(), buildInput.groupId(), profile == null ? context.requireWorkspace().request().profileVersionId()
                            : profile.profileVersionId(), null);
            List<FileParseCandidateDraft> built = handler
                    .map(value -> value.buildCandidates(new FileParseCandidateContext(
                            identity,
                            buildInput.candidate(),
                            io.saasforge.fileparsing.core.business.FileParseCandidateMetadata.schemaVersion(profile, output.get("schemaVersion").toString()),
                            io.saasforge.fileparsing.core.business.FileParseCandidateMetadata.qualityForGroup(output, buildInput.groupId()),
                            context.requireWorkspace().issues()
                    )))
                    .orElseGet(() -> List.of(new FileParseCandidateDraft(
                            "candidate",
                            identity.groupId(),
                            buildInput.candidate(),
                            "/",
                            identity.availableSourceReferences()
                    )));
            if (built == null || built.isEmpty()) {
                throw new IllegalArgumentException("business candidate builder must return at least one candidate");
            }
            for (FileParseCandidateDraft draft : built) {
                if (buildInput.groupId() != null && !buildInput.groupId().equals(draft.groupId())) {
                    throw new IllegalArgumentException("business candidate builder cannot change trusted group identity");
                }
                validateSourceReferences(identity, draft);
                candidates.add(draft);
            }
        }
        if (candidates.isEmpty() || candidates.size() > 200) {
            throw new IllegalArgumentException("business candidate builder must return 1 to 200 candidates");
        }
        List<Long> createdIds = new ArrayList<>();
        Map<String, Integer> identityOrdinals = new LinkedHashMap<>();
        for (int index = 0; index < candidates.size(); index++) {
            FileParseCandidateDraft draft = candidates.get(index);
            JsonNode itemCandidate = draft.candidatePayload();
            var targetProfile = groupProfiles.get(draft.groupId());
            String sourceIdentity = io.saasforge.common.crypto.Sha256Digests.framed(
                    String.valueOf(draft.groupId()), draft.candidateType(), draft.sourcePointer(),
                    CanonicalJson.toCanonicalString(objectMapper.valueToTree(draft.sourceReferences())));
            int ordinal = identityOrdinals.merge(sourceIdentity, 1, Integer::sum);
            String itemCode = "candidate-" + io.saasforge.common.crypto.Sha256Digests.framed(sourceIdentity, Integer.toString(ordinal));
            Long profileVersionId = targetProfile == null ? context.requireWorkspace().request().profileVersionId() : targetProfile.profileVersionId();
            var existing = context.requireWorkspace().candidateItems().stream().filter(item -> item.itemCode().equals(itemCode)).findFirst();
            if (existing.isPresent()) {
                var item = existing.orElseThrow();
                if (!java.util.Objects.equals(item.groupId(), draft.groupId()) || !item.profileVersionId().equals(profileVersionId)
                        || item.versionNo() == 0 && !item.candidateDigest().equals(CanonicalJson.sha256Hex(itemCandidate)))
                    throw new IllegalStateException("candidate source identity changed during BUILD retry");
                createdIds.add(item.candidateItemId());
                continue;
            }
            int candidateIndex = index;
            List<FileParseIssue> issues = context.requireWorkspace().issues().stream()
                    .filter(issue -> FileParseCandidateIssueScope.appliesTo(
                            issue,
                            candidateIndex,
                            draft,
                            candidates))
                    .toList();
            int blockingIssueCount = blockingIssueCount(issues);
            FileParseCandidateItemState state = blockingIssueCount > 0
                    ? FileParseCandidateItemState.FAILED
                    : FileParseCandidateItemState.READY;
            int itemQualityScore = io.saasforge.fileparsing.core.business.FileParseCandidateMetadata.qualityForGroup(output, draft.groupId());
            FileParseCandidateItem item = context.requireWorkspaceWriter().addCandidateItem(new FileParseCandidateItemWrite(
                    context.tenantId(),
                    context.sourceAppId(),
                    context.requestId(),
                    targetProfile == null ? context.requireWorkspace().request().profileVersionId() : targetProfile.profileVersionId(),
                    null,
                    draft.groupId(),
                    itemCode,
                    io.saasforge.fileparsing.core.business.FileParseCandidateMetadata.schemaVersion(targetProfile, output.get("schemaVersion").toString()),
                    itemCandidate,
                    CanonicalJson.sha256Hex(itemCandidate),
                    itemQualityScore,
                    issues.size(),
                    blockingIssueCount,
                    state,
                    candidateSummary(context, itemCandidate, state, itemQualityScore,
                            targetProfile == null ? context.requireWorkspace().request().profileCode() : targetProfile.profileCode(),
                            targetProfile == null ? context.requireWorkspace().request().businessHandlerCode() : targetProfile.businessHandlerCode()),
                    "SYSTEM",
                    null,
                    "file-parse-stage:build-candidate"
            ));
            createdIds.add(item.candidateItemId());
        }
        return FileParseProcessorResult.success(output).withCreatedCandidateItemIds(createdIds);
    }

    static FileParseCandidateIdentity candidateIdentity(FileParseProcessorContext context, Long groupId) {
        return io.saasforge.fileparsing.core.business.FileParseCandidateIdentities.from(
                context.requireWorkspace(), groupId, context.requireWorkspace().request().profileVersionId(), null);
    }

    private static void validateSourceReferences(
            FileParseCandidateIdentity identity,
            FileParseCandidateDraft draft
    ) {
        List<FileParseCandidateSourceReference> available = identity.availableSourceReferences();
        if (!available.containsAll(draft.sourceReferences())) {
            throw new IllegalArgumentException("candidate source reference does not belong to request group");
        }
    }

    private JsonNode sourceCandidate(Map<String, Object> inputs) {
        Object value = firstPresent(inputs, "normalizedCandidate", "candidateDraft", "candidate");
        if (value == null) {
            throw new IllegalArgumentException("build-candidate processor requires a candidate payload");
        }
        return value instanceof JsonNode node ? node.deepCopy() : objectMapper.valueToTree(value);
    }

    private List<CandidateBuildInput> candidateBuildInputs(Map<String, Object> inputs) {
        String groupedField = FileParseCandidateGroupPayloads.contains(
                inputs, FileParseCandidateGroupPayloads.NORMALIZED)
                ? FileParseCandidateGroupPayloads.NORMALIZED
                : FileParseCandidateGroupPayloads.contains(inputs, FileParseCandidateGroupPayloads.EXTRACTED)
                ? FileParseCandidateGroupPayloads.EXTRACTED
                : null;
        if (groupedField == null) {
            return List.of(new CandidateBuildInput(null, sourceCandidate(inputs)));
        }
        return FileParseCandidateGroupPayloads.read(objectMapper, inputs, groupedField).stream()
                .map(group -> new CandidateBuildInput(group.groupId(), group.candidate()))
                .toList();
    }

    private static void requireKnownGroup(FileParseProcessorContext context, Long groupId) {
        if (groupId == null) {
            return;
        }
        boolean known = context.requireWorkspace().groups().stream()
                .anyMatch(group -> groupId.equals(group.groupId()));
        if (!known) {
            throw new IllegalArgumentException("candidate group does not belong to request");
        }
    }

    private static Object firstPresent(Map<String, Object> inputs, String... fieldNames) {
        for (String fieldName : fieldNames) {
            if (inputs.containsKey(fieldName)) {
                return inputs.get(fieldName);
            }
        }
        return null;
    }

    private static int qualityScore(Object value) {
        return io.saasforge.fileparsing.core.business.FileParseCandidateMetadata.qualityScore(value);
    }

    private static int blockingIssueCount(List<FileParseIssue> issues) {
        return (int) issues.stream().filter(FileParseIssue::blocking).count();
    }

    private record CandidateBuildInput(Long groupId, JsonNode candidate) {

        private CandidateBuildInput {
            candidate = Objects.requireNonNull(candidate, "candidate must not be null").deepCopy();
        }

        @Override
        public JsonNode candidate() {
            return candidate.deepCopy();
        }
    }
}
