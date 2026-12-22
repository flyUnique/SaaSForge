package io.saasforge.dataexchange.domain.query;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.dataexchange.domain.common.ExchangeContentDigest;
import io.saasforge.dataexchange.domain.common.ExchangeJsonCanonicalizer;
import io.saasforge.security.DataScopeType;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;

public record QuerySecurityScopeContract(
        String resourceCode,
        int contractVersion,
        QueryScopeEnforcementMode enforcementMode,
        Set<DataScopeType> supportedDataScopeTypes,
        List<String> protectedRelationsOrViews,
        String dataSourceSecurityPolicyDigest,
        Set<String> requiredSessionKeys,
        String guardProfileCode,
        String requiredPermissionCode
) {

    public QuerySecurityScopeContract(String resourceCode, int contractVersion, QueryScopeEnforcementMode enforcementMode,
                                       Set<DataScopeType> supportedDataScopeTypes, List<String> protectedRelationsOrViews,
                                       String dataSourceSecurityPolicyDigest, Set<String> requiredSessionKeys, String guardProfileCode) {
        this(resourceCode, contractVersion, enforcementMode, supportedDataScopeTypes, protectedRelationsOrViews,
                dataSourceSecurityPolicyDigest, requiredSessionKeys, guardProfileCode, null);
    }

    private static final ObjectMapper OBJECT_MAPPER = new tools.jackson.databind.json.JsonMapper();
    private static final Pattern RESOURCE_CODE = Pattern.compile("[a-z][a-z0-9-]*:[a-z][a-z0-9-]*");
    private static final Pattern QUALIFIED_IDENTIFIER = Pattern.compile(
            "[a-z][a-z0-9_]*\\.[a-z][a-z0-9_]*"
    );
    private static final Pattern SESSION_KEY = Pattern.compile("[a-z][a-z0-9_.-]*");
    private static final Pattern GUARD_PROFILE = Pattern.compile("[a-z][a-z0-9-]*");
    public static final String FIRST_PHASE_GUARD_PROFILE_CODE = QueryDataScopeGuardProfile.FIRST_PHASE_V1.code();
    private static final Set<String> APPROVED_DATABASE_SESSION_KEYS = Set.of(
            "app.tenant_id", "app.principal_id", "app.org_ids", "app.position_ids",
            "app.data_scope_grants"
    );
    private static final Set<String> DATABASE_POLICY_FIELDS = Set.of(
            "resourceCode", "contractVersion", "enforcementMode", "supportedDataScopeTypes",
            "protectedRelationsOrViews", "dataSourceSecurityPolicyDigest", "requiredSessionKeys"
    );
    private static final Set<String> SQL_GUARD_FIELDS = Set.of(
            "resourceCode", "contractVersion", "enforcementMode", "supportedDataScopeTypes",
            "protectedRelationsOrViews", "dataSourceSecurityPolicyDigest", "requiredSessionKeys",
            "guardProfileCode"
    );

    public QuerySecurityScopeContract {
        requireMatches(resourceCode, RESOURCE_CODE, "resourceCode");
        if (requiredPermissionCode != null && (requiredPermissionCode.length() > 160
                || !requiredPermissionCode.matches("(?:[a-z][a-z0-9-]*:)+[a-z][a-z0-9-]*"))) {
            throw new IllegalArgumentException("requiredPermissionCode is invalid");
        }
        if (contractVersion <= 0) {
            throw new IllegalArgumentException("contractVersion must be positive");
        }
        Objects.requireNonNull(enforcementMode, "enforcementMode");
        supportedDataScopeTypes = canonicalScopeTypes(supportedDataScopeTypes);
        protectedRelationsOrViews = canonicalRelations(protectedRelationsOrViews);
        ExchangeContentDigest.requireLowercaseSha256(
                dataSourceSecurityPolicyDigest,
                "dataSourceSecurityPolicyDigest"
        );
        requiredSessionKeys = canonicalSessionKeys(requiredSessionKeys);
        guardProfileCode = canonicalGuardProfile(guardProfileCode);
        if (enforcementMode == QueryScopeEnforcementMode.DATABASE_POLICY) {
            if (requiredSessionKeys.isEmpty()) {
                throw new IllegalArgumentException("DATABASE_POLICY requires requiredSessionKeys");
            }
            if (guardProfileCode != null) {
                throw new IllegalArgumentException("DATABASE_POLICY must not define guardProfileCode");
            }
        } else {
            if (guardProfileCode == null) {
                throw new IllegalArgumentException("SQL_GUARD requires guardProfileCode");
            }
            if (!requiredSessionKeys.isEmpty()) {
                throw new IllegalArgumentException("SQL_GUARD must not define requiredSessionKeys");
            }
        }
    }

    public String canonicalJson() {
        StringBuilder json = new StringBuilder("{");
        append(json, "contractVersion", Integer.toString(contractVersion));
        appendQuoted(json, "dataSourceSecurityPolicyDigest", dataSourceSecurityPolicyDigest);
        appendQuoted(json, "enforcementMode", enforcementMode.name());
        appendStringArray(json, "protectedRelationsOrViews", protectedRelationsOrViews);
        appendStringArray(json, "requiredSessionKeys", requiredSessionKeys.stream().sorted().toList());
        appendQuoted(json, "resourceCode", resourceCode);
        appendStringArray(json, "supportedDataScopeTypes", supportedDataScopeTypes.stream()
                .map(Enum::name).sorted().toList());
        if (guardProfileCode != null) {
            appendQuoted(json, "guardProfileCode", guardProfileCode);
        }
        if (requiredPermissionCode != null) {
            appendQuoted(json, "requiredPermissionCode", requiredPermissionCode);
        }
        json.append('}');
        return ExchangeJsonCanonicalizer.canonicalObject(json.toString(), "securityScopeContract");
    }

    public String contentDigest() {
        return ExchangeContentDigest.sha256(canonicalJson());
    }

    public static QuerySecurityScopeContract fromCanonicalJson(String canonicalJson) {
        try {
            JsonNode node = OBJECT_MAPPER.readTree(canonicalJson);
            if (node == null || !node.isObject()) {
                throw new IllegalArgumentException("securityScopeContract must be an object");
            }
            QueryScopeEnforcementMode mode = QueryScopeEnforcementMode.valueOf(requiredText(node, "enforcementMode"));
            requireExactFields(node, mode == QueryScopeEnforcementMode.DATABASE_POLICY
                    ? DATABASE_POLICY_FIELDS : SQL_GUARD_FIELDS);
            return new QuerySecurityScopeContract(
                    requiredText(node, "resourceCode"),
                    requiredPositiveInteger(node, "contractVersion"),
                    mode,
                    stringSet(node, "supportedDataScopeTypes").stream().map(DataScopeType::valueOf)
                            .collect(java.util.stream.Collectors.toUnmodifiableSet()),
                    stringList(node, "protectedRelationsOrViews"),
                    requiredText(node, "dataSourceSecurityPolicyDigest"),
                    stringSet(node, "requiredSessionKeys"),
                    node.hasNonNull("guardProfileCode") ? node.get("guardProfileCode").textValue() : null,
                    node.has("requiredPermissionCode") ? requiredText(node, "requiredPermissionCode") : null
            );
        } catch (RuntimeException exception) {
            throw new IllegalArgumentException("securityScopeContract must be valid canonical JSON", exception);
        }
    }

    private static Set<DataScopeType> canonicalScopeTypes(Set<DataScopeType> values) {
        if (values == null || values.isEmpty() || values.stream().anyMatch(Objects::isNull)) {
            throw new IllegalArgumentException("supportedDataScopeTypes must not be empty");
        }
        return Set.copyOf(values);
    }

    private static List<String> canonicalRelations(List<String> values) {
        if (values == null || values.isEmpty()) {
            throw new IllegalArgumentException("protectedRelationsOrViews must not be empty");
        }
        return values.stream().peek(value -> requireMatches(
                        value, QUALIFIED_IDENTIFIER, "protectedRelationsOrViews"))
                .distinct().sorted().toList();
    }

    private static Set<String> canonicalSessionKeys(Set<String> values) {
        if (values == null || values.stream().anyMatch(Objects::isNull)) {
            throw new IllegalArgumentException("requiredSessionKeys must not be null");
        }
        LinkedHashSet<String> result = new LinkedHashSet<>();
        values.stream().sorted().forEach(value -> {
            requireMatches(value, SESSION_KEY, "requiredSessionKeys");
            if (!APPROVED_DATABASE_SESSION_KEYS.contains(value)) {
                throw new IllegalArgumentException("requiredSessionKeys contains an unapproved key");
            }
            result.add(value);
        });
        return Set.copyOf(result);
    }

    private static String canonicalGuardProfile(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        requireMatches(value, GUARD_PROFILE, "guardProfileCode");
        return value;
    }

    private static void requireMatches(String value, Pattern pattern, String name) {
        Objects.requireNonNull(value, name);
        if (!pattern.matcher(value).matches()) {
            throw new IllegalArgumentException(name + " is invalid");
        }
    }

    private static void append(StringBuilder json, String name, String value) {
        if (json.length() > 1) {
            json.append(',');
        }
        json.append('"').append(name).append("\":").append(value);
    }

    private static void appendQuoted(StringBuilder json, String name, String value) {
        append(json, name, '"' + value + '"');
    }

    private static void appendStringArray(StringBuilder json, String name, List<String> values) {
        append(json, name, values.stream().map(value -> '"' + value + '"')
                .collect(java.util.stream.Collectors.joining(",", "[", "]")));
    }

    private static String requiredText(JsonNode node, String name) {
        JsonNode value = node.get(name);
        if (value == null || !value.isTextual()) {
            throw new IllegalArgumentException(name + " is required");
        }
        return value.textValue();
    }

    private static List<String> stringList(JsonNode node, String name) {
        JsonNode values = node.get(name);
        if (values == null || !values.isArray()) {
            throw new IllegalArgumentException(name + " must be an array");
        }
        java.util.ArrayList<String> result = new java.util.ArrayList<>();
        values.forEach(value -> {
            if (!value.isTextual()) {
                throw new IllegalArgumentException(name + " must contain strings");
            }
            result.add(value.textValue());
        });
        return result;
    }

    private static int requiredPositiveInteger(JsonNode node, String name) {
        JsonNode value = node.get(name);
        if (value == null || !value.isInt() || value.intValue() <= 0) {
            throw new IllegalArgumentException(name + " must be a positive integer");
        }
        return value.intValue();
    }

    private static Set<String> stringSet(JsonNode node, String name) {
        return Set.copyOf(stringList(node, name));
    }

    private static void requireExactFields(JsonNode node, Set<String> expected) {
        java.util.Set<String> actual = new java.util.HashSet<>();
        node.propertyNames().iterator().forEachRemaining(actual::add);
        if (node.has("requiredPermissionCode")) {
            expected = new java.util.HashSet<>(expected);
            expected.add("requiredPermissionCode");
        }
        if (!actual.equals(expected)) {
            throw new IllegalArgumentException("securityScopeContract fields are invalid");
        }
    }
}
