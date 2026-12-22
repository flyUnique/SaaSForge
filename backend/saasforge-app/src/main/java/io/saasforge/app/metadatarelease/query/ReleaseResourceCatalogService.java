package io.saasforge.app.metadatarelease.query;

import io.saasforge.app.web.page.PageRequest;
import io.saasforge.app.web.page.PageResult;
import io.saasforge.error.ApplicationException;
import io.saasforge.error.ErrorType;
import io.saasforge.metadatachange.core.MetadataIdentity;
import io.saasforge.metadatachange.core.MetadataResourceRegistry;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.metadatachange.port.MetadataRevisionReader;
import io.saasforge.metadatarelease.core.ReleasePromotionService;
import io.saasforge.metadatarelease.core.model.MetadataTypeDescriptor;
import io.saasforge.metadatarelease.core.model.ReleaseAccess;
import java.util.List;
import java.util.Set;

/** Source discovery reuses the owning resource's read policy and its single history reader. */
public final class ReleaseResourceCatalogService {
    public record Resource(String id, String code, String label, MetadataScope metadataScope, String tenantCode) { }
    public record Version(String id, String label, String lifecycle, boolean exportable) { }
    public record NativeResource(String id, String code, String label, String historyKey) { }
    public interface Directory {
        PageResult<NativeResource> list(ReleaseAccess access, String type, MetadataScope scope, String keyword, PageRequest page);
        NativeResource find(ReleaseAccess access, String type, MetadataScope scope, String code);
        String probeKey(String type, MetadataScope scope);
    }

    private final ReleasePromotionService promotions;
    private final MetadataResourceRegistry registry;
    private final MetadataRevisionReader histories;
    private final Directory directory;

    public ReleaseResourceCatalogService(ReleasePromotionService promotions, MetadataResourceRegistry registry,
                                        MetadataRevisionReader histories, Directory directory) {
        this.promotions = promotions;
        this.registry = registry;
        this.histories = histories;
        this.directory = directory;
    }

    public List<MetadataTypeDescriptor> types(ReleaseAccess access) {
        return promotions.resourceTypes(access).stream().flatMap(type -> {
            var readable = type.scopes().stream().filter(scope -> {
                try {
                    requireRead(access, type, MetadataScope.valueOf(scope), directory.probeKey(type.resourceType(), MetadataScope.valueOf(scope)));
                    return true;
                } catch (RuntimeException denied) {
                    if (!readDenied(denied)) throw denied;
                    return false;
                }
            }).collect(java.util.stream.Collectors.toSet());
            return readable.isEmpty() ? java.util.stream.Stream.empty() : java.util.stream.Stream.of(
                    new MetadataTypeDescriptor(type.resourceType(), type.localResourceType(), readable,
                            type.portableSchemaVersion(), type.contractVersion(), type.preparationMode(), type.rollbackMode()));
        }).toList();
    }

    private static boolean readDenied(RuntimeException failure) {
        return failure instanceof ApplicationException application && application.errorType() == ErrorType.FORBIDDEN
                || failure instanceof io.saasforge.bi.application.common.BiRuntimeException bi
                    && Set.of("BI_CONTROL_PLANE_DENIED", "BI_PERMISSION_DENIED").contains(bi.code())
                || failure instanceof io.saasforge.reporting.application.common.ReportingRuntimeException report
                    && report.getErrorCode() == io.saasforge.reporting.application.common.ReportingErrorCode.FORBIDDEN;
    }

    public PageResult<Resource> resources(ReleaseAccess access, String type, MetadataScope scope, String keyword, PageRequest page) {
        var descriptor = descriptor(access, type, scope);
        requireRead(access, descriptor, scope, directory.probeKey(type, scope));
        var nativePage = directory.list(access, type, scope, keyword, page);
        return PageResult.of(nativePage.items().stream().map(row -> {
            requireRead(access, descriptor, scope, row.historyKey());
            return new Resource(row.id(), row.code(), row.label(), scope,
                    scope == MetadataScope.TENANT ? access.securityContext().tenantContext().tenantCode() : null);
        }).toList(), nativePage.total(), page);
    }

    public PageResult<Version> versions(ReleaseAccess access, String type, MetadataScope scope, String code, PageRequest page) {
        var descriptor = descriptor(access, type, scope);
        requireRead(access, descriptor, scope, directory.probeKey(type, scope));
        var resource = directory.find(access, type, scope, code);
        var identity = identity(access, descriptor, scope, resource.historyKey());
        var nativePage = histories.list(access.securityContext(), identity, page.pageNo(), page.pageSize());
        return PageResult.of(nativePage.items().stream().map(this::version)
                .toList(), nativePage.total(), page);
    }

    public Version exactVersion(ReleaseAccess access, String type, MetadataScope scope, String code, Long id) {
        var descriptor = descriptor(access, type, scope);
        requireRead(access, descriptor, scope, directory.probeKey(type, scope));
        var resource = directory.find(access, type, scope, code);
        return version(histories.get(access.securityContext(), identity(access, descriptor, scope, resource.historyKey()), id));
    }

    private Version version(io.saasforge.metadatachange.core.MetadataRevision row) {
        return new Version(row.id().toString(), "修订 " + row.versionNo() + " · " + row.id(), row.lifecycle(),
                row.lifecycle() != null && Set.of("PUBLISHED", "ARCHIVED", "ACTIVE", "RETIRED", "ENABLED", "DISABLED").contains(row.lifecycle()));
    }

    private MetadataTypeDescriptor descriptor(ReleaseAccess access, String type, MetadataScope scope) {
        var descriptor = promotions.resourceTypes(access).stream().filter(value -> value.resourceType().equals(type))
                .findFirst().orElseThrow(() -> new IllegalArgumentException("UNSUPPORTED_DEPENDENCY_TYPE"));
        if (!descriptor.scopes().contains(scope.name())) throw new IllegalArgumentException("RELEASE_TYPE_SCOPE_UNSUPPORTED");
        return descriptor;
    }

    private void requireRead(ReleaseAccess access, MetadataTypeDescriptor type, MetadataScope scope, String key) {
        var identity = identity(access, type, scope, key);
        registry.nativeProvider(type.localResourceType()).ifPresentOrElse(
                provider -> provider.requireRead(access.securityContext(), identity),
                () -> registry.policy(type.localResourceType()).requireRead(access.securityContext(), identity));
    }

    private MetadataIdentity identity(ReleaseAccess access, MetadataTypeDescriptor type, MetadataScope scope, String key) {
        return new MetadataIdentity(scope, scope == MetadataScope.GLOBAL ? null : access.appId(),
                scope == MetadataScope.TENANT ? access.operationTenantId() : null, type.localResourceType(), key);
    }
}
