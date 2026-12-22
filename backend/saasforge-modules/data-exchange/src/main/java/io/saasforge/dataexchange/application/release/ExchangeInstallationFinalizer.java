package io.saasforge.dataexchange.application.release;

import io.saasforge.metadata.MetadataScope;

import io.saasforge.dataexchange.domain.common.CodeVersionExecution;
import com.fasterxml.jackson.annotation.JsonIgnore;
import io.saasforge.dataexchange.domain.common.ExchangeArchiveReason;
import io.saasforge.dataexchange.domain.common.ExchangeVersionSupersession;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import tools.jackson.databind.annotation.JsonSerialize;
import tools.jackson.databind.ser.std.ToStringSerializer;
import io.saasforge.dataexchange.application.common.ExchangePermissionCodes;
import io.saasforge.dataexchange.application.port.ExchangeDataSourceRepository;
import io.saasforge.dataexchange.application.port.ExchangeInstallationCandidateRepository;
import io.saasforge.dataexchange.application.port.ExchangeQueryRepository;
import io.saasforge.dataexchange.application.port.ExchangeTemplateRepository;
import io.saasforge.dataexchange.application.port.QueryVersionBinding;
import io.saasforge.dataexchange.application.port.QueryVersionBindingRepository;
import io.saasforge.dataexchange.domain.common.ExchangeContentDigest;
import io.saasforge.dataexchange.domain.common.ExchangeVersionStatus;
import io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort;
import io.saasforge.security.SecurityContext;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Objects;

/** Pure database publication of the independently reviewed version. Target I/O belongs to preparation. */
public class ExchangeInstallationFinalizer {
    private final ExchangeInstallationCandidateRepository candidates;
    private final ExchangeInstallationValidationService validation;
    private final ExchangeDataSourceRepository sources;
    private final ExchangeQueryRepository queries;
    private final ExchangeTemplateRepository templates;
    private final QueryVersionBindingRepository bindings;
    private final MetadataOwnerAuthorizationPort access;
    private final Clock clock;

    public ExchangeInstallationFinalizer(ExchangeInstallationCandidateRepository candidates, ExchangeInstallationValidationService validation,
            ExchangeDataSourceRepository sources, ExchangeQueryRepository queries, ExchangeTemplateRepository templates,
            QueryVersionBindingRepository bindings, MetadataOwnerAuthorizationPort access, Clock clock) {
        this.candidates = Objects.requireNonNull(candidates);
        this.validation = Objects.requireNonNull(validation);
        this.sources = Objects.requireNonNull(sources);
        this.queries = Objects.requireNonNull(queries);
        this.templates = Objects.requireNonNull(templates);
        this.bindings = Objects.requireNonNull(bindings);
        this.access = Objects.requireNonNull(access);
        this.clock = Objects.requireNonNull(clock);
    }

    @Transactional(readOnly = true)
    public Head inspect(SecurityContext original, ExchangeCandidateRef ref) {
        authorize(original, ref);
        return candidates.findHead(ref).orElseThrow(ExchangeInstallationFinalizer::changed);
    }

