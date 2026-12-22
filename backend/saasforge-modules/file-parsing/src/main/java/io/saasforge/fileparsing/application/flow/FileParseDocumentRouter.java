package io.saasforge.fileparsing.application.flow;

import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.fileparsing.application.pipeline.FileParsePipelineJobPayload;
import io.saasforge.fileparsing.core.business.FileParseBusinessAction;
import io.saasforge.fileparsing.core.business.FileParseBusinessContext;
import io.saasforge.fileparsing.core.business.FileParseBusinessHandlerRegistry;
import io.saasforge.fileparsing.core.business.FileParseBusinessReference;
import io.saasforge.fileparsing.core.crypto.CanonicalJson;
import io.saasforge.fileparsing.core.flow.FileParseExecutionScope;
import io.saasforge.fileparsing.core.flow.FileParseBusinessRouteBinding;
import io.saasforge.fileparsing.core.flow.FileParseUnitInputDigest;
import io.saasforge.fileparsing.core.flow.FileParseUnitKind;
import io.saasforge.fileparsing.core.flow.FileParseUnitPlan;
import io.saasforge.fileparsing.core.preprocess.FileParseInputRecipeProfiles;
import io.saasforge.fileparsing.core.profile.FileParseProfileVersion;
import io.saasforge.fileparsing.core.stage.FileParseExecutionPolicyRegistry;
import io.saasforge.fileparsing.core.stage.FileParseProcessorContext;
import io.saasforge.fileparsing.core.stage.FileParseStageExecutionException;
import io.saasforge.fileparsing.core.stage.FileParseStageWorkspaceView;
import io.saasforge.fileparsing.core.transform.FileParseCleaningRules;
import io.saasforge.fileparsing.core.workspace.FileParseCheckpoint;
import io.saasforge.fileparsing.core.workspace.FileParseCheckpointState;
import io.saasforge.fileparsing.core.workspace.FileParseCheckpointType;
import io.saasforge.fileparsing.core.workspace.FileParseGroup;
import io.saasforge.fileparsing.core.workspace.FileParseGroupItem;
import io.saasforge.fileparsing.core.workspace.FileParseGroupState;
import io.saasforge.fileparsing.core.workspace.FileParseRouteConfirmation;
import io.saasforge.fileparsing.port.FileParseAiExecutionContextResolver;
import io.saasforge.fileparsing.port.FileParseCheckpointRepository;
import io.saasforge.fileparsing.port.FileParseExecutionUnitRepository;
import io.saasforge.fileparsing.port.FileParseProfileRepository;
import io.saasforge.fileparsing.port.FileParseRequestSnapshot;
import io.saasforge.fileparsing.port.FileParseRoutingProvider;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

public final class FileParseDocumentRouter {
    private final FileParseProfileRepository profiles;
    private final FileParseExecutionUnitRepository units;
    private final FileParseBusinessHandlerRegistry handlers;
    private final FileParseAiExecutionContextResolver contexts;
    private final ObjectMapper mapper;
    private final Clock clock;
    private final FileParseExecutionPolicyRegistry policies;
    private final FileParseRoutingConfiguration routing;
    private final AsyncJobRepository jobs;
    private final FileParseCheckpointRepository checkpoints;

    public FileParseDocumentRouter(FileParseProfileRepository profiles, FileParseExecutionUnitRepository units,
            FileParseBusinessHandlerRegistry handlers, FileParseAiExecutionContextResolver contexts,
            ObjectMapper mapper, Clock clock, FileParseExecutionPolicyRegistry policies,
            FileParseRoutingConfiguration routing, AsyncJobRepository jobs, FileParseCheckpointRepository checkpoints) {
        this.policies = Objects.requireNonNull(policies);
        this.profiles = Objects.requireNonNull(profiles);
        this.units = Objects.requireNonNull(units);
        this.handlers = Objects.requireNonNull(handlers);
        this.contexts = Objects.requireNonNull(contexts);
        this.mapper = Objects.requireNonNull(mapper);
        this.clock = Objects.requireNonNull(clock);
        this.routing = Objects.requireNonNull(routing);
        this.jobs = Objects.requireNonNull(jobs);
        this.checkpoints = Objects.requireNonNull(checkpoints);
    }

