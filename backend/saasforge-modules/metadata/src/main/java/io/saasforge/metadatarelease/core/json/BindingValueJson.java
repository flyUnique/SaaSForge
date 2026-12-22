package io.saasforge.metadatarelease.core.json;

import io.saasforge.metadata.MetadataScope;
import tools.jackson.core.JacksonException;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import io.saasforge.metadata.installation.NativeMetadataOwner;
import io.saasforge.metadatarelease.core.model.BindingValue;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/** Explicit boundary codec: no arbitrary configuration or secret payload is accepted. */
public final class BindingValueJson {
    private final JsonMapper mapper = JsonMapper.builder()
            .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS).build();
    private final PortableArtifactJson canonical = new PortableArtifactJson();

    public String write(BindingValue value) { return canonical.canonicalJson(view(value)); }

    public Map<String, Object> view(BindingValue value) {
        Map<String, Object> fields = new LinkedHashMap<>();
        fields.put("kind", value.kind().name());
        switch (value) {
            case BindingValue.Tenant v -> fields.put("tenantId", v.tenantId().toString());
            case BindingValue.DataSource v -> {
                fields.put("versionId", v.versionId().toString());
                fields.put("configRevisionId", v.configRevisionId().toString());
            }
            case BindingValue.CodeReference v -> {
                fields.put("owner", owner(v.owner())); fields.put("code", v.code()); fields.put("version", v.version());
            }
            case BindingValue.McpMember v -> {
                fields.put("connectionId", v.connectionId().toString());
                fields.put("discoveryRevision", v.discoveryRevision()); fields.put("memberCode", v.memberCode());
                fields.put("schemaDigest", v.schemaDigest());
            }
            case BindingValue.SigningReference v -> fields.put("resourceId", v.resourceId().toString());
            case BindingValue.PermissionReference v -> {
                fields.put("owner", owner(v.owner())); fields.put("code", v.code());
            }
            case BindingValue.BusinessReference v -> {
                fields.put("namespace", v.namespace()); fields.put("key", v.key()); fields.put("schemaDigest", v.schemaDigest());
            }
        }
        return fields;
    }

    public BindingValue read(String json) {
        if (json == null || json.length() > 8192) throw invalid();
        try { return read(mapper.readTree(json)); }
        catch (JacksonException | IllegalArgumentException exception) {
            throw new IllegalArgumentException("BINDING_VALUE_INVALID", exception);
        }
    }

    public BindingValue read(JsonNode node) {
        try {
            BindingValue.Kind kind = BindingValue.Kind.valueOf(text(node, "kind"));
            return switch (kind) {
                case TENANT -> { fields(node, "kind", "tenantId"); yield new BindingValue.Tenant(id(node, "tenantId")); }
                case EXCHANGE_DATA_SOURCE -> {
                    fields(node, "kind", "versionId", "configRevisionId");
                    yield new BindingValue.DataSource(id(node, "versionId"), id(node, "configRevisionId"));
                }
                case MODEL_PROFILE, CODE_EXECUTOR, SANDBOX_PROVIDER, SANDBOX_ROUTE, AGENT_RELEASE, AGENT_CAPABILITY, MESSAGE_PROVIDER -> {
                    fields(node, "kind", "owner", "code", "version");
                    yield new BindingValue.CodeReference(kind, owner(node.get("owner")), text(node, "code"), text(node, "version"));
                }
                case MCP_TOOL, MCP_RESOURCE, MCP_RESOURCE_TEMPLATE, MCP_PROMPT -> {
                    fields(node, "kind", "connectionId", "discoveryRevision", "memberCode", "schemaDigest");
                    BindingValue.McpMemberType type = switch (kind) {
                        case MCP_TOOL -> BindingValue.McpMemberType.TOOL;
                        case MCP_RESOURCE -> BindingValue.McpMemberType.RESOURCE;
                        case MCP_RESOURCE_TEMPLATE -> BindingValue.McpMemberType.RESOURCE_TEMPLATE;
                        case MCP_PROMPT -> BindingValue.McpMemberType.PROMPT;
                        default -> throw invalid();
                    };
                    yield new BindingValue.McpMember(id(node, "connectionId"), text(node, "discoveryRevision"), type,
                            text(node, "memberCode", type == BindingValue.McpMemberType.RESOURCE || type == BindingValue.McpMemberType.RESOURCE_TEMPLATE ? 2048 : 256), text(node, "schemaDigest"));
                }
                case SIGNING_ENTITY, SIGNING_SIGNER, SIGNING_SEAL -> {
                    fields(node, "kind", "resourceId"); yield new BindingValue.SigningReference(kind, id(node, "resourceId"));
                }
                case PERMISSION, DATA_SCOPE -> {
                    fields(node, "kind", "owner", "code");
                    yield new BindingValue.PermissionReference(kind, owner(node.get("owner")), text(node, "code"));
                }
                case BUSINESS_REFERENCE -> {
                    fields(node, "kind", "namespace", "key", "schemaDigest");
                    yield new BindingValue.BusinessReference(text(node, "namespace"), text(node, "key"), text(node, "schemaDigest"));
                }
            };
        } catch (IllegalArgumentException exception) {
            throw new IllegalArgumentException("BINDING_VALUE_INVALID", exception);
        }
    }

    private static Map<String, Object> owner(NativeMetadataOwner owner) {
        Map<String, Object> fields = new LinkedHashMap<>();
        fields.put("scope", owner.scope().name());
        fields.put("appId", owner.appId() == null ? null : owner.appId().toString());
        fields.put("tenantId", owner.tenantId() == null ? null : owner.tenantId().toString());
        return fields;
    }

    private static NativeMetadataOwner owner(JsonNode node) {
        fields(node, "scope", "appId", "tenantId");
        return new NativeMetadataOwner(MetadataScope.valueOf(text(node, "scope")), nullableId(node, "appId"), nullableId(node, "tenantId"));
    }

    private static void fields(JsonNode node, String... names) {
        if (node == null || !node.isObject() || node.size() != names.length) throw invalid();
        Set<String> allowed = Set.of(names);
        node.propertyNames().iterator().forEachRemaining(name -> { if (!allowed.contains(name)) throw invalid(); });
    }

    private static String text(JsonNode node, String name) { return text(node, name, 256); }

    private static String text(JsonNode node, String name, int maximumLength) {
        JsonNode value = node == null ? null : node.get(name);
        if (value == null || !value.isTextual() || value.textValue().isBlank() || value.textValue().length() > maximumLength) throw invalid();
        return value.textValue();
    }

    private static Long id(JsonNode node, String name) {
        String value = text(node, name);
        if (!value.matches("[1-9][0-9]{0,18}")) throw invalid();
        long id = Long.parseLong(value);
        if (id <= 0) throw invalid();
        return id;
    }

    private static Long nullableId(JsonNode node, String name) {
        JsonNode value = node.get(name);
        if (value == null) throw invalid();
        return value.isNull() ? null : id(node, name);
    }

    private static IllegalArgumentException invalid() { return new IllegalArgumentException("BINDING_VALUE_INVALID"); }
}
