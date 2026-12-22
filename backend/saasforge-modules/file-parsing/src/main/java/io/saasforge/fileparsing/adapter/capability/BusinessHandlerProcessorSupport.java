package io.saasforge.fileparsing.adapter.capability;

import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.common.json.LongValueContract;
import io.saasforge.fileparsing.core.business.FileParseBusinessContext;
import io.saasforge.fileparsing.core.business.FileParseBusinessHandler;
import io.saasforge.fileparsing.core.business.FileParseBusinessHandlerRegistry;
import io.saasforge.fileparsing.core.business.FileParseBusinessIssue;
import io.saasforge.fileparsing.core.business.FileParseBusinessReference;
import io.saasforge.fileparsing.core.business.FileParseCandidateView;
import io.saasforge.fileparsing.core.stage.FileParseProcessorContext;
import io.saasforge.fileparsing.core.stage.FileParseIssueWrite;
import io.saasforge.fileparsing.core.workspace.FileParseIssue;
import io.saasforge.fileparsing.core.workspace.FileParseIssueSeverity;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

final class BusinessHandlerProcessorSupport {

    private static final TypeReference<Map<String, Object>> MAP_TYPE = new TypeReference<>() {
    };

    private final FileParseBusinessHandlerRegistry businessHandlerRegistry;
    private final ObjectMapper objectMapper;
    private final io.saasforge.fileparsing.port.FileParseDocumentProfilePort profiles;
    private final io.saasforge.fileparsing.port.FileParseAiExecutionContextResolver contexts;

    BusinessHandlerProcessorSupport(
            FileParseBusinessHandlerRegistry businessHandlerRegistry,
            ObjectMapper objectMapper
    ) { this(businessHandlerRegistry, objectMapper, null); }

    BusinessHandlerProcessorSupport(FileParseBusinessHandlerRegistry businessHandlerRegistry, ObjectMapper objectMapper,
            io.saasforge.fileparsing.port.FileParseDocumentProfilePort profiles) {
        this(businessHandlerRegistry, objectMapper, profiles, null);
    }

    BusinessHandlerProcessorSupport(FileParseBusinessHandlerRegistry businessHandlerRegistry, ObjectMapper objectMapper,
            io.saasforge.fileparsing.port.FileParseDocumentProfilePort profiles,
            io.saasforge.fileparsing.port.FileParseAiExecutionContextResolver contexts) {
        this.contexts = contexts;
        this.profiles = profiles;
        this.businessHandlerRegistry = Objects.requireNonNull(
                businessHandlerRegistry,
                "businessHandlerRegistry must not be null"
        );
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper must not be null");
    }

    io.saasforge.fileparsing.core.profile.FileParseProfileVersion profile(FileParseProcessorContext context, Long groupId) {
        return profiles == null ? null : profiles.resolve(new io.saasforge.fileparsing.core.flow.FileParseExecutionScope(
                context.tenantId(), context.sourceAppId(), context.requestId()), groupId, context.requireWorkspace().request().profileVersionId());
    }

    FileParseBusinessHandler handler(FileParseProcessorContext context, GroupCandidateView candidate,
            FileParseBusinessContext businessContext, java.util.Set<String> authorized) {
        return handlerForProfile(context, candidate.profile(), businessContext, authorized);
    }

    FileParseBusinessHandler handlerForProfile(FileParseProcessorContext context,
            io.saasforge.fileparsing.core.profile.FileParseProfileVersion profile,
            FileParseBusinessContext businessContext, java.util.Set<String> authorized) {
        var handler = businessHandlerRegistry.require(profile == null ? context.requireWorkspace().request().businessHandlerCode()
                : profile.businessHandlerCode());
        if (profiles != null && authorized.add(handler.handlerCode())) handler.requireAccess(businessContext, businessReference(context),
                io.saasforge.fileparsing.core.business.FileParseBusinessAction.OPERATE);
        return handler;
    }

    FileParseBusinessContext businessContext(FileParseProcessorContext context, Map<String, Object> inputs) {
        if (contexts != null) return io.saasforge.fileparsing.application.flow.FileParseExecutionBusinessContexts.resolve(context, contexts);
        return FileParseBusinessContext.forExecution(context.sourceAppId(), context.tenantId(),
                requiredPrincipalId(context, inputs), optionalText(inputs, "traceId", null), "file-parse-request:" + context.requestId());
    }

