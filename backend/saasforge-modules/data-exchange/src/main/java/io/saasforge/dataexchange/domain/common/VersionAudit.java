package io.saasforge.dataexchange.domain.common;

import java.time.Instant;
import java.util.Objects;

public record VersionAudit(
        Long createdBy,
        Long lastEditedBy,
        Long submittedBy,
        Long approvedBy,
        Instant createdAt,
        Instant submittedAt,
        Instant decidedAt,
        CodeVersionAudit codeAudit
) {

    /** Human author/review audit; a CODE configuration may also be governed by this explicit workflow. */
    public VersionAudit(Long createdBy, Long lastEditedBy, Long submittedBy, Long approvedBy,
                        Instant createdAt, Instant submittedAt, Instant decidedAt) {
        this(createdBy, lastEditedBy, submittedBy, approvedBy, createdAt, submittedAt, decidedAt, null);
    }

    public VersionAudit {
        if (codeAudit == null) {
            requirePositive(createdBy, "createdBy");
            requirePositive(lastEditedBy, "lastEditedBy");
        } else if (!Objects.equals(createdBy, codeAudit.registration().execution().actorId())
                || !Objects.equals(lastEditedBy, createdBy)
                || !Objects.equals(createdAt, codeAudit.registration().occurredAt())
                || submittedBy != null || approvedBy != null || submittedAt != null || decidedAt != null) {
            throw new IllegalArgumentException("CODE facts must not invent author submission or independent review");
        }
        Objects.requireNonNull(createdAt, "createdAt");
        requireOptionalPositive(submittedBy, "submittedBy");
        requireOptionalPositive(approvedBy, "approvedBy");
        if ((submittedBy == null) != (submittedAt == null)) {
            throw new IllegalArgumentException("submittedBy and submittedAt must be present together");
        }
        if (decidedAt != null && submittedAt == null) {
            throw new IllegalArgumentException("a decision requires a submitted version");
        }
        if (approvedBy != null && decidedAt == null) {
            throw new IllegalArgumentException("approvedBy requires decidedAt");
        }
        if (submittedAt != null && submittedAt.isBefore(createdAt)) {
            throw new IllegalArgumentException("submittedAt cannot precede createdAt");
        }
        if (decidedAt != null && decidedAt.isBefore(submittedAt)) {
            throw new IllegalArgumentException("decidedAt cannot precede submittedAt");
        }
    }

    public static VersionAudit created(Long creatorId, Instant createdAt) {
        return new VersionAudit(
                creatorId,
                creatorId,
                null,
                null,
                createdAt,
                null,
                null
        );
    }

    public static VersionAudit publishedCode(CodeVersionExecution execution, Instant publishedAt) {
        var facts = CodeVersionAudit.published(execution, publishedAt);
        return new VersionAudit(execution.actorId(), execution.actorId(), null, null,
                publishedAt, null, null, facts);
    }

    public void requireSource(ExchangeConfigSource source) {
        if (codeAudit != null && source != ExchangeConfigSource.CODE)
            throw new IllegalArgumentException("CODE execution facts require CODE source");
    }

    public Instant publishedAt() {
        return codeAudit == null ? decidedAt : codeAudit.publication().occurredAt();
    }

    public VersionAudit retireCode(CodeVersionExecution execution, Instant retiredAt) {
        if (codeAudit == null) throw new IllegalStateException("version is not registered CODE metadata");
        return new VersionAudit(createdBy, lastEditedBy, null, null, createdAt, null, null,
                codeAudit.retire(execution, retiredAt));
    }

    public void requireStatus(ExchangeVersionStatus status) {
        Objects.requireNonNull(status, "status");
        if (codeAudit != null) {
            if (status != ExchangeVersionStatus.PUBLISHED && status != ExchangeVersionStatus.ARCHIVED
                    || (status == ExchangeVersionStatus.ARCHIVED) != (codeAudit.retirement() != null)) {
                throw new IllegalArgumentException("CODE facts do not match version status");
            }
            return;
        }
        switch (status) {
            case DRAFT, SEALED -> requireState(false, false, false);
            case PENDING_REVIEW -> requireState(true, false, false);
            case PUBLISHED -> requireState(true, true, true);
            case REJECTED -> requireState(true, false, true);
            case ARCHIVED -> {
                if (submittedBy == null || decidedAt == null) {
                    throw new IllegalArgumentException("archived version requires a completed decision");
                }
            }
        }
    }

    private void requireState(boolean submitted, boolean approved, boolean decided) {
        if ((submittedBy != null) != submitted || (approvedBy != null) != approved
                || (decidedAt != null) != decided) {
            throw new IllegalArgumentException("audit does not match version status");
        }
    }

    public VersionAudit edit(Long editorId) {
        requireHumanAudit();
        requirePositive(editorId, "editorId");
        if (submittedAt != null) {
            throw new IllegalStateException("submitted version audit is immutable");
        }
        return new VersionAudit(
                createdBy,
                editorId,
                null,
                null,
                createdAt,
                null,
                null
        );
    }

    /** Consumes an owned installation decision while retaining every original author fact. */
    public VersionAudit adoptPublishedReview(VersionAudit reviewed) {
        requireStatus(ExchangeVersionStatus.SEALED);
        Objects.requireNonNull(reviewed, "reviewed").requireStatus(ExchangeVersionStatus.PUBLISHED);
        if (!createdBy.equals(reviewed.createdBy()) || !lastEditedBy.equals(reviewed.lastEditedBy())
                || !createdAt.equals(reviewed.createdAt()))
            throw new IllegalStateException("EXCHANGE_INSTALLATION_REVIEW_ORIGIN_CHANGED");
        return reviewed;
    }

    public VersionAudit submit(Long submitterId, Instant submittedAt) {
        requireHumanAudit();
        requirePositive(submitterId, "submitterId");
        Objects.requireNonNull(submittedAt, "submittedAt");
        if (this.submittedAt != null) {
            throw new IllegalStateException("version has already been submitted");
        }
        return new VersionAudit(
                createdBy,
                lastEditedBy,
                submitterId,
                null,
                createdAt,
                submittedAt,
                null
        );
    }

    public VersionAudit approve(Long approverId, Instant decidedAt) {
        return approve(approverId, decidedAt, false);
    }

    public VersionAudit approveByPrivilegedReviewer(Long approverId, Instant decidedAt) {
        return approve(approverId, decidedAt, true);
    }

    private VersionAudit approve(
            Long approverId,
            Instant decidedAt,
            boolean allowParticipatingReviewer
    ) {
        requireHumanAudit();
        if (allowParticipatingReviewer) {
            requirePositive(approverId, "approverId");
        } else {
            requireDifferentReviewer(approverId);
        }
        Objects.requireNonNull(decidedAt, "decidedAt");
        if (submittedAt == null || this.decidedAt != null) {
            throw new IllegalStateException("only an undecided submitted version can be approved");
        }
        return new VersionAudit(
                createdBy,
                lastEditedBy,
                submittedBy,
                approverId,
                createdAt,
                submittedAt,
                decidedAt
        );
    }

    public VersionAudit reject(Long reviewerId, Instant decidedAt) {
        requireDifferentReviewer(reviewerId);
        Objects.requireNonNull(decidedAt, "decidedAt");
        if (submittedAt == null || this.decidedAt != null) {
            throw new IllegalStateException("only an undecided submitted version can be rejected");
        }
        return new VersionAudit(
                createdBy,
                lastEditedBy,
                submittedBy,
                null,
                createdAt,
                submittedAt,
                decidedAt
        );
    }

    public void requireDifferentReviewer(Long reviewerId) {
        requireHumanAudit();
        requirePositive(reviewerId, "reviewerId");
        if (isParticipatingIdentity(reviewerId, createdBy, lastEditedBy, submittedBy)) {
            throw new IllegalStateException("creator, last editor, or submitter cannot decide the version");
        }
    }

    private static boolean isParticipatingIdentity(
            Long reviewerId,
            Long createdBy,
            Long lastEditedBy,
            Long submittedBy
    ) {
        return reviewerId.equals(createdBy)
                || reviewerId.equals(lastEditedBy)
                || reviewerId.equals(submittedBy);
    }

    private void requireHumanAudit() {
        if (codeAudit != null) throw new IllegalStateException("registered CODE metadata does not use author review");
    }

    private static void requirePositive(Long value, String name) {
        Objects.requireNonNull(value, name);
        if (value <= 0) {
            throw new IllegalArgumentException(name + " must be positive");
        }
    }

    private static void requireOptionalPositive(Long value, String name) {
        if (value != null && value <= 0) {
            throw new IllegalArgumentException(name + " must be positive");
        }
    }
}
