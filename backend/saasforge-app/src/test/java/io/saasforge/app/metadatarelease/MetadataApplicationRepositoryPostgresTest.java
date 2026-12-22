package io.saasforge.app.metadatarelease;


import tools.jackson.databind.ObjectMapper;
import io.saasforge.app.metadatarelease.adapter.SessionValidatedReleaseAuthorizationAdapter;
import io.saasforge.authsession.application.RefreshSessionService;
import io.saasforge.authsession.domain.RefreshSession;
import io.saasforge.authsession.domain.RefreshClientType;
import io.saasforge.iam.application.IamAuthenticationService;
import io.saasforge.iam.core.access.IamPermission;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.iam.core.access.IamPermissionType;
import io.saasforge.iam.core.access.IamPermissionStatus;
import io.saasforge.iam.core.access.IamApiKeyPermissionRiskLevel;
import io.saasforge.iam.port.IamAccessRepository;
import io.saasforge.metadata.installation.MetadataMaintenanceActor;
import io.saasforge.metadatarelease.port.LiveReleaseAuthorizationPort;
import io.saasforge.metadatarelease.core.application.MetadataApplicationPermissions;
import io.saasforge.security.AppContextResolver;
import io.saasforge.metadatarelease.adapter.persistence.mybatis.MetadataApplicationMapper;
import io.saasforge.metadatarelease.adapter.persistence.mybatis.MybatisMetadataApplicationRepository;
import io.saasforge.metadatarelease.core.application.MetadataApplicationDigest;
import io.saasforge.metadatarelease.core.application.MetadataApplicationRegistry;
import io.saasforge.metadatarelease.core.application.MetadataApplicationService;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.Confirm;
import io.saasforge.metadatarelease.core.model.ArtifactKey;
import io.saasforge.metadatarelease.core.model.ArtifactRef;
import io.saasforge.metadatarelease.core.model.InstallationState;
import io.saasforge.metadatarelease.core.model.InstalledArtifact;
import io.saasforge.metadatarelease.core.model.PortableArtifact;
import io.saasforge.metadatarelease.core.model.ReleaseBundle;
import io.saasforge.metadatarelease.port.MetadataApplicationContributor;
import io.saasforge.metadatarelease.port.InstallationMaterialRepository;
import io.saasforge.metadatarelease.core.model.PreparedArtifact;
import io.saasforge.metadatarelease.core.model.ValidationReport;
import io.saasforge.metadatarelease.port.MetadataApplicationRoutePort;
import io.saasforge.metadatarelease.port.MetadataApplicationUsagePort;
import io.saasforge.metadatarelease.port.ReleaseInstallationRepository;
import io.saasforge.security.AuthenticationMethod;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.Clock;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicLong;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.Action;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.AppliedItem;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.ExistingHead;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.HistoryEntry;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.ItemPlan;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.NativeVersion;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.Operation;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.Preview;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.Receipt;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.ResourceKey;
import io.saasforge.metadatarelease.core.model.ReleaseAccess;
import io.saasforge.metadatarelease.core.model.ReleaseActor;
import io.saasforge.metadatarelease.port.MetadataApplicationRepository;
import io.saasforge.metadatarelease.port.MetadataApplicationRepository.StoredPreview;
import io.saasforge.metadatarelease.port.MetadataApplicationRepository.StoredReceipt;
import io.saasforge.security.AppContext;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import org.apache.ibatis.mapping.Environment;
import org.apache.ibatis.session.Configuration;
import org.apache.ibatis.session.SqlSessionFactoryBuilder;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.SqlSessionTemplate;
import org.mybatis.spring.transaction.SpringManagedTransactionFactory;
import org.postgresql.ds.PGSimpleDataSource;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Testcontainers(disabledWithoutDocker = true)
class MetadataApplicationRepositoryPostgresTest {
    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:16-alpine");
    private static final String DIGEST = "a".repeat(64);
    private static final Instant NOW = Instant.parse("2026-09-28T00:00:00Z");
    private JdbcTemplate jdbc;
    private TransactionTemplate transactions;
    private MetadataApplicationRepository repository;
    private LiveReleaseAuthorizationPort authorization;

