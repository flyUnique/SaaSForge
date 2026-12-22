package io.saasforge.app.metadatarelease.web;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.annotation.JsonInclude;
import io.saasforge.app.credential.releasetarget.ReleaseTargetCredentialAuthority.TargetCredentialReference;
import io.saasforge.metadatarelease.core.EnvironmentBindingService.BindingUpdate;
import io.saasforge.metadatarelease.core.ReleaseActivationContextService.ActivationContext;
import io.saasforge.metadatarelease.core.ReleasePreflightService.PreflightResult;
import io.saasforge.metadatarelease.core.ReleasePromotionService.BundleRecord;
import io.saasforge.metadatarelease.core.ReleasePromotionService.BundleHistoryPage;
import io.saasforge.metadatarelease.core.model.ArtifactKey;
import io.saasforge.metadatarelease.core.model.ArtifactRef;
import io.saasforge.metadatarelease.core.model.BindingSnapshot;
import io.saasforge.metadatarelease.core.model.BindingValue;
import io.saasforge.metadatarelease.core.json.BindingValueJson;
import io.saasforge.metadatarelease.core.model.ExportRequest;
import io.saasforge.metadatarelease.core.model.ReleaseBundle;
import io.saasforge.metadatarelease.port.ReleasePromotionRepository.TargetRecord;
import io.saasforge.metadatarelease.port.ReleaseInstallationRepository.InstallationRecord;
import io.saasforge.metadatarelease.port.ReleaseInstallationRepository.PublicationSummary;
import io.saasforge.metadatarelease.port.ReleaseTransportPort.Receipt;
import io.saasforge.metadatarelease.port.ReleaseTransportPort.TargetIdentity;
import org.springframework.stereotype.Component;


import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.LinkedHashSet;

@Component
public final class MetadataReleaseWebMapper {

    private static final Set<String> BUNDLE_FIELDS = Set.of(
            "schemaVersion", "originBundleKey", "roots", "artifacts", "bundleDigest");
    private static final Set<String> ARTIFACT_FIELDS = Set.of(
            "ref", "schemaVersion", "payloadJson", "dependencies",
            "environmentRequirements", "capabilities", "attachments");
    private static final Set<String> REF_FIELDS = Set.of(
            "key", "originDomain", "version", "portableDigest");
    private static final Set<String> KEY_FIELDS = Set.of(
            "resourceType", "metadataScope", "appCode", "tenantCode", "resourceCode");
    private static final Set<String> ENVIRONMENT_FIELDS = Set.of(
            "logicalKey", "kind", "contractJson", "contractDigest");
    private static final Set<String> CAPABILITY_FIELDS = Set.of(
            "kind", "code", "contractVersion", "contractDigest");

    private final ObjectMapper objectMapper;

    public MetadataReleaseWebMapper(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper.rebuild().build();
    }

    public CreateBundleCommand createBundle(JsonNode body) {
        object(body, Set.of("roots"));
        JsonNode roots = requiredArray(body, "roots");
        if (roots.isEmpty()) {
            throw invalid();
        }
        List<ExportRequest> requests = new ArrayList<>();
        roots.forEach(root -> {
            object(root, Set.of(
                    "resourceType", "metadataScope", "appCode", "tenantCode", "resourceCode",
                    "localVersionId", "originDomain"));
            requests.add(new ExportRequest(
                    new ArtifactKey(
                            text(root, "resourceType"),
                            text(root, "metadataScope"),
                            optionalText(root, "appCode"),
                            optionalText(root, "tenantCode"),
                            text(root, "resourceCode")),
                    positiveTextLong(root, "localVersionId"),
                    text(root, "originDomain")));
        });
        return new CreateBundleCommand(requests);
    }

    public PushCommand push(JsonNode body) {
        object(body, Set.of("targetId"));
        return new PushCommand(positiveTextLong(body, "targetId"));
    }

    public TargetCommand target(JsonNode body) {
        object(body, Set.of("targetCode", "targetEnvironmentId", "serviceBaseUrl", "credentialId"));
        return new TargetCommand(text(body, "targetCode"), text(body, "targetEnvironmentId"),
                URI.create(text(body, "serviceBaseUrl")), positiveTextLong(body, "credentialId"));
    }