    FileParseBusinessReference businessReference(FileParseProcessorContext context) {
        return new FileParseBusinessReference(context.requireWorkspace().request().bizType(), context.requireWorkspace().request().bizId());
    }

    private io.saasforge.fileparsing.core.business.FileParseCandidateIdentity identity(FileParseProcessorContext context, Long groupId,
            io.saasforge.fileparsing.core.profile.FileParseProfileVersion profile) {
        return io.saasforge.fileparsing.core.business.FileParseCandidateIdentities.from(context.requireWorkspace(), groupId,
                profile == null ? context.requireWorkspace().request().profileVersionId() : profile.profileVersionId(), null);
    }

    List<FileParseBusinessIssue> profileIssues(FileParseProcessorContext context, GroupCandidateView candidate) {
        var profile = candidate.profile();
        if (profile == null) return List.of();
        var issues = new java.util.ArrayList<FileParseBusinessIssue>();
        if (candidate.candidate().qualityScore() < profile.qualityPolicy().minQualityScore()) {
            issues.add(new FileParseBusinessIssue("PROFILE_QUALITY_MINIMUM", "ERROR", "/", "candidate is below document profile quality minimum"));
        }
        var schema = com.networknt.schema.SchemaRegistry.withDialect(com.networknt.schema.dialect.Draft202012.getInstance())
                .getSchema(profile.outputSchema());
        if (!schema.validate(objectMapper.valueToTree(candidate.candidate().candidate())).isEmpty()) {
            issues.add(new FileParseBusinessIssue("PROFILE_SCHEMA_INVALID", "ERROR", "/", "candidate violates document profile schema"));
        }
        return List.copyOf(issues);
    }

    List<GroupCandidateView> candidateViews(FileParseProcessorContext context, Map<String, Object> inputs) {
        String groupedField = FileParseCandidateGroupPayloads.contains(inputs, FileParseCandidateGroupPayloads.NORMALIZED)
                ? FileParseCandidateGroupPayloads.NORMALIZED
                : FileParseCandidateGroupPayloads.contains(inputs, FileParseCandidateGroupPayloads.EXTRACTED)
                ? FileParseCandidateGroupPayloads.EXTRACTED : null;
        if (groupedField == null) {
            var profile = profile(context, null);
            return List.of(new GroupCandidateView(null, new FileParseCandidateView(identity(context, null, profile),
                    candidateMap(inputs), List.of(), io.saasforge.fileparsing.core.business.FileParseCandidateMetadata.qualityForGroup(inputs, null)), profile));
        }
        var groups = FileParseCandidateGroupPayloads.read(objectMapper, inputs, groupedField);
        var bindings = profiles == null ? Map.<Long, io.saasforge.fileparsing.core.profile.FileParseProfileVersion>of()
                : profiles.resolveForGroups(new io.saasforge.fileparsing.core.flow.FileParseExecutionScope(context.tenantId(), context.sourceAppId(), context.requestId()),
                        groups.stream().map(FileParseCandidateGroupPayloads.GroupCandidate::groupId).distinct().toList(),
                        context.requireWorkspace().request().profileVersionId());
        return groups.stream().map(group -> {
            var profile = bindings.get(group.groupId());
            if (profiles != null && profile == null) throw new IllegalStateException("document Profile binding is unavailable");
            return new GroupCandidateView(group.groupId(), new FileParseCandidateView(identity(context, group.groupId(), profile),
                    candidateMap(group.candidate()), List.of(),
                    io.saasforge.fileparsing.core.business.FileParseCandidateMetadata.qualityForGroup(inputs, group.groupId())), profile);
        }).toList();
    }

    private static FileParseProcessorContext requireWorkspace(FileParseProcessorContext context) {
        context.requireWorkspace();
        return context;
    }

    private Map<String, Object> candidateMap(Map<String, Object> inputs) {
        Object value = firstPresent(inputs, "normalizedCandidate", "candidate", "candidateDraft", "extractedCandidate");
        if (value == null) {
            throw new IllegalArgumentException("business handler processor requires a candidate payload");
        }
        return candidateMap(value);
    }