    @BeforeEach
    void setup() throws Exception {
        var source = new PGSimpleDataSource();
        source.setURL(POSTGRES.getJdbcUrl()); source.setUser(POSTGRES.getUsername()); source.setPassword(POSTGRES.getPassword());
        jdbc = new JdbcTemplate(source);
        jdbc.execute("drop schema public cascade"); jdbc.execute("create schema public");
        io.saasforge.testsupport.PlatformSchemaFixture.initialize(source);
        io.saasforge.testsupport.PlatformSchemaFixture.seedScope(source, 1L, 9L);
        io.saasforge.testsupport.PlatformSchemaFixture.seedScope(source, 2L, 9L);
        CurrentMetadataFixture.installation(jdbc, 1L, 7L,9L);
        CurrentMetadataFixture.installation(jdbc, 2L, 8L,9L);
        jdbc.execute("create table test_native_head(app_id bigint, id bigint, version bigint, primary key(app_id,id))");
        jdbc.execute("insert into test_native_head select a, r, 0 from generate_series(1,2) a cross join generate_series(100,103) r");
        transactions = new TransactionTemplate(new DataSourceTransactionManager(source));
        transactions.setTimeout(30);
        var configuration = new Configuration(new Environment("test", new SpringManagedTransactionFactory(), source));
        configuration.addMapper(MetadataApplicationMapper.class);
        var session = new SqlSessionTemplate(new SqlSessionFactoryBuilder().build(configuration));
        repository = new MybatisMetadataApplicationRepository(session.getMapper(MetadataApplicationMapper.class), new tools.jackson.databind.json.JsonMapper().rebuild().findAndAddModules().build());
        authorization = currentAuthorization();
    }

    @Test
    void persistsImmutableScopedPreviewReceiptItemsAndRejectsActorMismatch() {
        for (long app : List.of(1L, 2L)) {
            var access = access(app);
            var preview = preview(app);
            transactions.executeWithoutResult(status -> repository.insertPreview(access, preview));
            transactions.executeWithoutResult(status -> repository.insertReceipt(access, receipt(app)));
            assertThat(repository.findPreview(access(app), preview.preview().id())).contains(preview);
            assertThat(repository.findReceipt(access(app), 2000L + app)).contains(receipt(app));
            assertThat(repository.history(access(app), app + 6, 0, 20, null)).containsExactly(HistoryEntry.current(receipt(app).receipt()));
            assertThat(repository.count(access(app), app + 6, "request")).isEqualTo(1);
            assertThat(repository.findReceipt(access(3-app), 2000L + app)).isEmpty();
            assertThat(repository.findPreview(access(3-app), preview.preview().id())).isEmpty();
        }
        assertThatThrownBy(() -> jdbc.update("update metadata_release_application set reason='changed'"))
                .hasMessageContaining("immutable");
        assertThatThrownBy(() -> jdbc.update("delete from metadata_release_application_item"))
                .hasMessageContaining("immutable");
        var invalid = new StoredReceipt(receipt(1).receipt(), "other", 999L, 1001L, "reason");
        assertThatThrownBy(() -> transactions.executeWithoutResult(s -> repository.insertReceipt(access(1), invalid)))
                .hasMessageContaining("ACTOR_MISMATCH");
    }

    @Test
    void freshSchemaRejectsUnsupportedOrMissingApplicationSnapshotVersions() {
        for (long app : List.of(1L, 2L)) {
            var preview = preview(app);
            transactions.executeWithoutResult(status -> repository.insertPreview(access(app), preview));
            String changedVersion = """
                    insert into metadata_release_application_preview
                    select (jsonb_populate_record(null::metadata_release_application_preview,
                        to_jsonb(current_row) || jsonb_build_object('schema_version', ?::integer))).*
                    from metadata_release_application_preview current_row where app_id=? and id=?
                    """;
            assertThatThrownBy(() -> jdbc.update(changedVersion, 1, app, preview.preview().id()))
                    .hasMessageContaining("METADATA_APPLICATION_SCHEMA_UNSUPPORTED");
            assertThatThrownBy(() -> jdbc.update(changedVersion, null, app, preview.preview().id()))
                    .hasMessageContaining("METADATA_APPLICATION_SCHEMA_UNSUPPORTED");
            assertThatThrownBy(() -> jdbc.update("""
                    insert into metadata_release_application_preview
                    select (jsonb_populate_record(null::metadata_release_application_preview,
                        to_jsonb(current_row) || jsonb_build_object('snapshot_json', '{}'::jsonb))).*
                    from metadata_release_application_preview current_row where app_id=? and id=?
                    """, app, preview.preview().id()))
                    .hasMessageContaining("METADATA_APPLICATION_PREVIEW_FACT_MISMATCH");
            assertThat(repository.findPreview(access(app), preview.preview().id())).contains(preview);
            assertThat(repository.history(access(app), app + 6, 0, 20, null)).isEmpty();
        }
    }