    public TargetCredentialCommand targetCredential(JsonNode body) {
        object(body, Set.of("credentialId", "expectedVersion"));
        String version = text(body, "expectedVersion");
        if (!version.matches("0|[1-9][0-9]{0,18}")) {
            throw new IllegalArgumentException("METADATA_RELEASE_TARGET_VERSION_INVALID");
        }
        return new TargetCredentialCommand(positiveTextLong(body, "credentialId"), Long.parseLong(version));
    }

    public InstallCommand install(JsonNode body) {
        object(body, Set.of("planRevision", "idempotencyKey"));
        return new InstallCommand(
                positiveTextLong(body, "planRevision"), text(body, "idempotencyKey"));
    }

    public BindingCommand binding(JsonNode body) {
        object(body, Set.of(
                "logicalKey", "value", "expectedRevision"));
        return new BindingCommand(
                text(body, "logicalKey"),
                new BindingValueJson().read(body.get("value")),
                nonNegativeLong(body, "expectedRevision"));
    }

    public ReleaseBundle bundle(byte[] body, int maxBytes) {
        if (body == null || body.length == 0 || body.length > maxBytes) {
            throw new IllegalArgumentException("METADATA_RELEASE_BUNDLE_SIZE_INVALID");
        }
        try {
            JsonNode root = objectMapper.readTree(body);
            validateBundle(root);
            return objectMapper.treeToValue(root, ReleaseBundle.class);
        } catch (tools.jackson.core.JacksonException exception) {
            throw new IllegalArgumentException("METADATA_RELEASE_BUNDLE_JSON_INVALID", exception);
        }
    }

    public BundleView bundle(BundleRecord record) {
        return new BundleView(record.id().toString(), record.bundle());
    }

    public BundleView bundle(Long id, ReleaseBundle bundle) {
        return new BundleView(id.toString(), bundle);
    }

    public BundleHistoryView bundleHistory(BundleHistoryPage page) {
        return new BundleHistoryView(page.items().stream()
                .map(record -> new BundleHistoryItemView(
                        record.id().toString(), record.roots(), record.bundleDigest(),
                        record.artifactCount(), record.createdAt().toString(),
                        Long.toString(record.pushCount()), Long.toString(record.receivedCount())))
                .toList(), page.nextBeforeId() == null ? null : page.nextBeforeId().toString());
    }

    public ReceiptView receipt(Receipt receipt) {
        return new ReceiptView(
                receipt.targetEnvironmentId(), receipt.installationId().toString(),
                receipt.state().name());
    }

    public ReceiverReceiptView receiverReceipt(Receipt receipt) {
        var proof = Objects.requireNonNull(receipt.proof(), "Receiver receipt proof required");
        return new ReceiverReceiptView(receipt.targetEnvironmentId(), receipt.installationId().toString(), receipt.state().name(),
                proof.targetAppCode(), proof.requestKey(), proof.bundleDigest());
    }

    public TargetIdentityView targetIdentity(TargetIdentity identity) {
        return new TargetIdentityView(identity.targetEnvironmentId(), identity.targetAppCode());
    }

    public TargetView target(TargetRecord target) {
        return target(target, null);
    }

    public TargetView target(TargetRecord target, TargetCredentialReference credential) {
        return new TargetView(
                target.id().toString(), target.targetCode(), target.targetEnvironmentId(),
                target.targetAppCode(), target.serviceBaseUri().toString(), target.status(),
                target.versionNo(), credential);
    }

    public InstallationView installation(InstallationRecord installation,
            PublicationSummary summary) {
        Objects.requireNonNull(summary, "publicationSummary");
        return new InstallationView(
                installation.id().toString(), installation.bundleId().toString(),
                installation.state().name(), installation.planRevision(),
                installation.planDigest(), installation.bindingSetDigest(),
                installation.contentDigest(), installation.versionNo(),
                summary.roots().stream().map(root -> new RootView(
                        root.key().resourceType(), root.key().resourceCode(), root.originDomain(), root.version())).toList(),
                summary.status().name(), summary.pendingRevision());
    }

    public ActivationContextView activationContext(ActivationContext context) {
        return new ActivationContextView(installation(context.installation(),context.publicationSummary()),
                context.roots().stream().map(root->new RootView(root.key().resourceType(),root.key().resourceCode(),root.originDomain(),root.version())).toList(),
                context.environmentRequirements().stream().map(requirement -> new EnvironmentDependencyView(
                        requirement.logicalKey(), requirement.kind(), requirement.sourceResourceCode())).toList(),
                context.routes(), context.releaseCompleted());
    }

