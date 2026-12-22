package io.saasforge.metadatarelease.core.model;

import io.saasforge.metadata.installation.NativeMetadataOwner;
import java.util.Objects;
import java.util.Set;

/** References only; target credentials remain in the owning module. */
public sealed interface BindingValue permits BindingValue.Tenant, BindingValue.DataSource,
        BindingValue.CodeReference, BindingValue.McpMember, BindingValue.SigningReference,
        BindingValue.PermissionReference, BindingValue.BusinessReference {
    Kind kind();

    enum Kind {
        TENANT, EXCHANGE_DATA_SOURCE, MODEL_PROFILE, CODE_EXECUTOR,
        SANDBOX_PROVIDER, SANDBOX_ROUTE, AGENT_RELEASE, AGENT_CAPABILITY, MESSAGE_PROVIDER, SIGNING_ENTITY, SIGNING_SIGNER, SIGNING_SEAL,
        PERMISSION, DATA_SCOPE, BUSINESS_REFERENCE, MCP_TOOL, MCP_RESOURCE, MCP_RESOURCE_TEMPLATE, MCP_PROMPT
    }

    record Tenant(Long tenantId) implements BindingValue {
        public Tenant { tenantId = ReleaseModelRules.positive(tenantId, "tenantId"); }
        @Override public Kind kind() { return Kind.TENANT; }
    }

    record DataSource(Long versionId, Long configRevisionId) implements BindingValue {
        public DataSource {
            versionId = ReleaseModelRules.positive(versionId, "versionId");
            configRevisionId = ReleaseModelRules.positive(configRevisionId, "configRevisionId");
        }
        @Override public Kind kind() { return Kind.EXCHANGE_DATA_SOURCE; }
    }

    record CodeReference(Kind kind, NativeMetadataOwner owner, String code, String version) implements BindingValue {
        private static final Set<Kind> ALLOWED = Set.of(Kind.MODEL_PROFILE, Kind.CODE_EXECUTOR,
                Kind.SANDBOX_PROVIDER, Kind.SANDBOX_ROUTE, Kind.AGENT_RELEASE, Kind.AGENT_CAPABILITY, Kind.MESSAGE_PROVIDER);
        public CodeReference {
            if (!ALLOWED.contains(Objects.requireNonNull(kind, "kind must not be null")))
                throw new IllegalArgumentException("kind does not use a code reference");
            Objects.requireNonNull(owner, "owner must not be null");
            code = ReleaseModelRules.identity(code, "code");
            version = ReleaseModelRules.identity(version, "version");
        }
    }

    enum McpMemberType { TOOL, RESOURCE, RESOURCE_TEMPLATE, PROMPT }

    record McpMember(Long connectionId, String discoveryRevision, McpMemberType memberType,
            String memberCode, String schemaDigest) implements BindingValue {
        public McpMember {
            connectionId = ReleaseModelRules.positive(connectionId, "connectionId");
            discoveryRevision = ReleaseModelRules.identity(discoveryRevision, "discoveryRevision");
            Objects.requireNonNull(memberType, "memberType must not be null");
            memberCode = ReleaseModelRules.identity(memberCode, "memberCode",
                    memberType == McpMemberType.RESOURCE || memberType == McpMemberType.RESOURCE_TEMPLATE ? 2048 : 256);
            schemaDigest = ReleaseModelRules.digest(schemaDigest, "schemaDigest");
        }
        @Override public Kind kind() {
            return switch (memberType) {
                case TOOL -> Kind.MCP_TOOL;
                case RESOURCE -> Kind.MCP_RESOURCE;
                case RESOURCE_TEMPLATE -> Kind.MCP_RESOURCE_TEMPLATE;
                case PROMPT -> Kind.MCP_PROMPT;
            };
        }
    }

    record SigningReference(Kind kind, Long resourceId) implements BindingValue {
        public SigningReference {
            if (kind != Kind.SIGNING_ENTITY && kind != Kind.SIGNING_SIGNER && kind != Kind.SIGNING_SEAL)
                throw new IllegalArgumentException("kind does not use a signing reference");
            resourceId = ReleaseModelRules.positive(resourceId, "resourceId");
        }
    }

    record PermissionReference(Kind kind, NativeMetadataOwner owner, String code) implements BindingValue {
        public PermissionReference {
            if (kind != Kind.PERMISSION && kind != Kind.DATA_SCOPE)
                throw new IllegalArgumentException("kind does not use a permission reference");
            Objects.requireNonNull(owner, "owner must not be null");
            code = ReleaseModelRules.identity(code, "code");
        }
    }

    record BusinessReference(String namespace, String key, String schemaDigest) implements BindingValue {
        public BusinessReference {
            namespace = ReleaseModelRules.identity(namespace, "namespace");
            key = ReleaseModelRules.identity(key, "key");
            schemaDigest = ReleaseModelRules.digest(schemaDigest, "schemaDigest");
        }
        @Override public Kind kind() { return Kind.BUSINESS_REFERENCE; }
    }
}
