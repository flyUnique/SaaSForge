package io.saasforge.dataexchange.adapter.persistence.mybatis;

import io.saasforge.dataexchange.application.release.ExchangePreparationInput;
import io.saasforge.dataexchange.application.release.ExchangeReuseSelection;
import io.saasforge.dataexchange.application.release.ExchangeRestoration;
import io.saasforge.dataexchange.application.release.ExchangeRestorationPlan;
import io.saasforge.dataexchange.application.release.ExchangeWorkbookReservation;
import io.saasforge.metadata.installation.NativeInstallationReference;
import io.saasforge.metadata.installation.NativeMetadataOwner;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.SerializationFeature;
import io.saasforge.dataexchange.application.common.ExchangeResourceType;
import io.saasforge.dataexchange.application.port.ExchangeInstallationCandidateRepository;
import io.saasforge.dataexchange.application.release.ExchangeCandidateRef;
import io.saasforge.dataexchange.application.release.ExchangeCandidateBindings;
import io.saasforge.dataexchange.application.release.ExchangeCandidateReview;
import io.saasforge.dataexchange.application.release.ExchangeInstallationValidationService.Validation;
import io.saasforge.common.id.MybatisPlusIdGenerator;
import io.saasforge.dataexchange.application.release.ExchangeInstallationFinalizer.Head;
import io.saasforge.dataexchange.application.release.ExchangeInstallationFinalizer.Publication;
import io.saasforge.dataexchange.domain.common.ExchangeJsonCanonicalizer;
import io.saasforge.dataexchange.domain.common.ExchangeContentDigest;
import io.saasforge.dataexchange.domain.common.ExchangeVersionStatus;
import io.saasforge.dataexchange.domain.common.VersionAudit;
import io.saasforge.dataexchange.domain.datasource.ExchangeDataSourceVersion;
import io.saasforge.dataexchange.domain.query.ExchangeQueryVersion;
import io.saasforge.dataexchange.domain.template.ExchangeTemplateVersion;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.Instant;
import java.util.Objects;
import java.util.Optional;

/** One adapter for the three native installation lifecycles; author write contracts remain separate. */
public final class MybatisExchangeInstallationCandidateRepository implements ExchangeInstallationCandidateRepository {
    private final ExchangeInstallationCandidateMapper candidates;
    private final DataSourceVersionMapper sources;
    private final QueryVersionMapper queries;
    private final TemplateVersionMapper templates;
    private final ObjectMapper json = new tools.jackson.databind.json.JsonMapper().rebuild().findAndAddModules().disable(tools.jackson.databind.cfg.DateTimeFeature.WRITE_DATES_AS_TIMESTAMPS).build();

    public MybatisExchangeInstallationCandidateRepository(ExchangeInstallationCandidateMapper candidates, DataSourceVersionMapper sources,
                                                         QueryVersionMapper queries, TemplateVersionMapper templates) {
        this.candidates = Objects.requireNonNull(candidates);
        this.sources = Objects.requireNonNull(sources);
        this.queries = Objects.requireNonNull(queries);
        this.templates = Objects.requireNonNull(templates);
    }

    @Override
    public Optional<ExchangeReuseSelection> findReuse(NativeMetadataOwner owner, ExchangeResourceType type,
            NativeInstallationReference installation, Long operationTenantId, String stepKey) {
        String key = ExchangePreparationInput.key(owner, type, installation, operationTenantId, stepKey);
        return read(candidates.selectReuse(owner.appId(), key), ExchangeReuseSelection.class).map(fact -> {
            var ref = fact.ref();
            if (!ref.owner().equals(owner) || ref.type() != type || !ref.preparation().equals(installation)
                    || !ref.operationTenantId().equals(operationTenantId) || !ref.stepKey().equals(stepKey))
                throw new IllegalStateException("EXCHANGE_INSTALLATION_REUSE_SUBJECT_INVALID");
            return fact;
        });
    }

    @Override
    public Optional<ExchangeReuseSelection> findReuse(ExchangeCandidateRef ref) {
        return findReuse(ref.owner(), ref.type(), ref.preparation(), ref.operationTenantId(), ref.stepKey()).map(fact -> {
            if (!fact.ref().equals(ref)) throw new IllegalStateException("EXCHANGE_INSTALLATION_REUSE_SUBJECT_INVALID");
            return fact;
        });
    }

