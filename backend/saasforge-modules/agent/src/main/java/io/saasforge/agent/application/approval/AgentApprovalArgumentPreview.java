package io.saasforge.agent.application.approval;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;

import java.text.Normalizer;
import java.util.Iterator;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** Schema opt-in controls disclosure; argument field names never grant disclosure. */
public final class AgentApprovalArgumentPreview {
    public static final String PREVIEW_EXTENSION = "x-saasforge-approval-preview";
    private static final Set<String> SENSITIVE_WORDS = Set.of(
            "password", "secret", "token", "credential", "authorization", "passport", "apikey", "accesskey",
            "identity", "bank", "account", "address", "email", "phone", "privatekey", "hkid", "nationalid",
            "cardnumber", "idcard", "idnumber", "taxid", "socialsecurity", "ssn", "cvv", "signingkey",
            "密码", "密碼", "密钥", "密鑰", "令牌", "身份", "证件", "證件", "银行", "銀行",
            "账号", "賬號", "账户", "帳戶", "邮箱", "郵箱", "手机", "電話", "电话", "地址");
    private static final String REDACTED = "[redacted]";

    private AgentApprovalArgumentPreview() {
    }

    public static JsonNode render(JsonNode arguments, JsonNode schema) {
        return renderWithMetadata(arguments, schema).arguments();
    }

    public static Preview renderWithMetadata(JsonNode arguments, JsonNode schema) {
        if (arguments == null || !arguments.isObject()) {
            return new Preview(JsonNodeFactory.instance.textNode(REDACTED), false);
        }
        RenderBudget budget = new RenderBudget();
        JsonNode value = render(arguments, schema, 0, budget);
        return new Preview(value, budget.truncated);
    }

    private static JsonNode render(JsonNode value, JsonNode schema, int depth, RenderBudget budget) {
        if (budget.remaining-- <= 0 || depth >= 6) {
            budget.truncated = true;
            return JsonNodeFactory.instance.textNode("[truncated]");
        }
        if (value == null || value.isNull()) {
            return JsonNodeFactory.instance.nullNode();
        }
        if (schema == null || !schema.isObject()) {
            return JsonNodeFactory.instance.textNode(REDACTED);
        }
        if (value.isObject()) {
            ObjectNode result = JsonNodeFactory.instance.objectNode();
            // Keys are also data: unknown argument keys can themselves contain sensitive input.
            Iterator<Map.Entry<String, JsonNode>> fields = schema.path("properties").properties().iterator();
            int count = 0;
            while (fields.hasNext()) {
                Map.Entry<String, JsonNode> field = fields.next();
                String key = field.getKey();
                if (!value.has(key)) {
                    continue;
                }
                if (key.length() > 100 || count >= 40 || budget.remaining <= 0) {
                    budget.truncated = true;
                    continue;
                }
                count++;
                JsonNode fieldSchema = field.getValue();
                if (isSensitive(key, fieldSchema) || !fieldSchema.path(PREVIEW_EXTENSION).asBoolean(false)) {
                    result.put(key, REDACTED);
                    budget.remaining--;
                } else {
                    result.set(key, render(value.get(key), fieldSchema, depth + 1, budget));
                }
            }
            return result;
        }
        if (value.isArray()) {
            var result = JsonNodeFactory.instance.arrayNode();
            int i = 0;
            while (i < Math.min(value.size(), 10) && budget.remaining > 0) {
                result.add(render(value.get(i++), schema.path("items"), depth + 1, budget));
            }
            if (value.size() > i) {
                budget.truncated = true;
                result.add("[truncated]");
            }
            return result;
        }
        if (value.isTextual() && value.textValue().length() > 160) {
            budget.truncated = true;
            return JsonNodeFactory.instance.textNode(value.textValue().substring(0, 160) + "…");
        }
        return value.deepCopy();
    }

    private static boolean isSensitive(String key, JsonNode schema) {
        String normalized = Normalizer.normalize(key, Normalizer.Form.NFKC)
                .toLowerCase(Locale.ROOT).replaceAll("[^\\p{L}]", "");
        String classification = schema.path("x-saasforge-data-classification").asText("").toUpperCase(Locale.ROOT);
        return SENSITIVE_WORDS.stream().anyMatch(normalized::contains)
                || schema.path("writeOnly").asBoolean(false)
                || schema.path("x-saasforge-sensitive").asBoolean(false)
                || "password".equalsIgnoreCase(schema.path("format").asText())
                || "CONFIDENTIAL".equals(classification) || "RESTRICTED".equals(classification);
    }

    public record Preview(JsonNode arguments, boolean truncated) {
        public Preview {
            arguments = arguments.deepCopy();
        }

        @Override
        public JsonNode arguments() {
            return arguments.deepCopy();
        }

        @Override
        public String toString() {
            return "ApprovalArgumentsPreview[truncated=" + truncated + "]";
        }
    }

    private static final class RenderBudget {
        private int remaining = 200;
        private boolean truncated;
    }
}
