package io.saasforge.bi.domain.dashboard;

import io.saasforge.bi.domain.version.BiContractSupport;
import io.saasforge.bi.domain.version.BiContentDigest;
import io.saasforge.bi.domain.version.BiValidationResult;
import io.saasforge.bi.domain.version.BiVersionAudit;
import io.saasforge.bi.domain.version.BiVersionStatus;

import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

public record BiDashboardVersion(
        Long versionId,
        Long appId,
        Long dashboardId,
        int revisionNo,
        BiVersionStatus status,
        String title,
        String subtitle,
        String description,
        String viewPermissionCode,
        BiDashboardRendererSpec rendererSpec,
        int gridColumns,
        int rowHeight,
        int gridGap,
        List<BiDashboardWidget> widgets,
        List<BiDashboardFilter> filters,
        List<BiDashboardFilterBinding> filterBindings,
        String contentDigest,
        BiValidationResult validation,
        BiVersionAudit audit,
        long versionNo
) {

    public static final int MAX_WIDGETS = 50;
    public static final int MAX_FILTERS = 20;

    public BiDashboardVersion(
            Long versionId,
            Long appId,
            Long dashboardId,
            int revisionNo,
            BiVersionStatus status,
            String title,
            String subtitle,
            String description,
            String viewPermissionCode,
            int gridColumns,
            int rowHeight,
            int gridGap,
            List<BiDashboardWidget> widgets,
            List<BiDashboardFilter> filters,
            List<BiDashboardFilterBinding> filterBindings,
            String contentDigest,
            BiValidationResult validation,
            BiVersionAudit audit,
            long versionNo
    ) {
        this(versionId, appId, dashboardId, revisionNo, status, title, subtitle,
                description, viewPermissionCode, BiDashboardRendererSpec.grid(),
                gridColumns, rowHeight, gridGap, widgets, filters, filterBindings,
                contentDigest, validation, audit, versionNo);
    }

    public BiDashboardVersion {
        BiContractSupport.requirePositive(versionId, "versionId");
        BiContractSupport.requirePositive(appId, "appId");
        BiContractSupport.requirePositive(dashboardId, "dashboardId");
        BiContractSupport.requirePositive(revisionNo, "revisionNo");
        Objects.requireNonNull(status, "status");
        BiContractSupport.requireText(title, "title");
        if (title.length() > 120) {
            throw new IllegalArgumentException("title must not exceed 120 characters");
        }
        if (subtitle != null) {
            BiContractSupport.requireText(subtitle, "subtitle");
            if (subtitle.length() > 240) {
                throw new IllegalArgumentException(
                        "subtitle must not exceed 240 characters");
            }
        }
        if (description != null) {
            BiContractSupport.requireText(description, "description");
            if (description.length() > 500) {
                throw new IllegalArgumentException(
                        "description must not exceed 500 characters");
            }
        }
        if (viewPermissionCode != null) {
            BiContractSupport.requireText(viewPermissionCode, "viewPermissionCode");
            if (viewPermissionCode.length() > 128) {
                throw new IllegalArgumentException(
                        "viewPermissionCode must not exceed 128 characters");
            }
        }
        rendererSpec = Objects.requireNonNullElseGet(
                rendererSpec, BiDashboardRendererSpec::grid);
        if (gridColumns != DashboardLayout.APPROVED_COLUMNS) {
            throw new IllegalArgumentException("gridColumns must be 12");
        }
        if (rowHeight <= 0) {
            throw new IllegalArgumentException("rowHeight must be positive");
        }
        if (gridGap < 0) {
            throw new IllegalArgumentException("gridGap must not be negative");
        }
        widgets = List.copyOf(Objects.requireNonNull(widgets, "widgets"));
        filters = List.copyOf(Objects.requireNonNull(filters, "filters"));
        filterBindings = List.copyOf(Objects.requireNonNull(filterBindings, "filterBindings"));
        requireDefinition(widgets, filters, filterBindings);
        BiContractSupport.requireDigest(contentDigest, "contentDigest");
        BiContractSupport.requireValidation(contentDigest, validation, status);
        Objects.requireNonNull(audit, "audit").validateFor(status, validation);
        BiContractSupport.requireNonNegative(versionNo, "versionNo");
    }

    public static BiDashboardVersion draft(
            Long versionId,
            Long appId,
            Long dashboardId,
            int revisionNo,
            String title,
            String subtitle,
            String description,
            String viewPermissionCode,
            DashboardLayout layout,
            List<BiDashboardWidget> widgets,
            List<BiDashboardFilter> filters,
            List<BiDashboardFilterBinding> filterBindings,
            Long actorId,
            Instant now
    ) {
        return draft(
                versionId, appId, dashboardId, revisionNo, title, subtitle,
                description, viewPermissionCode, BiDashboardRendererSpec.grid(), layout,
                widgets, filters, filterBindings, actorId, now);
    }

    public static BiDashboardVersion draft(
            Long versionId,
            Long appId,
            Long dashboardId,
            int revisionNo,
            String title,
            String subtitle,
            String description,
            String viewPermissionCode,
            BiDashboardRendererSpec rendererSpec,
            DashboardLayout layout,
            List<BiDashboardWidget> widgets,
            List<BiDashboardFilter> filters,
            List<BiDashboardFilterBinding> filterBindings,
            Long actorId,
            Instant now
    ) {
        Objects.requireNonNull(layout, "layout");
        rendererSpec = Objects.requireNonNullElseGet(
                rendererSpec, BiDashboardRendererSpec::grid);
        String digest = contentDigest(
                title, subtitle, description, viewPermissionCode, rendererSpec,
                layout.columns(), layout.rowHeight(), layout.gap(), List.copyOf(widgets),
                List.copyOf(filters), List.copyOf(filterBindings));
        return new BiDashboardVersion(
                versionId, appId, dashboardId, revisionNo, BiVersionStatus.DRAFT,
                title, subtitle, description, viewPermissionCode, rendererSpec, layout.columns(),
                layout.rowHeight(), layout.gap(), widgets, filters, filterBindings,
                digest, null, BiVersionAudit.created(actorId, now), 0L);
    }

    public BiDashboardVersion cloneDraft(
            Long newVersionId,
            int newRevisionNo,
            Long actorId,
            Instant now
    ) {
        if (status != BiVersionStatus.PUBLISHED) {
            throw new IllegalStateException("only current PUBLISHED Dashboard can be cloned");
        }
        return draft(
                newVersionId, appId, dashboardId, newRevisionNo, title, subtitle,
                description, viewPermissionCode, rendererSpec, new DashboardLayout(
                        gridColumns, rowHeight, gridGap), widgets, filters,
                filterBindings, actorId, now);
    }

    public BiDashboardVersion seal(BiValidationResult result,Long actorId,Instant now) {
        requireDraft();
        requireMonotonic(now);
        if (!result.valid() || !contentDigest.equals(result.validatedDigest()) || now.isBefore(result.validatedAt())
                || !audit.createdBy().equals(actorId)) throw new IllegalArgumentException("invalid Dashboard installation seal");
        return copy(BiVersionStatus.SEALED,result,audit.maintainedBy(actorId, now),versionNo);
    }

    public BiDashboardVersion restorePublished(Long actorId, Instant now) {
        if (status!=BiVersionStatus.ARCHIVED) throw new IllegalStateException("only ARCHIVED Dashboard can be restored");
        requireMonotonic(now);
        return copy(BiVersionStatus.PUBLISHED,validation,audit.maintainedBy(actorId, now),versionNo+1);
    }

    public BiDashboardVersion withdraw(Long actorId, Instant now) {
        if (status!=BiVersionStatus.ARCHIVED) throw new IllegalStateException("only ARCHIVED Dashboard can be withdrawn");
        requireMonotonic(now);
        return copy(BiVersionStatus.WITHDRAWN,validation,audit.maintainedBy(actorId, now),versionNo+1);
    }

    public BiDashboardVersion edit(
            String newTitle,
            String newSubtitle,
            String newDescription,
            String newViewPermissionCode,
            DashboardLayout newLayout,
            List<BiDashboardWidget> newWidgets,
            List<BiDashboardFilter> newFilters,
            List<BiDashboardFilterBinding> newFilterBindings,
            Long actorId,
            Instant now
    ) {
        return edit(newTitle, newSubtitle, newDescription, newViewPermissionCode,
                rendererSpec, newLayout, newWidgets, newFilters, newFilterBindings,
                actorId, now);
    }

    public BiDashboardVersion edit(
            String newTitle,
            String newSubtitle,
            String newDescription,
            String newViewPermissionCode,
            BiDashboardRendererSpec newRendererSpec,
            DashboardLayout newLayout,
            List<BiDashboardWidget> newWidgets,
            List<BiDashboardFilter> newFilters,
            List<BiDashboardFilterBinding> newFilterBindings,
            Long actorId,
            Instant now
    ) {
        requireDraft();
        requireMonotonic(now);
        BiDashboardVersion edited = draft(
                versionId, appId, dashboardId, revisionNo, newTitle, newSubtitle,
                newDescription, newViewPermissionCode, newRendererSpec, newLayout, newWidgets,
                newFilters, newFilterBindings, audit.createdBy(), audit.createdAt());
        return new BiDashboardVersion(
                edited.versionId, edited.appId, edited.dashboardId, edited.revisionNo,
                edited.status, edited.title, edited.subtitle, edited.description,
                edited.viewPermissionCode, edited.rendererSpec, edited.gridColumns,
                edited.rowHeight, edited.gridGap, edited.widgets, edited.filters,
                edited.filterBindings, edited.contentDigest, null,
                audit.maintainedBy(actorId, now),
                versionNo + 1L);
    }

    public BiDashboardVersion withValidation(BiValidationResult result, Long actorId, Instant updatedAt) {
        requireDraft();
        Objects.requireNonNull(result, "result");
        requireMonotonic(updatedAt);
        if (updatedAt.isBefore(result.validatedAt())) {
            throw new IllegalArgumentException("updatedAt must not precede validatedAt");
        }
        if (!contentDigest.equals(result.validatedDigest())) {
            throw new IllegalArgumentException("validatedDigest must match contentDigest");
        }
        return copy(status, result,
                audit.maintainedBy(actorId, updatedAt),
                versionNo + 1L);
    }

    public BiDashboardVersion publish(Long actorId, Instant now) {
        requireDraft();
        requireMonotonic(now);
        if (validation == null || !validation.valid()
                || !contentDigest.equals(validation.validatedDigest())) {
            throw new IllegalStateException(
                    "Dashboard publication requires successful validation");
        }
        return copy(BiVersionStatus.PUBLISHED, validation,
                audit.publishedBy(actorId, now),
                versionNo);
    }

    public BiDashboardVersion archive(Long actorId, Instant now) {
        if (status != BiVersionStatus.PUBLISHED) {
            throw new IllegalStateException("only PUBLISHED Dashboard can be archived");
        }
        requireMonotonic(now);
        return copy(BiVersionStatus.ARCHIVED, validation,
                audit.maintainedBy(actorId, now),
                versionNo + 1L);
    }

    public String recalculateContentDigest() {
        return contentDigest(
                title, subtitle, description, viewPermissionCode, rendererSpec, gridColumns,
                rowHeight, gridGap, widgets, filters, filterBindings);
    }

    private BiDashboardVersion copy(
            BiVersionStatus newStatus,
            BiValidationResult newValidation,
            BiVersionAudit newAudit,
            long newVersionNo
    ) {
        return new BiDashboardVersion(
                versionId, appId, dashboardId, revisionNo, newStatus, title,
                subtitle, description, viewPermissionCode, rendererSpec, gridColumns,
                rowHeight, gridGap, widgets, filters, filterBindings, contentDigest,
                newValidation, newAudit, newVersionNo);
    }

    private void requireDraft() {
        if (status != BiVersionStatus.DRAFT) {
            throw new IllegalStateException("Dashboard version must be DRAFT");
        }
    }

    private void requireMonotonic(Instant now) {
        Objects.requireNonNull(now, "updatedAt");
        if (now.isBefore(audit.updatedAt())) {
            throw new IllegalArgumentException("updatedAt must not precede prior updatedAt");
        }
    }

    private static void requireDefinition(
            List<BiDashboardWidget> widgets,
            List<BiDashboardFilter> filters,
            List<BiDashboardFilterBinding> bindings
    ) {
        if (widgets.size() > MAX_WIDGETS) {
            throw new IllegalArgumentException("widgets must not exceed 50");
        }
        if (filters.size() > MAX_FILTERS) {
            throw new IllegalArgumentException("filters must not exceed 20");
        }
        Set<String> widgetKeys = new HashSet<>();
        for (BiDashboardWidget widget : widgets) {
            if (!widgetKeys.add(widget.widgetKey())) {
                throw new IllegalArgumentException("duplicate widgetKey");
            }
        }
        Set<String> filterKeys = new HashSet<>();
        for (BiDashboardFilter filter : filters) {
            if (!filterKeys.add(filter.filterKey())) {
                throw new IllegalArgumentException("duplicate filterKey");
            }
        }
        for (int left = 0; left < widgets.size(); left++) {
            for (int right = left + 1; right < widgets.size(); right++) {
                if (overlaps(widgets.get(left), widgets.get(right))) {
                    throw new IllegalArgumentException("dashboard widgets overlap");
                }
            }
        }
        Set<String> bindingTargets = new HashSet<>();
        for (BiDashboardFilterBinding binding : bindings) {
            if (!filterKeys.contains(binding.filterKey())) {
                throw new IllegalArgumentException("binding references unknown filterKey");
            }
            if (!widgetKeys.contains(binding.widgetKey())) {
                throw new IllegalArgumentException("binding references unknown widgetKey");
            }
            String target = binding.filterKey() + "|" + binding.widgetKey() + "|"
                    + binding.chartVersionId() + "|" + binding.dimensionVersionId()
                    + "|" + binding.queryParameterName();
            if (!bindingTargets.add(target)) {
                throw new IllegalArgumentException("duplicate filter binding target");
            }
        }
    }

    private static boolean overlaps(BiDashboardWidget left, BiDashboardWidget right) {
        long leftRight = (long) left.x() + left.w();
        long rightRight = (long) right.x() + right.w();
        long leftBottom = (long) left.y() + left.h();
        long rightBottom = (long) right.y() + right.h();
        return left.x() < rightRight && right.x() < leftRight
                && left.y() < rightBottom && right.y() < leftBottom;
    }

    private static String contentDigest(
            String title,
            String subtitle,
            String description,
            String viewPermissionCode,
            BiDashboardRendererSpec rendererSpec,
            int gridColumns,
            int rowHeight,
            int gridGap,
            List<BiDashboardWidget> widgets,
            List<BiDashboardFilter> filters,
            List<BiDashboardFilterBinding> filterBindings
    ) {
        BiDashboardRendererSpec spec = Objects.requireNonNullElseGet(
                rendererSpec, BiDashboardRendererSpec::grid);
        if (spec.gridRenderer()) {
            return BiContentDigest.sha256(
                    "bi-dashboard-definition-v1", title, subtitle, description,
                    viewPermissionCode, gridColumns, rowHeight, gridGap,
                    widgets, filters, filterBindings);
        }
        return BiContentDigest.sha256(
                "bi-dashboard-definition-v2", title, subtitle, description,
                viewPermissionCode, spec, gridColumns, rowHeight, gridGap,
                widgets, filters, filterBindings);
    }
}
