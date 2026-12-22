package io.saasforge.dataexchange.domain.datasource;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.math.BigDecimal;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

public final class ExchangeDataSourceJsonPolicy {

    private static final ObjectMapper OBJECT_MAPPER = new tools.jackson.databind.json.JsonMapper();
    private static final Set<String> CONNECTION_KEYS = Set.of(
            "host",
            "port",
            "database",
            "sslMode"
    );
    private static final Set<String> RESOURCE_POLICY_KEYS = Set.of(
            "maxPoolSize",
            "connectionTimeout",
            "statementTimeout",
            "lockTimeout",
            "fetchSize",
            "schemas",
            "tables",
            "views",
            "functions"
    );
    private static final String IDENTIFIER_SEGMENT = "[a-z_][a-z0-9_]{0,62}";
    private static final Pattern SIMPLE_IDENTIFIER = Pattern.compile(IDENTIFIER_SEGMENT);
    private static final Pattern QUALIFIED_IDENTIFIER = Pattern.compile(
            IDENTIFIER_SEGMENT + "(?:\\." + IDENTIFIER_SEGMENT + ")?"
    );
    private static final Set<String> SSL_MODES = Set.of(
            "DISABLE",
            "ALLOW",
            "PREFER",
            "REQUIRE",
            "VERIFY_CA",
            "VERIFY_FULL"
    );

    private ExchangeDataSourceJsonPolicy() {
    }

    static void validateConnectionConfig(String canonicalJson, ExchangeDatabaseType databaseType) {
        JsonNode root = readObject(canonicalJson, "connectionConfigJson");
        requireOnlyAllowedKeys(root, CONNECTION_KEYS, "connectionConfigJson");
        requireOptionalText(root, "host", "connectionConfigJson");
        requireOptionalInteger(root, "port", 1, 65_535, "connectionConfigJson");
        requireOptionalText(root, "database", "connectionConfigJson");
        JsonNode sslMode = root.get("sslMode");
        if (sslMode != null && sslMode.isTextual()) databaseType.validateTlsMode(sslMode.textValue());
        if (sslMode != null && (!sslMode.isTextual()
                || !SSL_MODES.contains(sslMode.textValue().toUpperCase(Locale.ROOT)))) {
            throw new IllegalArgumentException("connectionConfigJson.sslMode is not supported");
        }
    }

    public static void validateResourcePolicy(String canonicalJson, ExchangeDatabaseType databaseType) {
        JsonNode root = readObject(canonicalJson, "resourcePolicyJson");
        requireOnlyAllowedKeys(root, RESOURCE_POLICY_KEYS, "resourcePolicyJson");
        requireOptionalInteger(root, "maxPoolSize", 1, Integer.MAX_VALUE, "resourcePolicyJson");
        requireOptionalInteger(root, "connectionTimeout", 1, Integer.MAX_VALUE, "resourcePolicyJson");
        requireOptionalInteger(root, "statementTimeout", 1, Integer.MAX_VALUE, "resourcePolicyJson");
        requireOptionalInteger(root, "lockTimeout", databaseType == ExchangeDatabaseType.POSTGRESQL ? 1 : 1000, Integer.MAX_VALUE, "resourcePolicyJson");
        requireOptionalInteger(root, "fetchSize", 1, Integer.MAX_VALUE, "resourcePolicyJson");
        requireOptionalIdentifierArray(root, "schemas", SIMPLE_IDENTIFIER, "resourcePolicyJson");
        requireOptionalIdentifierArray(root, "tables", QUALIFIED_IDENTIFIER, "resourcePolicyJson");
        requireOptionalIdentifierArray(root, "views", QUALIFIED_IDENTIFIER, "resourcePolicyJson");
        requireOptionalIdentifierArray(root, "functions", databaseType == ExchangeDatabaseType.POSTGRESQL
                ? QUALIFIED_IDENTIFIER : Pattern.compile("[A-Za-z_][A-Za-z0-9_]{0,62}(?:\\.[A-Za-z_][A-Za-z0-9_]{0,62})?"), "resourcePolicyJson");
    }

    private static JsonNode readObject(String json, String fieldName) {
        try {
            JsonNode root = OBJECT_MAPPER.readTree(json);
            if (!root.isObject()) {
                throw new IllegalArgumentException(fieldName + " must be a JSON object");
            }
            return root;
        } catch (JacksonException exception) {
            throw new IllegalArgumentException(fieldName + " must be valid JSON", exception);
        }
    }

    private static void requireOnlyAllowedKeys(
            JsonNode root,
            Set<String> allowedKeys,
            String fieldName
    ) {
        root.propertyNames().iterator().forEachRemaining(key -> {
            if (!allowedKeys.contains(key)) {
                throw new IllegalArgumentException(fieldName + " contains unsupported key: " + key);
            }
        });
    }

    private static void requireOptionalText(JsonNode root, String key, String fieldName) {
        JsonNode value = root.get(key);
        if (value != null && (!value.isTextual() || value.textValue().isBlank())) {
            throw new IllegalArgumentException(fieldName + "." + key + " must be non-blank text");
        }
    }

    private static void requireOptionalInteger(
            JsonNode root,
            String key,
            long minimum,
            long maximum,
            String fieldName
    ) {
        JsonNode value = root.get(key);
        if (value == null) {
            return;
        }
        if (!value.isNumber()) {
            throw new IllegalArgumentException(fieldName + "." + key + " must be an integer");
        }
        try {
            BigDecimal decimal = value.decimalValue().stripTrailingZeros();
            long integer = decimal.longValueExact();
            if (integer < minimum || integer > maximum) {
                throw new IllegalArgumentException(fieldName + "." + key + " is out of range");
            }
        } catch (ArithmeticException exception) {
            throw new IllegalArgumentException(fieldName + "." + key + " must be an integer", exception);
        }
    }

    private static void requireOptionalIdentifierArray(
            JsonNode root,
            String key,
            Pattern identifierPattern,
            String fieldName
    ) {
        JsonNode value = root.get(key);
        if (value == null) {
            return;
        }
        if (!value.isArray() || value.isEmpty()) {
            throw new IllegalArgumentException(fieldName + "." + key + " must be a non-empty array");
        }
        value.forEach(identifier -> {
            if (!identifier.isTextual() || !identifierPattern.matcher(identifier.textValue()).matches()) {
                throw new IllegalArgumentException(
                        fieldName + "." + key + " must contain only valid SQL identifiers"
                );
            }
        });
    }
}
