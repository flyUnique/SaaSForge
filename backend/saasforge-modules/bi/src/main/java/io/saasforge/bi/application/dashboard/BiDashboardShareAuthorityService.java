package io.saasforge.bi.application.dashboard;

import io.saasforge.bi.application.port.BiChartRepository;
import io.saasforge.bi.application.port.BiDatasetRepository;
import io.saasforge.bi.application.port.BiQueryShareAuthority;
import io.saasforge.bi.application.port.BiShareIssuerContextPort;
import io.saasforge.bi.application.port.BiShareQueryAuthorityPort;
import io.saasforge.bi.domain.version.BiVersionStatus;
import io.saasforge.error.ApplicationException;
import io.saasforge.error.ErrorType;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityActor;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.SecurityDataScope;
import io.saasforge.security.SecurityPrincipal;
import io.saasforge.security.TraceContext;

import java.time.Clock;
import java.time.Instant;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;

/** Delegates a bounded authority ceiling, while retaining a distinct public grant actor. */
public final class BiDashboardShareAuthorityService {
    private static final String VIEW = "bi:dashboard:view";
    private static final Set<String> PAYLOAD_KEYS = Set.of("schemaVersion", "appId", "appCode", "tenantId",
            "issuerId", "dashboardCode", "dashboardVersionId", "revisionNo", "queries");

    private final PublishedDashboardQueryService dashboards;
    private final BiChartRepository charts;
    private final BiDatasetRepository datasets;
    private final BiShareQueryAuthorityPort queryAuthorities;
    private final BiShareIssuerContextPort issuers;
    private final Clock clock;

    public BiDashboardShareAuthorityService(PublishedDashboardQueryService dashboards, BiChartRepository charts,
            BiDatasetRepository datasets, BiShareQueryAuthorityPort queryAuthorities,
            BiShareIssuerContextPort issuers, Clock clock) {
        this.dashboards = Objects.requireNonNull(dashboards);
        this.charts = Objects.requireNonNull(charts);
        this.datasets = Objects.requireNonNull(datasets);
        this.queryAuthorities = Objects.requireNonNull(queryAuthorities);
        this.issuers = Objects.requireNonNull(issuers);
        this.clock = Objects.requireNonNull(clock);
    }

    public Prepared prepare(SecurityContext issuer, String code, int expectedRevision) {
        requireIssuer(issuer);
        var definition = dashboards.getPublished(issuer, code);
        if (definition.revisionNo() != expectedRevision) {
            throw new io.saasforge.bi.application.common.BiRuntimeException(
                    "BI_DASHBOARD_REVISION_CHANGED", "Dashboard revision changed");
        }
        return capture(issuer, definition);
    }

    public SecurityContext authorize(ShareReference share) {
        try {
            if (share.shareId() == null || share.shareId() <= 0 || share.expiresAt() == null
                    || !share.expiresAt().isAfter(clock.instant()) || share.payload() == null
                    || !share.payload().keySet().equals(PAYLOAD_KEYS)
                    || !Integer.valueOf(1).equals(share.payload().get("schemaVersion"))) throw unavailable();
            SecurityContext issuer = issuers.reload(share.appId(), share.appCode(), share.tenantId(), share.issuerId());
            requireIssuer(issuer);
            if (!Objects.equals(issuer.appId(), share.appId()) || !Objects.equals(issuer.appCode(), share.appCode())
                    || !Objects.equals(issuer.tenantId(), share.tenantId())
                    || !Objects.equals(issuer.actor().actorId(), share.issuerId())) throw unavailable();
            Prepared current = prepare(issuer, share.dashboardCode(), share.revisionNo());
            if (!Objects.equals(current.definition().dashboardVersionId(), share.dashboardVersionId())
                    || !current.payload().equals(share.payload())) throw unavailable();
            LinkedHashSet<SecurityDataScope> scopes = new LinkedHashSet<>();
            LinkedHashSet<String> permissions = new LinkedHashSet<>(Set.of(VIEW));
            LinkedHashSet<Long> orgIds = new LinkedHashSet<>();
            LinkedHashSet<Long> positionIds = new LinkedHashSet<>();
            current.queries().forEach(authority -> {
                scopes.addAll(authority.dataScopes());
                permissions.addAll(authority.permissionCodes());
                orgIds.addAll(authority.orgIds());
                positionIds.addAll(authority.positionIds());
            });
            return new SecurityContext(issuer.tenantContext(), issuer.appContext(),
                    SecurityActor.authenticated(new SecurityPrincipal(PrincipalType.GRANT, share.shareId(),
                            "Shared dashboard", null)), Set.of(), Set.copyOf(permissions), List.copyOf(scopes),
                    null, Set.copyOf(orgIds), Set.copyOf(positionIds),
                    "share-link-" + share.shareId() + "-" + TraceContext.currentTraceId(), AuthenticationMethod.SHARE_LINK);
        } catch (RuntimeException failure) {
            // Includes malformed/legacy payloads, current IAM withdrawal and native dependency revocation.
            // Do not disclose the token, Query, SQL, issuer permissions or configuration failure.
            throw unavailable();
        }
    }

