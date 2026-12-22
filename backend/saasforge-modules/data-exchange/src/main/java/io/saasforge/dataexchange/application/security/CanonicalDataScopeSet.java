package io.saasforge.dataexchange.application.security;

import io.saasforge.dataexchange.domain.common.ExchangeContentDigest;
import io.saasforge.dataexchange.domain.query.QuerySecurityScopeContract;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.SecurityDataScope;

import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;

public record CanonicalDataScopeSet(
        String resourceCode,
        List<CanonicalDataScopeGrant> grants,
        List<Long> orgIds,
        List<Long> positionIds,
        Long principalId,
        String fingerprint
) {

    public CanonicalDataScopeSet {
        if (resourceCode == null || resourceCode.isBlank()) {
            throw new IllegalArgumentException("resourceCode must not be blank");
        }
        grants = List.copyOf(Objects.requireNonNull(grants, "grants must not be null"));
        orgIds = List.copyOf(Objects.requireNonNull(orgIds, "orgIds must not be null"));
        positionIds = List.copyOf(Objects.requireNonNull(positionIds, "positionIds must not be null"));
        if (principalId == null || principalId <= 0) {
            throw new IllegalArgumentException("principalId must be positive");
        }
        if (fingerprint == null || !fingerprint.matches("[0-9a-f]{64}")) {
            throw new IllegalArgumentException("fingerprint must be a lowercase SHA-256 digest");
        }
    }

    public static CanonicalDataScopeSet resolve(
            SecurityContext context,
            QuerySecurityScopeContract contract
    ) {
        return resolve(context, contract, DataScopeGuardProfileRegistry.firstPhase());
    }

    public static CanonicalDataScopeSet resolve(
            SecurityContext context,
            QuerySecurityScopeContract contract,
            DataScopeGuardProfileRegistry registry
    ) {
        Objects.requireNonNull(context, "context must not be null");
        Objects.requireNonNull(contract, "contract must not be null");
        if (contract.requiredPermissionCode() != null && !context.hasPermission(contract.requiredPermissionCode())) {
            throw new IllegalArgumentException("required query permission is not granted");
        }
        Objects.requireNonNull(registry, "registry must not be null");
        DataScopeGuardProfile profile = contract.guardProfileCode() == null
                ? registry.firstPhaseProfile()
                : registry.require(contract.guardProfileCode());
        for (DataScopeType supportedType : contract.supportedDataScopeTypes()) {
            if (!profile.supportedTypes().contains(supportedType)) {
                throw new IllegalArgumentException(
                        "guard profile " + profile.code() + " does not support " + supportedType
                );
            }
        }

        List<SecurityDataScope> explicit = context.dataScopes().stream()
                .filter(scope -> contract.resourceCode().equals(scope.resourceCode()))
                .toList();
        TreeSet<CanonicalDataScopeGrant> canonical = new TreeSet<>();
        if (explicit.isEmpty()) {
            if (context.actor().actorType() == PrincipalType.SYS_USER
                    && context.isSuperAdmin()
                    && contract.supportedDataScopeTypes().contains(DataScopeType.ALL)) {
                canonical.add(new CanonicalDataScopeGrant(DataScopeType.ALL, null));
            } else {
                throw new IllegalArgumentException("no data scope grant for " + contract.resourceCode());
            }
        } else {
            for (SecurityDataScope scope : explicit) {
                if (!contract.supportedDataScopeTypes().contains(scope.scopeType())) {
                    throw new IllegalArgumentException(
                            "data scope " + scope.scopeType() + " is not supported by the query contract"
                    );
                }
                canonical.add(new CanonicalDataScopeGrant(scope.scopeType(), scope.bindingId()));
            }
        }
        for (DataScopeType type : canonical.stream()
                .map(CanonicalDataScopeGrant::scopeType)
                .distinct()
                .toList()) {
            List<String> bindingIds = canonical.stream()
                    .filter(grant -> grant.scopeType() == type)
                    .map(CanonicalDataScopeGrant::bindingId)
                    .toList();
            profile.validateRequiredContext(type, context, bindingIds);
        }
        if (canonical.stream().anyMatch(grant -> grant.scopeType() == DataScopeType.ALL)) {
            canonical.clear();
            canonical.add(new CanonicalDataScopeGrant(DataScopeType.ALL, null));
        }

        List<Long> orgIds = canonicalIds(context.orgIds(), "orgIds");
        List<Long> positionIds = canonicalIds(context.positionIds(), "positionIds");
        Long principalId = context.actor().actorId();
        if (principalId <= 0) {
            throw new IllegalArgumentException("principalId must be positive");
        }
        List<CanonicalDataScopeGrant> grants = List.copyOf(canonical);
        String fingerprint = fingerprint(
                context.appId(),
                context.tenantId(),
                contract.resourceCode(),
                grants,
                orgIds,
                positionIds,
                principalId
        );
        return new CanonicalDataScopeSet(
                contract.resourceCode(),
                grants,
                orgIds,
                positionIds,
                principalId,
                fingerprint
        );
    }

    private static List<Long> canonicalIds(Set<Long> values, String name) {
        Objects.requireNonNull(values, name + " must not be null");
        if (values.stream().anyMatch(value -> value == null || value <= 0)) {
            throw new IllegalArgumentException(name + " must contain positive IDs");
        }
        return values.stream().distinct().sorted().toList();
    }

    private static String fingerprint(
            Long appId,
            Long tenantId,
            String resourceCode,
            List<CanonicalDataScopeGrant> grants,
            List<Long> orgIds,
            List<Long> positionIds,
            Long principalId
    ) {
        StringBuilder canonical = new StringBuilder();
        appendScalar(canonical, appId.toString());
        appendScalar(canonical, tenantId.toString());
        appendScalar(canonical, resourceCode);
        appendScalar(canonical, principalId.toString());
        appendLongList(canonical, orgIds);
        appendLongList(canonical, positionIds);
        canonical.append('G').append(grants.size()).append(':');
        for (CanonicalDataScopeGrant grant : grants) {
            appendScalar(canonical, grant.scopeType().name());
            appendNullableScalar(canonical, grant.bindingId());
        }
        return ExchangeContentDigest.sha256(canonical.toString());
    }

    private static void appendLongList(StringBuilder canonical, List<Long> values) {
        canonical.append('L').append(values.size()).append(':');
        values.forEach(value -> appendScalar(canonical, value.toString()));
    }

    private static void appendNullableScalar(StringBuilder canonical, String value) {
        if (value == null) {
            canonical.append('N');
            return;
        }
        appendScalar(canonical, value);
    }

    private static void appendScalar(StringBuilder canonical, String value) {
        canonical.append('S').append(value.length()).append(':').append(value);
    }
}
