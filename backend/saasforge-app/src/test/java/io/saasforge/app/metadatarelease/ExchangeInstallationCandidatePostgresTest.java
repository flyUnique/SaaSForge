package io.saasforge.app.metadatarelease;

import io.saasforge.metadata.MetadataScope;

import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import io.saasforge.dataexchange.application.common.ExchangeResourceType;
import io.saasforge.dataexchange.application.port.ExchangeInstallationCandidateRepository;
import io.saasforge.dataexchange.application.port.ExchangeTemplateRepository;
import io.saasforge.dataexchange.application.release.ExchangeCandidateRef;
import io.saasforge.dataexchange.application.release.ExchangeCandidateBindings;
import io.saasforge.dataexchange.application.release.ExchangeInstallationApprovalService;
import io.saasforge.dataexchange.application.release.ExchangeCandidateReview;
import io.saasforge.dataexchange.domain.common.ExchangeConfigSource;
import io.saasforge.dataexchange.domain.common.ExchangeVersionStatus;
import io.saasforge.dataexchange.domain.datasource.CredentialMode;
import io.saasforge.dataexchange.domain.datasource.ExchangeDataSource;
import io.saasforge.dataexchange.domain.datasource.ExchangeDataSourceVersion;
import io.saasforge.dataexchange.domain.datasource.TenantIsolationMode;
import io.saasforge.dataexchange.domain.query.ExchangeQuery;
import io.saasforge.dataexchange.domain.query.ExchangeQueryVersion;
import io.saasforge.dataexchange.domain.query.QueryDataScope;
import io.saasforge.dataexchange.domain.template.ExchangeDirection;
import io.saasforge.dataexchange.domain.template.ExchangeProcessingMode;
import io.saasforge.dataexchange.domain.template.ExchangeTemplate;
import io.saasforge.dataexchange.domain.template.ExchangeTemplateVersion;
import io.saasforge.metadata.installation.NativeMetadataOwner;
import io.saasforge.metadata.installation.NativeInstallationReference;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;

import javax.sql.DataSource;
import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;

import java.time.temporal.ChronoUnit;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Genuine native rows, immutable installation seals and review facts; never an author draft or runtime publication. */
@Import(ExchangeInstallationCandidatePostgresTest.DatabaseTimeConfiguration.class)
class ExchangeInstallationCandidatePostgresTest extends MetadataApplicationPostgresFixture {
    @Autowired Clock clock;

    // Candidate validation is guarded by PostgreSQL time. Fixture-created seals and
    // service-created revisions must share that authority, even when Docker's clock drifts.
    @TestConfiguration(proxyBeanMethods = false)
    static class DatabaseTimeConfiguration {
        @Bean
        Clock candidateFixtureClock(DataSource dataSource) {
            return new DatabaseClock(new JdbcTemplate(dataSource), ZoneOffset.UTC);
        }
    }

    private static final class DatabaseClock extends Clock {
        private final JdbcTemplate jdbc;
        private final ZoneId zone;

        private DatabaseClock(JdbcTemplate jdbc, ZoneId zone) {
            this.jdbc = jdbc;
            this.zone = zone;
        }

        @Override
        public ZoneId getZone() {
            return zone;
        }

        @Override
        public Clock withZone(ZoneId requestedZone) {
            return new DatabaseClock(jdbc, requestedZone);
        }

        @Override
        public Instant instant() {
            return jdbc.queryForObject("select clock_timestamp()", OffsetDateTime.class).toInstant();
        }
    }

    private static final io.saasforge.metadata.installation.NativeExecutionFence TEST_EXECUTION_FENCE = org.mockito.Mockito.mock(io.saasforge.metadata.installation.NativeExecutionFence.class, org.mockito.Mockito.CALLS_REAL_METHODS);
    @Autowired ExchangeInstallationCandidateRepository candidates;
    @Autowired io.saasforge.dataexchange.application.release.ExchangeInstallationReuseService reuseSelections;
    @Autowired io.saasforge.dataexchange.application.release.ExchangeInstallationService exactExports;
    @Autowired ExchangeTemplateRepository templates;
    @Autowired ExchangeInstallationApprovalService approvals;
    @Autowired io.saasforge.dataexchange.application.release.ExchangeInstallationPreparationService preparations;
    @Autowired io.saasforge.dataexchange.application.release.ExchangeInstallationFinalizer finalizer;
    @Autowired io.saasforge.dataexchange.application.port.DataSourceConfigurationSnapshotPort snapshots;
    @Autowired io.saasforge.dataexchange.application.port.ExchangeDataSourceConnectionTester connectionTests;
    @Autowired io.saasforge.dataexchange.application.port.DataSourceConfigurationRevisionRepository configRevisions;
    @Autowired io.saasforge.dataexchange.application.port.PreparationDataSourceConnectionFactory preparationConnections;
    @Autowired io.saasforge.dataexchange.application.port.PreparedSqlOutputSchemaInferer preparedSchemas;
    @Autowired io.saasforge.dataexchange.application.release.ExchangeInstallationValidationService targetValidation;

    @ParameterizedTest
    @ValueSource(longs = {1, 2})
    void withdrawingNewCurrentResourcesRestoresTheExactAbsentHeadsAndRecordsImmutableActions(long appId) {
        var caller = context(appId);
        for (var owner : List.of(new NativeMetadataOwner(MetadataScope.APP, appId, null), new NativeMetadataOwner(MetadataScope.TENANT, appId, 1L))) {
            var refs = create(owner);
            for (var ref : refs) {
                var candidate = candidates.find(ref).orElseThrow();
                targetValidation.validate(caller, ref, candidate.subjectDigest(), access(caller.appId()).requireExecutionFence());
                approvals.submitCandidate(caller, ref, candidate.subjectDigest());
                approvals.recordCandidateDecision(caller, ref, candidate.subjectDigest(), new ExchangeInstallationApprovalService.DecisionRequest(
                        ExchangeCandidateReview.Outcome.APPROVED, true, "Withdrawable native publication"));
                finalizer.finalizeApprovedCandidate(caller, ref, candidate.subjectDigest(), finalizer.inspect(caller, ref),
                        io.saasforge.dataexchange.application.release.ExchangeInstallationFinalizer.Disposition.CURRENT, false);
            }
            var plans = refs.stream().map(ref -> finalizer.prepareRestoration(caller, ref, candidates.find(ref).orElseThrow().subjectDigest(),
                    finalizer.inspect(caller, ref), access(caller.appId()).requireExecutionFence())).toList();
            transactions.executeWithoutResult(status -> {
                for (var plan : plans.reversed()) {
                    var fact = finalizer.restorePublication(caller, plan);
                    assertThat(fact.after().currentPublishedVersionId()).isNull();
                    assertThat(fact.after().enabled()).isFalse();
                    assertThat(fact.restoredBy()).isEqualTo(caller.actor().actorId());
                    assertThat(finalizer.restorePublication(caller, plan)).isEqualTo(fact);
                    assertThat(candidates.findRestoration(plan.ref())).contains(fact);
                    assertThat(candidates.find(plan.ref()).orElseThrow().status()).isEqualTo(ExchangeVersionStatus.ARCHIVED);
                }
            });
        }
    }