    @Override
    public Optional<ExchangeReuseSelection> findReuseByVersion(NativeMetadataOwner owner, ExchangeResourceType type,
            NativeInstallationReference installation, Long operationTenantId, Long versionId) {
        return read(candidates.selectReuseByVersion(owner, type, installation, operationTenantId, versionId), ExchangeReuseSelection.class).map(fact -> {
            var ref = fact.ref();
            if (!ref.owner().equals(owner) || ref.type() != type || !ref.preparation().installationId().equals(installation.installationId())
                    || ref.preparation().planRevision() != installation.planRevision() || !ref.operationTenantId().equals(operationTenantId)
                    || !ref.versionId().equals(versionId)) throw new IllegalStateException("EXCHANGE_INSTALLATION_REUSE_SUBJECT_INVALID");
            return fact;
        });
    }

    @Override
    public void recordReuse(ExchangeReuseSelection fact) {
        requireTransaction();
        if (!lockHead(fact.ref()).filter(fact.head()::equals).isPresent())
            throw new IllegalStateException("EXCHANGE_INSTALLATION_REUSE_TARGET_CHANGED");
        requireInserted(candidates.insertReuse(MybatisPlusIdGenerator.nextId(), fact, write(fact)));
    }

    @Override
    public Optional<Candidate> findByVersion(NativeMetadataOwner owner,
            ExchangeResourceType type, Long versionId) {
        return read(candidates.selectVersionRef(owner, type, versionId), ExchangeCandidateRef.class).flatMap(ref -> {
            if (!ref.owner().equals(owner) || ref.type() != type || !ref.versionId().equals(versionId))
                throw new IllegalStateException("EXCHANGE_INSTALLATION_CANDIDATE_CHANGED");
            return find(ref);
        });
    }

    @Override
    public boolean lockOwnedResource(NativeMetadataOwner owner,
            ExchangeResourceType type, Long resourceId) {
        requireTransaction();
        return candidates.lockOwnedResource(owner, type, resourceId) != null;
    }

    @Override
    public void recordRestorationValidation(ExchangeRestorationPlan plan) {
        requireTransaction();
        requireInserted(candidates.insertRestorationValidation(MybatisPlusIdGenerator.nextId(), plan, plan.digest(), write(plan)));
    }

    @Override
    public Optional<ExchangeRestorationPlan> findRestorationValidation(ExchangeCandidateRef ref, String digest) {
        return read(candidates.selectRestorationValidation(write(ref), digest), ExchangeRestorationPlan.class)
                .map(plan -> {
                    if (!plan.ref().equals(ref) || !plan.digest().equals(digest)) throw new IllegalStateException("EXCHANGE_RESTORATION_PLAN_INVALID");
                    return plan;
                });
    }

    @Override
    public Optional<ExchangeRestoration> findRestoration(ExchangeCandidateRef ref) {
        return read(candidates.selectRestoration(write(ref)), ExchangeRestoration.class)
                .map(fact -> {
                    if (!fact.plan().ref().equals(ref)) throw new IllegalStateException("EXCHANGE_RESTORATION_FACT_INVALID");
                    return fact;
                });
    }

    @Override
    public void recordRestoration(ExchangeRestoration fact) {
        requireTransaction();
        requireInserted(candidates.insertRestoration(MybatisPlusIdGenerator.nextId(), fact, fact.plan().digest(), write(fact)));
    }

    private String write(Object value) {
        try { return json.writeValueAsString(value); }
        catch (JacksonException failure) { throw new IllegalStateException("EXCHANGE_INSTALLATION_SNAPSHOT_INVALID", failure); }
    }

    private <T> Optional<T> read(String snapshot, Class<T> type) {
        if (snapshot == null) return Optional.empty();
        try { return Optional.of(json.readValue(snapshot, type)); }
        catch (JacksonException failure) { throw new IllegalStateException("EXCHANGE_INSTALLATION_SNAPSHOT_INVALID", failure); }
    }

    @Override
    public void reserveWorkbook(ExchangeWorkbookReservation reservation) {
        requireTransaction();
        if (candidates.lockParent(reservation.ref()) == null) throw new IllegalStateException("EXCHANGE_INSTALLATION_FILE_RESERVATION_OWNER_INVALID");
        try { requireInserted(candidates.reserveWorkbook(reservation, json.writeValueAsString(reservation))); }
        catch (JacksonException failure) { throw new IllegalStateException("EXCHANGE_INSTALLATION_FILE_RESERVATION_INVALID", failure); }
    }

