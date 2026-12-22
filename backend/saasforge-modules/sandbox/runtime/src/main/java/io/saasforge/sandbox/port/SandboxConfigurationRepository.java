package io.saasforge.sandbox.port;

import io.saasforge.metadata.MetadataScope;
import io.saasforge.security.PrincipalType;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

public interface SandboxConfigurationRepository {
    List<SandboxProviderRouteRow> pageProviderRouteHistory(MetadataScope scope, Long appId, String code, int offset, int limit);
    long countProviderRouteHistory(MetadataScope scope, Long appId, String code);
    Optional<SandboxProviderRouteRow> findProviderRouteHistory(MetadataScope scope, Long appId, String code, Long id);
    Optional<SandboxProviderRouteRow> latestProviderRouteHistory(MetadataScope scope, Long appId, String code);

    List<SandboxProfileRow> pageProfileHistory(MetadataScope scope, Long appId, String code, int offset, int limit);
    long countProfileHistory(MetadataScope scope, Long appId, String code);
    Optional<SandboxProfileRow> findProfileHistory(MetadataScope scope, Long appId, String code, Long id);
    Optional<SandboxProfileRow> latestProfileHistory(MetadataScope scope, Long appId, String code);

    List<SandboxTemplateRow> pageTemplateHistory(MetadataScope scope, Long appId, String code, int offset, int limit);
    long countTemplateHistory(MetadataScope scope, Long appId, String code);
    Optional<SandboxTemplateRow> findTemplateHistory(MetadataScope scope, Long appId, String code, Long id);
    Optional<SandboxTemplateRow> latestTemplateHistory(MetadataScope scope, Long appId, String code);


    List<SandboxTemplateRow> listTemplates(long appId);

    List<SandboxProfileRow> listProfiles(long appId);

    List<SandboxProviderRouteRow> listProviderRoutes(long appId);

    Optional<SandboxTemplateRow> findTemplate(MetadataScope scope, Long appId, String code, int version);

    Optional<SandboxTemplateRow> lockTemplate(MetadataScope scope, Long appId, String code, int version);

    Optional<SandboxProfileRow> findProfile(MetadataScope scope, Long appId, String code, int version);

    Optional<SandboxProviderRouteRow> findProviderRoute(MetadataScope scope, Long appId, String code, int version);

    SandboxTemplateRow upsertTemplate(SandboxTemplateDraft draft, Long expectedVersionNo);

    SandboxProfileRow upsertProfile(SandboxProfileDraft draft, Long expectedVersionNo);

    SandboxProviderRouteRow upsertProviderRoute(SandboxProviderRouteDraft draft, Long expectedVersionNo);

    record SandboxTemplateDraft(
            Long id,
            MetadataScope scope,
            Long appId,
            String code,
            int version,
            String digest,
            String templateSnapshot,
            boolean enabled,
            Instant now,
            PrincipalType actorType,
            Long actorId
    ) {
    }

    record SandboxProfileDraft(
            Long id,
            MetadataScope scope,
            Long appId,
            String code,
            int version,
            String digest,
            long ttlSeconds,
            boolean networkAllowed,
            boolean backgroundProcessAllowed,
            boolean enabled,
            Instant now,
            PrincipalType actorType,
            Long actorId
    ) {
    }

    record SandboxProviderRouteDraft(
            Long id,
            MetadataScope scope,
            Long appId,
            String code,
            int version,
            MetadataScope templateScope,
            Long templateAppId,
            String templateCode,
            int templateVersion,
            String templateDigest,
            String providerCode,
            String protocolVersion,
            String routeDigest,
            String routeSnapshot,
            boolean enabled,
            Instant now,
            PrincipalType actorType,
            Long actorId
    ) {
    }

    record SandboxTemplateRow(
            Long id,
            MetadataScope scope,
            Long appId,
            String code,
            int version,
            String digest,
            String templateSnapshot,
            boolean enabled,
            Instant publishedAt,
            Instant createdAt,
            Instant updatedAt,
            long versionNo,
            PrincipalType createdByType,
            Long createdById,
            PrincipalType updatedByType,
            Long updatedById
    ) {
    }

    record SandboxProfileRow(
            Long id,
            MetadataScope scope,
            Long appId,
            String code,
            int version,
            String digest,
            long ttlSeconds,
            boolean networkAllowed,
            boolean backgroundProcessAllowed,
            boolean enabled,
            Instant publishedAt,
            Instant createdAt,
            Instant updatedAt,
            long versionNo,
            PrincipalType createdByType,
            Long createdById,
            PrincipalType updatedByType,
            Long updatedById
    ) {
    }

    record SandboxProviderRouteRow(
            Long id,
            MetadataScope scope,
            Long appId,
            String code,
            int version,
            MetadataScope templateScope,
            Long templateAppId,
            String templateCode,
            int templateVersion,
            String templateDigest,
            String providerCode,
            String protocolVersion,
            String routeDigest,
            String routeSnapshot,
            boolean enabled,
            Instant publishedAt,
            Instant createdAt,
            Instant updatedAt,
            long versionNo,
            PrincipalType createdByType,
            Long createdById,
            PrincipalType updatedByType,
            Long updatedById
    ) {
    }
}
