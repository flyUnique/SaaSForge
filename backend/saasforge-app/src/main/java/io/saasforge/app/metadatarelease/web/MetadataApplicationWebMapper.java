package io.saasforge.app.metadatarelease.web;

import io.saasforge.metadata.MetadataScope;

import tools.jackson.databind.JsonNode;
import io.saasforge.metadatarelease.core.application.RuntimeImpact;
import static io.saasforge.metadatarelease.core.application.MetadataApplicationModels.runtimeImpact;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.ApplicationPage;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.AppliedItem;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.Confirm;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.TargetHead;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.ItemPlan;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.NativeVersion;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.Preview;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.Receipt;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.HistoryEntry;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.ResourceKey;
import io.saasforge.metadatarelease.core.model.ValidationIssue;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static io.saasforge.app.metadatarelease.web.MetadataReleaseJsonInput.object;
import static io.saasforge.app.metadatarelease.web.MetadataReleaseJsonInput.positiveTextLong;
import static io.saasforge.app.metadatarelease.web.MetadataReleaseJsonInput.requiredArray;
import static io.saasforge.app.metadatarelease.web.MetadataReleaseJsonInput.text;

@Component
public final class MetadataApplicationWebMapper {
    public void empty(JsonNode body) {
        if (body != null) object(body, Set.of());
    }

    public Confirm confirm(JsonNode body) {
        object(body, Set.of("previewId", "digest", "idempotencyKey", "reason", "confirmedReplacements"));
        var replacements = new LinkedHashSet<ResourceKey>();
        var nodes = requiredArray(body, "confirmedReplacements");
        if (nodes.size() > 1000) throw new IllegalArgumentException("METADATA_APPLICATION_REQUEST_INVALID");
        for (var node : nodes) {
            object(node, Set.of("resourceType", "resourceCode", "owner"));
            if (!replacements.add(new ResourceKey(text(node, "resourceType"), owner(node.get("owner")), text(node, "resourceCode"))))
                throw new IllegalArgumentException("METADATA_APPLICATION_REQUEST_INVALID");
        }
        return new Confirm(positiveTextLong(body, "previewId"), text(body, "digest"), text(body, "idempotencyKey"),
                text(body, "reason"), replacements);
    }

    public PreviewView preview(Preview value) {
        return new PreviewView(id(value.id()), id(value.installationId()), value.operation().name(), id(value.revertsApplicationId()),
                value.schemaVersion(), value.digest(), value.expiresAt(), value.items().stream().map(plan -> item(plan, runtimeImpact(value, plan.source()))).toList(),
                value.reverts().stream().map(plan -> new RevertView(applied(plan.applied()), head(plan.expectedCurrent()),
                        head(plan.restoreTarget()), plan.restoredDependencies(), plan.withdrawsCurrent(), plan.restorationDigest(), plan.findings(), runtimeImpact(value, plan.source()))).toList(),
                value.routeVersions().stream().map(entry -> new RouteVersionView(entry.identity(), Long.toString(entry.version()))).toList());
    }

    public ReceiptView receipt(Receipt value) {
        return new ReceiptView(id(value.id()), id(value.installationId()), value.operation().name(), id(value.revertsApplicationId()),
                value.requestDigest(), value.items().stream().map(this::applied).toList(), value.appliedAt(), id(value.appliedBy()), value.reason());
    }

    public HistoryView history(ApplicationPage<HistoryEntry> page) {
        return new HistoryView(page.items().stream().map(value -> new HistoryEntryView(value.schemaVersion(),id(value.id()),id(value.installationId()),
                value.operation().name(),id(value.revertsApplicationId()),value.appliedAt(),id(value.appliedBy()),value.reason(),receipt(value.current()))).toList(), Long.toString(page.total()), page.pageNo(), page.pageSize());
    }

    private io.saasforge.metadata.installation.NativeMetadataOwner owner(JsonNode node) {
        object(node, Set.of("scope", "appId", "tenantId"));
        String scope = text(node, "scope");
        if (!node.has("appId") || !node.has("tenantId")) throw new IllegalArgumentException("METADATA_APPLICATION_REQUEST_INVALID");
        Long appId = node.get("appId").isNull() ? null : positiveTextLong(node, "appId");
        Long tenantId = node.get("tenantId").isNull() ? null : positiveTextLong(node, "tenantId");
        return new io.saasforge.metadata.installation.NativeMetadataOwner(MetadataScope.valueOf(scope), appId, tenantId);
    }

    private ItemView item(ItemPlan plan) { return item(plan, RuntimeImpact.unavailable()); }
    private ItemView item(ItemPlan plan, RuntimeImpact impact) {
        return new ItemView(plan.key().resourceType(), plan.key().resourceCode(), plan.key().owner(), id(plan.installedVersionId()), plan.action().name(),
                head(plan.expectedHead()), plan.semanticDigest(), plan.dependenciesDigest(), plan.bindingDigest(), plan.findings(), impact);
    }
    private AppliedView applied(AppliedItem item) {
        return new AppliedView(item(item.plan()), nativeVersion(item.nativeVersion()), head(item.before()), head(item.after()));
    }
    private NativeVersionView nativeVersion(NativeVersion value) {
        return new NativeVersionView(value.source(), value.key(), id(value.resourceId()), id(value.versionId()), value.revision(),
                value.contentDigest(), value.dependenciesDigest(), value.bindingDigest());
    }
    private TargetHead head(TargetHead value) { return value; }
    private static String id(Long id) { return id == null ? null : id.toString(); }

    public record PreviewView(String previewId, String installationId, String operation, String revertsApplicationId,
            int schemaVersion, String digest, Instant expiresAt, List<ItemView> items, List<RevertView> reverts, List<RouteVersionView> routeVersions) { }
    public record RevertView(AppliedView applied, TargetHead expectedCurrent, TargetHead restoreTarget,
            List<io.saasforge.metadatarelease.core.application.MetadataApplicationModels.NativeDependency> restoredDependencies,
            boolean withdrawsCurrent, String restorationDigest, List<ValidationIssue> findings, RuntimeImpact runtimeImpact) { }
    public record RouteVersionView(io.saasforge.metadatachange.core.MetadataIdentity identity,String versionNo) { }
    public record ItemView(String resourceType, String resourceCode, io.saasforge.metadata.installation.NativeMetadataOwner owner, String installedVersionId, String action, TargetHead expectedHead,
            String semanticDigest, String dependenciesDigest, String bindingDigest, List<ValidationIssue> findings, RuntimeImpact runtimeImpact) { }
    public record NativeVersionView(io.saasforge.metadatarelease.core.model.ArtifactRef source, ResourceKey key, String resourceId, String versionId,
            io.saasforge.metadata.installation.NativeMetadataRevision revision,
            String contentDigest, String dependenciesDigest, String bindingDigest) { }
    public record AppliedView(ItemView plan, NativeVersionView nativeVersion, TargetHead before, TargetHead after) { }
    public record ReceiptView(String applicationId, String installationId, String operation, String revertsApplicationId,
            String requestDigest, List<AppliedView> items, Instant appliedAt, String appliedBy, String reason) { }
    public record HistoryEntryView(int schemaVersion,String applicationId,String installationId,String operation,String revertsApplicationId,
            Instant appliedAt,String appliedBy,String reason,ReceiptView current) { }
    public record HistoryView(List<HistoryEntryView> items, String total, int pageNo, int pageSize) { }
}
