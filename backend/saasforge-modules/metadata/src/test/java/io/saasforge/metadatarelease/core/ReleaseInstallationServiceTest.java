package io.saasforge.metadatarelease.core;

import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobProgressService;
import io.saasforge.asynctask.core.AsyncJobRequester;
import io.saasforge.asynctask.core.AsyncJobStatus;
import io.saasforge.asynctask.core.AsyncJobWorker;
import io.saasforge.asynctask.core.SubmitAsyncJobCommand;
import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.event.model.DomainEvent;
import io.saasforge.metadatarelease.adapter.async.MetadataReleaseInstallJobHandler;
import io.saasforge.metadatarelease.core.json.PortableArtifactJson;
import io.saasforge.metadatarelease.core.model.ArtifactKey;
import io.saasforge.metadatarelease.core.model.ArtifactRef;
import io.saasforge.metadatarelease.core.model.BindingSnapshot;
import io.saasforge.metadatarelease.core.model.MetadataValidationInput;
import io.saasforge.metadatarelease.core.model.InstallScope;
import io.saasforge.metadatarelease.core.model.InstallationState;
import io.saasforge.metadatarelease.core.model.InstalledArtifact;
import io.saasforge.metadatarelease.core.model.PortableArtifact;
import io.saasforge.metadatarelease.core.model.ReleaseAccess;
import io.saasforge.metadatarelease.core.model.ReleaseActor;
import io.saasforge.metadatarelease.core.model.ReleaseBundle;
import io.saasforge.metadatarelease.core.model.ValidationReport;
import io.saasforge.metadatarelease.port.EnvironmentBindingRepository;
import io.saasforge.metadatarelease.port.MetadataContributor;
import io.saasforge.metadatarelease.port.ReleaseInstallationRepository;
import io.saasforge.security.AppContext;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionOperations;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ReleaseInstallationServiceTest {

    private static final Long INSTALLATION_ID = 101L;
    private static final Long JOB_ID = 801L;
    private final PortableArtifactJson json = new PortableArtifactJson();
    private final Map<String, FakeContributor> contributors = new LinkedHashMap<>();
    private FakeRepository repository;
    private ReleasePreflightService preflight;
    private ReleaseInstallationService service;
    private final Map<ArtifactRef,io.saasforge.metadatarelease.core.model.PreparedArtifact> preparations = new LinkedHashMap<>();
    private final io.saasforge.metadatarelease.port.InstallationMaterialRepository materials = mock(io.saasforge.metadatarelease.port.InstallationMaterialRepository.class);
    private final io.saasforge.metadatarelease.port.PreparationExecutionPort executionPort = mock(io.saasforge.metadatarelease.port.PreparationExecutionPort.class);
    private final java.util.concurrent.atomic.AtomicBoolean transactionOpen = new java.util.concurrent.atomic.AtomicBoolean();
    private final java.time.Clock preparationClock = java.time.Clock.systemUTC();
    private final AtomicReference<DomainEvent> published = new AtomicReference<>();

    @BeforeEach
    void setUp() {
        PortableArtifact query = artifact("EXCHANGE_QUERY_VERSION", "sales-query", List.of());
        PortableArtifact dataset = artifact("BI_DATASET_VERSION", "sales-dataset", List.of(query.ref()));
        PortableArtifact report = artifact("REPORT_VERSION", "sales-report", List.of(dataset.ref()));
        ReleaseBundle bundle = bundle(List.of(report.ref()), List.of(query, dataset, report));
        configure(bundle);
    }

    private void configure(ReleaseBundle bundle) {
        repository = new FakeRepository(bundle);
        bundle.artifacts().forEach(value -> contributors.put(
                value.ref().key().resourceType(), new FakeContributor(value.ref().key().resourceType())));
        EnvironmentBindingRepository bindings = new FakeBindings();
        TransactionOperations transactions = new DirectTransactions();
        preflight = new ReleasePreflightService(
                contributors.values(), repository, bindings, json, transactions,new ReleaseBundleService(contributors.values()), org.mockito.Mockito.mock(io.saasforge.metadatarelease.port.LiveReleaseAuthorizationPort.class, org.mockito.Mockito.CALLS_REAL_METHODS));
        var coordinator = mock(InstallationPreparationCoordinator.class);
        when(coordinator.prepare(any(),anyLong(),anyLong(),anyLong(),org.mockito.ArgumentMatchers.anyInt(),any())).thenAnswer(call -> {
            ReleaseAccess caller = call.getArgument(0);
            ArtifactRef source = call.getArgument(5);
            var artifact = bundle.artifacts().stream().filter(value -> value.ref().equals(source)).findFirst().orElseThrow();
            var existing = preparations.get(source);
            if (existing != null) return existing;
            Map<ArtifactRef,io.saasforge.metadatarelease.core.model.PreparedArtifact.Reference> dependencies = new LinkedHashMap<>();
            artifact.dependencies().forEach(dependency -> dependencies.put(dependency,preparations.get(dependency).reference()));
            var executor = new ReleaseActor(PrincipalType.SYSTEM,null,"async-job:"+call.getArgument(3)+":attempt:"+call.getArgument(4));
            var material = io.saasforge.metadatarelease.core.model.InstallationMaterial.create(900L+preparations.size(),caller.appId(),caller.operationTenantId(),
                    call.getArgument(1),call.getArgument(2),artifact,new io.saasforge.metadata.installation.NativeMetadataOwner(io.saasforge.metadata.MetadataScope.APP,caller.appId(),null),
                    dependencies,Map.of(),Map.of(),caller.actor(),executor,preparationClock.instant());
            var prepared = contributors.get(source.key().resourceType()).prepare(new InstallScope(caller,call.getArgument(1),call.getArgument(2),executor),
                    new io.saasforge.metadatarelease.core.model.InstallInput(material,Optional.empty()));
            preparations.put(source,prepared);
            return prepared;
        });
        when(materials.prepared(any(),anyLong())).thenAnswer(call -> preparations.values().stream()
                .filter(value -> value.material().id().equals(call.getArgument(1))).findFirst());
        service = new ReleaseInstallationService(
                contributors.values(), repository, bindings, json, transactions,
                (event, context) -> {
                    published.set(event);
                    return null;
                },new ReleaseBundleService(contributors.values()),coordinator,materials,executionPort,preparationClock, org.mockito.Mockito.mock(io.saasforge.metadatarelease.port.LiveReleaseAuthorizationPort.class, org.mockito.Mockito.CALLS_REAL_METHODS));
    }

    @Test
    void preflightIncludesAttachmentDescriptorsInTheFrozenArtifactDigest() {
        var key = new ArtifactKey("REPORT_VERSION","APP","app-a",null,"attachment-report");
        var descriptor = new io.saasforge.metadatarelease.core.model.PortableAttachment("source","STATIC_ATTACHMENT","source.pdf",
                "application/pdf",0,io.saasforge.common.crypto.Sha256Digests.bytes(new byte[0]));
        var attachments = List.of(descriptor);
        var digest = json.artifactDigest(key,"source","1",1,"{}",List.of(),List.of(),List.of(),attachments);
        var ref = new ArtifactRef(key,"source","1",digest);
        var artifact = new PortableArtifact(ref,1,"{}",List.of(),List.of(),List.of(),attachments);
        configure(bundle(List.of(ref),List.of(artifact)));
        assertThat(preflight.preflight(access(),INSTALLATION_ID).state()).isEqualTo(InstallationState.READY_TO_INSTALL);
    }

    @Test
    void preflightRejectsHistoryOnlyBundleFormatInsteadOfPreparingIt() {
        var current = repository.bundle;
        var body = Map.of("schemaVersion",1,"originBundleKey",current.originBundleKey(),"roots",current.roots(),"artifacts",current.artifacts());
        configure(new ReleaseBundle(1,current.originBundleKey(),current.roots(),current.artifacts(),json.digestValue(body)));
        assertThatThrownBy(() -> preflight.preflight(access(),INSTALLATION_ID)).hasMessage("RELEASE_BUNDLE_SCHEMA_UNSUPPORTED");
    }

    @Test
    void installationCannotSilentlyOmitItsReadyEventPublisher() {
        assertThatThrownBy(() -> new ReleaseInstallationService(contributors.values(), repository,
                new FakeBindings(), json, new DirectTransactions(), null,new ReleaseBundleService(contributors.values()),mock(InstallationPreparationCoordinator.class),materials,executionPort,preparationClock, org.mockito.Mockito.mock(io.saasforge.metadatarelease.port.LiveReleaseAuthorizationPort.class, org.mockito.Mockito.CALLS_REAL_METHODS)))
                .isInstanceOf(NullPointerException.class).hasMessage("events");
    }

    @Test
    void scheduledJobInstallsDependencyClosureInOneExecution() {
        var artifacts = new ArrayList<PortableArtifact>();
        var datasets = new ArrayList<ArtifactRef>();
        for (int index = 0; index < 3; index++) {
            var query = artifact("EXCHANGE_QUERY_VERSION", "query-" + index, List.of());
            var dataset = artifact("BI_DATASET_VERSION", "dataset-" + index, List.of(query.ref()));
            artifacts.add(query);
            artifacts.add(dataset);
            datasets.add(dataset.ref());
        }
        var report = artifact("REPORT_VERSION", "report", datasets);
        artifacts.add(report);
        configure(bundle(List.of(report.ref()), artifacts));
        BatchRun run = batchRun(Clock.fixed(Instant.parse("2026-09-29T10:00:00Z"), ZoneOffset.UTC));

        assertThat(run.worker().runNext()).isTrue();

        assertThat(run.job().status()).isEqualTo(AsyncJobStatus.SUCCEEDED);
        assertThat(run.job().attempts()).isOne();
        assertThat(run.job().progressDescription()).isEqualTo("已安装 7/7 项");
        assertThat(run.job().resultPayload()).containsEntry("completedResources", 7).containsEntry("totalResources", 7);
        assertThat(repository.installation.state()).isEqualTo(InstallationState.READY);
        assertThat(repository.installed).hasSize(7);
        assertThat(contributors.get("EXCHANGE_QUERY_VERSION").installCount).hasValue(3);
        assertThat(contributors.get("BI_DATASET_VERSION").installCount).hasValue(3);
        assertThat(contributors.get("REPORT_VERSION").installCount).hasValue(1);
    }

    @Test
    void completedNativePreparationStillWaitsForHumanApprovalAndEmitsNoReadyEvent() {
        contributors.get("EXCHANGE_QUERY_VERSION").gates = java.util.Set.of(
                io.saasforge.metadatarelease.core.model.GateEvidence.Kind.VALIDATION,
                io.saasforge.metadatarelease.core.model.GateEvidence.Kind.APPROVAL);
        var checked = preflight.preflight(access(),INSTALLATION_ID);
        InstallationState state = InstallationState.INSTALLING;
        for (int i = 0; i < 3; i++) state = service.installNext(access(),INSTALLATION_ID,checked.planRevision(),JOB_ID,1);
        assertThat(state).isEqualTo(InstallationState.APPROVAL_REQUIRED);
        assertThat(repository.installed).hasSize(3);
        assertThat(service.progress(access(),INSTALLATION_ID,checked.planRevision(),JOB_ID).percent()).isLessThan(100);
        assertThat(published).hasValue(null);
    }

    @Test
    void lostNativeExecutionAtFinalFenceCannotCommitAMapping() {
        var checked = preflight.preflight(access(),INSTALLATION_ID);
        org.mockito.Mockito.doAnswer(call -> {
            if (!preparations.isEmpty() && Boolean.TRUE.equals(call.getArgument(1)))
                throw new IllegalStateException("METADATA_RELEASE_EXECUTION_NO_LONGER_CURRENT");
            return null;
        }).when(executionPort).requireCurrent(any(),org.mockito.ArgumentMatchers.anyBoolean());
        assertThatThrownBy(() -> service.installNext(access(),INSTALLATION_ID,checked.planRevision(),JOB_ID,1))
                .hasMessage("METADATA_RELEASE_EXECUTION_NO_LONGER_CURRENT");
        assertThat(repository.installed).isEmpty();
        assertThat(published).hasValue(null);
    }

    @Test
    void cancellationAfterOneResourceStopsBeforeInstallingItsDependents() {
        var run = batchRun(Clock.fixed(Instant.parse("2026-09-29T10:00:00Z"), ZoneOffset.UTC));
        contributors.get("EXCHANGE_QUERY_VERSION").afterInstall = () -> run.job().requestCancellation(run.clock().instant());

        run.worker().runNext();

        assertThat(run.job().status()).isEqualTo(AsyncJobStatus.CANCELLED);
        assertThat(repository.installed).hasSize(1);
        assertThat(contributors.get("BI_DATASET_VERSION").installCount).hasValue(0);
        assertThat(contributors.get("REPORT_VERSION").installCount).hasValue(0);
    }

    @Test
    void longBatchYieldsAtCheckpointAndResumesWithoutReinstallingCommittedResources() {
        Instant now = Instant.parse("2026-09-29T10:00:00Z");
        var time = new AtomicReference<>(now);
        Clock clock = new Clock() {
            public ZoneId getZone() { return ZoneOffset.UTC; }
            public Clock withZone(ZoneId zone) { return this; }
            public Instant instant() { return time.get(); }
        };
        var run = batchRun(clock);
        contributors.get("EXCHANGE_QUERY_VERSION").afterInstall = () -> time.set(now.plusSeconds(21));

        run.worker().runNext();

        assertThat(run.job().status()).isEqualTo(AsyncJobStatus.PENDING);
        assertThat(run.job().progressDescription()).isEqualTo("已安装 1/3 项");
        assertThat(repository.installed).hasSize(1);
        time.set(now.plusSeconds(22));
        run.worker().runNext();
        assertThat(run.job().status()).isEqualTo(AsyncJobStatus.SUCCEEDED);
        assertThat(run.job().retryAttempts()).isZero();
        assertThat(contributors.get("EXCHANGE_QUERY_VERSION").installCount).hasValue(1);
    }

    private BatchRun batchRun(Clock clock) {
        var checked = preflight.preflight(access(), INSTALLATION_ID);
        AsyncJob job = AsyncJob.create(new SubmitAsyncJobCommand(7L, 11L,
                MetadataReleaseInstallJobHandler.JOB_TYPE, MetadataReleaseInstallJobHandler.BIZ_TYPE,
                INSTALLATION_ID.toString(), Map.of("planRevision", Long.toString(checked.planRevision())), 3),
                JOB_ID, new AsyncJobRequester(PrincipalType.SYS_USER, 31L), "install-test", clock.instant());
        AsyncJobRepository jobs = mock(AsyncJobRepository.class);
        when(jobs.claimRunnable(any(), org.mockito.ArgumentMatchers.eq(1))).thenReturn(List.of(job));
        when(jobs.findById(7L, JOB_ID)).thenReturn(Optional.of(job));
        when(jobs.findById(7L, 11L, JOB_ID)).thenReturn(Optional.of(job));
        when(jobs.updateIfVersionMatches(any(), anyLong())).thenReturn(true);
        var handler = new MetadataReleaseInstallJobHandler(service, (task, id) -> access(), clock,
                new AsyncJobProgressService(jobs, clock));
        return new BatchRun(job, new AsyncJobWorker(jobs, List.of(handler), clock, Duration.ofSeconds(1)), clock);
    }

    private record BatchRun(AsyncJob job, AsyncJobWorker worker, Clock clock) { }

    @Test
    void readyRequiresEveryDependencyAndReusesCommittedStep() {
        ReleasePreflightService.PreflightResult checked = preflight.preflight(access(), INSTALLATION_ID);
        assertThat(checked.state()).isEqualTo(InstallationState.READY_TO_INSTALL);

        InstallationState first = service.installNext(
                access(), INSTALLATION_ID, checked.planRevision(), JOB_ID,1);

        assertThat(first).isEqualTo(InstallationState.INSTALLING);
        ArtifactRef query = repository.bundle.artifacts().stream()
                .map(PortableArtifact::ref)
                .filter(ref -> ref.key().resourceType().equals("EXCHANGE_QUERY_VERSION"))
                .findFirst().orElseThrow();
        assertThat(repository.findInstalled(11L, INSTALLATION_ID, query)).isPresent();

        service.installNext(access(), INSTALLATION_ID, checked.planRevision(), JOB_ID,1);
        service.installNext(access(), INSTALLATION_ID, checked.planRevision(), JOB_ID,1);

        assertThat(contributors.get("EXCHANGE_QUERY_VERSION").installCount).hasValue(1);
        assertThat(repository.installation.state()).isEqualTo(InstallationState.READY);
        assertThat(repository.findInstalled(11L, INSTALLATION_ID)).hasSize(3);
        assertThat(published.get().eventType())
                .isEqualTo(ReleaseInstallationService.READY_EVENT_TYPE);
        assertThat(published.get().payload()).containsEntry(
                "installationId", INSTALLATION_ID.toString());

        published.set(null);
        assertThat(service.installNext(
                access(), INSTALLATION_ID, checked.planRevision(), JOB_ID,1))
                .isEqualTo(InstallationState.READY);
        assertThat(contributors.values())
                .allMatch(contributor -> contributor.installCount.get() == 1);
        assertThat(published).hasValue(null);
    }

    @Test
    void changedLeafEvidenceRequiresAnotherPreflightBeforeAnyWrite() {
        ReleasePreflightService.PreflightResult checked = preflight.preflight(access(), INSTALLATION_ID);
        contributors.get("EXCHANGE_QUERY_VERSION").evidenceRevision.incrementAndGet();

        assertThatThrownBy(() -> service.installNext(
                access(), INSTALLATION_ID, checked.planRevision(), JOB_ID,1))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("METADATA_RELEASE_PREFLIGHT_DRIFT");

        assertThat(repository.findInstalled(11L, INSTALLATION_ID)).isEmpty();
    }

    @Test
    void appIsolationAndUnknownContributorAreRejectedDuringPreflight() {
        assertThatThrownBy(() -> preflight.preflight(access(12L, "app-b"), INSTALLATION_ID))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("METADATA_RELEASE_INSTALLATION_NOT_FOUND");

        contributors.remove("REPORT_VERSION");
        ReleasePreflightService unknown = new ReleasePreflightService(
                contributors.values(), repository, new FakeBindings(), json,
                new DirectTransactions(),new ReleaseBundleService(contributors.values()), org.mockito.Mockito.mock(io.saasforge.metadatarelease.port.LiveReleaseAuthorizationPort.class, org.mockito.Mockito.CALLS_REAL_METHODS));
        assertThatThrownBy(() -> unknown.preflight(access(), INSTALLATION_ID))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("UNSUPPORTED_DEPENDENCY_TYPE");
    }

    @Test
    void normalAdmissionRequiresAReadySetAndRejectsRevokedResources() {
        ReleaseAdmissionService admissions = new ReleaseAdmissionService(repository);
        repository.admission = new ReleaseInstallationRepository.AdmissionRecord(
                INSTALLATION_ID, 7L, 2, 2, InstallationState.INSTALLING,
                "REPORT_VERSION", 201L, false, true);

        admissions.require(access(), INSTALLATION_ID, "REPORT_VERSION", 201L, true);
        assertThatThrownBy(() -> admissions.require(
                access(), INSTALLATION_ID, "REPORT_VERSION", 201L, false))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("METADATA_RELEASE_INSTALLATION_NOT_READY");

        repository.admission = new ReleaseInstallationRepository.AdmissionRecord(
                INSTALLATION_ID, 7L, 2, 2, InstallationState.READY,
                "REPORT_VERSION", 201L, true, false);
        assertThatThrownBy(() -> admissions.require(
                access(), INSTALLATION_ID, "REPORT_VERSION", 201L, false))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("METADATA_RELEASE_RESOURCE_REVOKED");
    }

    @Test
    void candidateValidationCannotUseAnotherOperationTenantsInstallation() {
        var admissions = new ReleaseAdmissionService(repository);
        repository.admission = new ReleaseInstallationRepository.AdmissionRecord(
                INSTALLATION_ID, 7L, 2, 2, InstallationState.INSTALLING, "REPORT_VERSION", 201L, false, true);
        assertThatThrownBy(() -> admissions.require(access(1L,"app-1",8L),INSTALLATION_ID,"REPORT_VERSION",201L,true))
                .hasMessage("METADATA_RELEASE_INSTALLATION_SCOPE_DENIED");
    }

    @Test
    void savedHistoryOnlyBundlesCannotAdmitCurrentNativeExecution() {
        var current = repository.bundle;
        configure(new ReleaseBundle(1,current.originBundleKey(),current.roots(),current.artifacts(),current.bundleDigest()));
        repository.admission = new ReleaseInstallationRepository.AdmissionRecord(
                INSTALLATION_ID, 7L, 1, 1, InstallationState.READY, "REPORT_VERSION", 201L, true, true);
        assertThatThrownBy(() -> new ReleaseAdmissionService(repository).require(access(),INSTALLATION_ID,"REPORT_VERSION",201L,false))
                .hasMessage("METADATA_RELEASE_HISTORICAL_INSTALLATION_READ_ONLY");
    }

    @Test
    void publishedAppMetadataCanAdmitAnotherAuthorizedRuntimeTenant() {
        repository.admission = new ReleaseInstallationRepository.AdmissionRecord(
                INSTALLATION_ID, 7L, 2, 2, InstallationState.READY,
                "REPORT_VERSION", 201L, true, true);
        new ReleaseAdmissionService(repository).require(
                access(1L, "app-1", 8L), INSTALLATION_ID, "REPORT_VERSION", 201L, false);
    }

    private PortableArtifact artifact(String type, String code, List<ArtifactRef> dependencies) {
        ArtifactKey key = new ArtifactKey(type, "APP", "app-a", null, code);
        String payload = json.canonicalJson(Map.of("code", code));
        String digest = json.artifactDigest(key, "dev", "1", 1, payload, dependencies, List.of(), List.of(), java.util.List.of());
        return new PortableArtifact(
                new ArtifactRef(key, "dev", "1", digest), 1, payload,
                dependencies, List.of(), List.of(), java.util.List.of());
    }

    private ReleaseBundle bundle(List<ArtifactRef> roots, List<PortableArtifact> artifacts) {
        String originBundleKey = json.digestValue(roots);
        List<PortableArtifact> canonicalArtifacts = artifacts.stream()
                .sorted(java.util.Comparator.comparing(
                        PortableArtifact::ref, ArtifactRef.IDENTITY_COMPARATOR))
                .toList();
        String digest = json.digestValue(Map.of(
                "schemaVersion", 2,
                "originBundleKey", originBundleKey,
                "roots", roots,
                "artifacts", canonicalArtifacts));
        return new ReleaseBundle(2, originBundleKey, roots, canonicalArtifacts, digest);
    }

    private static ReleaseAccess access() {
        return access(11L, "app-a");
    }

    private static ReleaseAccess access(Long appId, String appCode) {
        return access(appId,appCode,7L);
    }

    private static ReleaseAccess access(Long appId, String appCode,Long tenantId) {
        SecurityContext context = new SecurityContext(
                new TenantContext(tenantId, "tenant-"+tenantId, "INTERNAL", "Tenant", 1L),
                new AppContext(appId, appCode, "App", 1L),
                new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, 31L, "operator", "INTERNAL"),
                Set.of("platform-admin"), Set.of("metadata-release:installation:install"),
                List.of(), "trace-release");
        return new ReleaseAccess(appId, appCode, tenantId,
                new ReleaseActor(PrincipalType.SYS_USER, 31L, null), context);
    }

    private final class FakeContributor implements MetadataContributor {
        @Override
        public io.saasforge.metadatarelease.core.model.MetadataTypeDescriptor descriptor() {
            return new io.saasforge.metadatarelease.core.model.MetadataTypeDescriptor(
                    resourceType(), resourceType(), java.util.Set.of("APP"), 1, "2",
                    io.saasforge.metadatarelease.core.model.MetadataTypeDescriptor.PreparationMode.NATIVE_CANDIDATE,
                    io.saasforge.metadatarelease.core.model.MetadataTypeDescriptor.RollbackMode.NATIVE_GUARDED);
        }

        private final String resourceType;
        private java.util.Set<io.saasforge.metadatarelease.core.model.GateEvidence.Kind> gates = java.util.Set.of(io.saasforge.metadatarelease.core.model.GateEvidence.Kind.VALIDATION);
        private final AtomicInteger installCount = new AtomicInteger();
        private final AtomicInteger evidenceRevision = new AtomicInteger();
        private Runnable afterInstall = () -> { };

        private FakeContributor(String resourceType) {
            this.resourceType = resourceType;
        }

        @Override
        public String resourceType() {
            return resourceType;
        }

        @Override
        public PortableArtifact export(ReleaseAccess access, io.saasforge.metadatarelease.core.model.ExportRequest request) {
            throw new UnsupportedOperationException();
        }

        @Override
        public ValidationReport validate(InstallScope scope, MetadataValidationInput input) {
            return new ValidationReport(List.of(), json.digestValue(Map.of(
                    "source", input.artifact().ref(),
                    "targetRevision", evidenceRevision.get())));
        }

        @Override
        public io.saasforge.metadatarelease.core.model.PreparedArtifact prepare(InstallScope scope, io.saasforge.metadatarelease.core.model.InstallInput input) {
            assertThat(transactionOpen).isFalse();
            int ordinal = installCount.incrementAndGet();
            afterInstall.run();
            var material = input.material();
            var candidate = new io.saasforge.metadatarelease.core.model.NativeCandidateRef(material.id(),material.installationId(),material.planRevision(),
                    material.artifact().ref(),material.owner(),material.materialDigest(),1000L+ordinal,2000L+ordinal,
                    new io.saasforge.metadata.installation.NativeMetadataRevision.Counter(1),json.digestValue(Map.of("source",material.artifact().ref(),"ordinal",ordinal)));
            var validation = validate(scope,input.nativeValidationInput());
            var initial = new io.saasforge.metadatarelease.core.model.PreparedArtifact(material,descriptor().preparationMode(),candidate,
                    gates,List.of(),validation);
            var now = preparationClock.instant();
            var proof = new io.saasforge.metadatarelease.core.model.GateEvidence(5000L+ordinal,
                    io.saasforge.metadatarelease.core.model.GateEvidence.Kind.VALIDATION,initial.subject(),
                    io.saasforge.metadatarelease.core.model.GateEvidence.Outcome.PASSED,"test-native-v1",scope.executor(),now,now.plusSeconds(600),validation.evidenceDigest());
            return new io.saasforge.metadatarelease.core.model.PreparedArtifact(material,initial.mode(),candidate,initial.requiredGates(),List.of(proof),validation);
        }

        @Override
        public ValidationReport verify(InstallScope scope, io.saasforge.metadatarelease.core.model.PreparedArtifact artifact) {
            return new ValidationReport(List.of(),json.digestValue(artifact.reference()));
        }

    }

    private static final class FakeBindings implements EnvironmentBindingRepository {
        @Override public List<RequirementOwner> requirementOwners(Long appId, Long installationId, String logicalKey) {
            return List.of(new RequirementOwner(new io.saasforge.metadatarelease.core.model.ArtifactKey("EXCHANGE_QUERY_VERSION", "APP", "app-" + appId, null, "query"), requirements(appId, installationId, logicalKey)));
        }

        @Override public java.util.Optional<Long> operationTenantId(Long appId, Long installationId) { return java.util.Optional.of(7L); }

        @Override
        public List<io.saasforge.metadatarelease.core.model.EnvironmentRequirement> requirements(Long appId, Long installationId, String logicalKey) {
            return List.of();
        }

        @Override
        public InstallationBindingState lockInstallation(Long appId, Long installationId) {
            throw new UnsupportedOperationException();
        }

        @Override
        public List<BindingSnapshot> currentBindings(Long appId, Long installationId) {
            return List.of();
        }

        @Override
        public Long createVariant(ReleaseAccess access, Long sourceInstallationId,
                                  String bindingSetDigest, String contentDigest,
                                  List<BindingSnapshot> copiedBindings,
                                  java.time.Instant createdAt) {
            throw new UnsupportedOperationException();
        }

        @Override
        public BindingSnapshot append(ReleaseAccess access, Long installationId,
                                      String logicalKey, io.saasforge.metadatarelease.core.model.ResolvedBinding target, String bindingDigest,
                                      String bindingSetDigest, String contentDigest,
                                      long expectedRevision, java.time.Instant createdAt) {
            throw new UnsupportedOperationException();
        }

        @Override
        public java.util.Optional<io.saasforge.metadatarelease.port.EnvironmentBindingRepository.CurrentBindingAccess> findCurrentBinding(Long appId, Long bindingRevisionId) {
                return java.util.Optional.empty();
            }
    }

    private final class DirectTransactions implements TransactionOperations {
        @Override
        public <T> T execute(TransactionCallback<T> action) {
            assertThat(transactionOpen.compareAndSet(false,true)).isTrue();
            try { return action.doInTransaction(new SimpleTransactionStatus()); }
            finally { transactionOpen.set(false); }
        }
    }

    private static final class FakeRepository implements ReleaseInstallationRepository {
        @Override
        public boolean hasFormalApplication(Long appId, Long installationId) { return false; }
        private final ReleaseBundle bundle;
        private InstallationRecord installation;
        private PreflightSnapshot preflight;
        private final Map<ArtifactRef, InstalledArtifact> installed = new LinkedHashMap<>();
        private final Map<ArtifactRef, Long> stepVersions = new LinkedHashMap<>();
        private final Set<ArtifactRef> running = new java.util.LinkedHashSet<>();
        private AdmissionRecord admission;

        private FakeRepository(ReleaseBundle bundle) {
            this.bundle = bundle;
            this.installation = new InstallationRecord(
                    INSTALLATION_ID, 11L, 21L, InstallationState.RECEIVED,
                    0L, null, EnvironmentBindingService.bindingSetDigest(List.of()),
                    "c".repeat(64), 0L, 7L);
        }

        @Override
        public Optional<InstallationRecord> findInstallation(Long appId, Long installationId) {
            return installation.appId().equals(appId) && installation.id().equals(installationId)
                    ? Optional.of(installation) : Optional.empty();
        }

        @Override
        public ReleaseBundle loadBundle(Long appId, Long bundleId) {
            if (!installation.appId().equals(appId) || !installation.bundleId().equals(bundleId)) {
                throw new IllegalArgumentException("METADATA_RELEASE_BUNDLE_NOT_FOUND");
            }
            return bundle;
        }

        @Override
        public Optional<PreflightSnapshot> findPreflight(Long appId, Long installationId, long planRevision) {
            return preflight != null && preflight.planRevision() == planRevision
                    ? Optional.of(preflight) : Optional.empty();
        }

        @Override
        public void replacePreflight(ReleaseAccess access, Long installationId,
                                     long expectedInstallationVersion, PreflightSnapshot snapshot,
                                     List<ArtifactRef> orderedArtifacts) {
            this.preflight = snapshot;
            this.stepVersions.clear();
            orderedArtifacts.forEach(ref -> stepVersions.put(ref, 0L));
            this.installation = new InstallationRecord(
                    installation.id(), installation.appId(), installation.bundleId(),
                    InstallationState.READY_TO_INSTALL, snapshot.planRevision(),
                    snapshot.planDigest(), installation.bindingSetDigest(),
                    installation.contentDigest(), installation.versionNo() + 1, 7L);
        }

        @Override
        public Optional<InstallationStep> findNextReadyStep(Long appId, Long installationId,
                                                            long planRevision) {
            return bundle.artifacts().stream()
                    .filter(artifact -> !installed.containsKey(artifact.ref()))
                    .filter(artifact -> installed.keySet().containsAll(artifact.dependencies()))
                    .findFirst()
                    .map(artifact -> new InstallationStep(
                            1L, artifact.ref(), stepVersions.get(artifact.ref())));
        }

        @Override
        public boolean claimStep(InstallScope scope, InstallationStep step, Long jobId, int jobAttempt) {
            String resourceKey = step.source().versionIdentity();
            long expectedRevision = step.versionNo();
            ArtifactRef source = stepVersions.keySet().stream()
                    .filter(ref -> ref.versionIdentity().equals(resourceKey)).findFirst().orElseThrow();
            if (running.contains(source) || stepVersions.get(source) != expectedRevision) {
                return false;
            }
            running.add(source);
            stepVersions.put(source, expectedRevision + 1);
            installation = withState(InstallationState.INSTALLING);
            return true;
        }

        @Override
        public void recordInstalled(InstallScope scope, InstalledArtifact artifact, StepClaim claim) {
            installed.put(artifact.source(), artifact);
            running.remove(artifact.source());
            stepVersions.computeIfPresent(artifact.source(), (ignored, value) -> value + 1);
        }

        @Override public void updatePreparationState(InstallScope scope, InstallationState state) {
            installation = withState(state);
        }

        @Override
        public Optional<InstalledArtifact> findInstalled(Long appId, Long installationId,
                                                         ArtifactRef source) {
            return Optional.ofNullable(installed.get(source));
        }

        @Override
        public List<InstalledArtifact> findInstalled(Long appId, Long installationId) {
            return List.copyOf(installed.values());
        }

        @Override
        public void failStep(InstallScope scope, StepClaim claim,
                             String errorCode, String errorMessage) {
            running.remove(claim.source());
        }

        @Override
        public InstallationState completeInstallation(InstallScope scope,
                                                       String releaseDomain,
                                                       String setDigest) {
            installation = withState(InstallationState.READY);
            return installation.state();
        }

        @Override
        public Optional<AdmissionRecord> findAdmission(Long appId, Long bindingId,
                                                       String resourceType,
                                                       Long localVersionId) {
            return Optional.ofNullable(admission)
                    .filter(value -> value.resourceType().equals(resourceType))
                    .filter(value -> value.localVersionId().equals(localVersionId));
        }

        private InstallationRecord withState(InstallationState state) {
            return new InstallationRecord(
                    installation.id(), installation.appId(), installation.bundleId(), state,
                    installation.planRevision(), installation.planDigest(),
                    installation.bindingSetDigest(), installation.contentDigest(),
                    installation.versionNo() + 1, 7L);
        }

        @Override
        public java.util.Map<Long, io.saasforge.metadatarelease.port.ReleaseInstallationRepository.PublicationSummary> findPublicationSummaries(
                    Long appId, java.util.List<Long> installationIds, String environmentCode, boolean rolloutReadable
            ) {
                return java.util.Map.of();
            }

        @Override
        public java.util.List<io.saasforge.metadatarelease.port.ReleaseInstallationRepository.InstallationRecord> findInstallations(Long appId, Long operationTenantId) {
                return java.util.List.of();
            }

        @Override
        public long countInstallations(Long appId, Long operationTenantId) {
                throw new UnsupportedOperationException("Installation pagination is not implemented");
            }

        @Override
        public java.util.List<io.saasforge.metadatarelease.port.ReleaseInstallationRepository.InstallationRecord> findInstallationPage(Long appId, Long operationTenantId, long offset, int limit) {
                throw new UnsupportedOperationException("Installation pagination is not implemented");
            }

        @Override
        public java.util.Optional<io.saasforge.metadatarelease.port.ReleaseInstallationRepository.ReadySet> findReadySet(Long appId, Long installationId) {
                return java.util.Optional.empty();
            }
    }
}