    @ParameterizedTest
    @ValueSource(longs = {1, 2})
    void nativeRestorationRequiresQualifiedHistoryAndPreservesTheActualReview(long appId) {
        var caller = context(appId);
        for (var owner : List.of(new NativeMetadataOwner(MetadataScope.APP, appId, null), new NativeMetadataOwner(MetadataScope.TENANT, appId, 1L))) {
            var refs = create(owner);
            for (var ref : refs) {
                var candidate = candidates.find(ref).orElseThrow();
                targetValidation.validate(caller, ref, candidate.subjectDigest(), access(caller.appId()).requireExecutionFence());
                approvals.submitCandidate(caller, ref, candidate.subjectDigest());
                approvals.recordCandidateDecision(caller, ref, candidate.subjectDigest(), new ExchangeInstallationApprovalService.DecisionRequest(
                        ExchangeCandidateReview.Outcome.APPROVED, true, "Qualified history fixture"));
                finalizer.finalizeApprovedCandidate(caller, ref, candidate.subjectDigest(), finalizer.inspect(caller, ref),
                        io.saasforge.dataexchange.application.release.ExchangeInstallationFinalizer.Disposition.CURRENT, false);
            }
            var templateRef = refs.getLast();
            var oldTemplate = (owner.scope().equals(MetadataScope.APP) ? templates.findAppSharedVersion(appId, templateRef.versionId())
                    : templates.findVersionForManagement(appId, owner.tenantId(), templateRef.versionId())).orElseThrow();
            var query = candidates.find(refs.get(1)).orElseThrow();
            var parent = (owner.scope().equals(MetadataScope.APP) ? templates.findAppShared(appId, templateRef.resourceId())
                    : templates.findForManagement(appId, owner.tenantId(), templateRef.resourceId())).orElseThrow();
            var content = new io.saasforge.dataexchange.application.release.ExchangePortableContent.Template(
                    new io.saasforge.dataexchange.application.release.ExchangePortableContent.Parent(parent.templateCode(), false), 2,
                    parent.direction(), ExchangeConfigSource.ONLINE, oldTemplate.processingMode(), null,
                    new io.saasforge.dataexchange.application.release.ExchangePortableContent.Reference("EXCHANGE_QUERY_VERSION", owner.scope().name(),
                            owner.tenantId() == null ? null : caller.tenantContext().tenantCode(), "CANDIDATE_QUERY_" + query.ref().resourceId(), 1),
                    null, null, null, "{}", 31, 9);
            var preparation = new NativeInstallationReference(templateRef.preparation().installationId(), templateRef.preparation().planRevision(), "f".repeat(64));
            var replacement = preparations.prepareTemplate(caller, owner, preparation, "qualified-replacement", content,
                    new ExchangeCandidateBindings.QueryTarget(owner, query.ref().resourceId(), query.ref().versionId(),
                            query.contentDigest(), query.bindingDigest(), query.ref()), null, access(caller.appId()).requireExecutionFence());
            approvals.submitCandidate(caller, replacement.ref(), replacement.subjectDigest());
            approvals.recordCandidateDecision(caller, replacement.ref(), replacement.subjectDigest(), new ExchangeInstallationApprovalService.DecisionRequest(
                    ExchangeCandidateReview.Outcome.APPROVED, true, "Actual template replacement"));
            var fact = finalizer.finalizeApprovedCandidate(caller, replacement.ref(), replacement.subjectDigest(), finalizer.inspect(caller, replacement.ref()),
                    io.saasforge.dataexchange.application.release.ExchangeInstallationFinalizer.Disposition.CURRENT, true);
            var qualification = new io.saasforge.dataexchange.domain.common.ExchangeVersionSupersession(templateRef.resourceId(),
                    templateRef.versionId(), replacement.ref().versionId(), fact.publishedAt());
            var archived = (owner.scope().equals(MetadataScope.APP) ? templates.findAppSharedVersion(appId, templateRef.versionId())
                    : templates.findVersionForManagement(appId, owner.tenantId(), templateRef.versionId())).orElseThrow();
            transactions.executeWithoutResult(status -> {
                assertThat(templates.restoreSuperseded(appId == 1 ? 2L : 1L, archived.restoreSuperseded(qualification), qualification)).isFalse();
                assertThat(templates.restoreSuperseded(appId, archived.restoreSuperseded(qualification), qualification)).isTrue();
            });
            assertThat((owner.scope().equals(MetadataScope.APP) ? templates.findAppSharedVersion(appId, templateRef.versionId())
                    : templates.findVersionForManagement(appId, owner.tenantId(), templateRef.versionId())).orElseThrow().audit()).isEqualTo(oldTemplate.audit());
            assertThat(finalizer.inspect(caller, replacement.ref()).currentPublishedVersionId()).isEqualTo(replacement.ref().versionId());
            var sourceRef = refs.getFirst();
            var source = (owner.scope().equals(MetadataScope.APP) ? sources.findAppSharedVersion(appId, sourceRef.versionId())
                    : sources.findVersionForManagement(appId, owner.tenantId(), sourceRef.versionId())).orElseThrow();
            transactions.executeWithoutResult(status -> {
                assertThat(sources.transitionVersion(appId, source.archive(1L, clock.instant()), ExchangeVersionStatus.PUBLISHED, source.contentDigest())).isTrue();
                var archivedSource = (owner.scope().equals(MetadataScope.APP) ? sources.findAppSharedVersion(appId, sourceRef.versionId())
                        : sources.findVersionForManagement(appId, owner.tenantId(), sourceRef.versionId())).orElseThrow();
                assertThat(sources.restoreSuperseded(appId == 1 ? 2L : 1L, archivedSource.restoreSuperseded())).isFalse();
                assertThat(sources.restoreSuperseded(appId, archivedSource.restoreSuperseded())).isTrue();
            });
            assertThat((owner.scope().equals(MetadataScope.APP) ? sources.findAppSharedVersion(appId, sourceRef.versionId())
                    : sources.findVersionForManagement(appId, owner.tenantId(), sourceRef.versionId())).orElseThrow().audit()).isEqualTo(source.audit());
        }
    }

    @ParameterizedTest
    @ValueSource(longs = {1, 2})
    void aChangedLastAuthorBaselineRollsBackEveryPublicationAndBindingInTheGraph(long appId) {
        var caller = context(appId);
        var refs = create(new NativeMetadataOwner(MetadataScope.TENANT, appId, 1L));
        var expected = new java.util.LinkedHashMap<ExchangeCandidateRef, io.saasforge.dataexchange.application.release.ExchangeInstallationFinalizer.Head>();
        for (var ref : refs) {
            var candidate = candidates.find(ref).orElseThrow();
            targetValidation.validate(caller, ref, candidate.subjectDigest(), access(caller.appId()).requireExecutionFence());
            approvals.submitCandidate(caller, ref, candidate.subjectDigest());
            approvals.recordCandidateDecision(caller, ref, candidate.subjectDigest(),
                    new ExchangeInstallationApprovalService.DecisionRequest(ExchangeCandidateReview.Outcome.APPROVED, true, "Atomic graph publication"));
            expected.put(ref, finalizer.inspect(caller, ref));
        }
        var last = refs.getLast();
        var authored = ExchangeTemplateVersion.draft(IdWorker.getId(), last.resourceId(), 2, ExchangeConfigSource.ONLINE,
                ExchangeProcessingMode.DIRECT_WRITE, null, refs.get(1).versionId(), null, null, null, "{}", 19, 7, 1L, clock.instant());
        templates.createVersion(appId, authored);
        assertThatThrownBy(() -> transactions.executeWithoutResult(status -> {
            for (var ref : refs) finalizer.finalizeApprovedCandidate(caller, ref, candidates.find(ref).orElseThrow().subjectDigest(),
                    expected.get(ref), io.saasforge.dataexchange.application.release.ExchangeInstallationFinalizer.Disposition.CURRENT, false);
        })).hasMessage("EXCHANGE_INSTALLATION_PUBLICATION_STATE_CHANGED");
        for (var ref : refs) {
            assertThat(candidates.find(ref).orElseThrow().status()).isEqualTo(ExchangeVersionStatus.SEALED);
            assertThat(candidates.findPublication(ref)).isEmpty();
            assertThat(finalizer.inspect(caller, ref).currentPublishedVersionId()).isNull();
        }
        assertThat(jdbc.queryForObject("select count(*) from exchange_query_version_binding where query_version_id=?", Long.class,
                refs.get(1).versionId())).isZero();
        assertThat(templates.findVersionForManagement(appId, 1L, authored.versionId())).contains(authored);
    }

    @ParameterizedTest
    @ValueSource(longs = {1, 2})
    void preparationCanRefreshUnpublishedConsumersAfterTheirExactProvidersArePublished(long appId) {
        var caller = context(appId);
        for (var owner : List.of(new NativeMetadataOwner(MetadataScope.APP, appId, null), new NativeMetadataOwner(MetadataScope.TENANT, appId, 1L))) {
            var refs = create(owner);
            for (var ref : refs) {
                var candidate = candidates.find(ref).orElseThrow();
                targetValidation.validate(caller, ref, candidate.subjectDigest(), access(caller.appId()).requireExecutionFence());
                approvals.submitCandidate(caller, ref, candidate.subjectDigest());
                approvals.recordCandidateDecision(caller, ref, candidate.subjectDigest(),
                        new ExchangeInstallationApprovalService.DecisionRequest(ExchangeCandidateReview.Outcome.APPROVED, true, "Exact provider preparation"));
            }
            for (var ref : refs) {
                var candidate = candidates.find(ref).orElseThrow();
                var refreshed = targetValidation.validate(caller, ref, candidate.subjectDigest(), access(caller.appId()).requireExecutionFence());
                assertThat(refreshed.subjectDigest()).isEqualTo(candidate.subjectDigest());
                finalizer.finalizeApprovedCandidate(caller, ref, candidate.subjectDigest(), finalizer.inspect(caller, ref),
                        io.saasforge.dataexchange.application.release.ExchangeInstallationFinalizer.Disposition.PINNED, false);
            }
        }
    }

    @ParameterizedTest
    @ValueSource(longs = {1, 2})
    void ownedFinalizerPublishesReviewedCandidatesPreservesDraftsAndHasNoExternalWorkInItsTransaction(long appId) {
        var caller = context(appId);
        for (var owner : List.of(new NativeMetadataOwner(MetadataScope.APP, appId, null), new NativeMetadataOwner(MetadataScope.TENANT, appId, 1L))) {
            var refs = create(owner);
            for (var ref : refs) {
                var candidate = candidates.find(ref).orElseThrow();
                targetValidation.validate(caller, ref, candidate.subjectDigest(), access(caller.appId()).requireExecutionFence());
                approvals.submitCandidate(caller, ref, candidate.subjectDigest());
                approvals.recordCandidateDecision(caller, ref, candidate.subjectDigest(),
                        new ExchangeInstallationApprovalService.DecisionRequest(ExchangeCandidateReview.Outcome.APPROVED, true, "Controlled native finalization"));
            }
            var queryRef = refs.get(1);
            var query = candidates.find(queryRef).orElseThrow();
            var authored = ExchangeQueryVersion.draft(IdWorker.getId(), queryRef.resourceId(), 2, ExchangeConfigSource.ONLINE,
                    "select cast(9 as integer) as count", QueryDataScope.PLATFORM, query.bindings().dataSource().resourceId(),
                    query.bindings().dataSource().versionId(), query.bindings().dataSource().contentDigest(), null, "{}", "[]", 43, 29, 1L, clock.instant());
            queries.createVersion(appId, authored);
            for (var ref : refs) {
                var candidate = candidates.find(ref).orElseThrow();
                var before = finalizer.inspect(caller, ref);
                var mode = ref.type() == ExchangeResourceType.QUERY
                        ? io.saasforge.dataexchange.application.release.ExchangeInstallationFinalizer.Disposition.PINNED
                        : io.saasforge.dataexchange.application.release.ExchangeInstallationFinalizer.Disposition.CURRENT;
                var actual = transactions.execute(status -> finalizer.finalizeApprovedCandidate(caller, ref, candidate.subjectDigest(), before, mode, false));
                assertThat(actual.versionId()).isEqualTo(ref.versionId());
                assertThat(actual.publishedBy()).isEqualTo(caller.actor().actorId());
                assertThat(actual.before()).isEqualTo(before);
                assertThat(candidates.find(ref).orElseThrow().status()).isEqualTo(ExchangeVersionStatus.PUBLISHED);
                assertThat(actual.after().enabled()).isFalse();
                if (mode == io.saasforge.dataexchange.application.release.ExchangeInstallationFinalizer.Disposition.PINNED)
                    assertThat(actual.after()).isEqualTo(before);
                else assertThat(actual.after().currentPublishedVersionId()).isEqualTo(ref.versionId());
                assertThat(finalizer.finalizeApprovedCandidate(caller, ref, candidate.subjectDigest(), before, mode, false)).isEqualTo(actual);
                assertThat(candidates.findPublication(ref)).contains(actual);
                assertThatThrownBy(() -> jdbc.update("update exchange_installation_publication set published_by=90002 where app_id=? and version_id=?", appId, ref.versionId()))
                        .hasMessageContaining("EXCHANGE_INSTALLATION_PUBLICATION_IMMUTABLE");
                if (ref.type() == ExchangeResourceType.TEMPLATE) {
                    var provider = candidates.find(java.util.Objects.requireNonNull(candidate.bindings().query().candidate())).orElseThrow();
                    configRevisions.revoke(appId, provider.bindings().dataSource().configurationRevisionId(), clock.instant());
                    assertThatThrownBy(() -> finalizer.finalizeApprovedCandidate(caller, ref, candidate.subjectDigest(), before, mode, false))
                            .hasMessage("DATA_SOURCE_CONFIG_REVISION_REVOKED");
                }
            }
            assertThat(owner.scope().equals(MetadataScope.APP) ? queries.findAppSharedVersion(appId, authored.versionId())
                    : queries.findVersionForManagement(appId, owner.tenantId(), authored.versionId())).contains(authored);
        }
    }