    @Override
    public Optional<ExchangeWorkbookReservation> findWorkbookReservation(
            Long appId, Long fileTenantId, Long versionId) {
        var value = candidates.selectWorkbookReservation(appId, fileTenantId, versionId);
        if (value == null) return Optional.empty();
        try {
            var reservation = json.readValue(value, ExchangeWorkbookReservation.class);
            if (!reservation.ref().owner().appId().equals(appId) || !reservation.fileTenantId().equals(fileTenantId)
                    || !reservation.ref().versionId().equals(versionId)) throw new IllegalStateException("EXCHANGE_INSTALLATION_FILE_RESERVATION_INVALID");
            return Optional.of(reservation);
        } catch (JacksonException failure) { throw new IllegalStateException("EXCHANGE_INSTALLATION_FILE_RESERVATION_INVALID", failure); }
    }

    @Override
    public Optional<ExchangePreparationInput> findPreparation(
            NativeMetadataOwner owner, ExchangeResourceType type,
            NativeInstallationReference preparation, Long operationTenantId, String stepKey) {
        String key = ExchangePreparationInput.key(owner, type, preparation, operationTenantId, stepKey);
        var row = candidates.selectPreparation(owner.appId(), key);
        if (row == null) return Optional.empty();
        try {
            var ref = json.readValue(row.refJson(), ExchangeCandidateRef.class);
            if (!ref.owner().equals(owner) || ref.type() != type || !ref.preparation().equals(preparation)
                    || !ref.operationTenantId().equals(operationTenantId) || !ref.stepKey().equals(stepKey))
                throw new IllegalStateException("EXCHANGE_INSTALLATION_INPUT_SUBJECT_INVALID");
            return Optional.of(new ExchangePreparationInput(ref, row.inputJson(), row.inputDigest()));
        } catch (JacksonException failure) {
            throw new IllegalStateException("EXCHANGE_INSTALLATION_INPUT_SUBJECT_INVALID", failure);
        }
    }

    @Override
    public void recordPreparation(ExchangePreparationInput input) {
        requireTransaction();
        if (lock(input.ref()).orElseThrow(() -> new IllegalStateException("EXCHANGE_INSTALLATION_CANDIDATE_CHANGED")).status()
                != ExchangeVersionStatus.SEALED) throw new IllegalStateException("EXCHANGE_INSTALLATION_CANDIDATE_CHANGED");
        requireInserted(candidates.insertPreparation(input));
    }

    @Override
    public void seal(ExchangeCandidateRef ref, ExchangeDataSourceVersion version, ExchangeCandidateBindings bindings, Long actorId, Instant now) {
        requireSeal(ref, ExchangeResourceType.DATA_SOURCE, version.dataSourceId(), version.versionId(), version.status(), version.audit(), bindings, actorId, now);
        if (!ref.equals(bindings.ref()) || !version.contentDigest().equals(bindings.dataSource().contentDigest())
                || !version.dataSourceId().equals(bindings.dataSource().resourceId()) || !version.versionId().equals(bindings.dataSource().versionId()))
            throw new IllegalArgumentException("EXCHANGE_INSTALLATION_BINDING_SUBJECT_INVALID");
        requireInserted(sources.insert(new DataSourceEntityConverter().toEntity(version)));
        requireInserted(candidates.insertSeal(ref, version.contentDigest(), bindings.digest(), bindingSnapshot(ref, bindings), actorId, now));
    }

    @Override
    public void seal(ExchangeCandidateRef ref, ExchangeQueryVersion version, ExchangeCandidateBindings bindings, Long actorId, Instant now) {
        requireSeal(ref, ExchangeResourceType.QUERY, version.queryId(), version.versionId(), version.status(), version.audit(), bindings, actorId, now);
        if (!ref.equals(bindings.ref()) || !version.dataSourceVersionDigest().equals(bindings.dataSource().contentDigest())
                || !version.dataSourceId().equals(bindings.dataSource().resourceId()) || !version.dataSourceVersionId().equals(bindings.dataSource().versionId()))
            throw new IllegalArgumentException("EXCHANGE_INSTALLATION_BINDING_SUBJECT_INVALID");
        requireInserted(queries.insert(new QueryEntityConverter().toEntity(version)));
        requireInserted(candidates.insertSeal(ref, version.contentDigest(), bindings.digest(), bindingSnapshot(ref, bindings), actorId, now));
    }

