package io.saasforge.document.adapter.persistence.mybatis;

import io.saasforge.metadata.installation.MetadataMaintenanceActor;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.common.id.MybatisPlusIdGenerator;
import io.saasforge.document.application.DocumentPublishedContentReader;
import io.saasforge.document.domain.DocumentTemplateContent;
import io.saasforge.document.application.DocumentTemplateContentCodec;
import io.saasforge.document.application.DocumentTemplatePublicationService;
import io.saasforge.document.application.DocumentTemplateFiles;
import io.saasforge.document.autoconfigure.DocumentPublicationAutoConfiguration;
import io.saasforge.document.domain.DocumentTemplate;
import io.saasforge.document.domain.DocumentTemplateRevision;
import io.saasforge.document.domain.DocumentTemplateSource;
import io.saasforge.document.domain.DocumentTemplateStatus;
import io.saasforge.document.domain.DocumentTemplateType;
import io.saasforge.document.domain.PreparedDocumentTemplatePublication;
import io.saasforge.document.port.DocumentTemplateMappingRepository;
import io.saasforge.document.port.DocumentTemplateRenderer;
import io.saasforge.document.port.DocumentTemplateRepository;
import io.saasforge.document.port.DocumentTemplateRevisionRepository;
import io.saasforge.document.port.DocumentTemplatePublicationFinalizer;
import io.saasforge.file.application.FileApplicationService;
import io.saasforge.file.application.FileContentResult;
import io.saasforge.file.application.ReadAppSharedFileContentCommand;
import io.saasforge.file.application.FileProperties;
import io.saasforge.document.application.DocumentTemplateFileMutationGuard;
import io.saasforge.file.domain.FileAsset;
import io.saasforge.file.domain.FileActorType;
import io.saasforge.file.domain.FileBinding;
import io.saasforge.file.domain.FileSensitivityLevel;
import io.saasforge.file.domain.FileVisibility;
import io.saasforge.file.port.FileRepository;
import io.saasforge.file.port.ObjectStoragePort;
import io.saasforge.file.port.GetObjectResponse;
import io.saasforge.security.AppContext;
import io.saasforge.security.AuthorizationPort;
import io.saasforge.security.PermissionDecision;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityActor;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import io.saasforge.testsupport.PlatformSchemaFixture;
import java.time.Instant;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import org.apache.ibatis.datasource.pooled.PooledDataSource;
import org.apache.ibatis.mapping.Environment;
import org.apache.ibatis.session.Configuration;
import org.apache.ibatis.session.SqlSessionFactoryBuilder;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mybatis.spring.SqlSessionTemplate;
import org.mybatis.spring.transaction.SpringManagedTransactionFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.EnableTransactionManagement;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@Testcontainers
class DocumentTemplatePublicationPostgresTest {
    @Container static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:16-alpine");
    static JdbcTemplate jdbc;
    static TransactionTemplate tx;
    static PlatformTransactionManager transactionManager;
    static MybatisDocumentTemplateRevisionRepository repository;
    static final DocumentTemplateContentCodec CODEC = new DocumentTemplateContentCodec(new tools.jackson.databind.json.JsonMapper());
    static DocumentPublishedContentReader published;