    @Test
    void rollbackLeavesAllNativeHeadsAndReceiptsUnchanged() {
        transactions.executeWithoutResult(s -> repository.insertPreview(access(1), preview(1)));
        assertThatThrownBy(() -> transactions.executeWithoutResult(status -> {
            repository.lockRequest(access(1), "request"); repository.lockInstallation(access(1), 7L);
            jdbc.update("update test_native_head set version=1 where app_id=1 and id=100");
            repository.insertReceipt(access(1), receipt(1));
            throw new IllegalStateException("TEST_COMPILE_FAILED");
        })).hasMessage("TEST_COMPILE_FAILED");
        assertThat(jdbc.queryForObject("select version from test_native_head where app_id=1 and id=100", Long.class)).isZero();
        assertThat(repository.findByKey(access(1), "request")).isEmpty();
        assertThat(jdbc.queryForObject("select count(*) from metadata_release_application_item", Long.class)).isZero();
    }

    @Test
    void contributorFailureRollsBackEntireOrchestrationIncludingFinalizationAndReceipts() {
        var service = applicationService(true);
        var preview = service.previewApply(access(1), 7L);
        assertThatThrownBy(() -> service.apply(access(1), 7L, new Confirm(preview.id(), preview.digest(), "failure", "test", Set.of())))
                .hasMessage("TEST_COMPILE_FAILED");
        assertThat(jdbc.queryForList("select version from test_native_head order by app_id,id", Long.class)).containsOnly(0L);
        assertThat(repository.count(access(1), 7L, null)).isZero();
        assertThat(jdbc.queryForObject("select count(*) from metadata_release_application_item", Long.class)).isZero();
    }