    public RoutingResult route(FileParseProcessorContext context) {
        var workspace = context.requireWorkspace();
        var request = workspace.request();
        if (!context.tenantId().equals(request.tenantId()) || !context.sourceAppId().equals(request.sourceAppId())
                || !context.requestId().equals(request.requestId())) {
            throw new IllegalArgumentException("routing workspace scope mismatch");
        }
        var scope = new FileParseExecutionScope(context.tenantId(), context.sourceAppId(), context.requestId());
        var business = FileParseExecutionBusinessContexts.resolve(context, contexts);
        var reference = new FileParseBusinessReference(request.bizType(), request.bizId());
        var groups = documentGroups(workspace, context.safeInputs().getOrDefault("documentProbes", Map.of()));
        var businessSelection = FileParseRoutingConfiguration.usesProvider(context.safeParameters())
                ? resolveBusinessRoutes(scope, request, groups, business, reference) : null;
        if (businessSelection != null && businessSelection.pending() != null) {
            return new RoutingResult(List.of(), businessSelection.pending());
        }

        JsonNode rules = businessSelection == null ? mapper.valueToTree(context.safeParameters().get("routes")) : null;
        if (businessSelection == null && (!rules.isArray() || rules.isEmpty())) {
            throw new IllegalArgumentException("document routing requires explicit routes");
        }
        Map<Long, List<FileParseGroupItem>> byGroup = workspace.groupItems().stream().collect(Collectors.groupingBy(FileParseGroupItem::groupId));
        var artifacts = workspace.artifacts().stream().collect(Collectors.toMap(
                artifact -> artifact.artifactId(), Function.identity()));
        var planned = new ArrayList<FileParseUnitPlan>();
        for (var group : groups) {
            var route = businessSelection == null ? staticRoute(scope.sourceAppId(), rules, group) : businessSelection.routes().get(group.id());
            var target = route.target();
            handlers.require(target.businessHandlerCode()).requireAccess(business, reference, FileParseBusinessAction.OPERATE);
            var extraction = FileParseRoutingConfiguration.requireExtraction(target, policies);
            if (businessSelection == null && !FileParseInputRecipeProfiles.recipes(target.stageConfig(), mapper).isEmpty()) {
                FileParseInputRecipeProfiles.requireEffective(entry(request).stageConfig(), target.stageConfig(), mapper);
            }
            List<Long> artifactIds = byGroup.getOrDefault(group.id(), List.of()).stream()
                    .sorted(Comparator.comparingInt(FileParseGroupItem::itemOrder)).map(FileParseGroupItem::artifactId).toList();
            if (artifactIds.isEmpty()) {
                throw new IllegalArgumentException("routed group has no source artifacts");
            }
            List<List<Long>> batches = route.granularity() == FileParseRoutingProvider.Granularity.PAGE
                    ? artifactIds.stream().map(List::of).toList() : List.of(artifactIds);
            var parameters = new LinkedHashMap<>(extraction.safeParameters());
            parameters.put("_fileParseDecision", Map.of("routeCode", route.code(),
                    "profileContentHash", target.contentHash(), "evidenceDigest", group.evidenceDigest()));
            for (int index = 0; index < batches.size(); index++) {
                var sourceIds = batches.get(index);
                var sources = sourceIds.stream().map(id -> {
                    var artifact = artifacts.get(id);
                    if (artifact == null) {
                        throw new IllegalArgumentException("route source artifact is unavailable");
                    }
                    return new FileParseUnitInputDigest.Source(id, artifact.checksumSha256());
                }).toList();
                String digest = FileParseUnitInputDigest.compute(target.profileVersionId(), target.contentHash(),
                        extraction.processorCode(), extraction.processorVersion(), parameters, sources, mapper);
                planned.add(new FileParseUnitPlan("group-" + group.id() + "-unit-" + String.format(Locale.ROOT, "%05d", index),
                        group.id(), sourceIds, target.profileVersionId(), target.businessHandlerCode(), extraction.processorCode(),
                        extraction.processorVersion(), parameters, digest, null, FileParseUnitKind.ROOT, null, null, route.binding()));
            }
        }
        units.freezeBatch(scope, planned, request.versionNo(), clock.instant());
        return new RoutingResult(List.copyOf(planned), null);
    }