    @ParameterizedTest
    @ValueSource(longs = {1, 2})
    void nativePublicationConsumesTheExactReviewAndPreservesTheReviewedVersionIdentity(long appId) {
        var caller = context(appId);
        for (var owner : List.of(new NativeMetadataOwner(MetadataScope.APP, appId, null), new NativeMetadataOwner(MetadataScope.TENANT, appId, 1L))) {
            var refs = create(owner);
            for (var ref : refs) {
                var candidate = candidates.find(ref).orElseThrow();
                targetValidation.validate(caller, ref, candidate.subjectDigest(), access(caller.appId()).requireExecutionFence());
                approvals.submitCandidate(caller, ref, candidate.subjectDigest());
                approvals.recordCandidateDecision(caller, ref, candidate.subjectDigest(),
                        new ExchangeInstallationApprovalService.DecisionRequest(ExchangeCandidateReview.Outcome.APPROVED, true, "Controlled exact target publication"));
            }
            for (var ref : refs) {
                var before = candidates.find(ref).orElseThrow();
                var review = candidates.findReview(ref).orElseThrow();
                var table = switch (ref.type()) { case DATA_SOURCE -> "exchange_data_source_version";
                    case QUERY -> "exchange_query_version"; case TEMPLATE -> "exchange_template_version"; };
                assertThatThrownBy(() -> jdbc.update("update " + table + " set status='PUBLISHED',submitted_by=?,submitted_at=?,approved_by=90002,decided_at=? where id=?",
                        review.submittedBy(), java.sql.Timestamp.from(review.submittedAt()), java.sql.Timestamp.from(review.decision().reviewedAt()), ref.versionId()))
                        .hasMessageContaining("EXCHANGE_INSTALLATION_PUBLICATION_REVIEW_INVALID");
                if (ref.type() == ExchangeResourceType.QUERY) {
                    assertThatThrownBy(() -> jdbc.update("update " + table + " set status='PUBLISHED',submitted_by=?,submitted_at=?,approved_by=?,decided_at=? where id=?",
                            review.submittedBy(), java.sql.Timestamp.from(review.submittedAt()), review.decision().reviewedBy(),
                            java.sql.Timestamp.from(review.decision().reviewedAt()), ref.versionId()))
                            .hasMessageContaining("EXCHANGE_INSTALLATION_QUERY_BINDING_REQUIRED");
                    var target = before.bindings().dataSource();
                    transactions.executeWithoutResult(status -> jdbc.update("""
                            insert into exchange_query_version_binding(id, app_id, query_id, query_version_id, data_source_version_id, config_revision_id,
                                binding_digest, bound_by_type, bound_by_id, bound_at) values(?,?,?,?,?,?,?,'SYS_USER',1,now())
                            """, IdWorker.getId(), appId, ref.resourceId(), ref.versionId(), target.versionId(), target.configurationRevisionId(), before.bindingDigest()));
                }
                assertThat(jdbc.update("update " + table + " set status='PUBLISHED',submitted_by=?,submitted_at=?,approved_by=?,decided_at=? where id=?",
                        review.submittedBy(), java.sql.Timestamp.from(review.submittedAt()), review.decision().reviewedBy(),
                        java.sql.Timestamp.from(review.decision().reviewedAt()), ref.versionId())).isEqualTo(1);
                var after = candidates.find(ref).orElseThrow();
                assertThat(after.status()).isEqualTo(ExchangeVersionStatus.PUBLISHED);
                assertThat(after.contentDigest()).isEqualTo(before.contentDigest());
                assertThat(after.ref()).isEqualTo(before.ref());
                assertThat(after.bindings()).isEqualTo(before.bindings());
                assertThat(after.originAudit()).isEqualTo(before.originAudit());
                assertThat(jdbc.queryForObject("select approved_by from " + table + " where id=?", Long.class, ref.versionId()))
                        .isEqualTo(review.decision().reviewedBy());
            }
        }
    }

    @ParameterizedTest
    @ValueSource(longs = {1, 2})
    void incomingQueryCanValidateAnExactAlreadyPublishedTargetWithoutChangingCallerOrSource(long appId) {
        var caller = context(appId);
        var now = clock.instant().truncatedTo(ChronoUnit.MICROS);
        Long sourceId = IdWorker.getId(), sourceVersionId = IdWorker.getId(), queryId = IdWorker.getId(), queryVersionId = IdWorker.getId();
        var source = ExchangeDataSource.create(sourceId, appId, "EXISTING_PROVIDER_"+sourceId, MetadataScope.APP, null, now);
        var draft = ExchangeDataSourceVersion.draft(sourceVersionId, sourceId, 1, ExchangeConfigSource.ONLINE, "POSTGRESQL",
                CredentialMode.CONFIG_REF, "saasforge.data-exchange.sources.current", "{}", "{}", TenantIsolationMode.DATABASE_POLICY, 1L, now);
        var submitted = draft.submit(1L, now);
        var published = submitted.approve(90002L, now);
        transactions.executeWithoutResult(status -> {
            sources.saveDataSource(appId, source);
            sources.createVersion(appId, draft);
            assertThat(sources.transitionVersion(appId, submitted, ExchangeVersionStatus.DRAFT, draft.contentDigest())).isTrue();
            assertThat(sources.transitionVersion(appId, published, ExchangeVersionStatus.PENDING_REVIEW, draft.contentDigest())).isTrue();
            sources.compareAndSetAppSharedCurrentPublishedVersion(appId, sourceId, null, sourceVersionId, now);
            sources.saveGrant(new io.saasforge.dataexchange.domain.datasource.ExchangeDataSourceTenantGrant(IdWorker.getId(), sourceId, 1L, 1L, now));
        });
        Long revisionId = configurations.capture(caller, sourceVersionId);
        var revision = configRevisions.find(appId, revisionId).orElseThrow();
        var owner = new NativeMetadataOwner(MetadataScope.TENANT, appId, 1L);
        var ref = ref(owner, ExchangeResourceType.QUERY, queryId, queryVersionId, IdWorker.getId());
        var query = ExchangeQuery.create(queryId, appId, "EXISTING_TARGET_QUERY_"+queryId, MetadataScope.TENANT, 1L, now).disable(now);
        var version = ExchangeQueryVersion.draft(queryVersionId, queryId, 1, ExchangeConfigSource.ONLINE, "select cast(3 as integer) as count",
                QueryDataScope.PLATFORM, sourceId, sourceVersionId, published.contentDigest(), null, "{}", "[{\"name\":\"count\",\"type\":\"integer\"}]", 23, 17, 1L, now).seal();
        var binding = new ExchangeCandidateBindings(ref, false, new ExchangeCandidateBindings.DataSourceTarget(new NativeMetadataOwner(MetadataScope.APP, appId, null),
                sourceId, sourceVersionId, published.contentDigest(), revisionId, revision.configurationIdentityDigest(),
                io.saasforge.dataexchange.domain.common.ExchangeContentDigest.sha256(io.saasforge.dataexchange.domain.common.ExchangeJsonCanonicalizer.canonicalObject(
                        revision.connectionSnapshotJson(), "connectionSnapshot")), revision.currentReference(), null), null, null, null);
        transactions.executeWithoutResult(status -> {
            queries.saveQuery(appId, query);
            candidates.seal(ref, version, binding, 1L, now);
        });
        var before = sources.findAppSharedVersion(appId, sourceVersionId);
        assertThat(targetValidation.validate(caller, ref, candidates.find(ref).orElseThrow().subjectDigest(), access(caller.appId()).requireExecutionFence()).ref()).isEqualTo(ref);
        assertThat(sources.findAppSharedVersion(appId, sourceVersionId)).isEqualTo(before);
        assertThat(caller.tenantId()).isEqualTo(1L);
        sources.deleteGrant(appId, sourceId, 1L);
        assertThatThrownBy(() -> targetValidation.validate(caller, ref, candidates.find(ref).orElseThrow().subjectDigest(), access(caller.appId()).requireExecutionFence()))
                .hasMessage("DATA_SOURCE_CONFIG_SOURCE_NOT_VISIBLE");
    }