    @Override
    public void seal(ExchangeCandidateRef ref, ExchangeTemplateVersion version, ExchangeCandidateBindings bindings, Long actorId, Instant now) {
        requireSeal(ref, ExchangeResourceType.TEMPLATE, version.templateId(), version.versionId(), version.status(), version.audit(), bindings, actorId, now);
        if (!ref.equals(bindings.ref()) || !Objects.equals(version.queryVersionId(), bindings.query() == null ? null : bindings.query().versionId())
                || !Objects.equals(version.templateFileCode(), bindings.workbook() == null ? null : bindings.workbook().fileCode())
                || !Objects.equals(version.importHandlerCode(), bindings.handler() == null ? null : bindings.handler().code()))
            throw new IllegalArgumentException("EXCHANGE_INSTALLATION_BINDING_SUBJECT_INVALID");
        requireInserted(templates.insert(new TemplateEntityConverter().toEntity(version)));
        requireInserted(candidates.insertSeal(ref, version.contentDigest(), bindings.digest(), bindingSnapshot(ref, bindings), actorId, now));
    }

    private void requireSeal(ExchangeCandidateRef ref, ExchangeResourceType type, Long resourceId, Long versionId,
                             ExchangeVersionStatus status, VersionAudit audit, ExchangeCandidateBindings bindings, Long actorId, Instant now) {
        requireTransaction();
        Objects.requireNonNull(ref);
        if (!ref.equals(Objects.requireNonNull(bindings).ref())) throw new IllegalArgumentException("EXCHANGE_INSTALLATION_BINDING_SUBJECT_INVALID");
        ExchangeRepositoryArguments.requirePositive(actorId, "actorId");
        Objects.requireNonNull(now, "now");
        if (ref.type() != type || !ref.resourceId().equals(resourceId) || !ref.versionId().equals(versionId)
                || status != ExchangeVersionStatus.SEALED || !audit.createdBy().equals(actorId) || now.isBefore(audit.createdAt())) {
            throw new IllegalArgumentException("EXCHANGE_INSTALLATION_SEAL_SUBJECT_INVALID");
        }
        if (candidates.lockParent(ref) == null) throw new IllegalArgumentException("EXCHANGE_INSTALLATION_SEAL_OWNER_UNAVAILABLE");
    }

    @Override
    public Optional<Candidate> find(ExchangeCandidateRef ref) {
        return projection(ref, candidates.selectCandidate(Objects.requireNonNull(ref)));
    }

    @Override
    public Optional<Candidate> lock(ExchangeCandidateRef ref) {
        requireTransaction();
        return projection(ref, candidates.lockCandidate(Objects.requireNonNull(ref)));
    }

    private Optional<Candidate> projection(ExchangeCandidateRef ref, ExchangeInstallationCandidateMapper.CandidateRow row) {
        return Optional.ofNullable(row).map(value -> new Candidate(ref, value.contentDigest(), readBindings(ref, value.bindingSnapshot(), value.bindingDigest()),
                new VersionAudit(value.createdBy(), value.lastEditedBy(), null, null, value.createdAt(), null, null),
                ExchangeVersionStatus.valueOf(value.status())));
    }

    private String bindingSnapshot(ExchangeCandidateRef ref, ExchangeCandidateBindings bindings) {
        if (!ref.equals(bindings.ref())) throw new IllegalArgumentException("EXCHANGE_INSTALLATION_BINDING_SUBJECT_INVALID");
        try { return json.writeValueAsString(bindings); }
        catch (JacksonException failure) { throw new IllegalStateException("EXCHANGE_INSTALLATION_BINDING_SNAPSHOT_INVALID", failure); }
    }

    private ExchangeCandidateBindings readBindings(ExchangeCandidateRef ref, String snapshot, String digest) {
        if (snapshot == null) throw new IllegalStateException("EXCHANGE_INSTALLATION_TARGET_BINDINGS_REQUIRED");
        try {
            var binding = json.readValue(snapshot, ExchangeCandidateBindings.class);
            if (!ref.equals(binding.ref()) || !digest.equals(binding.digest()))
                throw new IllegalStateException("EXCHANGE_INSTALLATION_BINDING_SUBJECT_INVALID");
            return binding;
        } catch (JacksonException failure) {
            throw new IllegalStateException("EXCHANGE_INSTALLATION_BINDING_SNAPSHOT_INVALID", failure);
        }
    }