    private List<GroupEvidence> documentGroups(FileParseStageWorkspaceView workspace, Object rawProbes) {
        JsonNode probes = mapper.valueToTree(rawProbes);
        var groups = workspace.groups().stream().sorted(Comparator.comparingInt(FileParseGroup::groupOrder)).map(group -> {
            if (group.state() != FileParseGroupState.CONFIRMED) {
                throw new FileParseStageExecutionException("FILE_PARSE_ROUTE_GROUP_UNCONFIRMED", false);
            }
            var evidence = mapper.createObjectNode().put("groupType", group.groupType());
            evidence.set("summary", mapper.valueToTree(group.safeSummary()));
            JsonNode probe = probes.path(group.groupId().toString());
            if (!probe.isMissingNode()) {
                evidence.set("probe", probe);
            }
            BigDecimal confidence = probe.path("confidence").isNumber() ? probe.path("confidence").decimalValue() : group.confidence();
            return new GroupEvidence(group.groupId(), evidence, CanonicalJson.sha256Hex(evidence), confidence);
        }).toList();
        if (groups.isEmpty()) {
            throw new IllegalArgumentException("document routing requires at least one group");
        }
        return groups;
    }

    private SelectedRoute staticRoute(Long appId, JsonNode rules, GroupEvidence group) {
        JsonNode selected = selectStaticRule(rules, group.evidence());
        if (selected.has("minimumConfidence") && !selected.path("minimumConfidence").isNumber()) {
            throw new IllegalArgumentException("minimumConfidence must be numeric");
        }
        BigDecimal minimum = selected.path("minimumConfidence").isNumber()
                ? selected.path("minimumConfidence").decimalValue() : BigDecimal.ZERO;
        if (minimum.signum() < 0 || minimum.compareTo(BigDecimal.ONE) > 0) {
            throw new IllegalArgumentException("minimumConfidence must be between zero and one");
        }
        if (minimum.signum() > 0 && (group.confidence() == null || group.confidence().compareTo(minimum) < 0)) {
            throw new FileParseStageExecutionException("FILE_PARSE_ROUTE_LOW_CONFIDENCE", false);
        }
        JsonNode version = selected.path("profileVersionNo");
        if (!version.isIntegralNumber() || !version.canConvertToInt() || version.asInt() < 1) {
            throw new IllegalArgumentException("target profile version must be explicit");
        }
        var target = FileParseRoutingConfiguration.requireTarget(profiles, appId, text(selected, "profileCode"), version.asInt());
        var granularity = FileParseRoutingProvider.Granularity.valueOf(selected.path("granularity").asText("GROUP"));
        return new SelectedRoute(text(selected, "routeCode"), target, granularity, null);
    }

    public void requireConfirmationAccess(FileParseRequestSnapshot request, AsyncJob job,
            FileParseCheckpoint checkpoint, Set<String> selectedCodes, FileParseBusinessContext confirmer) {
        var scope = new FileParseExecutionScope(request.tenantId(), request.sourceAppId(), request.requestId());
        if (!scope.tenantId().equals(confirmer.tenantId()) || !scope.sourceAppId().equals(confirmer.appId())
                || !scope.requestId().equals(checkpoint.requestId()) || !request.asyncJobId().equals(checkpoint.asyncJobId())) {
            throw new IllegalArgumentException("route confirmation scope mismatch");
        }
        var entry = entry(request);
        var release = pinnedRelease(scope, request, entry, job).release();
        if (!release.reference().version().equals(checkpoint.safeSummary().get("releaseVersion"))
                || !release.reference().digest().equals(checkpoint.safeSummary().get("releaseDigest"))) {
            throw new FileParseStageExecutionException("FILE_PARSE_ROUTE_CONFIRMATION_STALE", false);
        }
        var options = options(release);
        var reference = new FileParseBusinessReference(request.bizType(), request.bizId());
        Map<RouteTarget, FileParseProfileVersion> loaded = new HashMap<>();
        for (String code : selectedCodes) {
            var target = loadTarget(entry, requireOption(options, code), loaded);
            handlers.require(target.businessHandlerCode()).requireAccess(confirmer, reference, FileParseBusinessAction.OPERATE);
        }
    }

    private FileParseRoutingConfiguration.BoundRelease pinnedRelease(FileParseExecutionScope scope,
            FileParseRequestSnapshot request, FileParseProfileVersion entry, AsyncJob job) {
        var payload = FileParsePipelineJobPayload.from(job);
        if (!scope.tenantId().equals(job.tenantId()) || !scope.sourceAppId().equals(job.sourceAppId())
                || !request.asyncJobId().equals(job.jobId()) || !request.requestId().equals(payload.requestId())
                || !request.profileVersionId().equals(payload.profileVersionId())) {
            throw new FileParseStageExecutionException("FILE_PARSE_ROUTING_RELEASE_BINDING_INVALID", false);
        }
        return routing.readBoundRelease(scope, entry, job.payload().get(FileParseRoutingConfiguration.JOB_PAYLOAD_KEY));
    }