    @ParameterizedTest
    @ValueSource(longs = {1, 2})
    void threeTypeOwnedValidationUsesActualTargetsAndNeverPublishesTheCandidates(long appId) {
        for (var owner : List.of(new NativeMetadataOwner(MetadataScope.APP, appId, null), new NativeMetadataOwner(MetadataScope.TENANT, appId, 1L))) {
            var refs = create(owner);
            var caller = context(appId);
            for (var ref : refs) {
                var before = candidates.find(ref).orElseThrow();
                var result = targetValidation.validate(caller, ref, before.subjectDigest(), access(caller.appId()).requireExecutionFence());
                assertThat(candidates.findValidation(ref)).contains(result);
                assertThat(result.ref()).isEqualTo(ref);
                assertThat(result.subjectDigest()).isEqualTo(before.subjectDigest());
                assertThat(result.validatedBy()).isEqualTo(caller.actor().actorId());
                assertThat(result.expiresAt()).isAfter(result.validatedAt());
                assertThat(candidates.find(ref)).contains(before);
                assertThatThrownBy(() -> targetValidation.validate(caller, ref, "f".repeat(64), access(caller.appId()).requireExecutionFence()))
                        .hasMessage("EXCHANGE_INSTALLATION_CANDIDATE_CHANGED");
                transactions.executeWithoutResult(status -> assertThatThrownBy(() -> targetValidation.validate(caller, ref, before.subjectDigest(), access(caller.appId()).requireExecutionFence()))
                        .hasMessage("EXCHANGE_INSTALLATION_VALIDATION_IN_TRANSACTION"));
            }
            var source = candidates.find(refs.getFirst()).orElseThrow();
            configRevisions.revoke(appId, source.bindings().dataSource().configurationRevisionId(), clock.instant());
            var query = candidates.find(refs.get(1)).orElseThrow();
            assertThatThrownBy(() -> targetValidation.validate(caller, query.ref(), query.subjectDigest(), access(caller.appId()).requireExecutionFence()))
                    .hasMessage("DATA_SOURCE_CONFIG_REVISION_REVOKED");
        }
    }