    @Test
    void persistsTwoExactNativeVersionsSharingOneParentWithoutFlatteningTheReceipt() {
        jdbc.execute("alter table test_native_head add column published_id bigint");
        jdbc.execute("create table test_native_version(id bigint primary key,parent_id bigint not null,revision bigint not null)");
        var installations=mock(ReleaseInstallationRepository.class);
        var materials=mock(InstallationMaterialRepository.class);
        var routes=mock(MetadataApplicationRoutePort.class);
        var contributor=mock(MetadataApplicationContributor.class);
            when(contributor.runtimeImpact(any(), any())).thenReturn(io.saasforge.metadatarelease.core.application.RuntimeImpact.notApplicable());
            when(contributor.restoreRuntimeImpact(any(), any(), any())).thenReturn(io.saasforge.metadatarelease.core.application.RuntimeImpact.notApplicable());
        var key=new ResourceKey("EXCHANGE_QUERY_VERSION",new io.saasforge.metadata.installation.NativeMetadataOwner(io.saasforge.metadata.MetadataScope.APP,1L,null),"same_parent");
        java.util.function.Supplier<ExistingHead> currentHead=() -> MetadataApplicationTestData.head(key,100,
                jdbc.queryForObject("select published_id from test_native_head where app_id=1 and id=100",Long.class),
                jdbc.queryForObject("select version from test_native_head where app_id=1 and id=100",Long.class),
                jdbc.queryForObject("select published_id is not null from test_native_head where app_id=1 and id=100",Boolean.class));
        var baseline=currentHead.get();
        var prepared=List.of(
                MetadataApplicationTestData.prepared(1,9,7,key.resourceType(),key.resourceCode(),"1",91001,100,201,Map.of(),NOW),
                MetadataApplicationTestData.prepared(1,9,7,key.resourceType(),key.resourceCode(),"2",91002,100,202,Map.of(),NOW));
        var plans=new java.util.LinkedHashMap<ArtifactRef,ItemPlan>();
        for(var candidate:prepared) {
            var value=MetadataApplicationTestData.plan(candidate,baseline);
            if(candidate.candidate().versionId().equals(202L)) value=new ItemPlan(value.preparation(),value.dependencies(),value.expectedHead(),
                    Action.PUBLISH_PINNED,value.semanticDigest(),value.dependenciesDigest(),null,List.of(),null,List.of());
            plans.put(candidate.reference().source(),value);
            when(materials.prepared(any(),eq(candidate.material().id()))).thenReturn(Optional.of(candidate));
        }
        when(installations.findInstallation(1L,7L)).thenReturn(Optional.of(new ReleaseInstallationRepository.InstallationRecord(
                7L,1L,8L,InstallationState.READY,1,DIGEST,DIGEST,DIGEST,1,9L)));
        when(installations.loadBundle(1L,8L)).thenReturn(new ReleaseBundle(2,"same-parent",List.copyOf(plans.keySet()),
                prepared.stream().map(candidate->candidate.material().artifact()).toList(),DIGEST));
        when(installations.findInstalled(1L,7L)).thenReturn(prepared.stream().map(candidate->new InstalledArtifact(candidate.reference())).toList());
        when(routes.versions(any(),any())).thenReturn(List.of());
        when(contributor.resourceType()).thenReturn(key.resourceType());
        when(contributor.contractVersion()).thenReturn("2");
        when(contributor.preview(any(),any(),any(),any())).thenAnswer(call->plans.get(call.<PreparedArtifact>getArgument(2).reference().source()));
        when(contributor.inspectHead(any(),any())).thenAnswer(call->currentHead.get());
        when(contributor.lockHead(any(),any())).thenAnswer(call->{
            jdbc.queryForObject("select id from test_native_head where app_id=1 and id=100 for update",Long.class);return currentHead.get();
        });
        when(contributor.apply(any(),any(),any(),any(),any())).thenAnswer(call->{
            var plan=call.getArgument(2,ItemPlan.class);
            var observed=call.getArgument(3,io.saasforge.metadatarelease.core.application.MetadataApplicationModels.TargetHead.class);
            assertThat(observed).isEqualTo(currentHead.get());
            long version=plan.installedVersionId()+1000;
            jdbc.update("insert into test_native_version values(?,100,1)",version);
            if(plan.action()!=Action.PUBLISH_PINNED) jdbc.update("update test_native_head set version=version+1,published_id=? where app_id=1 and id=100",version);
            return new AppliedItem(plan,MetadataApplicationTestData.version(plan,100,version,1),observed,currentHead.get());
        });
        when(contributor.validateFinalState(any(),any())).thenAnswer(call->{
            assertThat(jdbc.queryForObject("select count(*) from test_native_version",Integer.class)).isEqualTo(2);
            assertThat(jdbc.queryForObject("select published_id from test_native_head where app_id=1 and id=100",Long.class)).isEqualTo(1201L);
            return new io.saasforge.metadatarelease.core.model.ValidationReport(List.of(),DIGEST);
        });
        var service=new MetadataApplicationService(new MetadataApplicationRegistry(List.of(contributor)),installations,materials,repository,routes,
                mock(MetadataApplicationUsagePort.class),new MetadataApplicationDigest(),
                transactions.getTransactionManager(),Clock.fixed(NOW,ZoneOffset.UTC),new AtomicLong(10000)::incrementAndGet, authorization);
        var preview=service.previewApply(access(1),7L);
        var receipt=service.apply(access(1),7L,new Confirm(preview.id(),preview.digest(),"two-versions","test",Set.of()));
        assertThat(receipt.items()).extracting(item->item.nativeVersion().versionId()).containsExactly(1201L,1202L);
        assertThat(repository.findReceipt(access(1),receipt.id()).map(StoredReceipt::receipt)).contains(receipt);
        assertThat(jdbc.queryForObject("select count(*) from metadata_release_application_item where application_id=?",Integer.class,receipt.id())).isEqualTo(2);
        assertThat(jdbc.queryForObject("select version from test_native_head where app_id=1 and id=100",Long.class)).isEqualTo(1);
    }