    public PreflightView preflight(PreflightResult result) {
        return new PreflightView(
                result.state().name(), result.planRevision(), result.planDigest(),
                result.validationReport());
    }

    public BindingCandidatePageView bindingCandidates(
            io.saasforge.metadatarelease.port.EnvironmentBindingResolver.BindingCandidatePage page) {
        return new BindingCandidatePageView(page.items().stream().map(candidate -> new BindingCandidateView(
                new BindingValueJson().view(candidate.value()), candidate.label(), candidate.targetConfigRevision())).toList(), page.nextOffset());
    }

    public BindingView binding(BindingUpdate update) {
        return new BindingView(
                update.installationId().toString(), update.newVariant(),
                update.binding().id().toString(), Long.toString(update.binding().revision()),
                update.binding().logicalKey(),
                new BindingValueJson().view(update.binding().value()),
                update.binding().targetConfigRevision(), update.binding().targetEvidenceDigest(), update.binding().bindingDigest());
    }

    public BindingView binding(Long installationId, BindingSnapshot binding) {
        return new BindingView(
                installationId.toString(), false, binding.id().toString(), Long.toString(binding.revision()),
                binding.logicalKey(), new BindingValueJson().view(binding.value()),
                binding.targetConfigRevision(), binding.targetEvidenceDigest(), binding.bindingDigest());
    }

    private static void validateBundle(JsonNode root) {
        object(root, BUNDLE_FIELDS);
        array(root, "roots").forEach(MetadataReleaseWebMapper::validateRef);
        array(root, "artifacts").forEach(artifact -> {
            object(artifact, ARTIFACT_FIELDS);
            validateRef(artifact.get("ref"));
            array(artifact, "dependencies").forEach(MetadataReleaseWebMapper::validateRef);
            array(artifact, "environmentRequirements")
                    .forEach(value -> object(value, ENVIRONMENT_FIELDS));
            array(artifact, "capabilities")
                    .forEach(value -> object(value, CAPABILITY_FIELDS));
            array(artifact, "attachments").forEach(value -> {
                object(value, Set.of("logicalKey", "purpose", "filename", "contentType", "sizeBytes", "checksumSha256"));
                JsonNode size = value.get("sizeBytes");
                if (size == null || !size.isTextual() || !size.textValue().matches("0|[1-9][0-9]{0,18}")) throw invalid();
                try { Long.parseLong(size.textValue()); } catch (NumberFormatException exception) { throw invalid(); }
            });
        });
    }

    private static void validateRef(JsonNode ref) {
        object(ref, REF_FIELDS);
        object(ref.get("key"), KEY_FIELDS);
    }

    private static JsonNode requiredArray(JsonNode node, String field) {
        return MetadataReleaseJsonInput.requiredArray(node, field);
    }

    private static JsonNode requiredObject(JsonNode node, String field) {
        JsonNode value = node.get(field);
        if (value == null || !value.isObject()) {
            throw invalid();
        }
        return value;
    }

    private static JsonNode array(JsonNode node, String field) {
        return requiredArray(node, field);
    }

    private static void object(JsonNode node, Set<String> allowed) {
        MetadataReleaseJsonInput.object(node, allowed);
    }

    private static String text(JsonNode node, String field) {
        return MetadataReleaseJsonInput.text(node, field);
    }

    private static String optionalText(JsonNode node, String field) {
        JsonNode value = node.get(field);
        if (value == null || value.isNull()) {
            return null;
        }
        return text(node, field);
    }

    private static Long positiveTextLong(JsonNode node, String field) {
        return MetadataReleaseJsonInput.positiveTextLong(node, field);
    }

    private static Long optionalPositiveTextLong(JsonNode node, String field) {
        JsonNode value = node.get(field);
        return value == null || value.isNull() ? null : positiveTextLong(node, field);
    }

    private static Set<Long> textLongSet(JsonNode node, String field) {
        JsonNode value = requiredArray(node, field);
        Set<Long> result = new LinkedHashSet<>();
        value.forEach(item -> {
            if (!item.isTextual()) {
                throw invalid();
            }
            try {
                long id = Long.parseLong(item.textValue());
                if (id <= 0 || !result.add(id)) {
                    throw invalid();
                }
            } catch (NumberFormatException exception) {
                throw invalid();
            }
        });
        return Set.copyOf(result);
    }

