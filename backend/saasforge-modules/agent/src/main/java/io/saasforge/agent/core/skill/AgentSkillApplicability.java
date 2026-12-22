package io.saasforge.agent.core.skill;

import tools.jackson.databind.JsonNode;
import io.saasforge.error.ApplicationException;
import io.saasforge.error.ErrorType;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;

import java.util.HashSet;
import java.util.Set;

/** Explicit predicates over trusted identity only; never evaluates text expressions. */
public final class AgentSkillApplicability {
    private static final Set<String> FIELDS = Set.of(
            "principalTypes", "authenticationMethods", "tenantTypes", "requiredPermissions");

    private AgentSkillApplicability() {}

    public static void validate(JsonNode rules) {
        if (rules == null || !rules.isObject()) throw invalid();
        rules.properties().forEach(field -> {
            if (!FIELDS.contains(field.getKey()) || !field.getValue().isArray()
                    || field.getValue().isEmpty() || field.getValue().size() > 64) throw invalid();
            Set<String> seen = new HashSet<>();
            for (JsonNode item : field.getValue()) {
                if (!item.isTextual() || item.asText().isBlank() || item.asText().length() > 200
                        || !item.asText().equals(item.asText().trim()) || !seen.add(item.asText())) throw invalid();
                try {
                    if (field.getKey().equals("principalTypes")) PrincipalType.valueOf(item.asText());
                    if (field.getKey().equals("authenticationMethods")) AuthenticationMethod.valueOf(item.asText());
                } catch (IllegalArgumentException exception) {
                    throw invalid();
                }
            }
        });
    }

    public static boolean matches(JsonNode rules, SecurityContext context) {
        validate(rules);
        if (rules.isEmpty()) return true;
        if (context == null) return false;
        if (!allows(rules, "principalTypes", context.actor().actorType().name())
                || !allows(rules, "authenticationMethods", context.authMethod().name())
                || !allows(rules, "tenantTypes", context.tenantContext().tenantType())) return false;
        for (JsonNode permission : rules.path("requiredPermissions")) {
            if (!context.hasPermission(permission.asText())) return false;
        }
        return true;
    }

    private static boolean allows(JsonNode rules, String field, String value) {
        if (!rules.has(field)) return true;
        for (JsonNode item : rules.get(field)) if (item.asText().equals(value)) return true;
        return false;
    }

    private static ApplicationException invalid() {
        return new ApplicationException(ErrorType.BAD_REQUEST,
                "AGENT_SKILL_APPLICABILITY_INVALID", "AGENT_SKILL_APPLICABILITY_INVALID");
    }
}