    @Override
    public Optional<ExchangeCandidateReview> findReview(ExchangeCandidateRef ref) {
        var snapshot = candidates.selectReview(Objects.requireNonNull(ref));
        if (snapshot == null) return Optional.empty();
        try {
            var review = json.readValue(snapshot, ExchangeCandidateReview.class);
            if (!review.ref().equals(ref)) throw new IllegalStateException("EXCHANGE_INSTALLATION_REVIEW_SUBJECT_INVALID");
            return Optional.of(review);
        } catch (JacksonException failure) {
            throw new IllegalStateException("EXCHANGE_INSTALLATION_REVIEW_SNAPSHOT_INVALID", failure);
        }
    }

    @Override
    public Optional<Head> findHead(ExchangeCandidateRef ref) {
        return Optional.ofNullable(candidates.selectHead(Objects.requireNonNull(ref))).map(row -> new Head(row.currentPublishedVersionId(),
                row.enabled(), ExchangeContentDigest.sha256(ExchangeJsonCanonicalizer.canonicalObject(row.parentSnapshot(), "parent")),
                ExchangeContentDigest.sha256(row.openSnapshot()), row.codeOwned()));
    }

    @Override
    public Optional<Head> lockHead(ExchangeCandidateRef ref) {
        requireTransaction();
        if (candidates.lockParent(Objects.requireNonNull(ref)) == null) return Optional.empty();
        return findHead(ref);
    }

    @Override
    public boolean advanceHead(ExchangeCandidateRef ref, Head expected, Long versionId, boolean enabled, Instant now) {
        requireTransaction();
        if (!lockHead(ref).filter(expected::equals).isPresent()) return false;
        return candidates.advanceHead(ref, expected, versionId, enabled, now) == 1;
    }

    @Override
    public boolean publish(ExchangeCandidateRef ref, ExchangeDataSourceVersion version) {
        requirePublication(ref, ExchangeResourceType.DATA_SOURCE, version.dataSourceId(), version.versionId(), version.contentDigest(), version.audit());
        return sources.transitionVersion(ref.owner().appId(), new DataSourceEntityConverter().toEntity(version), "SEALED", version.contentDigest()) == 1;
    }

    @Override
    public boolean publish(ExchangeCandidateRef ref, ExchangeQueryVersion version) {
        requirePublication(ref, ExchangeResourceType.QUERY, version.queryId(), version.versionId(), version.contentDigest(), version.audit());
        return queries.transitionVersion(ref.owner().appId(), new QueryEntityConverter().toEntity(version), "SEALED", version.contentDigest()) == 1;
    }

    @Override
    public boolean publish(ExchangeCandidateRef ref, ExchangeTemplateVersion version) {
        requirePublication(ref, ExchangeResourceType.TEMPLATE, version.templateId(), version.versionId(), version.contentDigest(), version.audit());
        return templates.transitionVersion(ref.owner().appId(), new TemplateEntityConverter().toEntity(version), "SEALED", version.contentDigest()) == 1;
    }

    private void requirePublication(ExchangeCandidateRef ref, ExchangeResourceType type, Long resourceId, Long versionId,
                                    String contentDigest, VersionAudit audit) {
        requireTransaction();
        if (ref.type() != type || !ref.resourceId().equals(resourceId) || !ref.versionId().equals(versionId))
            throw new IllegalArgumentException("EXCHANGE_INSTALLATION_PUBLICATION_SUBJECT_INVALID");
        var stored = lock(ref).orElseThrow(() -> new IllegalStateException("EXCHANGE_INSTALLATION_CANDIDATE_CHANGED"));
        var review = findReview(ref).orElseThrow(() -> new IllegalStateException("EXCHANGE_CANDIDATE_APPROVAL_REQUIRED"));
        review.requireSubject(ref, contentDigest, stored.bindingDigest(), stored.originAudit());
        if (stored.status() != ExchangeVersionStatus.SEALED || !audit.equals(review.publishedAudit()))
            throw new IllegalStateException("EXCHANGE_INSTALLATION_PUBLICATION_REVIEW_INVALID");
    }