    @Transactional
    public Publication finalizeApprovedCandidate(SecurityContext original, ExchangeCandidateRef ref, String expectedSubject,
            Head expectedHead, Disposition disposition, boolean replace) {
        authorize(original, ref);
        ExchangeInstallationChecks.authorize(access, original, ref, switch (ref.type()) {
            case DATA_SOURCE -> ExchangePermissionCodes.DATA_SOURCE_APPROVE;
            case QUERY -> ExchangePermissionCodes.QUERY_APPROVE;
            case TEMPLATE -> ExchangePermissionCodes.TEMPLATE_APPROVE;
        });
        Objects.requireNonNull(expectedHead, "expectedHead");
        Objects.requireNonNull(disposition, "disposition");
        var initial = candidates.find(ref).orElseThrow(ExchangeInstallationFinalizer::changed);
        if (!initial.subjectDigest().equals(expectedSubject)) throw changed();
        var existing = candidates.findPublication(ref);
        if (existing.isPresent()) {
            validation.lockTargetsForFinalization(original, initial);
            var fact = existing.get();
            if (!fact.subjectDigest().equals(expectedSubject) || !fact.before().equals(expectedHead)
                    || fact.disposition() != disposition || !candidates.lockHead(ref).filter(fact.after()::equals).isPresent()
                    || initial.status() != ExchangeVersionStatus.PUBLISHED) throw changed();
            return fact;
        }
        validation.lockTargetsForFinalization(original, initial);
        var candidate = ExchangeInstallationChecks.selected(candidates.lock(ref), expectedSubject);
        ExchangeInstallationChecks.requireValidation(candidates, candidate);
        var before = candidates.lockHead(ref).orElseThrow(ExchangeInstallationFinalizer::changed);
        if (!before.equals(expectedHead)) throw changed();
        if (before.codeOwned()) throw new IllegalStateException("EXCHANGE_INSTALLATION_CODE_OWNERSHIP_CONFLICT");
        if (disposition == Disposition.CURRENT && before.currentPublishedVersionId() != null && !replace)
            throw new IllegalStateException("EXCHANGE_INSTALLATION_REPLACEMENT_REQUIRED");
        var review = candidates.findReview(ref).orElseThrow(() -> new IllegalStateException("EXCHANGE_CANDIDATE_APPROVAL_REQUIRED"));
        review.requireSubject(ref, candidate.contentDigest(), candidate.bindingDigest(), candidate.originAudit());
        var reviewedAudit = review.publishedAudit();
        var now = clock.instant().truncatedTo(ChronoUnit.MICROS);
        boolean published = switch (ref.type()) {
            case DATA_SOURCE -> {
                var version = (ref.owner().scope().equals(MetadataScope.APP) ? sources.findAppSharedVersion(original.appId(), ref.versionId())
                        : sources.findVersionForManagement(original.appId(), ref.owner().tenantId(), ref.versionId())).orElseThrow(ExchangeInstallationFinalizer::changed);
                yield candidates.publish(ref, version.publishReviewed(reviewedAudit));
            }
            case QUERY -> {
                var version = (ref.owner().scope().equals(MetadataScope.APP) ? queries.findAppSharedVersion(original.appId(), ref.versionId())
                        : queries.findVersionForManagement(original.appId(), ref.owner().tenantId(), ref.versionId())).orElseThrow(ExchangeInstallationFinalizer::changed);
                var target = candidate.bindings().dataSource();
                bindings.insert(original.appId(), new QueryVersionBinding(ref.versionId(), target.versionId(), target.configurationRevisionId(),
                        candidate.bindingDigest(), original.actor().actorId(), now));
                yield candidates.publish(ref, version.publishReviewed(reviewedAudit));
            }
            case TEMPLATE -> {
                var version = (ref.owner().scope().equals(MetadataScope.APP) ? templates.findAppSharedVersion(original.appId(), ref.versionId())
                        : templates.findVersionForManagement(original.appId(), ref.owner().tenantId(), ref.versionId())).orElseThrow(ExchangeInstallationFinalizer::changed);
                yield candidates.publish(ref, version.publishReviewed(reviewedAudit));
            }
        };
        if (!published) throw changed();
        if (disposition == Disposition.CURRENT) {
            archivePrevious(original, ref, before, now);
            if (!candidates.advanceHead(ref, before, ref.versionId(), candidate.bindings().enabledIntent(), now)) throw changed();
        }
        var after = candidates.findHead(ref).orElseThrow(ExchangeInstallationFinalizer::changed);
        var fact = new Publication(ref, expectedSubject, disposition, before, after, original.actor().actorId(), now);
        candidates.recordPublication(fact);
        return fact;
    }

    /** Real external checks precede a short owned proof transaction; the caller never supplies a historical pointer. */
    public ExchangeRestorationPlan prepareRestoration(SecurityContext original, ExchangeCandidateRef ref,
            String expectedSubject, Head expectedCurrent, io.saasforge.metadata.installation.NativeExecutionFence fence) {
        if (TransactionSynchronizationManager.isActualTransactionActive())
            throw new IllegalStateException("EXCHANGE_INSTALLATION_VALIDATION_IN_TRANSACTION");
        authorizeRestoration(original, ref);
        var publication = requirePublication(ref, expectedSubject);
        if (!publication.after().equals(expectedCurrent)
                || !candidates.findHead(ref).filter(expectedCurrent::equals).isPresent()) throw changed();
        requireQualifiedPrevious(original, publication, false);
        return validation.prepareRestorationProof(original, publication, expectedCurrent, fence);
    }

