package io.saasforge.reporting.testsupport;

import io.saasforge.metadata.MetadataScope;

import io.saasforge.metadata.installation.NativeMetadataOwner;
import io.saasforge.metadata.installation.NativeMetadataRevision;
import io.saasforge.metadatachange.core.MetadataIdentity;
import io.saasforge.metadatarelease.core.model.ArtifactKey;
import io.saasforge.metadatarelease.core.model.ArtifactRef;
import io.saasforge.metadatarelease.core.model.MetadataTypeDescriptor;
import io.saasforge.metadatarelease.core.model.NativeCandidateRef;
import io.saasforge.metadatarelease.core.model.PreparedArtifact;
import io.saasforge.metadatarelease.core.routing.RouteModels;
import io.saasforge.metadatarelease.core.routing.RouteService;
import io.saasforge.security.SecurityContext;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;

/** Unit-test seam for the generic route authority; actual policy/authorization uses integration tests. */
public final class ReportRouteTestFixture {

    private static final Instant NOW = Instant.parse("2026-08-21T12:00:00Z");
    private static final String DIGEST = "a".repeat(64);

    private ReportRouteTestFixture() {
    }

    public static RouteService routes(Long currentVersionId) {
        RouteService routes = mock(RouteService.class);
        lenient().when(routes.resolve(any(), any(), any(), any())).thenAnswer(call -> {
            RouteModels.VersionReference fixed = call.getArgument(3);
            return decision(call.getArgument(1), fixed == null
                    ? RouteModels.VersionReference.nativeVersion(currentVersionId.toString()) : fixed, DIGEST, null);
        });
        lenient().when(routes.bind(any(), any(), any(), any(), any(), any())).thenAnswer(call -> {
            RouteModels.VersionReference fixed = call.getArgument(3);
            return binding(call.getArgument(0), call.getArgument(1), 900L,
                    fixed == null ? RouteModels.VersionReference.nativeVersion(currentVersionId.toString()) : fixed,
                    DIGEST, null, call.getArgument(4), call.getArgument(5));
        });
        lenient().when(routes.binding(any(), anyLong())).thenAnswer(call -> {
            SecurityContext context = call.getArgument(0);
            return binding(context, io.saasforge.reporting.application.execution.ReportExecutionApplicationService.identity(context, "sales"),
                    call.getArgument(1), RouteModels.VersionReference.nativeVersion(currentVersionId.toString()),
                    DIGEST, null, "unit-request", "b".repeat(64));
        });
        return routes;
    }

    public static RouteModels.Decision decision(MetadataIdentity identity, RouteModels.VersionReference reference,
                                                String digest, Long revision) {
        return new RouteModels.Decision(identity, new RouteModels.ExactVersion(reference, "1", digest,
                List.of(), Map.of(), Map.of()), revision, RouteModels.Mode.FIXED, null, "UNIT", null);
    }

    public static RouteModels.Binding binding(SecurityContext context, MetadataIdentity identity, Long bindingId,
                                              RouteModels.VersionReference reference, String digest, Long revision,
                                              String key, String fingerprint) {
        String actualFingerprint = io.saasforge.metadatarelease.core.routing.RouteRequestFingerprint.of(
                identity, context.appId(), context.tenantId(), context.actor().actorType().name(), context.actor().actorId(),
                "unit", RouteModels.Mode.FIXED, reference, fingerprint);
        return new RouteModels.Binding(bindingId, context.appId(), context.tenantId(), "unit", key, actualFingerprint,
                context.actor().actorType().name(), context.actor().actorId(),
                decision(identity, reference, digest, revision), NOW);
    }

    public static RouteModels.VersionReference prepared(Long appId, Long versionId, Long installationId) {
        return prepared(appId, versionId, installationId, 100L, "sales");
    }

    public static RouteModels.VersionReference prepared(Long appId, Long versionId, Long installationId,
                                                       Long resourceId, String resourceCode) {
        var owner = new NativeMetadataOwner(MetadataScope.APP, appId, null);
        var source = new ArtifactRef(new ArtifactKey("REPORT_VERSION", "APP", "platform", null, resourceCode),
                "test-source", "source-version", DIGEST);
        var candidate = new NativeCandidateRef(7101L, installationId, 1L, source, owner, DIGEST,
                resourceId, versionId, new NativeMetadataRevision.Counter(0L), DIGEST);
        var preparation = new PreparedArtifact.Reference(7101L, installationId, 1L, source, owner, DIGEST,
                MetadataTypeDescriptor.PreparationMode.NATIVE_CANDIDATE, candidate);
        return new RouteModels.VersionReference(RouteModels.Origin.PREPARED, versionId.toString(), preparation);
    }

    public static io.saasforge.reporting.application.quota.ReportRuntimeQuotaPolicy quotaPolicy(
            io.saasforge.reporting.application.port.ReportExecutionRepository executions,
            io.saasforge.reporting.config.ReportingProperties properties, java.time.Clock clock) {
        var probe = mock(io.saasforge.reporting.application.quota.ReportRuntimeQuotaProbe.class);
        lenient().when(probe.countActiveExecutions(any(), any())).thenAnswer(call ->
                executions.countActive(call.getArgument(0), call.getArgument(1)));
        lenient().when(probe.countExecutionSubmissionsSince(any(), any(), any())).thenAnswer(call ->
                executions.countSubmittedSince(call.getArgument(0), call.getArgument(1), call.getArgument(2)));
        return new io.saasforge.reporting.application.quota.ReportRuntimeQuotaPolicy(properties, probe, clock);
    }
}