    @Test
    void concurrentAbsentResourcePublicationsWithDifferentRequestsSerializeByFullLogicalOwner() throws Exception {
        CurrentMetadataFixture.installation(jdbc,1L,9L,9L);
        jdbc.execute("create table test_absent_config(app_id bigint,code text,id bigint,revision bigint,enabled boolean,primary key(app_id,code))");
        var installations=mock(ReleaseInstallationRepository.class);
        var materials=mock(InstallationMaterialRepository.class);
        var routes=mock(MetadataApplicationRoutePort.class);
        var contributor=mock(MetadataApplicationContributor.class);
            when(contributor.runtimeImpact(any(), any())).thenReturn(io.saasforge.metadatarelease.core.application.RuntimeImpact.notApplicable());
            when(contributor.restoreRuntimeImpact(any(), any(), any())).thenReturn(io.saasforge.metadatarelease.core.application.RuntimeImpact.notApplicable());
        var owner=new io.saasforge.metadata.installation.NativeMetadataOwner(io.saasforge.metadata.MetadataScope.APP,1L,null);
        var key=new ResourceKey("TEST_POLICY",owner,"new_configuration");
        var json=new io.saasforge.metadatarelease.core.json.PortableArtifactJson();
        String payload=json.canonicalJson(Map.of("enabled",true,"policy","CACHE"));
        String semantic=json.digest(payload);
        var sourceKey=new io.saasforge.metadatarelease.core.model.ArtifactKey(key.resourceType(),"APP","app-1",null,key.resourceCode());
        var ref=new ArtifactRef(sourceKey,"fixture","CURRENT",json.artifactDigest(sourceKey,"fixture","CURRENT",1,payload,List.of(),List.of(),List.of(),List.of()));
        var artifact=new PortableArtifact(ref,1,payload,List.of(),List.of(),List.of(),List.of());
        for(long installation:List.of(7L,9L)) {
            var actor=access(1).actor();
            var material=io.saasforge.metadatarelease.core.model.InstallationMaterial.create(91000L+installation,1L,9L,installation,1,artifact,owner,
                    Map.of(),Map.of(),Map.of(),actor,actor,NOW);
            var base=new PreparedArtifact(material,io.saasforge.metadatarelease.core.model.MetadataTypeDescriptor.PreparationMode.PORTABLE_MATERIAL,null,
                    Set.of(io.saasforge.metadatarelease.core.model.GateEvidence.Kind.VALIDATION),List.of(),
                    new io.saasforge.metadatarelease.core.model.ValidationReport(List.of(),DIGEST));
            var proof=new io.saasforge.metadatarelease.core.model.GateEvidence(99000L+installation,
                    io.saasforge.metadatarelease.core.model.GateEvidence.Kind.VALIDATION,base.subject(),
                    io.saasforge.metadatarelease.core.model.GateEvidence.Outcome.PASSED,"fixture",actor,NOW,NOW.plusSeconds(600),DIGEST);
            var prepared=new PreparedArtifact(material,base.mode(),null,base.requiredGates(),List.of(proof),base.validation());
            when(materials.prepared(any(),eq(material.id()))).thenReturn(Optional.of(prepared));
            when(installations.findInstallation(1L,installation)).thenReturn(Optional.of(new ReleaseInstallationRepository.InstallationRecord(
                    installation,1L,installation+10000,InstallationState.READY,1,DIGEST,DIGEST,DIGEST,1,9L)));
            when(installations.loadBundle(1L,installation+10000)).thenReturn(new ReleaseBundle(2,"new-resource",List.of(ref),List.of(artifact),DIGEST));
            when(installations.findInstalled(1L,installation)).thenReturn(List.of(new InstalledArtifact(prepared.reference())));
        }
        java.util.function.Supplier<io.saasforge.metadatarelease.core.application.MetadataApplicationModels.TargetHead> head=()-> {
            if(jdbc.queryForObject("select count(*) from test_absent_config where app_id=1 and code='new_configuration'",Integer.class)==0)
                return new io.saasforge.metadatarelease.core.application.MetadataApplicationModels.AbsentHead(key);
            return new ExistingHead(key,1000L,new io.saasforge.metadata.installation.NativeMetadataRevision.Counter(
                    jdbc.queryForObject("select revision from test_absent_config where app_id=1 and code='new_configuration'",Long.class)),payload,semantic);
        };
        when(routes.versions(any(),any())).thenReturn(List.of());
        when(contributor.resourceType()).thenReturn(key.resourceType());when(contributor.contractVersion()).thenReturn("2");
        when(contributor.preview(any(),any(),any(),any())).thenAnswer(call->{
            var prepared=call.getArgument(2,PreparedArtifact.class);
            return new ItemPlan(prepared.reference(),List.of(),head.get(),Action.PUBLISH,semantic,prepared.material().dependenciesDigest(),null,List.of(),null,List.of());
        });
        when(contributor.inspectHead(any(),any())).thenAnswer(call->head.get());
        var firstEntered=new java.util.concurrent.CountDownLatch(1);
        var releaseFirst=new java.util.concurrent.CountDownLatch(1);
        var secondEntered=new java.util.concurrent.CountDownLatch(1);
        var calls=new java.util.concurrent.atomic.AtomicInteger();
        when(contributor.lockHead(any(),any())).thenAnswer(call->{
            var observed=head.get();
            if(calls.incrementAndGet()==1) { firstEntered.countDown(); assertThat(releaseFirst.await(5,TimeUnit.SECONDS)).isTrue(); }
            else secondEntered.countDown();
            return observed;
        });
        when(contributor.apply(any(),any(),any(),any(),any())).thenAnswer(call->{
            var plan=call.getArgument(2,ItemPlan.class);
            jdbc.update("insert into test_absent_config values(1,'new_configuration',1000,1,true)");
            var after=head.get();
            return new AppliedItem(plan,new NativeVersion(plan.source(),key,1000L,null,
                    new io.saasforge.metadata.installation.NativeMetadataRevision.Counter(1),semantic,plan.dependenciesDigest(),null),call.getArgument(3),after);
        });
        when(contributor.validateFinalState(any(),any())).thenReturn(new io.saasforge.metadatarelease.core.model.ValidationReport(List.of(),DIGEST));
        var service=new MetadataApplicationService(new MetadataApplicationRegistry(List.of(contributor)),installations,materials,repository,routes,
                mock(MetadataApplicationUsagePort.class),new MetadataApplicationDigest(),
                transactions.getTransactionManager(),Clock.fixed(NOW,ZoneOffset.UTC),new AtomicLong(10000)::incrementAndGet, authorization);
        var firstPreview=service.previewApply(access(1),7L);var secondPreview=service.previewApply(access(1),9L);
        var pool=java.util.concurrent.Executors.newFixedThreadPool(2);
        try {
            var first=pool.submit(()-> { try {return (Object)service.apply(access(1),7L,new Confirm(firstPreview.id(),firstPreview.digest(),"new-A","test",Set.of()));}
                catch(RuntimeException failure){return failure;} });
            assertThat(firstEntered.await(5,TimeUnit.SECONDS)).isTrue();
            var second=pool.submit(()-> { try{return (Object)service.apply(access(1),9L,new Confirm(secondPreview.id(),secondPreview.digest(),"new-B","test",Set.of()));}
                catch(RuntimeException failure){return failure;} });
            assertThat(secondEntered.await(250,TimeUnit.MILLISECONDS)).isFalse();
            assertThat(jdbc.queryForObject("select count(*) from pg_stat_activity where wait_event='advisory'",Integer.class)).isPositive();
            releaseFirst.countDown();
            assertThat(first.get(5,TimeUnit.SECONDS)).isInstanceOf(Receipt.class);
            assertThat(second.get(5,TimeUnit.SECONDS)).isInstanceOf(io.saasforge.error.ApplicationException.class)
                    .satisfies(failure->assertThat(((RuntimeException)failure).getMessage()).isEqualTo("METADATA_APPLICATION_HEAD_CHANGED"));
            assertThat(jdbc.queryForObject("select count(*) from test_absent_config",Integer.class)).isEqualTo(1);
            assertThat(jdbc.queryForObject("select count(*) from metadata_release_application",Integer.class)).isEqualTo(1);
        } finally { releaseFirst.countDown();pool.shutdown();assertThat(pool.awaitTermination(5,TimeUnit.SECONDS)).isTrue(); }
    }

