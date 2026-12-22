package io.saasforge.sandbox.adapter.persistence.mybatis.metadata;

import io.saasforge.cache.adapter.metadata.MetadataBodyField;
import io.saasforge.cache.adapter.metadata.NativeMetadataContentDefinition;
import io.saasforge.metadatachange.core.MetadataContentReference;
import io.saasforge.metadatachange.core.MetadataIdentity;
import io.saasforge.metadata.MetadataScope;
import java.util.List;

public final class SandboxNativeMetadataDefinitions {
    private SandboxNativeMetadataDefinitions() { }
    public static final NativeMetadataContentDefinition<SandboxTemplateEntity> TEMPLATE = NativeMetadataContentDefinition.create(
            "SANDBOX_TEMPLATE", "沙箱模板正文", List.of(
                new MetadataBodyField<>("template_snapshot", r -> r.getTemplateSnapshot(), (r, v) -> r.setTemplateSnapshot(v))), r -> {
                if (r.getId() == null || r.getVersionNo() == null || r.getDigest() == null) return null;
                var scope = MetadataScope.valueOf(r.getMetadataScope());
                return new MetadataContentReference(new MetadataIdentity(scope, r.getAppId(), "SANDBOX_TEMPLATE", r.getCode()),
                        r.getId(), r.getVersionNo().toString(), 1, r.getDigest().substring(7), null);
            });
    public static final NativeMetadataContentDefinition<SandboxProfileEntity> PROFILE = NativeMetadataContentDefinition.create(
            "SANDBOX_PROFILE", "沙箱配置正文", List.of(
                new MetadataBodyField<>("ttl_seconds", r -> r.getTtlSeconds() == null ? null : r.getTtlSeconds().toString(), (r, v) -> r.setTtlSeconds(v == null ? null : Long.valueOf(v))),
                new MetadataBodyField<>("network_allowed", r -> r.getNetworkAllowed() == null ? null : r.getNetworkAllowed().toString(), (r, v) -> r.setNetworkAllowed(v == null ? null : Boolean.valueOf(v))),
                new MetadataBodyField<>("background_process_allowed", r -> r.getBackgroundProcessAllowed() == null ? null : r.getBackgroundProcessAllowed().toString(), (r, v) -> r.setBackgroundProcessAllowed(v == null ? null : Boolean.valueOf(v)))), r -> {
                if (r.getId() == null || r.getVersionNo() == null || r.getDigest() == null) return null;
                var scope = MetadataScope.valueOf(r.getMetadataScope());
                return new MetadataContentReference(new MetadataIdentity(scope, r.getAppId(), "SANDBOX_PROFILE", r.getCode()),
                        r.getId(), r.getVersionNo().toString(), 1, r.getDigest().substring(7), null);
            });
    public static final NativeMetadataContentDefinition<SandboxProviderRouteEntity> PROVIDER_ROUTE = NativeMetadataContentDefinition.create(
            "SANDBOX_PROVIDER_ROUTE", "沙箱提供方路由正文", List.of(
                new MetadataBodyField<>("template_scope", r -> r.getTemplateScope(), (r, v) -> r.setTemplateScope(v)),
                new MetadataBodyField<>("template_app_id", r -> r.getTemplateAppId() == null ? null : r.getTemplateAppId().toString(), (r, v) -> r.setTemplateAppId(v == null ? null : Long.valueOf(v))),
                new MetadataBodyField<>("template_code", r -> r.getTemplateCode(), (r, v) -> r.setTemplateCode(v)),
                new MetadataBodyField<>("template_version", r -> r.getTemplateVersion() == null ? null : r.getTemplateVersion().toString(), (r, v) -> r.setTemplateVersion(v == null ? null : Integer.valueOf(v))),
                new MetadataBodyField<>("template_digest", r -> r.getTemplateDigest(), (r, v) -> r.setTemplateDigest(v)),
                new MetadataBodyField<>("provider_code", r -> r.getProviderCode(), (r, v) -> r.setProviderCode(v)),
                new MetadataBodyField<>("protocol_version", r -> r.getProtocolVersion(), (r, v) -> r.setProtocolVersion(v)),
                new MetadataBodyField<>("route_snapshot", r -> r.getRouteSnapshot(), (r, v) -> r.setRouteSnapshot(v))), r -> {
                if (r.getId() == null || r.getVersionNo() == null || r.getRouteDigest() == null) return null;
                var scope = MetadataScope.valueOf(r.getMetadataScope());
                return new MetadataContentReference(new MetadataIdentity(scope, r.getAppId(), "SANDBOX_PROVIDER_ROUTE", r.getCode()),
                        r.getId(), r.getVersionNo().toString(), 1, r.getRouteDigest().substring(7), null);
            });
}