    @Override
    public Optional<Publication> findPublication(ExchangeCandidateRef ref) {
        var snapshot = candidates.selectPublication(Objects.requireNonNull(ref));
        if (snapshot == null) return Optional.empty();
        try {
            var fact = json.readValue(snapshot, Publication.class);
            if (!ref.equals(fact.ref())) throw new IllegalStateException("EXCHANGE_INSTALLATION_PUBLICATION_SUBJECT_INVALID");
            return Optional.of(fact);
        } catch (JacksonException failure) {
            throw new IllegalStateException("EXCHANGE_INSTALLATION_PUBLICATION_SNAPSHOT_INVALID", failure);
        }
    }

    @Override
    public void recordPublication(Publication fact) {
        requireTransaction();
        try {
            requireInserted(candidates.insertPublication(MybatisPlusIdGenerator.nextId(), fact, json.writeValueAsString(fact)));
        } catch (JacksonException failure) {
            throw new IllegalStateException("EXCHANGE_INSTALLATION_PUBLICATION_SNAPSHOT_INVALID", failure);
        }
    }

    @Override
    public Optional<Validation> findValidation(ExchangeCandidateRef ref) {
        var snapshot = candidates.selectValidation(Objects.requireNonNull(ref));
        if (snapshot == null) return Optional.empty();
        try {
            var proof = json.readValue(snapshot, Validation.class);
            if (!ref.equals(proof.ref())) throw new IllegalStateException("EXCHANGE_INSTALLATION_VALIDATION_SUBJECT_INVALID");
            return Optional.of(proof);
        } catch (JacksonException failure) {
            throw new IllegalStateException("EXCHANGE_INSTALLATION_VALIDATION_SNAPSHOT_INVALID", failure);
        }
    }

    @Override
    public Instant validationTime() {
        return Objects.requireNonNull(candidates.validationTime(), "EXCHANGE_INSTALLATION_DATABASE_TIME_REQUIRED");
    }

    @Override
    public void recordValidation(Validation proof) {
        requireTransaction();
        Objects.requireNonNull(proof);
        var candidate = lock(proof.ref()).orElseThrow(() -> new IllegalStateException("EXCHANGE_INSTALLATION_CANDIDATE_CHANGED"));
        if (candidate.status() != ExchangeVersionStatus.SEALED || !candidate.subjectDigest().equals(proof.subjectDigest()))
            throw new IllegalStateException("EXCHANGE_INSTALLATION_CANDIDATE_CHANGED");
        try {
            requireInserted(candidates.insertValidation(MybatisPlusIdGenerator.nextId(), proof, candidate.contentDigest(),
                    candidate.bindingDigest(), json.writeValueAsString(proof)));
        } catch (JacksonException failure) {
            throw new IllegalStateException("EXCHANGE_INSTALLATION_VALIDATION_SNAPSHOT_INVALID", failure);
        }
    }

    @Override
    public void submit(ExchangeCandidateReview review) {
        requireTransaction();
        if (Objects.requireNonNull(review).decision() != null) throw new IllegalArgumentException("EXCHANGE_INSTALLATION_REVIEW_ALREADY_DECIDED");
        requireInserted(candidates.insertReview(review, snapshot(review)));
    }

    @Override
    public boolean decide(ExchangeCandidateReview review) {
        requireTransaction();
        if (Objects.requireNonNull(review).decision() == null) throw new IllegalArgumentException("EXCHANGE_INSTALLATION_REVIEW_DECISION_REQUIRED");
        return candidates.decide(review, snapshot(review)) == 1;
    }

    private String snapshot(ExchangeCandidateReview review) {
        try { return json.writeValueAsString(review); }
        catch (JacksonException failure) { throw new IllegalStateException("EXCHANGE_INSTALLATION_REVIEW_SNAPSHOT_INVALID", failure); }
    }

    private static void requireInserted(int count) {
        if (count != 1) throw new IllegalStateException("EXCHANGE_INSTALLATION_CANDIDATE_WRITE_CONFLICT");
    }

    private static void requireTransaction() {
        if (!TransactionSynchronizationManager.isActualTransactionActive()) throw new IllegalStateException("EXCHANGE_INSTALLATION_CANDIDATE_TRANSACTION_REQUIRED");
    }
}
