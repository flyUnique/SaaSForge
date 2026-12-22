package io.saasforge.app.metadatarelease.adapter;

import tools.jackson.databind.annotation.JsonSerialize;
import tools.jackson.databind.ser.std.ToStringSerializer;
import io.saasforge.dataexchange.application.common.ExchangeResourceType;
import io.saasforge.dataexchange.application.release.ExchangeCandidateRef;
import io.saasforge.dataexchange.application.release.ExchangeInstallationApprovalService;
import io.saasforge.dataexchange.application.release.ExchangeInstallationReviewQueryService;
import io.saasforge.metadata.installation.NativeMetadataOwner;
import io.saasforge.metadatarelease.core.ReleasePreflightService;
import io.saasforge.metadatarelease.core.model.InstallationMaterial;
import io.saasforge.metadatarelease.core.model.PreparedArtifact;
import io.saasforge.metadatarelease.core.model.ReleaseAccess;
import io.saasforge.metadatarelease.port.InstallationMaterialRepository;
import io.saasforge.metadatarelease.port.ReleaseInstallationRepository;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.PrincipalType;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;

/** Restores native identities from the current immutable installation plan; owned services perform all review transitions. */
public class ExchangeInstallationReviewAdapter {
    private final ReleaseInstallationRepository installations;
    private final InstallationMaterialRepository materials;
    private final ExchangeInstallationReviewQueryService queries;
    private final ExchangeInstallationApprovalService approvals;

    public ExchangeInstallationReviewAdapter(ReleaseInstallationRepository installations, InstallationMaterialRepository materials,
            ExchangeInstallationReviewQueryService queries, ExchangeInstallationApprovalService approvals) {
        this.installations = Objects.requireNonNull(installations);
        this.materials = Objects.requireNonNull(materials);
        this.queries = Objects.requireNonNull(queries);
        this.approvals = Objects.requireNonNull(approvals);
    }

    @Transactional(readOnly = true)
    public Page list(ReleaseAccess access, Long installationId, int pageNo, int pageSize) {
        if (pageNo < 1 || pageSize < 1 || pageSize > 100) throw new IllegalArgumentException("EXCHANGE_INSTALLATION_REVIEW_PAGE_INVALID");
        var scope = scope(access, installationId);
        var visible = new ArrayList<CandidateView>();
        for (var material : materials.list(scope)) {
            var type = type(material);
            if (type == null || !access.securityContext().hasPermission(ExchangeInstallationReviewQueryService.readPermission(type))) continue;
            var prepared = materials.prepared(scope, material.id()).orElse(null);
            if (prepared == null || prepared.candidate() == null) continue;
            var ref = reference(access, scope, material, prepared);
            try { queries.inspect(access.securityContext(), ref).ifPresent(value -> visible.add(view(material, value))); }
            catch (IllegalArgumentException denied) { if (!ExchangeInstallationReviewQueryService.isAccessDenied(denied)) throw denied; }
        }
        visible.sort(Comparator.comparing(CandidateView::resourceType).thenComparing(CandidateView::resourceCode).thenComparing(CandidateView::versionId));
        long offset = (long) (pageNo - 1) * pageSize;
        var page = offset >= visible.size() ? List.<CandidateView>of() : List.copyOf(visible.subList((int) offset, (int) Math.min(offset + pageSize, visible.size())));
        return new Page(installationId, page, visible.size(), pageNo, pageSize);
    }

    public CandidateView submit(ReleaseAccess access, Long installationId, Long versionId, String subjectDigest) {
        var selected = selected(access, installationId, versionId);
        approvals.submitCandidate(access.securityContext(), selected.ref(), subjectDigest);
        return current(access, selected);
    }

    public CandidateView decide(ReleaseAccess access, Long installationId, Long versionId, String subjectDigest,
            ExchangeInstallationApprovalService.DecisionRequest decision) {
        var selected = selected(access, installationId, versionId);
        approvals.recordCandidateDecision(access.securityContext(), selected.ref(), subjectDigest, decision);
        return current(access, selected);
    }

    private CandidateView current(ReleaseAccess access, Selected selected) {
        return view(selected.material(), queries.inspect(access.securityContext(), selected.ref())
                .orElseThrow(() -> new IllegalStateException("EXCHANGE_INSTALLATION_CANDIDATE_CHANGED")));
    }

