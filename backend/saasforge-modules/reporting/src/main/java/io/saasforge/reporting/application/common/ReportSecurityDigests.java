package io.saasforge.reporting.application.common;

import io.saasforge.common.crypto.Sha256Digests;
import io.saasforge.reporting.application.compilation.ReportCanonicalJson;
import io.saasforge.reporting.domain.formula.ReportScalar;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.SecurityDataScope;

import java.nio.charset.StandardCharsets;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;

public final class ReportSecurityDigests {

    private static final String DATA_SCOPE_PREFIX = "report-data-scope-v1";
    private static final String SECURITY_CONTEXT_PREFIX = "report-security-context-v1";
    private static final String PARAMETERS_PREFIX = "report-parameters-v1";

    private final ReportCanonicalJson canonicalJson;

    public ReportSecurityDigests(ReportCanonicalJson canonicalJson) {
        this.canonicalJson = Objects.requireNonNull(canonicalJson, "canonicalJson");
    }

    public String dataScope(SecurityContext context) {
        SecurityContext required = Objects.requireNonNull(context, "context");
        List<Map<String, Object>> scopes = required.dataScopes().stream()
                .sorted(Comparator.comparing(SecurityDataScope::resourceCode)
                        .thenComparing(scope -> scope.scopeType().name())
                        .thenComparing(scope -> scope.bindingId() == null ? "" : scope.bindingId()))
                .map(scope -> {
                    Map<String, Object> value = new TreeMap<>();
                    value.put("bindingId", scope.bindingId());
                    value.put("resourceCode", scope.resourceCode());
                    value.put("scopeType", scope.scopeType().name());
                    return value;
                })
                .toList();
        Map<String, Object> value = new TreeMap<>();
        value.put("dataScopes", scopes);
        value.put("orgIds", required.orgIds().stream().sorted().toList());
        value.put("positionIds", required.positionIds().stream().sorted().toList());
        value.put("primaryOrgId", required.primaryOrgId());
        return digest(DATA_SCOPE_PREFIX, canonicalJson.write(value));
    }

    public String securityContext(SecurityContext context) {
        SecurityContext required = Objects.requireNonNull(context, "context");
        Map<String, Object> value = new TreeMap<>();
        value.put("appCode", required.appCode());
        value.put("appId", required.appId());
        value.put("authenticationMethod", required.authMethod().name());
        value.put("permissionCodes", required.permissionCodes().stream().sorted().toList());
        value.put("principalId", required.actor().actorId());
        value.put("principalType", required.actor().actorType().name());
        value.put("roleCodes", required.roleCodes().stream().sorted().toList());
        value.put("tenantId", required.tenantId());
        value.put("tenantIds", required.tenantIds().stream().sorted().toList());
        return digest(SECURITY_CONTEXT_PREFIX, canonicalJson.write(value));
    }

    public String parameters(Map<String, ReportScalar> parameters) {
        return digest(PARAMETERS_PREFIX,
                canonicalJson.write(new TreeMap<>(Objects.requireNonNull(parameters, "parameters"))));
    }

    private static String digest(String prefix, String canonicalValue) {
        return Sha256Digests.bytes((prefix + "\n" + canonicalValue).getBytes(StandardCharsets.UTF_8));
    }
}