    @Test
    void concurrentSameKeySerializesAndPublishesOnlyOnce() throws Exception {
        var service = applicationService(false);
        var preview = service.previewApply(access(1), 7L);
        var command = new Confirm(preview.id(), preview.digest(), "request", "test", Set.of());
        var start = new CountDownLatch(1);
        Receipt receipt;
        try (var executor = Executors.newFixedThreadPool(2)) {
            var jobs = List.of(executor.submit(() -> {
                assertThat(start.await(5, TimeUnit.SECONDS)).isTrue(); return service.apply(access(1), 7L, command);
            }), executor.submit(() -> {
                assertThat(start.await(5, TimeUnit.SECONDS)).isTrue(); return service.apply(access(1), 7L, command);
            }));
            start.countDown();
            receipt = jobs.getFirst().get(15, TimeUnit.SECONDS);
            assertThat(jobs.getLast().get(15, TimeUnit.SECONDS)).isEqualTo(receipt);
        }
        // A lost response can be recovered with the original key, with no new native publication.
        assertThat(service.apply(access(1), 7L, command)).isEqualTo(receipt);
        assertThat(repository.count(access(1), 7L, null)).isEqualTo(1);
        assertThat(jdbc.queryForList("select version from test_native_head where app_id=1", Long.class)).containsOnly(1L);
        assertThat(jdbc.queryForList("select version from test_native_head where app_id=2", Long.class)).containsOnly(0L);
    }