    private static Map<String, FileParseRoutingProvider.Route> options(FileParseRoutingProvider.Release release) {
        return release.routes().stream().collect(Collectors.toMap(FileParseRoutingProvider.Route::code, Function.identity()));
    }

    private BusinessSelection resolveBusinessRoutes(FileParseExecutionScope scope,
            FileParseRequestSnapshot request, List<GroupEvidence> groups, FileParseBusinessContext business,
            FileParseBusinessReference reference) {
        AsyncJob job = jobs.findById(scope.tenantId(), scope.sourceAppId(), request.asyncJobId()).orElseThrow();
        var entry = entry(request);
        var bound = pinnedRelease(scope, request, entry, job);
        var release = bound.release();
        var options = options(release);
        var confirmation = readOverrides(scope, request.asyncJobId(), release.reference(), groups);
        Map<RouteTarget, FileParseProfileVersion> loaded = new HashMap<>();
        Map<Long, SelectedRoute> selected = new LinkedHashMap<>();
        Map<String, List<String>> choices = new LinkedHashMap<>();
        Map<String, String> evidenceDigests = new LinkedHashMap<>();
        Map<String, String> matchStatuses = new LinkedHashMap<>();
        for (var group : groups) {
            String key = group.id().toString();
            String code = confirmation.routes().get(group.id());
            boolean manual = code != null;
            if (!manual) {
                var match = Objects.requireNonNull(bound.provider().match(scope, release.reference(), group.evidence().deepCopy()));
                if (match.status() != FileParseRoutingProvider.MatchStatus.MATCHED) {
                    List<String> allowed = match.candidateRouteCodes().stream().filter(candidate -> {
                        var option = requireOption(options, candidate);
                        var target = loadTarget(entry, option, loaded);
                        try {
                            handlers.require(target.businessHandlerCode()).requireAccess(business, reference, FileParseBusinessAction.OPERATE);
                            return true;
                        } catch (SecurityException denied) {
                            return false;
                        }
                    }).limit(65).toList();
                    if (allowed.isEmpty() || allowed.size() > 64) {
                        throw new FileParseStageExecutionException("FILE_PARSE_ROUTE_NO_ELIGIBLE_CONFIRMATION", false);
                    }
                    choices.put(key, allowed);
                    evidenceDigests.put(key, group.evidenceDigest());
                    matchStatuses.put(key, match.status().name());
                    continue;
                }
                code = match.routeCode();
            }
            var option = requireOption(options, code);
            var target = loadTarget(entry, option, loaded);
            FileParseCleaningRules.validate(option.cleaning());
            selected.put(group.id(), new SelectedRoute(code, target, option.granularity(),
                    new FileParseBusinessRouteBinding(release.reference().version(), release.reference().digest(),
                            group.evidenceDigest(), manual ? confirmation.id() : null, option.cleaning())));
        }
        if (choices.isEmpty()) {
            return new BusinessSelection(selected, null);
        }
        if (confirmation.id() != null) {
            throw new FileParseStageExecutionException("FILE_PARSE_ROUTE_CONFIRMATION_STALE", false);
        }
        var pending = new PendingConfirmation(job.timeoutAt(), Map.of("choices", Map.copyOf(choices),
                "evidenceDigests", Map.copyOf(evidenceDigests), "matchStatuses", Map.copyOf(matchStatuses),
                "releaseDigest", release.reference().digest(), "releaseVersion", release.reference().version()));
        return new BusinessSelection(Map.of(), pending);
    }

