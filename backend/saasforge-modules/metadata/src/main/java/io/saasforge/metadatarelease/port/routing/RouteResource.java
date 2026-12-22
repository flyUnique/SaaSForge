package io.saasforge.metadatarelease.port.routing;

import io.saasforge.metadatarelease.core.routing.RouteModels.Action;
import io.saasforge.metadatarelease.core.routing.RouteModels.Descriptor;
import io.saasforge.metadatarelease.core.routing.RouteModels.ExactVersion;
import io.saasforge.metadatachange.core.MetadataIdentity;
import io.saasforge.metadatarelease.core.routing.RouteModels.VersionReference;
import io.saasforge.metadatarelease.core.routing.RouteModels.Purpose;
import io.saasforge.security.SecurityContext;
import java.util.Map;

/** Native authority for an explicitly registered routing resource.
 * Implementations check current resource/app/tenant permission, immutable content, revocation,
 * exact dependency compatibility and dependency authorization on EVERY exactVersion call.
 * No drafts or mutable version aliases may be returned. Version references must remain retained.
 */
public interface RouteResource {
    Descriptor descriptor();
    void requireAccess(SecurityContext context, MetadataIdentity identity, Action action);
    /** Resource-owned audience and policy authorization; the core only validates generic condition syntax. */
    void validatePolicy(SecurityContext context, MetadataIdentity identity, io.saasforge.metadatarelease.core.routing.RouteModels.Policy policy, Map<String, java.util.List<String>> trustedAudienceSnapshots);
    void requireExecute(SecurityContext context, MetadataIdentity identity);
    /** An independent permission/capability check, even for previously persisted fixed bindings. */
    void requireFixed(SecurityContext context, MetadataIdentity identity);
    /** Resolves the authoritative native current alias. Absence is explicit, never max(history). */
    java.util.Optional<VersionReference> currentVersion(SecurityContext context, MetadataIdentity identity);
    ExactVersion exactVersion(SecurityContext context, MetadataIdentity identity, VersionReference reference, Purpose purpose);
    /** Only server-resolved attributes. NUMBER values are BigDecimal, INSTANT values are Instant,
     * STRING_SET values are Set<String>. No HTTP/request attribute map is accepted by the service. */
    /** Current eligible audience, frozen into a policy by the core; unsupported dimensions are explicit. */
    java.util.Optional<java.util.List<String>> trustedAudience(SecurityContext context, MetadataIdentity identity, String dimension);
    Map<String, Object> trustedDimensions(SecurityContext context, MetadataIdentity identity);
}