    private MetadataApplicationService applicationService(boolean failLast) {
        var installations = mock(ReleaseInstallationRepository.class);
        var routes = mock(MetadataApplicationRoutePort.class);
        var contributors = new ArrayList<MetadataApplicationContributor>();
        var artifacts = new ArrayList<PortableArtifact>();
        var installed = new ArrayList<InstalledArtifact>();
        var materials = mock(InstallationMaterialRepository.class);
        var bySource = new java.util.LinkedHashMap<ArtifactRef,PreparedArtifact.Reference>();
        ArtifactRef dependency = null;
        String[] types = {"EXCHANGE_QUERY_VERSION", "BI_DATASET_VERSION", "BI_METRIC_VERSION", "REPORT_VERSION"};
        for (int i = 0; i < types.length; i++) {
            long id = 100L + i;
            var key = new ResourceKey(types[i], new io.saasforge.metadata.installation.NativeMetadataOwner(io.saasforge.metadata.MetadataScope.APP, 1L, null), "r" + i);
            var prepared = MetadataApplicationTestData.prepared(1,9,7,types[i],key.resourceCode(),90000+i,id,id+200,
                    dependency == null ? Map.of() : Map.of(dependency,bySource.get(dependency)),NOW);
            var ref = prepared.reference().source(); bySource.put(ref,prepared.reference());
            artifacts.add(prepared.material().artifact());
            var mapping = new InstalledArtifact(prepared.reference()); installed.add(mapping);
            when(materials.prepared(any(),eq(prepared.material().id()))).thenReturn(Optional.of(prepared));
            var contributor = mock(MetadataApplicationContributor.class);
            when(contributor.runtimeImpact(any(), any())).thenReturn(io.saasforge.metadatarelease.core.application.RuntimeImpact.notApplicable());
            when(contributor.restoreRuntimeImpact(any(), any(), any())).thenReturn(io.saasforge.metadatarelease.core.application.RuntimeImpact.notApplicable());
            when(contributor.resourceType()).thenReturn(types[i]);
            when(contributor.contractVersion()).thenReturn("2");
            when(contributor.lockOrder()).thenReturn(i);
            when(contributor.preview(any(),any(),eq(prepared),any())).thenAnswer(call -> MetadataApplicationTestData.plan(prepared,head(key,id)));
            when(contributor.inspectHead(any(),any())).thenAnswer(call -> head(key,id));
            when(contributor.validateFinalState(any(),any())).thenReturn(new ValidationReport(List.of(),DIGEST));
            doAnswer(call -> {
                assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse(); return null;
            }).when(contributor).revalidate(any(), any(), any());
            when(contributor.lockHead(any(), any())).thenAnswer(call -> {
                jdbc.queryForObject("select id from test_native_head where app_id=1 and id=? for update", Long.class, id);
                return head(key,id);
            });
            when(contributor.apply(any(), any(), any(), any(), any())).thenAnswer(call -> {
                assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isTrue();
                if (failLast && id == 103) throw new IllegalStateException("TEST_COMPILE_FAILED");
                var plan = call.getArgument(2, ItemPlan.class);
                jdbc.update("update test_native_head set version=version+1 where app_id=1 and id=?", id);
                return new AppliedItem(plan, MetadataApplicationTestData.version(plan,id,id+1000,1), call.getArgument(3,io.saasforge.metadatarelease.core.application.MetadataApplicationModels.TargetHead.class), head(key,id));
            });
            contributors.add(contributor);
            dependency = ref;
        }
        when(installations.findInstallation(1L, 7L)).thenReturn(Optional.of(new ReleaseInstallationRepository.InstallationRecord(
                7L, 1L, 8L, InstallationState.READY, 1, DIGEST, DIGEST, DIGEST, 1, 9L)));
        when(installations.loadBundle(1L, 8L)).thenReturn(new ReleaseBundle(2, "bundle", List.of(dependency), artifacts, DIGEST));
        when(installations.findInstalled(1L, 7L)).thenReturn(installed);
        when(routes.versions(any(), any())).thenReturn(List.of());
        return new MetadataApplicationService(new MetadataApplicationRegistry(contributors), installations, materials, repository, routes,
                mock(MetadataApplicationUsagePort.class), new MetadataApplicationDigest(),
                transactions.getTransactionManager(), Clock.fixed(NOW, ZoneOffset.UTC), new AtomicLong(10000)::incrementAndGet, authorization);
    }