    private ConfirmedRoutes readOverrides(FileParseExecutionScope scope, Long jobId,
            FileParseRoutingProvider.ReleaseRef release, List<GroupEvidence> groups) {
        return checkpoints.findLatestByType(scope.tenantId(), scope.sourceAppId(), scope.requestId(),
                FileParseCheckpointType.ROUTE_CONFIRMATION)
                .filter(row -> row.state() == FileParseCheckpointState.CONFIRMED)
                .map(row -> {
                    var choices = FileParseRouteConfirmation.selectedRoutes(row);
                    var digests = mapper.valueToTree(row.safeSummary().get("evidenceDigests"));
                    var expected = groups.stream().filter(group -> choices.containsKey(group.id()))
                            .collect(Collectors.toMap(group -> group.id().toString(), GroupEvidence::evidenceDigest));
                    if (!jobId.equals(row.asyncJobId()) || !release.version().equals(row.safeSummary().get("releaseVersion"))
                            || !release.digest().equals(row.safeSummary().get("releaseDigest")) || expected.size() != choices.size()
                            || !mapper.valueToTree(expected).equals(digests)) {
                        throw new FileParseStageExecutionException("FILE_PARSE_ROUTE_CONFIRMATION_STALE", false);
                    }
                    return new ConfirmedRoutes(row.checkpointId(), choices);
                }).orElseGet(() -> new ConfirmedRoutes(null, Map.of()));
    }

    private FileParseProfileVersion loadTarget(FileParseProfileVersion entry, FileParseRoutingProvider.Route route,
            Map<RouteTarget, FileParseProfileVersion> loaded) {
        return loaded.computeIfAbsent(new RouteTarget(route.profileCode(), route.profileVersionNo()), key -> {
            var target = FileParseRoutingConfiguration.requireTarget(profiles, entry.appId(), key.code(), key.version());
            routing.verifyBusinessTarget(entry, target);
            return target;
        });
    }

    private static FileParseRoutingProvider.Route requireOption(Map<String, FileParseRoutingProvider.Route> options, String code) {
        var route = options.get(code);
        if (route == null) {
            throw new FileParseStageExecutionException("FILE_PARSE_ROUTE_NOT_IN_RELEASE", false);
        }
        return route;
    }

    private FileParseProfileVersion entry(FileParseRequestSnapshot request) {
        return profiles.findVersionById(request.sourceAppId(), request.profileVersionId())
                .filter(version -> request.sourceAppId().equals(version.appId())
                        && request.profileVersionId().equals(version.profileVersionId())
                        && version.status() == FileParseProfileVersion.Status.PUBLISHED)
                .orElseThrow(() -> new IllegalArgumentException("entry Profile is unavailable for routing"));
    }

    private JsonNode selectStaticRule(JsonNode rules, JsonNode evidence) {
        List<JsonNode> matched = new ArrayList<>();
        List<JsonNode> fallbacks = new ArrayList<>();
        for (JsonNode rule : rules) {
            if (rule.path("fallback").asBoolean(false)) {
                fallbacks.add(rule);
                continue;
            }
            JsonNode when = rule.path("when");
            if (!when.isObject() || !when.path("pointer").isTextual() || !when.has("equals")) {
                throw new IllegalArgumentException("route predicate requires a JSON pointer and equals value");
            }
            JsonNode actual = evidence.at(when.path("pointer").asText());
            if (!actual.isMissingNode() && actual.equals(when.path("equals"))) {
                matched.add(rule);
            }
        }
        if (matched.size() > 1 || fallbacks.size() > 1) {
            throw new FileParseStageExecutionException("FILE_PARSE_ROUTE_AMBIGUOUS", false);
        }
        if (matched.isEmpty()) {
            matched.addAll(fallbacks);
        }
        if (matched.isEmpty()) {
            throw new FileParseStageExecutionException("FILE_PARSE_ROUTE_UNRESOLVED", false);
        }
        return matched.getFirst();
    }

    private static String text(JsonNode value, String field) {
        JsonNode text = value.path(field);
        if (!text.isTextual() || text.asText().isBlank() || !text.asText().equals(text.asText().trim())) {
            throw new IllegalArgumentException(field + " must be explicit and nonblank");
        }
        return text.asText();
    }

    public record RoutingResult(List<FileParseUnitPlan> plans, PendingConfirmation pending) {}
    public record PendingConfirmation(Instant deadlineAt, Map<String, Object> safeSummary) {}
    private record GroupEvidence(Long id, JsonNode evidence, String evidenceDigest, BigDecimal confidence) {}
    private record SelectedRoute(String code, FileParseProfileVersion target,
            FileParseRoutingProvider.Granularity granularity, FileParseBusinessRouteBinding binding) {}
    private record ConfirmedRoutes(Long id, Map<Long, String> routes) {}
    private record RouteTarget(String code, int version) {}
    private record BusinessSelection(Map<Long, SelectedRoute> routes, PendingConfirmation pending) {}
}