    public void revalidateRestoration(SecurityContext original, ExchangeRestorationPlan plan, io.saasforge.metadata.installation.NativeExecutionFence fence) {
        if (TransactionSynchronizationManager.isActualTransactionActive())
            throw new IllegalStateException("EXCHANGE_INSTALLATION_VALIDATION_IN_TRANSACTION");
        authorizeRestoration(original, plan.ref());
        var publication = requirePublication(plan.ref(), plan.subjectDigest());
        if (!publication.after().equals(plan.expectedCurrent()) || publication.disposition() != plan.disposition()
                || !candidates.findHead(plan.ref()).filter(plan.expectedCurrent()::equals).isPresent()
                || !candidates.findRestorationValidation(plan.ref(), plan.digest()).filter(plan::equals).isPresent()
                || !plan.expiresAt().isAfter(candidates.validationTime()))
            throw new IllegalStateException("EXCHANGE_INSTALLATION_RESTORATION_VALIDATION_REQUIRED");
        requireQualifiedPrevious(original, publication, false);
        validation.revalidateRestorationSelection(original, plan, fence);
    }

    @Transactional
    public ExchangeRestoration restorePublication(SecurityContext original, ExchangeRestorationPlan plan) {
        Objects.requireNonNull(plan);
        var ref = plan.ref();
        authorizeRestoration(original, ref);
        var publication = requirePublication(ref, plan.subjectDigest());
        if (publication.disposition() != plan.disposition() || !publication.after().equals(plan.expectedCurrent())
                || !plan.restoreTarget().equals(plan.disposition() == Disposition.CURRENT ? publication.before() : plan.expectedCurrent())) throw changed();
        var existing = candidates.findRestoration(ref);
        if (existing.isPresent()) {
            var fact = existing.orElseThrow();
            if (!fact.plan().equals(plan)) throw changed();
            if (fact.restoredSelection() != null)
                validation.lockPublishedSelection(original, fact.restoredSelection(), consumerTenant(original, ref), fact.after().enabled());
            if (!candidates.lockHead(ref).filter(fact.after()::equals).isPresent()
                    || candidates.lock(ref).orElseThrow(ExchangeInstallationFinalizer::changed).status() != ExchangeVersionStatus.ARCHIVED) throw changed();
            return fact;
        }
        if (!candidates.findRestorationValidation(ref, plan.digest()).filter(plan::equals).isPresent()
                || !plan.expiresAt().isAfter(candidates.validationTime()))
            throw new IllegalStateException("EXCHANGE_INSTALLATION_RESTORATION_VALIDATION_REQUIRED");
        if (plan.previous() != null)
            validation.lockPublishedSelection(original, plan.previous(), consumerTenant(original, ref), plan.restoreTarget().enabled());
        if (!candidates.lockHead(ref).filter(plan.expectedCurrent()::equals).isPresent()) throw changed();
        requireQualifiedPrevious(original, publication, true);
        var now = candidates.validationTime();
        withdrawVersion(original, ref, now);
        if (plan.disposition() == Disposition.CURRENT
                && !candidates.advanceHead(ref, plan.expectedCurrent(), plan.restoreTarget().currentPublishedVersionId(), plan.restoreTarget().enabled(), now)) throw changed();
        var after = candidates.findHead(ref).orElseThrow(ExchangeInstallationFinalizer::changed);
        var fact = new ExchangeRestoration(plan, after, plan.previous() == null ? null : validation.refreshPublishedSelection(plan.previous()),
                original.actor().actorId(), now);
        candidates.recordRestoration(fact);
        return fact;
    }

    private Publication requirePublication(ExchangeCandidateRef ref, String expectedSubject) {
        var candidate = candidates.find(ref).orElseThrow(ExchangeInstallationFinalizer::changed);
        var fact = candidates.findPublication(ref).orElseThrow(ExchangeInstallationFinalizer::changed);
        if (!candidate.subjectDigest().equals(expectedSubject) || !fact.subjectDigest().equals(expectedSubject)
                || fact.before().codeOwned() || fact.after().codeOwned()) throw changed();
        return fact;
    }