    @BeforeAll static void setup() throws Exception {
        var ds = new PooledDataSource("org.postgresql.Driver", POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
        jdbc = new JdbcTemplate(ds);
        PlatformSchemaFixture.initialize(ds);
        PlatformSchemaFixture.seedScope(ds, 2L, 9L);
        PlatformSchemaFixture.seedScope(ds, 3L, 10L);
        var configuration = new Configuration(new Environment("test", new SpringManagedTransactionFactory(), ds));
        configuration.setMapUnderscoreToCamelCase(true);
        configuration.addMapper(DocumentTemplateRevisionMapper.class);
        var session = new SqlSessionTemplate(new SqlSessionFactoryBuilder().build(configuration));
        repository = new MybatisDocumentTemplateRevisionRepository(session.getMapper(DocumentTemplateRevisionMapper.class));
        published = new DocumentPublishedContentReader(repository, CODEC);
        transactionManager = new DataSourceTransactionManager(ds);
        tx = new TransactionTemplate(transactionManager);
    }
    @BeforeEach void reset() {
        jdbc.execute("truncate document_template_publication_action,document_template_revision,document_template_mapping,document_template cascade");
        insertTemplate(2L, 20L); insertTemplate(3L, 30L);
    }
    @Test void draftChangesCannotAlterPublishedOrPinnedContentAcrossTwoApps() {
        var a = stage(2L, 20L, 1, "first");
        var b = stage(3L, 30L, 1, "other app");
        assertThat(published.find(2L, 20L)).isEmpty();
        assertThat(published.exactPublished(2L, 20L, a.id())).isEmpty();
        tx.executeWithoutResult(s -> repository.publish(2L, 20L, a.id(), repository.head(2L, 20L).orElseThrow().rowVersionNo(), 42L, Instant.now()));
        assertThat(published.find(3L, 20L)).isEmpty();
        assertThat(published.exactPublished(3L, 30L, a.id())).isEmpty();
        assertThat(published.find(2L, 20L).orElseThrow().template().templateName()).isEqualTo("first");
        var next = stage(2L, 20L, 2, "second");
        assertThat(published.find(2L, 20L).orElseThrow().template().templateName()).isEqualTo("first");
        tx.executeWithoutResult(s -> repository.publish(2L, 20L, next.id(), repository.head(2L, 20L).orElseThrow().rowVersionNo(), 43L, Instant.now()));
        assertThat(published.find(2L, 20L).orElseThrow().template().templateName()).isEqualTo("second");
        assertThat(published.exactPublished(2L, 20L, a.id()).orElseThrow().template().templateName()).isEqualTo("first");
        assertThat(repository.find(3L, 30L, b.id())).contains(b);
    }
    @Test void staleCasAndWrongOwnerCannotAdvancePublication() {
        var a = stage(2L, 20L, 1, "first");
        var b = stage(3L, 30L, 1, "other");
        assertThatThrownBy(() -> tx.executeWithoutResult(s -> repository.publish(2L, 20L, a.id(), 10, 42L, Instant.now()))).isInstanceOf(RuntimeException.class);
        assertThatThrownBy(() -> tx.executeWithoutResult(s -> jdbc.update("update document_template set published_revision_id=? where id=20", b.id()))).isInstanceOf(RuntimeException.class);
        assertThat(repository.head(2L, 20L).orElseThrow().draftRevisionId()).isEqualTo(a.id());
        assertThat(published.find(2L, 20L)).isEmpty();
    }
    @Test void immutableContentActionAndFailedActionTransactionAreEnforcedByPostgres() {
        var a = stage(2L, 20L, 1, "first");
        assertThatThrownBy(() -> jdbc.update("update document_template_revision set snapshot_json='{}' where id=?", a.id())).isInstanceOf(RuntimeException.class);
        jdbc.execute("create function reject_document_action() returns trigger language plpgsql as $$ begin raise exception 'FAIL_ACTION'; end $$");
        jdbc.execute("create trigger reject_document_action before insert on document_template_publication_action for each row execute function reject_document_action()");
        try {
            assertThatThrownBy(() -> tx.executeWithoutResult(s -> repository.publish(2L, 20L, a.id(), repository.head(2L, 20L).orElseThrow().rowVersionNo(), 42L, Instant.now()))).isInstanceOf(RuntimeException.class);
            assertThat(repository.head(2L, 20L).orElseThrow().draftRevisionId()).isEqualTo(a.id());
            assertThat(published.find(2L, 20L)).isEmpty();
        } finally {
            jdbc.execute("drop trigger reject_document_action on document_template_publication_action");
            jdbc.execute("drop function reject_document_action()");
        }
        tx.executeWithoutResult(s -> repository.publish(2L, 20L, a.id(), repository.head(2L, 20L).orElseThrow().rowVersionNo(), 42L, Instant.now()));
        assertThatThrownBy(() -> jdbc.update("delete from document_template_publication_action")).isInstanceOf(RuntimeException.class);
        assertThat(jdbc.queryForObject("select published_by from document_template_publication_action", Long.class)).isEqualTo(42L);
    }
    @Test void missingTransactionAndCrossAppSnapshotAreRejected() {
        assertThatThrownBy(() -> repository.lock(2L, 20L)).isInstanceOf(IllegalStateException.class);
        String snapshot = CODEC.encode(content(3L, 30L, "foreign"));
        var bad = new DocumentTemplateRevision(MybatisPlusIdGenerator.nextId(), 2L, 20L, 1, snapshot, CODEC.digest(snapshot), "SYS_USER", 42L, null, Instant.now());
        assertThatThrownBy(() -> tx.executeWithoutResult(s -> repository.append(bad, 0))).isInstanceOf(RuntimeException.class);
        assertThat(repository.head(2L, 20L).orElseThrow().revisionNo()).isZero();
    }
    // Direct SQL must preserve timestamp order even when the database and JVM clocks differ.
    @Test void publishedIdentityCannotBeFreedByRenameOrRetirementAndOnlyCurrentDraftCanBecomePublished() {
        var first = stage(2L, 20L, 1, "published");
        tx.executeWithoutResult(s -> repository.publish(2L, 20L, first.id(), repository.head(2L, 20L).orElseThrow().rowVersionNo(), 42L, Instant.now()));
        for (String change : List.of("template_code='changed'", "template_version='v2'", "published_revision_id=null")) {
            assertThatThrownBy(() -> jdbc.update("update document_template set " + change + ",version_no=version_no+1,updated_at=greatest(updated_at,clock_timestamp()),updated_by_type='SYS_USER',updated_by_id=42,updated_execution_reference=null where app_id=2 and id=20"))
                    .hasMessageContaining("DOCUMENT_TEMPLATE_IDENTITY_IMMUTABLE");
        }
        assertThatThrownBy(() -> jdbc.update("update document_template set app_id=3 where app_id=2 and id=20"))
                .hasMessageContaining("document identity, owner and creation facts are immutable");
        assertThatThrownBy(() -> insertTemplate(2L, 21L)).isInstanceOf(RuntimeException.class);
        var next = stage(2L, 20L, 2, "next draft");
        var latest = stage(2L, 20L, 3, "latest draft");
        assertThatThrownBy(() -> jdbc.update("update document_template set published_revision_id=?,draft_revision_id=null,version_no=version_no+1,updated_at=greatest(updated_at,clock_timestamp()),updated_by_type='SYS_USER',updated_by_id=1,updated_execution_reference=null where app_id=2 and id=20", next.id()))
                .hasMessageContaining("DOCUMENT_PUBLICATION_INVALID_TRANSITION");
        tx.executeWithoutResult(s -> repository.publish(2L, 20L, latest.id(), repository.head(2L, 20L).orElseThrow().rowVersionNo(), 42L, Instant.now()));
        var active = content(2L, 20L, "retired").template();
        jdbc.update("update document_template set status='RETIRED',version_no=version_no+1,updated_at=greatest(updated_at,clock_timestamp()),updated_by_type='SYS_USER',updated_by_id=1,updated_execution_reference=null where app_id=2 and id=20");
        var retired = stageContent(DocumentTemplateContent.from(active.withStatus(DocumentTemplateStatus.RETIRED), List.of()), 4);
        assertThat(published.findByKey(2L, "same", "v1").orElseThrow().template().status()).isEqualTo(DocumentTemplateStatus.ACTIVE);
        tx.executeWithoutResult(s -> repository.publish(2L, 20L, retired.id(), repository.head(2L, 20L).orElseThrow().rowVersionNo(), 42L, Instant.now()));
        assertThat(published.findByKey(2L, "same", "v1").orElseThrow().template().status()).isEqualTo(DocumentTemplateStatus.RETIRED);
        assertThatThrownBy(() -> jdbc.update("update document_template set template_code='reused',version_no=version_no+1,updated_at=greatest(updated_at,clock_timestamp()),updated_by_type='SYS_USER',updated_by_id=1,updated_execution_reference=null where app_id=2 and id=20"))
                .hasMessageContaining("DOCUMENT_TEMPLATE_IDENTITY_IMMUTABLE");
        assertThat(published.exactPublished(2L, 20L, first.id()).orElseThrow().template().status()).isEqualTo(DocumentTemplateStatus.ACTIVE);
    }
    @Test void exactPublishedKeyQueryUsesIndexedOwnerAndDoesNotReadDraftOrForeignApp() {
        assertThat(published.findByKey(2L, "same", "v1")).isEmpty();
        var first = stage(2L, 20L, 1, "App two");
        var other = stage(3L, 30L, 1, "App three");
        tx.executeWithoutResult(s -> {
            repository.publish(2L, 20L, first.id(), repository.head(2L, 20L).orElseThrow().rowVersionNo(), 42L, Instant.now());
            repository.publish(3L, 30L, other.id(), repository.head(3L, 30L).orElseThrow().rowVersionNo(), 42L, Instant.now());
        });
        stage(2L, 20L, 2, "unpublished changes");
        assertThat(published.findByKey(2L, "same", "v1").orElseThrow().template().templateName()).isEqualTo("App two");
        assertThat(published.findByKey(3L, "same", "v1").orElseThrow().template().templateName()).isEqualTo("App three");
        assertThat(published.findByKey(2L, "same", "v2")).isEmpty();
        assertThat(published.findByKey(2L, "missing", "v1")).isEmpty();
        assertThat(jdbc.queryForObject("select indexdef from pg_indexes where indexname='uk_document_template_code_version'", String.class))
                .contains("(app_id, template_code, template_version)");
    }
    @Test void unpublishedKeyMayChangeButSnapshotIdentityAndPublishableStatusMustMatch() {
        jdbc.update("update document_template set template_code='renamed',template_version='v2',version_no=version_no+1,updated_at=greatest(updated_at,clock_timestamp()),updated_by_type='SYS_USER',updated_by_id=1,updated_execution_reference=null where app_id=2 and id=20");
        assertThatThrownBy(() -> stage(2L, 20L, 1, "stale identity"))
                .hasMessageContaining("DOCUMENT_REVISION_SNAPSHOT_MISMATCH");
        var template = new io.saasforge.document.domain.DocumentTemplateSnapshot(20L, 2L, "renamed", "v2", "Draft", DocumentTemplateType.DOCX_TEXT, DocumentTemplateSource.localPath("/tmp/test.docx"), "application/vnd.openxmlformats-officedocument.wordprocessingml.document", null, DocumentTemplateStatus.DRAFT, Map.of(), 0L);
        var draft = stageContent(DocumentTemplateContent.from(template, List.of()), 1);
        assertThatThrownBy(() -> tx.executeWithoutResult(s -> repository.publish(2L, 20L, draft.id(), repository.head(2L, 20L).orElseThrow().rowVersionNo(), 42L, Instant.now())))
                .hasMessageContaining("DOCUMENT_PUBLICATION_INVALID_TRANSITION");
        var active = stageContent(DocumentTemplateContent.from(template.withStatus(DocumentTemplateStatus.ACTIVE), List.of()), 2);
        tx.executeWithoutResult(s -> repository.publish(2L, 20L, active.id(), repository.head(2L, 20L).orElseThrow().rowVersionNo(), 42L, Instant.now()));
        assertThat(published.findByKey(2L, "renamed", "v2").orElseThrow().template().templateName()).isEqualTo("Draft");
        assertThat(published.findByKey(2L, "same", "v1")).isEmpty();
    }
    @ParameterizedTest
    @ValueSource(strings = {"limit", "transaction"})
    void publicationRespectsBoundedFileContractAndCommitsOnlyAfterExternalValidation(String checkFirst) {
        var authorizationStates = new ArrayList<Boolean>();
        var fixture = publicationFixture(checkFirst, authorizationStates, new AtomicBoolean(true), () -> { });
        fixture.context().run(context -> {
            assertThat(context).hasNotFailed();
            var result = context.getBean(DocumentTemplatePublicationService.class)
                    .publish(editor(), 20L, fixture.revision().id(), fixture.revision().digest());
            assertThat(result).isEqualTo(fixture.revision());
            assertThat(authorizationStates).containsExactly(false, true);
            assertThat(repository.head(2L, 20L).orElseThrow().publishedRevisionId()).isEqualTo(result.id());
            assertThat(jdbc.queryForObject("select published_by from document_template_publication_action", Long.class)).isEqualTo(42L);
        });
    }

    @Test void publicationReevaluatesTheConfiguredAuthorizationPortAfterExternalValidation() {
        var permission = new AtomicBoolean(true);
        var fixture = publicationFixture("limit", new ArrayList<>(), permission, () -> permission.set(false));
        fixture.context().run(context -> {
            assertThatThrownBy(() -> context.getBean(DocumentTemplatePublicationService.class)
                    .publish(editor(), 20L, fixture.revision().id(), fixture.revision().digest()))
                    .hasMessageContaining("Document template permission required");
            assertThat(repository.head(2L, 20L).orElseThrow().publishedRevisionId()).isNull();
            assertThat(jdbc.queryForObject("select count(*) from document_template_publication_action", Long.class)).isZero();
        });
    }

    @ParameterizedTest
    @ValueSource(strings = {"draft", "head"})
    void publicationRechecksExactHeadAfterConcurrentEditsDuringRendering(String changed) {
        var fixture = publicationFixture("limit", new ArrayList<>(), new AtomicBoolean(true), () -> {
            if (changed.equals("draft")) stage(2L, 20L, 2, "concurrent mapping edit");
            else jdbc.update("update document_template set template_name='Concurrent actor edit',version_no=version_no+1,updated_at=greatest(updated_at,clock_timestamp()),updated_by_type='SYS_USER',updated_by_id=1,updated_execution_reference=null where app_id=2 and id=20");
        });
        fixture.context().run(context -> {
            assertThatThrownBy(() -> context.getBean(DocumentTemplatePublicationService.class)
                    .publish(editor(), 20L, fixture.revision().id(), fixture.revision().digest()))
                    .hasMessageContaining("Document draft changed");
            assertThat(repository.head(2L, 20L).orElseThrow().publishedRevisionId()).isNull();
            assertThat(jdbc.queryForObject("select count(*) from document_template_publication_action", Long.class)).isZero();
        });
    }

    @Test void finalizationRechecksDigestAndTrustedAppRatherThanTrustingPreparation() {
        var fixture = publicationFixture("limit", new ArrayList<>(), new AtomicBoolean(true), () -> { });
        fixture.context().run(context -> {
            var finalizer = context.getBean(DocumentTemplatePublicationFinalizer.class);
            assertThatThrownBy(() -> finalizer.publish(editor(), new PreparedDocumentTemplatePublication(3L, 20L, fixture.revision().id(), 0, fixture.revision().digest())))
                    .hasMessageContaining("Document template permission required");
            assertThatThrownBy(() -> finalizer.publish(editor(), new PreparedDocumentTemplatePublication(2L, 20L, fixture.revision().id(), 0, "a".repeat(64))))
                    .hasMessageContaining("Document draft changed");
            assertThat(repository.head(2L, 20L).orElseThrow().publishedRevisionId()).isNull();
            assertThat(jdbc.queryForObject("select count(*) from document_template_publication_action", Long.class)).isZero();
        });
    }

    @Test void publicationRejectsAnEnclosingTransactionBeforeAuthorizationOrFileAccess() {
        var authorizationStates = new ArrayList<Boolean>();
        var fixture = publicationFixture("limit", authorizationStates, new AtomicBoolean(true), () -> { });
        fixture.context().run(context -> {
            assertThatThrownBy(() -> tx.executeWithoutResult(status -> context.getBean(DocumentTemplatePublicationService.class)
                    .publish(editor(), 20L, fixture.revision().id(), fixture.revision().digest())))
                    .hasMessageContaining("preparation must run outside transaction");
            assertThat(authorizationStates).isEmpty();
        });
    }

    @Test void twoTenantsInOneAppPublishTheSameOwnedDocumentWithoutChangingCallerIdentity() {
        var callers = new ArrayList<SecurityContext>();
        var fixture = sharedFilePublicationFixture(9L, "SOURCE_FILE", callers);
        fixture.context().run(context -> {
            var service = context.getBean(DocumentTemplatePublicationService.class);
            service.publish(sharedEditor(9L, 42L), 20L, fixture.revision().id(), fixture.revision().digest());
            var second = stageContent(CODEC.decode(fixture.revision().snapshotJson()), 2);
            service.publish(sharedEditor(10L, 43L), 20L, second.id(), second.digest());
            assertThat(callers).extracting(SecurityContext::tenantId).contains(9L, 10L).containsOnly(9L, 10L);
            assertThat(callers).extracting(caller -> caller.actor().actorId()).contains(42L, 43L).containsOnly(42L, 43L);
            assertThat(callers).allSatisfy(caller -> assertThat(caller.appId()).isEqualTo(2L));
            assertThat(jdbc.queryForObject("select count(*) from audit_log", Integer.class)).isZero();
            assertThat(jdbc.queryForList("select published_by from document_template_publication_action order by published_at", Long.class)).containsExactly(42L, 43L);
        });
    }

    @ParameterizedTest
    @ValueSource(strings = {"owner", "binding"})
    void sharedDocumentPublicationRejectsIncorrectStoredFileOwnerOrBinding(String wrong) {
        var callers = new ArrayList<SecurityContext>();
        var fixture = sharedFilePublicationFixture(wrong.equals("owner") ? 10L : 9L,
                wrong.equals("binding") ? "OTHER_ROLE" : "SOURCE_FILE", callers);
        fixture.context().run(context -> {
            assertThatThrownBy(() -> context.getBean(DocumentTemplatePublicationService.class)
                    .publish(sharedEditor(10L, 43L), 20L, fixture.revision().id(), fixture.revision().digest()))
                    .isInstanceOf(RuntimeException.class);
            assertThat(jdbc.queryForObject("select count(*) from audit_log", Integer.class)).isZero();
            assertThat(repository.head(2L, 20L).orElseThrow().publishedRevisionId()).isNull();
        });
    }

    private static PublicationFixture sharedFilePublicationFixture(Long storedOwner, String bindingRole, List<SecurityContext> callers) {
        byte[] bytes = "shared-document".getBytes(java.nio.charset.StandardCharsets.UTF_8);
        var original = content(2L, 20L, "shared").template();
        var template = new io.saasforge.document.domain.DocumentTemplateSnapshot(original.id(), original.appId(), original.templateCode(), original.templateVersion(),
                original.templateName(), original.templateType(), DocumentTemplateSource.fileAsset(storedOwner, "shared-file"),
                original.contentType(), CODEC.digest(bytes), original.status(), Map.of(), 0L);
        var revision = stageContent(DocumentTemplateContent.from(template, List.of()), 1);
        var templates = mock(DocumentTemplateRepository.class);
        var row = jdbc.queryForMap("select created_by_id,created_at,updated_by_id,updated_at,version_no from document_template where app_id=2 and id=20");
        var maintenance = new io.saasforge.document.domain.DocumentTemplateAudit(
                new MetadataMaintenanceActor(PrincipalType.SYS_USER, (Long) row.get("created_by_id"), null), ((java.sql.Timestamp) row.get("created_at")).toInstant(),
                new MetadataMaintenanceActor(PrincipalType.SYS_USER, (Long) row.get("updated_by_id"), null), ((java.sql.Timestamp) row.get("updated_at")).toInstant());
        when(templates.findById(2L, 20L)).thenReturn(Optional.of(new DocumentTemplate(template.id(), template.appId(), template.templateCode(), template.templateVersion(),
                template.templateName(), template.templateType(), template.source(), template.contentType(), template.checksumSha256(), template.status(), template.configPayload(), (Long) row.get("version_no"), maintenance)));
        var authorization = mock(AuthorizationPort.class);
        when(authorization.authorize(any(), any())).thenAnswer(call -> {
            callers.add(call.getArgument(0));
            return PermissionDecision.allowed();
        });
        var files = mock(FileRepository.class);
        var asset = FileAsset.availableDirect(500L, 9L, "shared-file", "template.docx", template.contentType(), "docx",
                (long) bytes.length, CODEC.digest(bytes), "TEST", "test", "shared-key", "shared", FileSensitivityLevel.INTERNAL,
                FileActorType.SYS_USER, 42L, Instant.EPOCH);
        when(files.findAssetByCode(9L, "shared-file")).thenReturn(Optional.of(asset));
        when(files.findBindingsByFileId(9L, 2L, 500L)).thenReturn(List.of(new FileBinding(501L, 9L, 2L, 500L,
                "DOCUMENT_TEMPLATE", "20", bindingRole, FileVisibility.INTERNAL, 0, FileActorType.SYS_USER, 42L, Instant.EPOCH,
                null, null, null, null, null)));
        var storage = mock(ObjectStoragePort.class);
        when(storage.getObjectBounded("shared-key", 16 * 1024 * 1024))
                .thenReturn(new GetObjectResponse("shared-key", template.contentType(), (long) bytes.length, CODEC.digest(bytes), bytes));
        var guard = new io.saasforge.document.application.DocumentTemplateFileMutationGuard(repository);
        var fileService = new FileApplicationService(files, storage, MybatisPlusIdGenerator::nextId, () -> "unused",
                Clock.systemUTC(), new FileProperties(), List.of(guard));
        var renderer = mock(DocumentTemplateRenderer.class);
        when(renderer.templateType()).thenReturn(DocumentTemplateType.DOCX_TEXT);
        var runner = new ApplicationContextRunner().withUserConfiguration(PublicationTransactions.class)
                .withConfiguration(AutoConfigurations.of(io.saasforge.document.autoconfigure.DocumentContentAutoConfiguration.class, DocumentPublicationAutoConfiguration.class))
                .withBean(DocumentTemplateRevisionRepository.class, () -> repository)
                .withBean(DocumentTemplateRepository.class, () -> templates)
                .withBean(DocumentTemplateMappingRepository.class, () -> mock(DocumentTemplateMappingRepository.class))
                .withBean(FileApplicationService.class, () -> fileService)
                .withBean(DocumentTemplateRenderer.class, () -> renderer)
                .withBean(AuthorizationPort.class, () -> authorization).withBean(ObjectMapper.class, ObjectMapper::new)
                .withBean(Clock.class, Clock::systemUTC).withBean(PlatformTransactionManager.class, () -> transactionManager);
        return new PublicationFixture(runner, revision);
    }

    private static SecurityContext sharedEditor(Long tenant, Long actor) {
        return new SecurityContext(new TenantContext(tenant, "tenant-" + tenant, "ORGANIZATION", "Tenant", 0), editor().appContext(),
                new SecurityActor(PrincipalType.SYS_USER, actor, "Editor", "INTERNAL"), Set.of(), Set.of(), List.of(), "shared-test");
    }

    @org.springframework.context.annotation.Configuration(proxyBeanMethods = false)
    @EnableTransactionManagement(proxyTargetClass = true)
    static class PublicationTransactions { }

    private record PublicationFixture(ApplicationContextRunner context, DocumentTemplateRevision revision) { }

    private static PublicationFixture publicationFixture(String checkFirst, List<Boolean> authorizationStates,
            AtomicBoolean permitted, Runnable duringRender) {
        byte[] bytes = "file-contract-test".getBytes(java.nio.charset.StandardCharsets.UTF_8);
        var original = content(2L, 20L, "managed").template();
        var template = new io.saasforge.document.domain.DocumentTemplateSnapshot(original.id(), original.appId(), original.templateCode(), original.templateVersion(),
                original.templateName(), original.templateType(), DocumentTemplateSource.fileAsset(9L, "file-code"),
                original.contentType(), CODEC.digest(bytes), original.status(), Map.of(), original.versionNo());
        var revision = stageContent(DocumentTemplateContent.from(template, List.of()), 1);
        var files = mock(FileApplicationService.class);
        when(files.readAppSharedContentForAccessBounded(any(), anyInt())).thenAnswer(call -> {
            if (checkFirst.equals("transaction")) assertThat(TransactionSynchronizationManager.isActualTransactionActive()).as("file read outside transaction").isFalse();
            assertThat((int) call.getArgument(1)).as("File bounded read maximum").isBetween(1, 16 * 1024 * 1024);
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).as("file read outside transaction").isFalse();
            ReadAppSharedFileContentCommand command = call.getArgument(0);
            assertThat(command.context()).isEqualTo(editor());
            assertThat(command.expectedBinding().bizId()).isEqualTo("20");
            return new FileContentResult("file-code", "template.docx", template.contentType(), (long) bytes.length, bytes);
        });
        var renderer = mock(DocumentTemplateRenderer.class);
        when(renderer.templateType()).thenReturn(DocumentTemplateType.DOCX_TEXT);
        when(renderer.render(any(), any(), any())).thenAnswer(call -> {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).as("renderer outside transaction").isFalse();
            duringRender.run();
            return bytes;
        });
        var authorization = mock(AuthorizationPort.class);
        when(authorization.authorize(any(), any())).thenAnswer(call -> {
            authorizationStates.add(TransactionSynchronizationManager.isActualTransactionActive());
            return permitted.get() ? PermissionDecision.allowed() : null;
        });
        var runner = new ApplicationContextRunner()
                .withUserConfiguration(PublicationTransactions.class)
                .withConfiguration(AutoConfigurations.of(io.saasforge.document.autoconfigure.DocumentContentAutoConfiguration.class, DocumentPublicationAutoConfiguration.class))
                .withBean(DocumentTemplateRevisionRepository.class, () -> repository)
                .withBean(DocumentTemplateRepository.class, () -> mock(DocumentTemplateRepository.class))
                .withBean(DocumentTemplateMappingRepository.class, () -> mock(DocumentTemplateMappingRepository.class))
                .withBean(FileApplicationService.class, () -> files)
                .withBean(DocumentTemplateRenderer.class, () -> renderer)
                .withBean(AuthorizationPort.class, () -> authorization)
                .withBean(ObjectMapper.class, ObjectMapper::new)
                .withBean(Clock.class, Clock::systemUTC)
                .withBean(PlatformTransactionManager.class, () -> transactionManager);
        return new PublicationFixture(runner, revision);
    }

    private static SecurityContext editor() {
        return new SecurityContext(new TenantContext(9L, "tenant", "ADMIN", "Tenant", 0), new AppContext(2L, "app", "App", 0),
                new SecurityActor(PrincipalType.SYS_USER, 42L, "Editor", "INTERNAL"), Set.of(), Set.of(), List.of(), "test");
    }
    @Test void ordinaryPublicationPreservesOtherDeferredWritesAndPreviouslyPublishedContent() {
        tx.executeWithoutResult(status -> {
            jdbc.execute("""
                    create temporary table document_publication_order(id bigint primary key, position integer,
                        unique(position) deferrable initially deferred) on commit drop
                    """);
            jdbc.update("insert into document_publication_order(id, position) values(1, 17), (2, 17)");
            var first = stage(2L, 20L, 1, "First publication");
            repository.publish(2L, 20L, first.id(), repository.head(2L, 20L).orElseThrow().rowVersionNo(), 42L, Instant.now());
            var next = stage(2L, 20L, 2, "Next publication");
            repository.publish(2L, 20L, next.id(), repository.head(2L, 20L).orElseThrow().rowVersionNo(), 42L, Instant.now());
            jdbc.update("update document_publication_order set position=18 where id=2");
            jdbc.execute("set constraints all immediate");
            assertThat(published.exactPublished(2L, 20L, first.id()).orElseThrow().template().templateName())
                    .isEqualTo("First publication");
            assertThat(published.exactPublished(2L, 20L, next.id()).orElseThrow().template().templateName())
                    .isEqualTo("Next publication");
            assertThat(jdbc.queryForObject("select count(*) from document_template_publication_action", Long.class)).isEqualTo(2);
            status.setRollbackOnly();
        });
    }
    private static DocumentTemplateRevision stage(Long app, Long template, long number, String name) {
        return stageContent(content(app, template, name), number);
    }
    private static DocumentTemplateRevision stageContent(DocumentTemplateContent content, long number) {
        return tx.execute(s -> {
            Long app = content.template().appId();
            Long template = content.template().id();
            var head = repository.lock(app, template).orElseThrow();
            String snapshot = CODEC.encode(content);
            var revision = new DocumentTemplateRevision(MybatisPlusIdGenerator.nextId(), app, template, number, snapshot,
                    CODEC.digest(snapshot), "SYS_USER", 42L, null, Instant.now());
            repository.append(revision, head.rowVersionNo());
            return revision;
        });
    }
    private static DocumentTemplateContent content(Long app, Long template, String name) {
        return DocumentTemplateContent.from(new DocumentTemplate(template, app, "same", "v1", name, DocumentTemplateType.DOCX_TEXT,
                DocumentTemplateSource.localPath("/tmp/test.docx"), "application/vnd.openxmlformats-officedocument.wordprocessingml.document", null,
                DocumentTemplateStatus.ACTIVE, Map.of(), 0L, io.saasforge.document.domain.DocumentTemplateAudit.created(new MetadataMaintenanceActor(io.saasforge.security.PrincipalType.SYS_USER, 71L, null), java.time.Instant.EPOCH)), List.of());
    }
    private static void insertTemplate(Long app, Long id) {
        jdbc.update("""
                insert into document_template(id,app_id,template_code,template_version,template_name,template_type,source_type,local_path,
                    content_type,status,config_payload,created_at,updated_at,version_no,created_by_type,created_by_id,updated_by_type,updated_by_id)
                values (?,?,'same','v1','test','DOCX_TEXT','LOCAL_PATH','/tmp/test.docx',
                    'application/vnd.openxmlformats-officedocument.wordprocessingml.document','ACTIVE','{}',now(),now(),0,'SYS_USER',1,'SYS_USER',1)
                """, id, app);
    }
}