    private Map<String, Object> candidateMap(Object value) {
        JsonNode node = value instanceof JsonNode jsonNode ? jsonNode : objectMapper.valueToTree(value);
        if (!node.isObject()) {
            throw new IllegalArgumentException("business handler processor requires an object candidate");
        }
        return objectMapper.convertValue(node, MAP_TYPE);
    }

    private static Object firstPresent(Map<String, Object> inputs, String... fieldNames) {
        for (String fieldName : fieldNames) {
            if (inputs.containsKey(fieldName)) {
                return inputs.get(fieldName);
            }
        }
        return null;
    }

    static int issueCount(List<FileParseBusinessIssue> issues) {
        return issues == null ? 0 : issues.size();
    }

    List<FileParseIssue> persistIssues(
            FileParseProcessorContext context,
            Long groupId,
            List<FileParseBusinessIssue> issues
    ) {
        if (issues == null || issues.isEmpty()) {
            return List.of();
        }
        return issues.stream()
                .map(issue -> context.requireWorkspaceWriter().addIssue(new FileParseIssueWrite(
                        context.tenantId(),
                        context.sourceAppId(),
                        context.requestId(),
                        context.stageReceiptId(),
                        groupId,
                        null,
                        null,
                        issue.code(),
                        issueSeverity(issue.severity()),
                        false,
                        issue.message() == null || issue.message().isBlank() ? issue.code() : issue.message().trim(),
                        issue.path(),
                        "SYSTEM",
                        null,
                        "file-parse-stage:" + context.stageCode().name().toLowerCase(Locale.ROOT)
                )))
                .toList();
    }

    private static FileParseIssueSeverity issueSeverity(String value) {
        String normalized = requiredText(value, "issue severity").toUpperCase(Locale.ROOT);
        return switch (normalized) {
            case "INFO" -> FileParseIssueSeverity.INFO;
            case "WARNING", "WARN" -> FileParseIssueSeverity.WARNING;
            case "ERROR", "BLOCKING" -> FileParseIssueSeverity.BLOCKING;
            default -> throw new IllegalArgumentException("unsupported business issue severity: " + normalized);
        };
    }

    private static Long requiredPrincipalId(FileParseProcessorContext context, Map<String, Object> inputs) {
        if (context.hasWorkspace()) {
            var request = context.requireWorkspace().request();
            if (!context.tenantId().equals(request.tenantId()) || !context.sourceAppId().equals(request.sourceAppId())
                    || !context.requestId().equals(request.requestId()) || request.requestedById() == null
                    || request.requestedById() <= 0) {
                throw new IllegalArgumentException("business handler requester must match its trusted request workspace");
            }
            if (inputs.containsKey("principalId") && !request.requestedById().equals(
                    LongValueContract.positiveString(inputs.get("principalId"), "principalId"))) {
                throw new IllegalArgumentException("business handler input cannot override its trusted requester");
            }
            return request.requestedById();
        }
        return LongValueContract.positiveString(inputs.get("principalId"), "principalId");
    }

    private static String requiredText(Map<String, Object> inputs, String fieldName) {
        Object value = inputs.get(fieldName);
        if (value == null || value.toString().isBlank()) {
            throw new IllegalArgumentException(fieldName + " must not be blank");
        }
        return value.toString();
    }

    private static String optionalText(Map<String, Object> inputs, String fieldName, String defaultValue) {
        Object value = inputs.get(fieldName);
        if (value == null || value.toString().isBlank()) {
            return defaultValue;
        }
        return value.toString();
    }

    private static String requiredText(String value, String fieldName) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(fieldName + " must not be blank");
        }
        return value.trim();
    }

    private static int optionalInt(Map<String, Object> inputs, String fieldName, int defaultValue) {
        Object value = inputs.get(fieldName);
        if (value == null || value.toString().isBlank()) {
            return defaultValue;
        }
        if (value instanceof Number number) {
            return number.intValue();
        }
        return Integer.parseInt(value.toString());
    }

    record GroupCandidateView(Long groupId, FileParseCandidateView candidate,
            io.saasforge.fileparsing.core.profile.FileParseProfileVersion profile) {
    }
}