    private ExistingHead head(ResourceKey key,long id) {
        long version = jdbc.queryForObject("select version from test_native_head where app_id=1 and id=?", Long.class, id);
        return MetadataApplicationTestData.head(key,id,version==0?null:id+1000,version,version!=0);
    }

    private StoredPreview preview(long app) {
        return new StoredPreview(new Preview(2,1000L + app, app + 6, Operation.APPLY, null, DIGEST,
                NOW.plusSeconds(600), List.of(item(app).plan()),List.of(), List.of()), DIGEST, Map.of("TEST", "1"), 91L);
    }
    private StoredReceipt receipt(long app) {
        return new StoredReceipt(new Receipt(2,2000L + app, app + 6, Operation.APPLY, null, DIGEST,
                List.of(item(app)), NOW, 91L, "reason"), "request", 91L, 1000L + app, "reason");
    }
    private AppliedItem item(long app) {
        var prepared = MetadataApplicationTestData.prepared(app,9,app+6,"TEST","resource",90000+app,100,101,Map.of(),NOW);
        var key = new ResourceKey("TEST",prepared.material().owner(),"resource");
        var before = MetadataApplicationTestData.head(key,100,null,0,false);
        var plan = MetadataApplicationTestData.plan(prepared,before);
        return new AppliedItem(plan,MetadataApplicationTestData.version(plan,100,102,1),before,
                MetadataApplicationTestData.head(key,100,102L,1,true));
    }
    private LiveReleaseAuthorizationPort currentAuthorization() {
        var authentication = mock(IamAuthenticationService.class);
        var applications = mock(AppContextResolver.class);
        var sessions = mock(RefreshSessionService.class);
        var permissions = mock(IamAccessRepository.class);
        SecurityContext caller = access(1L).securityContext();
        when(sessions.requireActiveSession(99L)).thenReturn(RefreshSession.create(
                caller, RefreshClientType.ADMIN_WEB, caller.appCode(), NOW,
                NOW.plusSeconds(600), NOW.plusSeconds(3600), io.saasforge.authsession.domain.SessionAuthenticationOrigin.nativeAuthentication()).withId(99L));
        when(applications.requireAppContext(1L)).thenReturn(caller.appContext());
        when(authentication.createSecurityContext(91L, 9L, caller.appContext())).thenReturn(caller);
        MetadataMaintenanceActor maintainer = new MetadataMaintenanceActor(PrincipalType.SYS_USER, 91L, null);
        var identity = io.saasforge.security.PermissionCode.parse(MetadataApplicationPermissions.APPLY);
        when(permissions.findPermissionByCode(9L, 1L, MetadataApplicationPermissions.APPLY)).thenReturn(Optional.of(
                new IamPermission(9L, 1L, MetadataScope.TENANT, 91001L,
                        MetadataApplicationPermissions.APPLY, "Apply metadata", IamPermissionType.API,
                        identity.resourceCode(), identity.action(), IamPermissionStatus.ACTIVE, false,
                        IamApiKeyPermissionRiskLevel.FORBIDDEN, null, NOW, NOW, maintainer, maintainer, 0L)));
        return new SessionValidatedReleaseAuthorizationAdapter(authentication, applications, sessions, permissions);
    }

    private ReleaseAccess access(long app) {
        var context = new SecurityContext(new TenantContext(9L, "tenant", "INTERNAL", "Tenant", 0),
                new AppContext(app, "app-" + app, "App", 1), Set.of(9L), new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, 91L, "Admin", "INTERNAL"),
                Set.of(), Set.of("metadata-release:application:apply"), List.of(), null, Set.of(), Set.of(), "test", AuthenticationMethod.BEARER, 99L);
        return new ReleaseAccess(app, "app-" + app, 9L, new ReleaseActor(PrincipalType.SYS_USER, 91L, null), context);
    }
}