    private static int integer(JsonNode node, String field, int minimum, int maximum) {
        JsonNode value = node.get(field);
        if (value == null || !value.isIntegralNumber() || !value.canConvertToInt()
                || value.intValue() < minimum || value.intValue() > maximum) {
            throw invalid();
        }
        return value.intValue();
    }

    private static boolean bool(JsonNode node, String field) {
        JsonNode value = node.get(field);
        if (value == null || !value.isBoolean()) {
            throw invalid();
        }
        return value.booleanValue();
    }

    private static long nonNegativeLong(JsonNode node, String field) {
        JsonNode value = node.get(field);
        if (value == null || !value.isTextual()) throw invalid();
        if ("0".equals(value.textValue())) return 0L;
        return positiveTextLong(node, field);
    }

    private static IllegalArgumentException invalid() {
        return new IllegalArgumentException("METADATA_RELEASE_REQUEST_INVALID");
    }

    private static String id(Long value) {
        return value == null ? null : value.toString();
    }

    private static List<String> ids(Set<Long> values) {
        return values.stream().sorted().map(String::valueOf).toList();
    }

    public record CreateBundleCommand(List<ExportRequest> roots) {
    }

    public record PushCommand(Long targetId) {
    }

    public record TargetCommand(
            String targetCode,
            String targetEnvironmentId,
            URI serviceBaseUri,
            Long credentialId
    ) {
    }

    public record TargetCredentialCommand(Long credentialId, long expectedVersion) {
    }

    public record InstallCommand(long planRevision, String idempotencyKey) {
    }

    public record BindingCommand(
            String logicalKey,
            BindingValue value,
            long expectedRevision
    ) {
    }

    public record BundleView(String bundleId, ReleaseBundle bundle) {
    }

    public record BundleHistoryView(List<BundleHistoryItemView> items, String nextBeforeId) {
    }

    public record BundleHistoryItemView(
            String bundleId,
            List<ArtifactRef> roots,
            String bundleDigest,
            int artifactCount,
            String createdAt,
            String pushCount,
            String receivedCount
    ) {
    }

    public record ReceiptView(String targetEnvironmentId, String installationId, String state) {
    }

    public record ReceiverReceiptView(String targetEnvironmentId, String installationId, String state,
            String targetAppCode, String requestKey, String bundleDigest) { }

    public record TargetIdentityView(String targetEnvironmentId, String targetAppCode) {
    }

    public record TargetView(
            String targetId,
            String targetCode,
            String targetEnvironmentId,
            String targetAppCode,
            String serviceBaseUrl,
            String status,
            long versionNo,
            @JsonInclude(JsonInclude.Include.NON_NULL) TargetCredentialReference credential
    ) {
    }

    public record InstallationView(
            String installationId,
            String bundleId,
            String state,
            long planRevision,
            String planDigest,
            String bindingSetDigest,
            String contentDigest,
            long versionNo,
            List<RootView> roots,
            String publicationStatus,
            boolean pendingPublicationRevision
    ) {
    }

    public record ActivationContextView(
            InstallationView installation,
            List<RootView> roots,
            List<EnvironmentDependencyView> environmentRequirements,
            List<io.saasforge.metadatarelease.core.ReleaseActivationContextService.RouteTarget> routes,
            boolean releaseCompleted
    ) {
    }

    public record RootView(String resourceType, String resourceCode, String originDomain, String version) {
    }

    public record EnvironmentDependencyView(String logicalKey, String kind,
            @JsonInclude(JsonInclude.Include.NON_NULL) String sourceResourceCode) {
    }

    public record PreflightView(
            String state,
            long planRevision,
            String planDigest,
            Object validationReport
    ) {
    }

    public record BindingCandidateView(Map<String, Object> value, String label, String targetConfigRevision) { }
    public record BindingCandidatePageView(List<BindingCandidateView> items, Integer nextOffset) { }

    public record BindingView(
            String installationId,
            boolean newVariant,
            String bindingId,
            String revision,
            String logicalKey,
            Map<String, Object> value,
            String targetConfigRevision,
            String targetEvidenceDigest,
            String bindingDigest
    ) {
    }
}