    private void requireQualifiedPrevious(SecurityContext original, Publication publication, boolean restore) {
        var ref = publication.ref();
        var previous = publication.before().currentPublishedVersionId();
        if (publication.disposition() != Disposition.CURRENT || previous == null) return;
        if (previous.equals(ref.versionId())) throw changed();
        boolean restored = true;
        switch (ref.type()) {
            case DATA_SOURCE -> {
                var old = (ref.owner().scope().equals(MetadataScope.APP) ? sources.findAppSharedVersion(original.appId(), previous)
                        : sources.findVersionForManagement(original.appId(), ref.owner().tenantId(), previous)).orElseThrow(ExchangeInstallationFinalizer::changed);
                if (!old.dataSourceId().equals(ref.resourceId())) throw changed();
                if (old.status() != ExchangeVersionStatus.PUBLISHED) {
                    var qualified = old.restoreSuperseded();
                    if (restore) restored = sources.restoreSuperseded(original.appId(), qualified);
                }
            }
            case QUERY -> {
                var old = (ref.owner().scope().equals(MetadataScope.APP) ? queries.findAppSharedVersion(original.appId(), previous)
                        : queries.findVersionForManagement(original.appId(), ref.owner().tenantId(), previous)).orElseThrow(ExchangeInstallationFinalizer::changed);
                if (!old.queryId().equals(ref.resourceId())) throw changed();
                if (old.status() != ExchangeVersionStatus.PUBLISHED) {
                    var qualified = old.restoreSuperseded();
                    if (restore) restored = queries.restoreSuperseded(original.appId(), qualified);
                }
            }
            case TEMPLATE -> {
                var old = (ref.owner().scope().equals(MetadataScope.APP) ? templates.findAppSharedVersion(original.appId(), previous)
                        : templates.findVersionForManagement(original.appId(), ref.owner().tenantId(), previous)).orElseThrow(ExchangeInstallationFinalizer::changed);
                if (!old.templateId().equals(ref.resourceId())) throw changed();
                if (old.status() != ExchangeVersionStatus.PUBLISHED) {
                    var qualification = new ExchangeVersionSupersession(ref.resourceId(), previous,
                            ref.versionId(), publication.publishedAt());
                    var qualified = old.restoreSuperseded(qualification);
                    if (restore) restored = templates.restoreSuperseded(original.appId(), qualified, qualification);
                }
            }
        }
        if (!restored) throw changed();
    }

    private void withdrawVersion(SecurityContext original, ExchangeCandidateRef ref, Instant now) {
        boolean withdrawn = switch (ref.type()) {
            case DATA_SOURCE -> {
                var version = (ref.owner().scope().equals(MetadataScope.APP) ? sources.findAppSharedVersion(original.appId(), ref.versionId())
                        : sources.findVersionForManagement(original.appId(), ref.owner().tenantId(), ref.versionId())).orElseThrow(ExchangeInstallationFinalizer::changed);
                yield version.status() == ExchangeVersionStatus.ARCHIVED || sources.transitionVersion(original.appId(),
                        version.archive(ExchangeArchiveReason.RETIRED, CodeVersionExecution.administrative(original.actor().actorId(), original.traceId()), now),
                        ExchangeVersionStatus.PUBLISHED, version.contentDigest());
            }
            case QUERY -> {
                var version = (ref.owner().scope().equals(MetadataScope.APP) ? queries.findAppSharedVersion(original.appId(), ref.versionId())
                        : queries.findVersionForManagement(original.appId(), ref.owner().tenantId(), ref.versionId())).orElseThrow(ExchangeInstallationFinalizer::changed);
                yield version.status() == ExchangeVersionStatus.ARCHIVED || queries.transitionVersion(original.appId(),
                        version.archive(ExchangeArchiveReason.RETIRED, CodeVersionExecution.administrative(original.actor().actorId(), original.traceId()), now),
                        ExchangeVersionStatus.PUBLISHED, version.contentDigest());
            }
            case TEMPLATE -> {
                var version = (ref.owner().scope().equals(MetadataScope.APP) ? templates.findAppSharedVersion(original.appId(), ref.versionId())
                        : templates.findVersionForManagement(original.appId(), ref.owner().tenantId(), ref.versionId())).orElseThrow(ExchangeInstallationFinalizer::changed);
                yield version.status() == ExchangeVersionStatus.ARCHIVED || templates.transitionVersion(original.appId(),
                        version.archive(CodeVersionExecution.administrative(original.actor().actorId(), original.traceId()), now), ExchangeVersionStatus.PUBLISHED, version.contentDigest());
            }
        };
        if (!withdrawn) throw changed();
    }

    private void authorizeRestoration(SecurityContext original, ExchangeCandidateRef ref) {
        authorize(original, ref);
        ExchangeInstallationChecks.authorize(access, original, ref, switch (ref.type()) {
            case DATA_SOURCE -> ExchangePermissionCodes.DATA_SOURCE_APPROVE;
            case QUERY -> ExchangePermissionCodes.QUERY_APPROVE;
            case TEMPLATE -> ExchangePermissionCodes.TEMPLATE_APPROVE;
        });
    }