    @ParameterizedTest
    @ValueSource(longs = {1, 2})
    void sealedConfigurationIsTargetOwnedFrozenConnectedAndLockedWithoutChangingRuntime(long appId) {
        long ownerTenant = 970703L;
        jdbc.update("insert into sys_tenant(id,tenant_code,tenant_name,tenant_type,status,isolation_mode,created_at,updated_at)"
                + " values(?,'candidate-config-owner','Candidate Config Owner','ORGANIZATION','ACTIVE','SHARED_SCHEMA',now(),now()) on conflict do nothing", ownerTenant);
        jdbc.update("insert into sys_user_tenant(id,user_id,tenant_id,status,created_at,updated_at) values(?,1,?,'ACTIVE',now(),now()) on conflict do nothing", IdWorker.getId(), ownerTenant);
        jdbc.update("insert into sys_tenant_app(id,tenant_id,app_id,status,enabled_at,created_at,updated_at) values(?,?,?,'ACTIVE',now(),now(),now()) on conflict do nothing", IdWorker.getId(), ownerTenant, appId);
        long role = IdWorker.getId();
        jdbc.update("insert into sys_role(id,tenant_id,role_code,role_name,user_type,status,created_at,updated_at) values(?,?,?,'Config Maintainer','INTERNAL','ACTIVE',now(),now())", role, ownerTenant, "CONFIG_"+role);
        jdbc.update("insert into sys_user_role(id,tenant_id,user_id,role_id,created_at) values(?,?,1,?,now())", IdWorker.getId(), ownerTenant, role);
        jdbc.update("insert into sys_role_permission(id,tenant_id,role_id,permission_id,created_at) select ?,?,?,id,now() from sys_permission where permission_code='data-exchange:data-source:update'", IdWorker.getId(), ownerTenant, role);
        var caller = context(appId);
        for (var owner : List.of(new NativeMetadataOwner(MetadataScope.APP, appId, null), new NativeMetadataOwner(MetadataScope.TENANT, appId, ownerTenant))) {
            var now = clock.instant().truncatedTo(ChronoUnit.MICROS);
            Long sourceId = IdWorker.getId(), versionId = IdWorker.getId();
            var source = ExchangeDataSource.create(sourceId, appId, "CONFIG_CANDIDATE_"+sourceId, owner.tenantId() == null ? MetadataScope.APP : MetadataScope.TENANT, owner.tenantId(), now).disable(now);
            sources.saveDataSource(appId, source);
            var draft = ExchangeDataSourceVersion.draft(versionId, sourceId, 1, ExchangeConfigSource.ONLINE,
                    "POSTGRESQL", CredentialMode.CONFIG_REF, "saasforge.data-exchange.sources.current", "{}", "{\"schemas\":[\"public\"],\"tables\":[\"public.sys_app\"]}",
                    TenantIsolationMode.DATABASE_POLICY, caller.actor().actorId(), now);
            var revision = configurations.prepareInstallationConfiguration(caller, owner, draft);
            var sealed = draft.seal();
            var ref = ref(owner, ExchangeResourceType.DATA_SOURCE, sourceId, versionId, IdWorker.getId());
            transactions.executeWithoutResult(status -> {
                candidates.seal(ref, sealed, sourceBindings(ref, sealed, revision, false), caller.actor().actorId(), now);
                configurations.storeInstallationConfiguration(caller, owner, revision);
            });
            configurations.verifyCandidateInstallationBinding(caller, owner, revision.id(), versionId, sealed.contentDigest());
            assertThat(connectionTests.testBound(appId, source, sealed, revision).status()).isEqualTo("SUCCEEDED");
            var lease = preparationConnections.open(source, sealed, revision);
            var physicalConnection = lease.connection();
            var columns = preparedSchemas.inferPrepared(new io.saasforge.dataexchange.application.port.SqlOutputSchemaInferenceRequest(
                    appId, "select cast(3 as integer) as count", QueryDataScope.PLATFORM, sealed, caller.tenantId()), lease);
            assertThat(columns).containsExactly(new io.saasforge.dataexchange.application.port.SqlInferredOutputColumn("count", "INTEGER", false));
            try { assertThat(physicalConnection.isClosed()).isTrue(); }
            catch (java.sql.SQLException error) { throw new IllegalStateException(error); }
            assertThatThrownBy(() -> preparedSchemas.inferPrepared(new io.saasforge.dataexchange.application.port.SqlOutputSchemaInferenceRequest(
                    appId, "delete from sys_app", QueryDataScope.PLATFORM, sealed, caller.tenantId()), preparationConnections.open(source, sealed, revision)))
                    .hasMessage("EXCHANGE_SQL_VALIDATION_FAILED");
            assertThatThrownBy(() -> preparedSchemas.inferPrepared(new io.saasforge.dataexchange.application.port.SqlOutputSchemaInferenceRequest(
                    appId, "select missing_preparation_column as count from public.sys_app", QueryDataScope.PLATFORM, sealed, caller.tenantId()), preparationConnections.open(source, sealed, revision)))
                    .hasMessage("EXCHANGE_QUERY_EXECUTION_FAILED");
            assertThat(caller.tenantId()).isEqualTo(1L);
            assertThatThrownBy(() -> configurations.verifyBound(caller, revision.id(), versionId)).hasMessageContaining("NOT_");
            assertThatThrownBy(() -> configRevisions.lockOwned(owner, revision.id())).hasMessage("DATA_SOURCE_CONFIG_LOCK_REQUIRES_TRANSACTION");
            transactions.executeWithoutResult(status -> {
                assertThatThrownBy(() -> preparationConnections.open(source, sealed, revision))
                        .hasMessage("EXCHANGE_PREPARATION_CONNECTION_IN_TRANSACTION");
                configurations.lockCandidateInstallationBinding(caller, owner, revision.id(), versionId, sealed.contentDigest());
                assertThat(configRevisions.lockOwned(new NativeMetadataOwner(owner.scope(), 3L-appId, owner.tenantId()), revision.id())).isEmpty();
                var wrongOwner = new NativeMetadataOwner(owner.tenantId() == null ? MetadataScope.TENANT : MetadataScope.APP, appId, owner.tenantId() == null ? 1L : null);
                assertThat(configRevisions.lockOwned(wrongOwner, revision.id())).isEmpty();
                try (var competing = java.sql.DriverManager.getConnection(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
                     var statement = competing.createStatement()) {
                    statement.execute("set lock_timeout='100ms'");
                    assertThatThrownBy(() -> statement.executeUpdate("update exchange_data_source_config_revision set revoked_at=now() where id="+revision.id()))
                            .isInstanceOf(java.sql.SQLException.class).satisfies(error -> assertThat(((java.sql.SQLException) error).getSQLState()).isEqualTo("55P03"));
                } catch (java.sql.SQLException error) { throw new IllegalStateException(error); }
            });
            assertThat(sources.findOwnedByCode(owner, source.dataSourceCode())).contains(source);
            assertThat(candidates.find(ref).orElseThrow().status()).isEqualTo(ExchangeVersionStatus.SEALED);
            assertThat(configRevisions.revoke(appId, revision.id(), now.plusSeconds(1))).isTrue();
            assertThatThrownBy(() -> configurations.verifyCandidateInstallationBinding(caller, owner, revision.id(), versionId, sealed.contentDigest()))
                    .hasMessage("DATA_SOURCE_CONFIG_REVISION_REVOKED");
        }
    }

    @ParameterizedTest
    @ValueSource(longs = {1, 2})
    void allThreeTypesKeepOwnerIsolationImmutableCandidatesAndActualDecisions(long appId) {
        jdbc.update("insert into sys_tenant(id,tenant_code,tenant_name,tenant_type,status,isolation_mode,created_at,updated_at)"
                + " values(970701,'candidate-tenant-2','Candidate Tenant','ORGANIZATION','ACTIVE','SHARED_SCHEMA',now(),now()) on conflict do nothing");
        jdbc.update("insert into sys_user_tenant(id,user_id,tenant_id,status,created_at,updated_at) values(?,1,970701,'ACTIVE',now(),now()) on conflict do nothing", IdWorker.getId());
        jdbc.update("insert into sys_tenant_app(id,tenant_id,app_id,status,enabled_at,created_at,updated_at) values(?,970701,?,'ACTIVE',now(),now(),now()) on conflict do nothing", IdWorker.getId(), appId);
        long ownerRole = IdWorker.getId();
        jdbc.update("insert into sys_role(id,tenant_id,role_code,role_name,user_type,status,created_at,updated_at) values(?,970701,?,'Owner Maintainer','INTERNAL','ACTIVE',now(),now())", ownerRole, "OWNER_"+ownerRole);
        jdbc.update("insert into sys_user_role(id,tenant_id,user_id,role_id,created_at) values(?,970701,1,?,now())", IdWorker.getId(), ownerRole);
        for (String permission : List.of("data-exchange:data-source:update", "data-exchange:query:update", "data-exchange:template:update")) {
            jdbc.update("insert into sys_role_permission(id,tenant_id,role_id,permission_id,created_at) select ?,970701,?,id,now() from sys_permission where permission_code=?", IdWorker.getId(), ownerRole, permission);
        }
        for (var owner : List.of(new NativeMetadataOwner(MetadataScope.APP, appId, null), new NativeMetadataOwner(MetadataScope.TENANT, appId, 1L),
                new NativeMetadataOwner(MetadataScope.TENANT, appId, 970701L))) {
            var refs = create(owner);
            var sourceRef = refs.get(0);
            var queryRef = refs.get(1);
            var templateRef = refs.get(2);
            Long sourceId = sourceRef.resourceId(), queryId = queryRef.resourceId(), templateId = templateRef.resourceId();
            Instant now = candidates.find(sourceRef).orElseThrow().originAudit().createdAt();
            assertThat(sources.countExactVersions(appId, owner.tenantId(), sourceId)).isZero();
            assertThat(queries.countExactVersions(appId, owner.tenantId(), queryId)).isZero();
            assertThat(templates.countExactVersions(appId, owner.tenantId(), templateId)).isZero();
            assertThat(sources.findOwnedByCode(owner, "CANDIDATE_SOURCE_" + sourceId).orElseThrow().currentPublishedVersionId()).isNull();
            assertThat(queries.findOwnedByCode(owner, "CANDIDATE_QUERY_" + queryId).orElseThrow().currentPublishedVersionId()).isNull();
            assertThat(templates.findOwnedByCode(owner, "CANDIDATE_TEMPLATE_" + templateId).orElseThrow().currentPublishedVersionId()).isNull();
            for (var ref : List.of(sourceRef, queryRef, templateRef)) {
                var stored = candidates.find(ref).orElseThrow();
                var otherPlan = new ExchangeCandidateRef(ref.owner(), ref.type(), ref.resourceId(), ref.versionId(),
                        new NativeInstallationReference(ref.preparation().installationId(), 4, ref.preparation().materialDigest()), ref.operationTenantId(), ref.stepKey());
                var otherMaterial = new ExchangeCandidateRef(ref.owner(), ref.type(), ref.resourceId(), ref.versionId(),
                        new NativeInstallationReference(ref.preparation().installationId(), 3, "e".repeat(64)), ref.operationTenantId(), ref.stepKey());
                assertThat(candidates.find(otherPlan)).isEmpty();
                assertThat(candidates.find(otherMaterial)).isEmpty();
                assertThat(candidates.findReview(otherPlan)).isEmpty();
                assertThat(candidates.findReview(otherMaterial)).isEmpty();
                assertThat(stored.status()).isEqualTo(ExchangeVersionStatus.SEALED);
                assertThat(stored.bindings().ref()).isEqualTo(ref);
                assertThat(stored.bindings().digest()).isEqualTo(stored.bindingDigest());
                assertThatThrownBy(() -> jdbc.update("update exchange_installation_candidate set binding_snapshot='{}'::jsonb where app_id=? and version_id=?", appId, ref.versionId()))
                        .hasMessageContaining("EXCHANGE_INSTALLATION_CANDIDATE_IMMUTABLE");
                assertThat(stored.originAudit().submittedBy()).isNull();
                assertThat(stored.originAudit().approvedBy()).isNull();
                var otherApp = new NativeMetadataOwner(owner.scope(), 3L - appId, owner.tenantId());
                assertThat(candidates.find(new ExchangeCandidateRef(otherApp, ref.type(), ref.resourceId(), ref.versionId(),
                        ref.preparation(), ref.operationTenantId(), ref.stepKey()))).isEmpty();
                var wrongOwner = new NativeMetadataOwner(owner.tenantId() == null ? MetadataScope.TENANT : MetadataScope.APP, appId,
                        owner.tenantId() == null ? 1L : null);
                assertThat(candidates.find(new ExchangeCandidateRef(wrongOwner, ref.type(), ref.resourceId(), ref.versionId(),
                        ref.preparation(), ref.operationTenantId(), ref.stepKey()))).isEmpty();
                if (owner.tenantId() != null) {
                    var otherTenant = new NativeMetadataOwner(MetadataScope.TENANT, appId, owner.tenantId().equals(1L) ? 970701L : 1L);
                    assertThat(candidates.find(new ExchangeCandidateRef(otherTenant, ref.type(), ref.resourceId(), ref.versionId(),
                            ref.preparation(), ref.operationTenantId(), ref.stepKey()))).isEmpty();
                }
                var invalidSubmit = ExchangeCandidateReview.submitted(ref, stored.contentDigest(), stored.bindingDigest(), stored.originAudit(), 1L, clock.instant());
                assertThatThrownBy(() -> transactions.executeWithoutResult(status -> candidates.submit(invalidSubmit)))
                        .hasMessageContaining("EXCHANGE_INSTALLATION_TARGET_VALIDATION_REQUIRED");
                var proof = targetValidation.validate(context(appId), ref, stored.subjectDigest(), TEST_EXECUTION_FENCE);
                assertThat(candidates.findValidation(otherPlan)).isEmpty();
                assertThat(candidates.findValidation(otherMaterial)).isEmpty();
                assertThatThrownBy(() -> jdbc.update("update exchange_installation_validation set expires_at=expires_at+interval '1 second' where app_id=? and version_id=?", appId, ref.versionId()))
                        .hasMessageContaining("EXCHANGE_INSTALLATION_VALIDATION_IMMUTABLE");
                assertThatThrownBy(() -> jdbc.update("delete from exchange_installation_validation where app_id=? and version_id=?", appId, ref.versionId()))
                        .hasMessageContaining("EXCHANGE_INSTALLATION_VALIDATION_IMMUTABLE");
                assertThat(targetValidation.validate(context(appId), ref, stored.subjectDigest(), TEST_EXECUTION_FENCE).validatedAt()).isAfterOrEqualTo(proof.validatedAt());
                var submitted = ExchangeCandidateReview.submitted(ref, stored.contentDigest(), stored.bindingDigest(), stored.originAudit(), 1L, now.plusSeconds(1));
                transactions.executeWithoutResult(status -> candidates.submit(submitted));
                assertThat(candidates.findReview(ref)).contains(submitted);
                var approved = submitted.decide(90002L, now.plusSeconds(2), ExchangeCandidateReview.Outcome.APPROVED,
                        ExchangeCandidateReview.Authority.ORDINARY, "Independent native candidate review");
                assertThat(transactions.<Boolean>execute(status -> candidates.decide(approved))).isTrue();
                assertThat(candidates.findReview(ref)).contains(approved);
                assertThat(transactions.<Boolean>execute(status -> candidates.decide(approved))).isFalse();
                assertThat(candidates.find(ref).orElseThrow().status()).isEqualTo(ExchangeVersionStatus.SEALED);
                assertThatThrownBy(() -> jdbc.update("update exchange_installation_candidate set binding_digest=repeat('d',64) where app_id=? and version_id=?", appId, ref.versionId()))
                        .hasMessageContaining("EXCHANGE_INSTALLATION_CANDIDATE_IMMUTABLE");
                assertThatThrownBy(() -> jdbc.update("delete from exchange_installation_candidate_review where app_id=? and version_id=?", appId, ref.versionId()))
                        .hasMessageContaining("EXCHANGE_INSTALLATION_REVIEW_IMMUTABLE");
                var versionTable = switch (ref.type()) { case DATA_SOURCE -> "exchange_data_source_version"; case QUERY -> "exchange_query_version"; case TEMPLATE -> "exchange_template_version"; };
                assertThatThrownBy(() -> jdbc.update("update " + versionTable + " set status='DRAFT' where id=?", ref.versionId())).isInstanceOf(org.springframework.dao.DataAccessException.class);
                assertThatThrownBy(() -> jdbc.update("delete from " + versionTable + " where id=?", ref.versionId())).isInstanceOf(org.springframework.dao.DataAccessException.class);
            }
        }
    }

    @ParameterizedTest
    @ValueSource(longs = {1, 2})
    void realReviewServiceRecordsControlledActorsAndRejectsFreshRoleRevocation(long appId) {
        var caller = context(appId);
        var owner = new NativeMetadataOwner(MetadataScope.TENANT, appId, 1L);
        var refs = create(owner);
        for (var ref : refs) {
            var candidate = candidates.find(ref).orElseThrow();
            assertThatThrownBy(() -> approvals.submitCandidate(caller, ref, candidate.subjectDigest()))
                    .hasMessage("EXCHANGE_INSTALLATION_TARGET_VALIDATION_REQUIRED");
            targetValidation.validate(caller, ref, candidate.subjectDigest(), access(caller.appId()).requireExecutionFence());
            var submitted = approvals.submitCandidate(caller, ref, candidate.subjectDigest());
            assertThat(submitted.submittedBy()).isEqualTo(1L);
            assertThatThrownBy(() -> approvals.recordCandidateDecision(caller, ref, candidate.subjectDigest(),
                    new ExchangeInstallationApprovalService.DecisionRequest(ExchangeCandidateReview.Outcome.APPROVED, false, null)))
                    .isInstanceOf(IllegalStateException.class);
            assertThatThrownBy(() -> jdbc.update("""
                    update exchange_installation_candidate_review set outcome='APPROVED',reviewed_by=1,reviewed_at=now(),authority='ORDINARY',
                        snapshot_json=jsonb_set(snapshot_json,'{decision}',jsonb_build_object('outcome','APPROVED','reviewedBy','1',
                            'reviewedAt',to_jsonb(now()),'authority','ORDINARY','reason',null)) where app_id=? and version_id=?
                    """, appId, ref.versionId())).isInstanceOf(org.springframework.dao.DataAccessException.class);
            var approved = approvals.recordCandidateDecision(caller, ref, candidate.subjectDigest(),
                    new ExchangeInstallationApprovalService.DecisionRequest(ExchangeCandidateReview.Outcome.APPROVED, true, "Explicit controlled target installation"));
            assertThat(approved.decision().reviewedBy()).isEqualTo(1L);
            assertThat(approved.decision().authority()).isEqualTo(ExchangeCandidateReview.Authority.SUPER_ADMIN_OVERRIDE);
            assertThat(approvals.requireApprovedCandidate(caller, ref, candidate.subjectDigest())).isEqualTo(approved);
            assertThat(candidates.find(ref).orElseThrow().status()).isEqualTo(ExchangeVersionStatus.SEALED);
        }
        // Keep native permissions while revoking the actual administrator role: the old caller object still carries it.
        long role = IdWorker.getId();
        jdbc.update("insert into sys_role(id,tenant_id,role_code,role_name,user_type,status,created_at,updated_at) values(?,1,?,'Native Reviewer','INTERNAL','ACTIVE',now(),now())", role, "REVIEW_"+role);
        jdbc.update("insert into sys_user_role(id,tenant_id,user_id,role_id,created_at) values(?,1,1,?,now())", IdWorker.getId(), role);
        for (String permission : List.of("data-exchange:data-source:approve","data-exchange:query:approve","data-exchange:template:approve")) {
            jdbc.update("insert into sys_role_permission(id,tenant_id,role_id,permission_id,created_at) select ?,1,?,id,now() from sys_permission where permission_code=?", IdWorker.getId(), role, permission);
        }
        Long adminRole = jdbc.queryForObject("select id from sys_role where tenant_id=1 and role_code='SUPER_ADMIN'", Long.class);
        jdbc.update("update sys_role set status='DISABLED' where id=?", adminRole);
        try {
            assertThat(caller.isSuperAdmin()).isTrue();
            for (var ref : refs) {
                assertThatThrownBy(() -> approvals.recordCandidateDecision(caller, ref, candidates.find(ref).orElseThrow().subjectDigest(),
                        new ExchangeInstallationApprovalService.DecisionRequest(ExchangeCandidateReview.Outcome.APPROVED, true, "Stale role must not bypass native review")))
                        .hasMessage("EXCHANGE_INSTALLATION_REVIEW_OVERRIDE_DENIED");
            }
        } finally {
            jdbc.update("update sys_role set status='ACTIVE' where id=?", adminRole);
        }
    }

    @ParameterizedTest
    @ValueSource(longs = {1, 2})
    void restoresAllThreeQualifiedPreviousNativeVersionsWithTheirActualOriginalApprovals(long appId) {
        var caller = context(appId);
        for (var owner : List.of(new NativeMetadataOwner(MetadataScope.APP, appId, null), new NativeMetadataOwner(MetadataScope.TENANT, appId, 1L))) {
            var original = create(owner);
            publishAll(caller, original, false);
            var originalAudits = original.stream().map(ref -> candidates.findReview(ref).orElseThrow().publishedAudit()).toList();
            var replacements = replaceAll(caller, owner, original);
            var plans = replacements.stream().map(ref -> finalizer.prepareRestoration(caller, ref,
                    candidates.find(ref).orElseThrow().subjectDigest(), finalizer.inspect(caller, ref), access(caller.appId()).requireExecutionFence())).toList();
            transactions.executeWithoutResult(status -> {
                for (var plan : plans.reversed()) {
                    var fact = finalizer.restorePublication(caller, plan);
                    assertThat(fact.after().currentPublishedVersionId()).isEqualTo(plan.previous().versionId());
                    assertThat(fact.restoredSelection().contentDigest()).isEqualTo(plan.previous().contentDigest());
                    assertThat(finalizer.restorePublication(caller, plan)).isEqualTo(fact);
                }
            });
            assertThat(sources.findExactVersion(appId, owner.tenantId(), original.getFirst().resourceId(), original.getFirst().versionId()).orElseThrow().audit())
                    .isEqualTo(originalAudits.getFirst());
            assertThat(queries.findExactVersion(appId, owner.tenantId(), original.get(1).resourceId(), original.get(1).versionId()).orElseThrow().audit())
                    .isEqualTo(originalAudits.get(1));
            assertThat(templates.findExactVersion(appId, owner.tenantId(), original.getLast().resourceId(), original.getLast().versionId()).orElseThrow().audit())
                    .isEqualTo(originalAudits.getLast());
            for (var ref : replacements) {
                assertThatThrownBy(() -> jdbc.update("update exchange_installation_restoration_validation set expires_at=expires_at+interval '1 second' where app_id=? and version_id=?", appId, ref.versionId()))
                        .hasMessageContaining("EXCHANGE_INSTALLATION_RESTORATION_IMMUTABLE");
                assertThatThrownBy(() -> jdbc.update("delete from exchange_installation_restoration where app_id=? and version_id=?", appId, ref.versionId()))
                        .hasMessageContaining("EXCHANGE_INSTALLATION_RESTORATION_IMMUTABLE");
            }
        }
    }

    @ParameterizedTest
    @ValueSource(longs = {1, 2})
    void lastRestorationHeadConflictRollsBackEarlierNativeRestorationsAndActions(long appId) {
        var caller = context(appId);
        var owner = new NativeMetadataOwner(MetadataScope.TENANT, appId, 1L);
        var original = create(owner);
        publishAll(caller, original, false);
        var replacements = replaceAll(caller, owner, original);
        var plans = replacements.stream().map(ref -> finalizer.prepareRestoration(caller, ref,
                candidates.find(ref).orElseThrow().subjectDigest(), finalizer.inspect(caller, ref), access(caller.appId()).requireExecutionFence())).toList();
        var source = sources.findExactVersion(appId, owner.tenantId(), original.getFirst().resourceId(), original.getFirst().versionId()).orElseThrow();
        var draft = ExchangeDataSourceVersion.draft(IdWorker.getId(), source.dataSourceId(), 3, ExchangeConfigSource.ONLINE,
                source.databaseType(), CredentialMode.CONFIG_REF, "saasforge.data-exchange.sources.current", "{}", "{}",
                source.tenantIsolationMode(), 1L, clock.instant().truncatedTo(ChronoUnit.MICROS));
        transactions.executeWithoutResult(status -> sources.createVersion(appId, draft));
        assertThatThrownBy(() -> transactions.executeWithoutResult(status -> {
            for (var plan : plans.reversed()) finalizer.restorePublication(caller, plan);
        })).hasMessage("EXCHANGE_INSTALLATION_PUBLICATION_STATE_CHANGED");
        for (var ref : replacements) {
            assertThat(finalizer.inspect(caller, ref).currentPublishedVersionId()).isEqualTo(ref.versionId());
            assertThat(candidates.find(ref).orElseThrow().status()).isEqualTo(ExchangeVersionStatus.PUBLISHED);
            assertThat(candidates.findRestoration(ref)).isEmpty();
        }
        assertThat(sources.findExactVersion(appId, owner.tenantId(), draft.dataSourceId(), draft.versionId())).contains(draft);
    }

    @ParameterizedTest
    @ValueSource(longs = {1, 2})
    void restorationRejectsConfigRevocationAfterValidationWithoutRestoringAnyMember(long appId) {
        var caller = context(appId);
        var owner = new NativeMetadataOwner(MetadataScope.TENANT, appId, 1L);
        var original = create(owner);
        publishAll(caller, original, false);
        var replacements = replaceAll(caller, owner, original);
        var plans = replacements.stream().map(ref -> finalizer.prepareRestoration(caller, ref,
                candidates.find(ref).orElseThrow().subjectDigest(), finalizer.inspect(caller, ref), access(caller.appId()).requireExecutionFence())).toList();
        var oldSource = candidates.find(original.getFirst()).orElseThrow();
        configRevisions.revoke(appId, oldSource.bindings().dataSource().configurationRevisionId(), clock.instant());
        assertThatThrownBy(() -> transactions.executeWithoutResult(status -> {
            for (var plan : plans.reversed()) finalizer.restorePublication(caller, plan);
        })).hasMessage("DATA_SOURCE_CONFIG_REVISION_REVOKED");
        for (var ref : replacements) {
            assertThat(finalizer.inspect(caller, ref).currentPublishedVersionId()).isEqualTo(ref.versionId());
            assertThat(candidates.findRestoration(ref)).isEmpty();
        }
    }

    @ParameterizedTest
    @ValueSource(longs = {1, 2})
    void withdrawingPinsPreservesEveryCurrentHeadWithoutInventingPreviousNativeVersions(long appId) {
        var caller = context(appId);
        for (var owner : List.of(new NativeMetadataOwner(MetadataScope.APP, appId, null), new NativeMetadataOwner(MetadataScope.TENANT, appId, 1L))) {
            var refs = create(owner);
            var heads = refs.stream().map(ref -> finalizer.inspect(caller, ref)).toList();
            for (var ref : refs) {
                var candidate = candidates.find(ref).orElseThrow();
                targetValidation.validate(caller, ref, candidate.subjectDigest(), access(caller.appId()).requireExecutionFence());
                approvals.submitCandidate(caller, ref, candidate.subjectDigest());
                approvals.recordCandidateDecision(caller, ref, candidate.subjectDigest(), new ExchangeInstallationApprovalService.DecisionRequest(
                        ExchangeCandidateReview.Outcome.APPROVED, true, "Actual pinned publication"));
                finalizer.finalizeApprovedCandidate(caller, ref, candidate.subjectDigest(), finalizer.inspect(caller, ref),
                        io.saasforge.dataexchange.application.release.ExchangeInstallationFinalizer.Disposition.PINNED, false);
            }
            var plans = refs.stream().map(ref -> finalizer.prepareRestoration(caller, ref, candidates.find(ref).orElseThrow().subjectDigest(),
                    finalizer.inspect(caller, ref), access(caller.appId()).requireExecutionFence())).toList();
            transactions.executeWithoutResult(status -> {
                for (var plan : plans.reversed()) {
                    var fact = finalizer.restorePublication(caller, plan);
                    assertThat(fact.plan().previous()).isNull();
                    assertThat(fact.after()).isEqualTo(heads.get(refs.indexOf(plan.ref())));
                    assertThat(finalizer.restorePublication(caller, plan)).isEqualTo(fact);
                }
            });
        }
    }

    @ParameterizedTest
    @ValueSource(longs = {1, 2})
    void preparesEnabledRestorationAsAWholeGraphAndOnlyCommitsConsumersAfterTheirProvidersAreRestored(long appId) {
        var caller = context(appId);
        var owner = new NativeMetadataOwner(MetadataScope.TENANT, appId, 1L);
        var original = create(owner);
        publishAll(caller, original, false);
        transactions.executeWithoutResult(status -> {
            queries.saveQuery(appId, queries.findForManagement(appId, 1L, original.get(1).resourceId()).orElseThrow().enable(clock.instant()));
            templates.saveTemplate(appId, templates.findForManagement(appId, 1L, original.getLast().resourceId()).orElseThrow().enable(clock.instant()));
        });
        var replacements = replaceAll(caller, owner, original);
        var plans = replacements.stream().map(ref -> finalizer.prepareRestoration(caller, ref,
                candidates.find(ref).orElseThrow().subjectDigest(), finalizer.inspect(caller, ref), access(caller.appId()).requireExecutionFence())).toList();
        assertThat(plans).allMatch(plan -> plan.restoreTarget().enabled());
        assertThatThrownBy(() -> finalizer.restorePublication(caller, plans.getLast())).hasMessage("DATA_SOURCE_CONFIG_VERSION_NOT_EXECUTABLE");
        assertThat(candidates.findRestoration(replacements.getLast())).isEmpty();
        transactions.executeWithoutResult(status -> {
            for (var plan : plans) finalizer.restorePublication(caller, plan);
        });
        for (var plan : plans) {
            assertThat(finalizer.inspect(caller, plan.ref()).enabled()).isTrue();
            assertThat(finalizer.inspect(caller, plan.ref()).currentPublishedVersionId()).isEqualTo(plan.previous().versionId());
        }
    }

    @ParameterizedTest
    @ValueSource(longs = {1, 2})
    void exactCurrentSelectionsReuseTheOriginalThreeNativeVersionsWithoutInventingCandidatesOrReviews(long appId) {
        var caller = context(appId);
        for (var owner : List.of(new NativeMetadataOwner(MetadataScope.APP, appId, null), new NativeMetadataOwner(MetadataScope.TENANT, appId, 1L))) {
            var refs = create(owner);
            publishAll(caller, refs, false);
            var sourceCode = sources.findForAcquisition(appId, refs.getFirst().resourceId()).orElseThrow().dataSourceCode();
            var queryCode = queries.findOwnedByCode(owner, "CANDIDATE_QUERY_" + refs.get(1).resourceId()).orElseThrow().queryCode();
            var templateCode = templates.findOwnedByCode(owner, "CANDIDATE_TEMPLATE_" + refs.getLast().resourceId()).orElseThrow().templateCode();
            var sourceContent = exactExports.exportDataSourceExact(caller,
                    new io.saasforge.metadata.installation.NativeMetadataSelection(owner, sourceCode, refs.getFirst().versionId()));
            var queryContent = exactExports.exportQueryExact(caller,
                    new io.saasforge.metadata.installation.NativeMetadataSelection(owner, queryCode, refs.get(1).versionId()));
            var templateContent = exactExports.exportTemplateExact(caller,
                    new io.saasforge.metadata.installation.NativeMetadataSelection(owner, templateCode, refs.getLast().versionId()));
            var source = targetValidation.preparePublishedSelection(caller, owner, ExchangeResourceType.DATA_SOURCE,
                    refs.getFirst().resourceId(), refs.getFirst().versionId(), 1L, false, access(caller.appId()).requireExecutionFence());
            var query = targetValidation.preparePublishedSelection(caller, owner, ExchangeResourceType.QUERY,
                    refs.get(1).resourceId(), refs.get(1).versionId(), 1L, false, access(caller.appId()).requireExecutionFence());
            var queryBinding = jdbc.queryForObject("select binding_digest from exchange_query_version_binding where app_id=? and query_version_id=?",
                    String.class, appId, refs.get(1).versionId());
            var queryTarget = new ExchangeCandidateBindings.QueryTarget(owner, query.resourceId(), query.versionId(), query.contentDigest(), queryBinding, null);
            var installationId = IdWorker.getId();
            var contents = List.of(sourceContent, queryContent, templateContent);
            for (int index = 0; index < refs.size(); index++) {
                var previous = refs.get(index);
                var installation = new NativeInstallationReference(installationId, 2,
                        io.saasforge.dataexchange.domain.common.ExchangeContentDigest.sha256(previous.type().name()));
                var selected = reuseSelections.prepare(caller, owner, installation, previous.type().name(), previous.type(), contents.get(index),
                        index < 2 ? source.dataSource() : null, index == 2 ? queryTarget : null, null, null, access(caller.appId()).requireExecutionFence()).orElseThrow();
                assertThat(selected.ref().versionId()).isEqualTo(previous.versionId());
                assertThat(selected.ref().resourceId()).isEqualTo(previous.resourceId());
                assertThat(selected.ref().preparation()).isEqualTo(installation);
                assertThat(reuseSelections.verify(caller, selected.ref(), access(caller.appId()).requireExecutionFence())).isEqualTo(selected);
                transactions.executeWithoutResult(status -> assertThat(reuseSelections.lock(caller, selected.ref())).isEqualTo(selected));
                assertThat(candidates.find(selected.ref())).isEmpty();
                assertThat(candidates.findReview(selected.ref())).isEmpty();
                assertThat(candidates.find(previous).orElseThrow().status()).isEqualTo(ExchangeVersionStatus.PUBLISHED);
                assertThat(finalizer.inspect(caller, previous)).isEqualTo(selected.head());
                assertThat(reuseSelections.prepare(caller, owner, installation, previous.type().name(), previous.type(), contents.get(index),
                        index < 2 ? source.dataSource() : null, index == 2 ? queryTarget : null, null, null, access(caller.appId()).requireExecutionFence())).contains(selected);
                assertThatThrownBy(() -> jdbc.update("delete from exchange_installation_reuse where preparation_key=?", selected.input().preparationKey()))
                        .hasMessageContaining("EXCHANGE_INSTALLATION_REUSE_IMMUTABLE");
            }
        }
    }

    @ParameterizedTest
    @ValueSource(longs = {1, 2})
    void namedSourceReusePinsAnExistingSupersededVersionAndRefusesChangedInputOrRevokedConfiguration(long appId) {
        var caller = context(appId);
        var owner = new NativeMetadataOwner(MetadataScope.TENANT, appId, 1L);
        var originals = create(owner);
        publishAll(caller, originals, false);
        var original = originals.getFirst();
        var code = sources.findForAcquisition(appId, original.resourceId()).orElseThrow().dataSourceCode();
        var content = exactExports.exportDataSourceExact(caller,
                new io.saasforge.metadata.installation.NativeMetadataSelection(owner, code, original.versionId()));
        replaceAll(caller, owner, originals);
        var selected = targetValidation.preparePublishedSelection(caller, owner, ExchangeResourceType.DATA_SOURCE,
                original.resourceId(), original.versionId(), 1L, false, access(caller.appId()).requireExecutionFence());
        var installation = new NativeInstallationReference(IdWorker.getId(), 2, "e".repeat(64));
        var reuse = reuseSelections.prepare(caller, owner, installation, "source", ExchangeResourceType.DATA_SOURCE, content,
                selected.dataSource(), null, null, original.versionId(), access(caller.appId()).requireExecutionFence()).orElseThrow();
        assertThat(reuse.head().currentPublishedVersionId()).isNotEqualTo(original.versionId());
        assertThat(reuse.ref().versionId()).isEqualTo(original.versionId());
        var changed = new io.saasforge.dataexchange.application.release.ExchangePortableContent.DataSource(content.parent(),
                content.sourceRevision(), content.source(), content.databaseType(), TenantIsolationMode.SQL_GUARD, content.resourcePolicyJson());
        assertThatThrownBy(() -> reuseSelections.prepare(caller, owner, installation, "source", ExchangeResourceType.DATA_SOURCE, changed,
                selected.dataSource(), null, null, original.versionId(), access(caller.appId()).requireExecutionFence())).hasMessage("EXCHANGE_INSTALLATION_RETRY_INPUT_CHANGED");
        assertThat(configRevisions.revoke(appId, selected.dataSource().configurationRevisionId(), clock.instant())).isTrue();
        assertThatThrownBy(() -> reuseSelections.verify(caller, reuse.ref(), access(caller.appId()).requireExecutionFence())).hasMessage("DATA_SOURCE_CONFIG_REVISION_REVOKED");
        assertThatThrownBy(() -> transactions.executeWithoutResult(status -> reuseSelections.lock(caller, reuse.ref())))
                .hasMessage("DATA_SOURCE_CONFIG_REVISION_REVOKED");
    }

    private void publishAll(io.saasforge.security.SecurityContext caller, List<ExchangeCandidateRef> refs, boolean replace) {
        for (var ref : refs) {
            var candidate = candidates.find(ref).orElseThrow();
            targetValidation.validate(caller, ref, candidate.subjectDigest(), access(caller.appId()).requireExecutionFence());
            approvals.submitCandidate(caller, ref, candidate.subjectDigest());
            approvals.recordCandidateDecision(caller, ref, candidate.subjectDigest(), new ExchangeInstallationApprovalService.DecisionRequest(
                    ExchangeCandidateReview.Outcome.APPROVED, true, "Actual graph restoration fixture"));
            finalizer.finalizeApprovedCandidate(caller, ref, candidate.subjectDigest(), finalizer.inspect(caller, ref),
                    io.saasforge.dataexchange.application.release.ExchangeInstallationFinalizer.Disposition.CURRENT, replace);
        }
    }

    private List<ExchangeCandidateRef> replaceAll(io.saasforge.security.SecurityContext caller, NativeMetadataOwner owner,
            List<ExchangeCandidateRef> original) {
        var appId = owner.appId();
        var oldSource = sources.findForAcquisition(appId, original.getFirst().resourceId()).orElseThrow();
        transactions.executeWithoutResult(status -> {
            sources.saveDataSource(appId, oldSource.enable(clock.instant()));
            if (owner.tenantId() == null) sources.saveGrant(new io.saasforge.dataexchange.domain.datasource.ExchangeDataSourceTenantGrant(
                    IdWorker.getId(), oldSource.dataSourceId(), 1L, 1L, clock.instant()));
        });
        var sourceBinding = candidates.find(original.getFirst()).orElseThrow().bindings().dataSource();
        var target = new ExchangeCandidateBindings.DataSourceTarget(owner, sourceBinding.resourceId(), sourceBinding.versionId(), sourceBinding.contentDigest(),
                sourceBinding.configurationRevisionId(), sourceBinding.configurationIdentityDigest(), sourceBinding.connectionSnapshotDigest(),
                sourceBinding.currentReference(), null);
        var installation = IdWorker.getId();
        var source = preparations.prepareDataSource(caller, owner, new NativeInstallationReference(installation, 4, "a".repeat(64)), "replacement-source",
                new io.saasforge.dataexchange.application.release.ExchangePortableContent.DataSource(
                    new io.saasforge.dataexchange.application.release.ExchangePortableContent.Parent(oldSource.dataSourceCode(), false), 2,
                    ExchangeConfigSource.ONLINE, "POSTGRESQL", TenantIsolationMode.TENANT_DEDICATED, "{}"), target, access(caller.appId()).requireExecutionFence());
        var oldQuery = queries.findOwnedByCode(owner, "CANDIDATE_QUERY_" + original.get(1).resourceId()).orElseThrow();
        var query = preparations.prepareQuery(caller, owner, new NativeInstallationReference(installation, 4, "b".repeat(64)), "replacement-query",
                new io.saasforge.dataexchange.application.release.ExchangePortableContent.Query(
                    new io.saasforge.dataexchange.application.release.ExchangePortableContent.Parent(oldQuery.queryCode(), false), 2,
                    ExchangeConfigSource.ONLINE, "select cast(4 as integer) as count", QueryDataScope.PLATFORM, "{}",
                    "[{\"name\":\"count\",\"type\":\"integer\",\"sensitive\":true}]", null,
                    new io.saasforge.dataexchange.application.release.ExchangePortableContent.Reference("EXCHANGE_DATA_SOURCE", owner.scope().name(),
                        owner.tenantId() == null ? null : caller.tenantContext().tenantCode(), oldSource.dataSourceCode(), 2), 17, 23), source.bindings().dataSource(), access(caller.appId()).requireExecutionFence());
        var oldTemplate = templates.findOwnedByCode(owner, "CANDIDATE_TEMPLATE_" + original.getLast().resourceId()).orElseThrow();
        var template = preparations.prepareTemplate(caller, owner, new NativeInstallationReference(installation, 4, "c".repeat(64)), "replacement-template",
                new io.saasforge.dataexchange.application.release.ExchangePortableContent.Template(
                    new io.saasforge.dataexchange.application.release.ExchangePortableContent.Parent(oldTemplate.templateCode(), false), 2,
                    ExchangeDirection.EXPORT, ExchangeConfigSource.ONLINE, ExchangeProcessingMode.DIRECT_WRITE, null,
                    new io.saasforge.dataexchange.application.release.ExchangePortableContent.Reference("EXCHANGE_QUERY_VERSION", owner.scope().name(),
                        owner.tenantId() == null ? null : caller.tenantContext().tenantCode(), oldQuery.queryCode(), 2), null, null, null, "{}", 31, 37),
                new ExchangeCandidateBindings.QueryTarget(owner, query.ref().resourceId(), query.ref().versionId(), query.contentDigest(), query.bindingDigest(), query.ref()), null, access(caller.appId()).requireExecutionFence());
        var refs = List.of(source.ref(), query.ref(), template.ref());
        publishAll(caller, refs, true);
        return refs;
    }

    private List<ExchangeCandidateRef> create(NativeMetadataOwner owner) {
        Long appId = owner.appId();
            Instant now = clock.instant().truncatedTo(ChronoUnit.MICROS);
            var scope = owner.tenantId() == null ? MetadataScope.APP : MetadataScope.TENANT;
            Long sourceId = IdWorker.getId(), sourceVersionId = IdWorker.getId(), queryId = IdWorker.getId(), queryVersionId = IdWorker.getId();
            Long templateId = IdWorker.getId(), templateVersionId = IdWorker.getId(), installationId = IdWorker.getId();
            var source = ExchangeDataSource.create(sourceId, owner.appId(), "CANDIDATE_SOURCE_" + sourceId, scope, owner.tenantId(), now).disable(now);
            var query = ExchangeQuery.create(queryId, owner.appId(), "CANDIDATE_QUERY_" + queryId, scope, owner.tenantId(), now).disable(now);
            var template = ExchangeTemplate.create(templateId, owner.appId(), "CANDIDATE_TEMPLATE_" + templateId, ExchangeDirection.EXPORT, scope, owner.tenantId(), now).disable(now);
            var sourceVersion = ExchangeDataSourceVersion.draft(sourceVersionId, sourceId, 1, ExchangeConfigSource.ONLINE,
                    "POSTGRESQL", CredentialMode.CONFIG_REF, "saasforge.data-exchange.sources.current", "{}", "{}", TenantIsolationMode.TENANT_DEDICATED, 1L, now).seal();
            var queryVersion = ExchangeQueryVersion.draft(queryVersionId, queryId, 1, ExchangeConfigSource.ONLINE,
                    "select cast(3 as integer) as count", QueryDataScope.PLATFORM, sourceId, sourceVersionId, sourceVersion.contentDigest(),
                    null, "{}", "[{\"name\":\"count\",\"type\":\"integer\",\"sensitive\":true}]", 17, 23, 1L, now).seal();
            var templateVersion = ExchangeTemplateVersion.draft(templateVersionId, templateId, 1, ExchangeConfigSource.ONLINE,
                    ExchangeProcessingMode.DIRECT_WRITE, null, queryVersionId, null, null, null, "{}", 31, 37, 1L, now).seal();
            var sourceRef = ref(owner, ExchangeResourceType.DATA_SOURCE, sourceId, sourceVersionId, installationId);
            var queryRef = ref(owner, ExchangeResourceType.QUERY, queryId, queryVersionId, installationId);
            var templateRef = ref(owner, ExchangeResourceType.TEMPLATE, templateId, templateVersionId, installationId);
            var captured = snapshots.capture(sourceVersion, new io.saasforge.dataexchange.application.port.SecretContext(
                    sourceId, sourceVersionId, owner.asMetadataOwner()));
            var revision = new io.saasforge.dataexchange.application.port.DataSourceConfigurationRevision(
                    IdWorker.getId(), appId, sourceId, sourceVersionId, sourceVersion.contentDigest(), scope, owner.tenantId(),
                    captured.currentReference(), captured.connectionSnapshotJson(), captured.configurationIdentityDigest(),
                    captured.secret(), 1L, now, null);
            var sourceBindings = sourceBindings(sourceRef, sourceVersion, revision, false);
            var queryBindings = new ExchangeCandidateBindings(queryRef, false, sourceBindings.dataSource(), null, null, null);
            var templateBindings = new ExchangeCandidateBindings(templateRef, false, null,
                    new ExchangeCandidateBindings.QueryTarget(owner, queryId, queryVersionId, queryVersion.contentDigest(), queryBindings.digest(), queryRef), null, null);
            transactions.executeWithoutResult(status -> {
                sources.saveDataSource(appId, source);
                queries.saveQuery(appId, query);
                templates.saveTemplate(appId, template);
                candidates.seal(sourceRef, sourceVersion, sourceBindings, 1L, now);
                configRevisions.save(revision);
                candidates.seal(queryRef, queryVersion, queryBindings, 1L, now);
                candidates.seal(templateRef, templateVersion, templateBindings, 1L, now);
            });
        return List.of(sourceRef, queryRef, templateRef);
    }

    private ExchangeCandidateBindings sourceBindings(ExchangeCandidateRef ref, ExchangeDataSourceVersion version,
            io.saasforge.dataexchange.application.port.DataSourceConfigurationRevision revision, boolean enabled) {
        return new ExchangeCandidateBindings(ref, enabled, new ExchangeCandidateBindings.DataSourceTarget(ref.owner(),
                ref.resourceId(), ref.versionId(), version.contentDigest(), revision.id(), revision.configurationIdentityDigest(),
                io.saasforge.dataexchange.domain.common.ExchangeContentDigest.sha256(revision.connectionSnapshotJson()),
                revision.currentReference(), ref), null, null, null);
    }

    private ExchangeCandidateRef ref(NativeMetadataOwner owner, ExchangeResourceType type, Long resource, Long version, Long installation) {
        return new ExchangeCandidateRef(owner, type, resource, version, new NativeInstallationReference(installation, 3,
                io.saasforge.dataexchange.domain.common.ExchangeContentDigest.sha256(type.name())), 1L, type.name());
    }
}