    private Selected selected(ReleaseAccess access, Long installationId, Long versionId) {
        if (versionId == null || versionId <= 0) throw unavailable();
        var scope = scope(access, installationId);
        var matches = new ArrayList<Selected>();
        for (var material : materials.list(scope)) {
            var type = type(material);
            if (type == null || !access.securityContext().hasPermission(ExchangeInstallationReviewQueryService.readPermission(type))) continue;
            var prepared = materials.prepared(scope, material.id()).orElse(null);
            if (prepared == null || prepared.candidate() == null || !versionId.equals(prepared.candidate().versionId())) continue;
            var ref = reference(access, scope, material, prepared);
            queries.inspect(access.securityContext(), ref).orElseThrow(ExchangeInstallationReviewAdapter::unavailable);
            matches.add(new Selected(material, ref));
        }
        if (matches.size() != 1) throw unavailable();
        return matches.getFirst();
    }

    private InstallationMaterialRepository.Scope scope(ReleaseAccess access, Long installationId) {
        var context = access.securityContext();
        if (installationId == null || installationId <= 0 || context.actor().actorType() != PrincipalType.SYS_USER
                || context.actor().actorId() == null || context.authMethod() != AuthenticationMethod.BEARER
                || !context.hasPermission(ReleasePreflightService.READ_PERMISSION)) throw new IllegalArgumentException("EXCHANGE_INSTALLATION_CONTEXT_DENIED");
        var installation = installations.findInstallation(access.appId(), installationId).orElseThrow(ExchangeInstallationReviewAdapter::unavailable);
        installation.requireScope(access);
        return new InstallationMaterialRepository.Scope(access.appId(), access.operationTenantId(), installationId, installation.planRevision());
    }

    private static ExchangeCandidateRef reference(ReleaseAccess access, InstallationMaterialRepository.Scope scope,
            InstallationMaterial material, PreparedArtifact prepared) {
        if (!scope.equals(InstallationMaterialRepository.Scope.of(material)) || !prepared.material().equals(material))
            throw new IllegalStateException("EXCHANGE_INSTALLATION_CANDIDATE_CHANGED");
        return ExchangeMetadataContributor.nativeReference(access, prepared.reference());
    }
    private static ExchangeResourceType type(InstallationMaterial material) {
        return switch (material.artifact().ref().key().resourceType()) {
            case "EXCHANGE_DATA_SOURCE" -> ExchangeResourceType.DATA_SOURCE;
            case "EXCHANGE_QUERY_VERSION" -> ExchangeResourceType.QUERY;
            case "EXCHANGE_TEMPLATE" -> ExchangeResourceType.TEMPLATE;
            default -> null;
        };
    }
    private static CandidateView view(InstallationMaterial material, ExchangeInstallationReviewQueryService.Inspection value) {
        var candidate = value.candidate();
        var audit = candidate.originAudit();
        var review = value.review();
        var decision = review == null ? null : review.decision();
        var fact = new ReviewView(review == null ? "NOT_SUBMITTED" : decision == null ? "PENDING" : decision.outcome().name(),
                review == null ? null : review.submittedBy(), review == null ? null : review.submittedAt(),
                decision == null ? null : decision.reviewedBy(), decision == null ? null : decision.reviewedAt(),
                decision == null ? null : decision.authority().name(), decision == null ? null : decision.reason());
        return new CandidateView(candidate.ref().versionId(), candidate.ref().resourceId(), material.artifact().ref().key().resourceType(),
                material.artifact().ref().key().resourceCode(), candidate.ref().owner(), candidate.subjectDigest(), candidate.contentDigest(), candidate.bindingDigest(),
                value.input().inputJson(), audit.createdBy(), audit.lastEditedBy(), audit.createdAt(), fact, value.validationState().name(), value.validationExpiresAt(),
                value.canSubmit(), value.canReview(), value.canOverride());
    }
    private static IllegalArgumentException unavailable() { return new IllegalArgumentException("EXCHANGE_INSTALLATION_CANDIDATE_UNAVAILABLE"); }
    private record Selected(InstallationMaterial material, ExchangeCandidateRef ref) { }

    public record Page(@JsonSerialize(using = ToStringSerializer.class) Long installationId, List<CandidateView> items,
            @JsonSerialize(using = ToStringSerializer.class) long total, int pageNo, int pageSize) { }
    public record CandidateView(@JsonSerialize(using = ToStringSerializer.class) Long versionId,
            @JsonSerialize(using = ToStringSerializer.class) Long resourceId, String resourceType, String resourceCode, NativeMetadataOwner owner,
            String subjectDigest, String contentDigest, String bindingDigest, String inputJson,
            @JsonSerialize(using = ToStringSerializer.class) Long createdBy, @JsonSerialize(using = ToStringSerializer.class) Long lastEditedBy,
            Instant createdAt, ReviewView review, String validationState, Instant validationExpiresAt, boolean canSubmit, boolean canReview, boolean canOverride) { }
    public record ReviewView(String state, @JsonSerialize(using = ToStringSerializer.class) Long submittedBy, Instant submittedAt,
            @JsonSerialize(using = ToStringSerializer.class) Long reviewedBy, Instant reviewedAt, String authority, String reason) { }
}