    private static Long consumerTenant(SecurityContext original, ExchangeCandidateRef ref) {
        return ref.owner().tenantId() == null ? original.tenantId() : ref.owner().tenantId();
    }

    private void archivePrevious(SecurityContext original, ExchangeCandidateRef ref, Head before, Instant now) {
        if (before.currentPublishedVersionId() == null) return;
        boolean changed = switch (ref.type()) {
            case DATA_SOURCE -> {
                var current = (ref.owner().scope().equals(MetadataScope.APP) ? sources.findAppSharedVersion(original.appId(), before.currentPublishedVersionId())
                        : sources.findVersionForManagement(original.appId(), ref.owner().tenantId(), before.currentPublishedVersionId())).orElseThrow(ExchangeInstallationFinalizer::changed);
                yield sources.transitionVersion(original.appId(), current.archive(CodeVersionExecution.administrative(original.actor().actorId(), original.traceId()), now), ExchangeVersionStatus.PUBLISHED, current.contentDigest());
            }
            case QUERY -> {
                var current = (ref.owner().scope().equals(MetadataScope.APP) ? queries.findAppSharedVersion(original.appId(), before.currentPublishedVersionId())
                        : queries.findVersionForManagement(original.appId(), ref.owner().tenantId(), before.currentPublishedVersionId())).orElseThrow(ExchangeInstallationFinalizer::changed);
                yield queries.transitionVersion(original.appId(), current.archive(CodeVersionExecution.administrative(original.actor().actorId(), original.traceId()), now), ExchangeVersionStatus.PUBLISHED, current.contentDigest());
            }
            case TEMPLATE -> {
                var current = (ref.owner().scope().equals(MetadataScope.APP) ? templates.findAppSharedVersion(original.appId(), before.currentPublishedVersionId())
                        : templates.findVersionForManagement(original.appId(), ref.owner().tenantId(), before.currentPublishedVersionId())).orElseThrow(ExchangeInstallationFinalizer::changed);
                yield templates.transitionVersion(original.appId(), current.archive(CodeVersionExecution.administrative(original.actor().actorId(), original.traceId()), now), ExchangeVersionStatus.PUBLISHED, current.contentDigest());
            }
        };
        if (!changed) throw changed();
    }

    private void authorize(SecurityContext original, ExchangeCandidateRef ref) {
        ExchangeInstallationChecks.authorize(access, original, ref, switch (ref.type()) {
            case DATA_SOURCE -> ExchangePermissionCodes.DATA_SOURCE_UPDATE;
            case QUERY -> ExchangePermissionCodes.QUERY_UPDATE;
            case TEMPLATE -> ExchangePermissionCodes.TEMPLATE_UPDATE;
        });
    }
    private static IllegalStateException changed() { return new IllegalStateException("EXCHANGE_INSTALLATION_PUBLICATION_STATE_CHANGED"); }

    public enum Disposition { CURRENT, PINNED }
    public record Head(@JsonSerialize(using = ToStringSerializer.class) Long currentPublishedVersionId, boolean enabled,
                       String parentDigest, String openVersionsDigest, boolean codeOwned) {
        public Head {
            if (currentPublishedVersionId != null) ExchangeCandidateRef.positive(currentPublishedVersionId, "currentPublishedVersionId");
            ExchangeContentDigest.requireLowercaseSha256(parentDigest, "parentDigest");
            ExchangeContentDigest.requireLowercaseSha256(openVersionsDigest, "openVersionsDigest");
        }
    }
    public record Publication(ExchangeCandidateRef ref, String subjectDigest, Disposition disposition, Head before, Head after,
            @JsonSerialize(using = ToStringSerializer.class) Long publishedBy, Instant publishedAt) {
        public Publication {
            Objects.requireNonNull(ref); ExchangeContentDigest.requireLowercaseSha256(subjectDigest, "subjectDigest");
            Objects.requireNonNull(disposition); Objects.requireNonNull(before); Objects.requireNonNull(after);
            ExchangeCandidateRef.positive(publishedBy, "publishedBy"); Objects.requireNonNull(publishedAt);
            if (disposition == Disposition.PINNED && !before.equals(after)
                    || disposition == Disposition.CURRENT && !ref.versionId().equals(after.currentPublishedVersionId()))
                throw new IllegalArgumentException("EXCHANGE_INSTALLATION_PUBLICATION_HEAD_INVALID");
        }
        @JsonIgnore
        public Long versionId() { return ref.versionId(); }
    }
}