    private Prepared capture(SecurityContext issuer, BiDashboardDefinitionView definition) {
        dashboards.requireShareableDependencies(issuer, definition.widgets());
        TreeMap<Long, BiQueryShareAuthority> queries = new TreeMap<>();
        // Traverse all declared widgets, including those currently waiting for a required filter.
        for (var widget : definition.widgets()) {
            var chart = charts.findPinnedAggregate(issuer.appId(), widget.chartVersionId())
                    .filter(version -> executable(version.status()) && issuer.appId().equals(version.appId()))
                    .orElseThrow(BiDashboardShareAuthorityService::unavailable);
            var dataset = datasets.findPinnedAggregate(issuer.appId(), chart.datasetVersionId())
                    .filter(version -> executable(version.status()) && issuer.appId().equals(version.appId()))
                    .orElseThrow(BiDashboardShareAuthorityService::unavailable);
            var authority = queries.computeIfAbsent(dataset.exchangeQueryVersionId(),
                    id -> queryAuthorities.capture(issuer, id));
            if (!dataset.exchangeQueryDigest().equals(authority.queryDigest())
                    || !dataset.querySecurityScopeContractDigest().equals(authority.securityContractDigest())
                    || !dataset.exchangeQueryVersionId().equals(authority.queryVersionId())) throw unavailable();
        }
        if (queries.size() > 20) throw unavailable();
        LinkedHashMap<String, Object> payload = new LinkedHashMap<>();
        payload.put("schemaVersion", 1);
        payload.put("appId", issuer.appId().toString());
        payload.put("appCode", issuer.appCode());
        payload.put("tenantId", issuer.tenantId().toString());
        payload.put("issuerId", issuer.actor().actorId().toString());
        payload.put("dashboardCode", definition.dashboardCode());
        payload.put("dashboardVersionId", definition.dashboardVersionId().toString());
        payload.put("revisionNo", definition.revisionNo());
        payload.put("queries", queries.values().stream().map(BiDashboardShareAuthorityService::queryPayload).toList());
        return new Prepared(definition, Map.copyOf(payload), List.copyOf(queries.values()));
    }

    private static Map<String, Object> queryPayload(BiQueryShareAuthority authority) {
        return Map.of("queryVersionId", authority.queryVersionId().toString(),
                "queryDigest", authority.queryDigest(), "securityContractDigest", authority.securityContractDigest(),
                "issuerScopeFingerprint", authority.issuerScopeFingerprint(),
                "permissionCodes", authority.permissionCodes().stream().sorted().toList(),
                "orgIds", authority.orgIds().stream().sorted().map(Object::toString).toList(),
                "positionIds", authority.positionIds().stream().sorted().map(Object::toString).toList(),
                "dataScopes", authority.dataScopes().stream().sorted(Comparator.comparing(SecurityDataScope::resourceCode)
                        .thenComparing(scope -> scope.scopeType().name())).map(scope -> Map.of(
                                "resourceCode", scope.resourceCode(), "scopeType", scope.scopeType().name())).toList());
    }

    private static boolean executable(BiVersionStatus status) {
        return status == BiVersionStatus.PUBLISHED || status == BiVersionStatus.ARCHIVED;
    }

    private static void requireIssuer(SecurityContext issuer) {
        if (issuer == null || issuer.actor() == null || issuer.actor().actorType() != PrincipalType.SYS_USER
                || issuer.actor().actorId() == null || issuer.actor().actorId() <= 0
                || issuer.authMethod() != AuthenticationMethod.BEARER || issuer.appId() == null
                || issuer.tenantId() == null || !issuer.hasPermission(VIEW)) throw unavailable();
    }

    private static ApplicationException unavailable() {
        return new ApplicationException(ErrorType.NOT_FOUND, "BI_SHARE_UNAVAILABLE", "分享已失效或当前授权已变更，请重新创建分享。");
    }

    public record Prepared(BiDashboardDefinitionView definition, Map<String, Object> payload,
                           List<BiQueryShareAuthority> queries) { }

    public record ShareReference(Long shareId, Long appId, String appCode, Long tenantId, Long issuerId,
                                 String dashboardCode, Long dashboardVersionId, int revisionNo,
                                 Instant expiresAt, Map<String, Object> payload) { }
}
