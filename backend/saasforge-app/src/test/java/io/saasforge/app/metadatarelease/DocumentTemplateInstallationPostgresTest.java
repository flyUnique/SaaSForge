package io.saasforge.app.metadatarelease;

import io.saasforge.metadata.MetadataScope;

import io.saasforge.metadata.installation.MetadataMaintenanceActor;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.common.id.MybatisPlusIdGenerator;
import io.saasforge.document.adapter.persistence.jdbc.JdbcDocumentTemplateInstallationRepository;
import io.saasforge.document.application.DocumentTemplateContentCodec;
import io.saasforge.document.application.DocumentTemplateInstallationService;
import io.saasforge.document.domain.DocumentTemplateDefinition;
import io.saasforge.document.domain.DocumentTemplateIdentity;
import io.saasforge.document.domain.DocumentTemplateMappingDefinition;
import io.saasforge.document.domain.DocumentTemplateMappingStatus;
import io.saasforge.document.domain.DocumentTemplateSource;
import io.saasforge.document.domain.DocumentTemplateStatus;
import io.saasforge.document.domain.DocumentTemplateType;
import io.saasforge.document.port.DocumentInstallationValidator;
import io.saasforge.document.port.DocumentInstallationPublicationFiles;
import io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort;
import io.saasforge.metadata.installation.NativeInstallationReference;
import io.saasforge.metadata.installation.NativeMetadataOwner;
import io.saasforge.metadatarelease.adapter.persistence.jdbc.JdbcNativeInstallationJournal;
import io.saasforge.security.AppContext;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityActor;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import io.saasforge.testsupport.PlatformSchemaFixture;
import com.zaxxer.hikari.HikariDataSource;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Testcontainers;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** Real native DB and journal; validator is explicitly an isolated target-validation port double. */
@Testcontainers(disabledWithoutDocker = true)
class DocumentTemplateInstallationPostgresTest {
    private static final io.saasforge.metadata.installation.NativeExecutionFence TEST_EXECUTION_FENCE = org.mockito.Mockito.mock(io.saasforge.metadata.installation.NativeExecutionFence.class, org.mockito.Mockito.CALLS_REAL_METHODS);
    @ParameterizedTest @CsvSource({"2,false", "83,false", "2,true", "83,true"})
    void independentlySealsPublishesAndRestoresWithoutConsumingAuthorDraft(long app, boolean authorDraft) throws Exception {
        try (var database = new PostgreSQLContainer("postgres:18-alpine"); var source = new HikariDataSource()) {
            database.start(); source.setJdbcUrl(database.getJdbcUrl()); source.setUsername(database.getUsername()); source.setPassword(database.getPassword());
            PlatformSchemaFixture.initialize(source); PlatformSchemaFixture.seedScope(source, app, 9L); PlatformSchemaFixture.seedScope(source, app, 970754L);
            var jdbc = new JdbcTemplate(source); var tx = new TransactionTemplate(new DataSourceTransactionManager(source));
            var now = Instant.parse("2026-10-05T12:00:00Z"); var clock = Clock.fixed(now, ZoneOffset.UTC);
            var owner = new NativeMetadataOwner(MetadataScope.APP, app, null); var original = caller(app);
            var authority = mock(MetadataOwnerAuthorizationPort.class);
            when(authority.requireAllowed(any(), any(), anyString())).thenAnswer(call -> new MetadataOwnerAuthorizationPort.Authorization(call.getArgument(1), null, true));
            var codec = new DocumentTemplateContentCodec(new tools.jackson.databind.json.JsonMapper().rebuild().findAndAddModules().build());
            var repo = new JdbcDocumentTemplateInstallationRepository(jdbc);
            var publicationFiles = new DocumentInstallationPublicationFiles() {
                @Override public void requireAvailable(SecurityContext context, NativeMetadataOwner actualOwner, NativeInstallationReference reference,
                        io.saasforge.document.domain.DocumentTemplateRevision revision, io.saasforge.document.domain.DocumentTemplateContent content) {
                    assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isTrue();
                    assertThat(context).isSameAs(original); assertThat(actualOwner).isEqualTo(owner);
                    if (!Boolean.TRUE.equals(jdbc.queryForObject("select status='AVAILABLE' and checksum_sha256=? from file_asset where file_code=? and tenant_id=?", Boolean.class,
                            content.template().checksumSha256(), content.template().source().fileCode(), content.template().source().fileTenantId())))
                        throw new IllegalStateException("TARGET_FILE_UNAVAILABLE");
                }
                @Override public void bindPublished(SecurityContext context, NativeMetadataOwner actualOwner, NativeInstallationReference reference,
                        io.saasforge.document.domain.DocumentTemplateRevision revision, io.saasforge.document.domain.DocumentTemplateContent content) {
                    assertThat(jdbc.queryForObject("select count(*) from document_template_publication_action where app_id=? and template_id=? and revision_id=?", Long.class,
                            actualOwner.appId(), revision.templateId(), revision.id())).isEqualTo(1);
                }
            };
            var service = new DocumentTemplateInstallationService(repo, authority, new JdbcNativeInstallationJournal(jdbc, clock), codec,
                    (context, actualOwner, revision, content, fence) -> {
                        assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
                        assertThat(context).isSameAs(original); assertThat(actualOwner).isEqualTo(owner);
                        assertThat(content.mappings()).extracting(mapping -> mapping.status()).containsExactly(
                                DocumentTemplateMappingStatus.DRAFT, DocumentTemplateMappingStatus.ACTIVE, DocumentTemplateMappingStatus.RETIRED);
                        return new DocumentInstallationValidator.Validation(revision.digest(), content.template().checksumSha256(), "b".repeat(64));
                    }, publicationFiles, tx, clock, MybatisPlusIdGenerator::nextId);
            var definition = definition();
            jdbc.update("""
                    insert into file_asset(id,tenant_id,file_code,original_filename,content_type,extension,size_bytes,checksum_sha256,storage_provider,
                        storage_bucket,object_key,upload_mode,status,sensitivity_level,created_by_type,created_by_id,created_at,updated_at)
                    values(?,970754,'qualified-source','document.docx',?,'docx',1,?,'TEST','test','document','DIRECT','AVAILABLE','RESTRICTED','SYS_USER',1,?,?)
                    """, MybatisPlusIdGenerator.nextId(), definition.contentType(), definition.checksumSha256(), java.sql.Timestamp.from(now), java.sql.Timestamp.from(now));
            Long authorRevisionId = authorDraft ? seedPublishedAuthorAndDraft(jdbc, tx, codec, app, definition, now) : null;
            var authorBaseline = service.inspect(original, owner, definition.identity());
            var configuration = new org.apache.ibatis.session.Configuration(new org.apache.ibatis.mapping.Environment("native-document", new org.mybatis.spring.transaction.SpringManagedTransactionFactory(), source));
            configuration.setMapUnderscoreToCamelCase(true);
            configuration.addMapper(io.saasforge.document.adapter.persistence.mybatis.DocumentTemplateRevisionMapper.class);
            var session = new org.mybatis.spring.SqlSessionTemplate(new org.apache.ibatis.session.SqlSessionFactoryBuilder().build(configuration));
            var ordinary = new io.saasforge.document.adapter.persistence.mybatis.MybatisDocumentTemplateRevisionRepository(session.getMapper(io.saasforge.document.adapter.persistence.mybatis.DocumentTemplateRevisionMapper.class));
            var ref = new NativeInstallationReference(MybatisPlusIdGenerator.nextId(), 1, "c".repeat(64));
            var prepared = service.prepareInstallationContent(original, owner, ref, definition, TEST_EXECUTION_FENCE);
            assertThat(prepared.revisionId()).isPositive();
            var before = service.inspect(original, owner, definition.identity());
            assertThat(before.updatedBy().id()).isEqualTo(original.actor().actorId());
            assertRowActor(jdbc, app, prepared.templateId(), authorDraft ? 71L : 1L, 1L, now);
            assertThat(codec.encode(service.candidateContent(original, prepared)))
                    .doesNotContain("createdBy", "updatedBy", "createdAt", "updatedAt", "audit", "actorProvenance");
            assertThat(before.draftRevisionId()).isEqualTo(authorRevisionId);
            assertThat(before.publishedRevisionId()).isEqualTo(authorBaseline.publishedRevisionId());
            if (authorDraft) assertThat(before.authorJson()).isEqualTo(authorBaseline.authorJson());
            assertThat(before.mappingsJson()).isEqualTo(authorBaseline.mappingsJson());
            assertThat(ordinary.count(app, prepared.templateId())).isEqualTo(authorDraft ? 2 : 0);
            if (!authorDraft) assertThat(ordinary.findPublishedSource(app,prepared.templateId(),970754L,"qualified-source")).isEmpty();
            assertThat(ordinary.list(app, prepared.templateId(), 0, 100)).noneMatch(row -> row.id().equals(prepared.revisionId()));
            assertThat(jdbc.queryForObject("select count(*) from document_template_revision where app_id=?", Long.class, app)).isEqualTo(authorDraft ? 3 : 1);
            assertThat(jdbc.queryForObject("select count(*) from document_template_installation_validation where app_id=?", Long.class, app)).isEqualTo(1);
            var expiredClock = Clock.offset(clock, java.time.Duration.ofSeconds(601));
            var expiredService = new DocumentTemplateInstallationService(repo, authority, new JdbcNativeInstallationJournal(jdbc, expiredClock), codec,
                    mock(DocumentInstallationValidator.class), publicationFiles, tx, expiredClock, MybatisPlusIdGenerator::nextId);
            assertThatThrownBy(() -> tx.execute(status -> expiredService.finalizeInstallationPublication(original, prepared, before))).isInstanceOf(RuntimeException.class);
            assertThat(service.inspect(original, owner, definition.identity())).isEqualTo(before);
            jdbc.update("update file_asset set status='BLOCKED',version_no=version_no+1 where file_code='qualified-source'");
            assertThatThrownBy(() -> tx.execute(status -> service.finalizeInstallationPublication(original, prepared, before))).isInstanceOf(RuntimeException.class);
            assertThat(service.inspect(original, owner, definition.identity())).isEqualTo(before);
            jdbc.update("update file_asset set status='AVAILABLE',version_no=version_no+1 where file_code='qualified-source'");
            var applied = tx.execute(status -> service.finalizeInstallationPublication(original, prepared, before));
            assertThat(expiredService.describePreparation(original, owner, prepared.reference(), prepared.identity())).isEqualTo(prepared);
            assertThat(expiredService.candidateContent(original, prepared)).isEqualTo(service.candidateContent(original, prepared));
            assertThatThrownBy(() -> expiredService.preparedContent(original, prepared)).isInstanceOf(RuntimeException.class);
            assertThat(applied.after().publishedRevisionId()).isEqualTo(prepared.revisionId());
            assertThat(applied.after().updatedBy().id()).isEqualTo(1L);
            assertRowActor(jdbc, app, prepared.templateId(), authorDraft ? 71L : 1L, 1L, now);
            assertThat(applied.after().draftRevisionId()).isEqualTo(authorRevisionId);
            assertThat(applied.after().authorJson()).isEqualTo(before.authorJson()); assertThat(applied.after().mappingsJson()).isEqualTo(before.mappingsJson());
            assertThat(ordinary.findPublishedRevision(app, prepared.templateId(), prepared.revisionId())).isPresent();
            assertThat(ordinary.findPublishedSource(app,prepared.templateId(),970754L,"qualified-source").orElseThrow().id()).isEqualTo(prepared.revisionId());
            assertThat(ordinary.findPublishedSource(app+1,prepared.templateId(),970754L,"qualified-source")).isEmpty();
            assertThat(ordinary.findPublishedSource(app,prepared.templateId(),970755L,"qualified-source")).isEmpty();
            assertThat(ordinary.findPublishedSource(app,prepared.templateId(),970754L,"wrong-code")).isEmpty();
            var restore = service.prepareRestoration(original, prepared, TEST_EXECUTION_FENCE);
            tx.executeWithoutResult(status -> service.restore(original, restore));
            assertRowActor(jdbc, app, prepared.templateId(), authorDraft ? 71L : 1L, 1L, now);
            if (authorDraft) assertThat(jdbc.queryForList("select created_by_id,updated_by_id from document_template_mapping where app_id=? and template_id=?", app, prepared.templateId()))
                    .allSatisfy(row -> assertThat(row).containsEntry("created_by_id", 71L).containsEntry("updated_by_id", 71L));
            var restored = service.inspect(original, owner, definition.identity());
            assertThat(restored.publishedRevisionId()).isEqualTo(authorBaseline.publishedRevisionId());
            assertThat(restored.draftRevisionId()).isEqualTo(authorRevisionId);
            assertThat(restored.authorJson()).isEqualTo(before.authorJson()); assertThat(restored.mappingsJson()).isEqualTo(before.mappingsJson());
            assertThat(jdbc.queryForObject("select count(*) from document_template_revision where app_id=?", Long.class, app)).isEqualTo(authorDraft ? 3 : 1);
            assertThat(jdbc.queryForObject("select count(*) from document_template_publication_action where app_id=?", Long.class, app)).isEqualTo(authorDraft ? 2 : 1);
            assertThat(jdbc.queryForObject("select count(*) from metadata_native_installation_action where resource_type='DOCUMENT_TEMPLATE' and owner_app_id=?", Long.class, app)).isEqualTo(3);
            assertThatThrownBy(() -> tx.executeWithoutResult(status -> service.restore(original, restore))).isInstanceOf(RuntimeException.class);
            assertThatThrownBy(() -> service.inspect(caller(app + 1), owner, definition.identity())).isInstanceOf(RuntimeException.class);
            assertThatThrownBy(() -> jdbc.update("update document_template_installation_validation set preview_digest=?", "d".repeat(64))).isInstanceOf(RuntimeException.class);
            var next = service.prepareInstallationContent(original, owner, new NativeInstallationReference(MybatisPlusIdGenerator.nextId(), 1, "d".repeat(64)), definition, TEST_EXECUTION_FENCE);
            var nextBaseline = service.inspect(original, owner, definition.identity());
            if (authorDraft) jdbc.update("update document_template_mapping set mapping_name='Concurrent mapping',version_no=version_no+1,updated_at=now(),updated_by_type='SYS_USER',updated_by_id=1,updated_execution_reference=null where app_id=? and template_id=? and mapping_code='active'", app, next.templateId());
            else jdbc.update("update document_template set template_name='Concurrent author',version_no=version_no+1,updated_at=now(),updated_by_type='SYS_USER',updated_by_id=1,updated_execution_reference=null where app_id=? and id=?", app, next.templateId());
            assertThatThrownBy(() -> tx.execute(status -> service.finalizeInstallationPublication(original, next, nextBaseline))).isInstanceOf(RuntimeException.class);
            assertThat(jdbc.queryForObject("select count(*) from metadata_native_installation_action where resource_type='DOCUMENT_TEMPLATE' and owner_app_id=? and action='INSTALL'", Long.class, app)).isEqualTo(1);
        }
    }
    /** Creates genuine ordinary revision/publication facts in the actual DB; no legacy initially_published shortcut. */
    private static Long seedPublishedAuthorAndDraft(JdbcTemplate jdbc, TransactionTemplate tx, DocumentTemplateContentCodec codec,
            long app, DocumentTemplateDefinition definition, Instant at) {
        Long templateId = MybatisPlusIdGenerator.nextId(); Long publishedId = MybatisPlusIdGenerator.nextId(); Long draftId = MybatisPlusIdGenerator.nextId();
        Map<String, Long> mappingIds = new java.util.HashMap<>(); definition.mappings().forEach(mapping -> mappingIds.put(mapping.mappingCode(), MybatisPlusIdGenerator.nextId()));
        var published = definition.withNativeIdentities(app, templateId, 0, mappingIds);
        var draftTemplate = new io.saasforge.document.domain.DocumentTemplate(templateId, app, definition.identity().templateCode(), definition.identity().templateVersion(),
                "Unpublished author draft", definition.templateType(), definition.source(), definition.contentType(), definition.checksumSha256(), DocumentTemplateStatus.DRAFT, Map.of("author", "draft"), 2L, io.saasforge.document.domain.DocumentTemplateAudit.created(new MetadataMaintenanceActor(io.saasforge.security.PrincipalType.SYS_USER, 71L, null), java.time.Instant.EPOCH));
        var draft = io.saasforge.document.domain.DocumentTemplateContent.from(draftTemplate, published.mappings());
        tx.executeWithoutResult(status -> {
            jdbc.update("""
                    insert into document_template(id,app_id,template_code,template_version,template_name,template_type,source_type,file_tenant_id,file_code,content_type,
                        checksum_sha256,status,config_payload,created_at,updated_at,created_by_type,created_by_id,updated_by_type,updated_by_id) values(?,?,?,?,?,'DOCX_TEXT','FILE_ASSET',970754,'qualified-source',?,?,'ACTIVE','{}',?,?,'SYS_USER',71,'SYS_USER',71)
                    """, templateId,app,definition.identity().templateCode(),definition.identity().templateVersion(),"Published author",definition.contentType(),definition.checksumSha256(),java.sql.Timestamp.from(at),java.sql.Timestamp.from(at));
            appendRevision(jdbc,codec,app,templateId,publishedId,1,published,at);
            jdbc.update("update document_template set draft_revision_id=?,content_revision_no=1,version_no=version_no+1,updated_at=created_at,updated_by_type='SYS_USER',updated_by_id=71,updated_execution_reference=null where app_id=? and id=?",publishedId,app,templateId);
            jdbc.update("update document_template set published_revision_id=?,draft_revision_id=null,version_no=version_no+1,updated_at=created_at,updated_by_type='SYS_USER',updated_by_id=1,updated_execution_reference=null where app_id=? and id=?",publishedId,app,templateId);
            jdbc.update("insert into document_template_publication_action(id,app_id,template_id,revision_id,published_by,published_at) values(?,?,?,?,1,?)",MybatisPlusIdGenerator.nextId(),app,templateId,publishedId,java.sql.Timestamp.from(at));
            jdbc.update("update document_template set template_name='Unpublished author draft',status='DRAFT',config_payload='{\"author\":\"draft\"}',version_no=version_no+1,updated_at=created_at,updated_by_type='SYS_USER',updated_by_id=71,updated_execution_reference=null where app_id=? and id=?",app,templateId);
            appendRevision(jdbc,codec,app,templateId,draftId,2,draft,at);
            jdbc.update("update document_template set draft_revision_id=?,content_revision_no=2,version_no=version_no+1,updated_at=created_at,updated_by_type='SYS_USER',updated_by_id=71,updated_execution_reference=null where app_id=? and id=?",draftId,app,templateId);
            for (var mapping : draft.mappings()) jdbc.update("""
                    insert into document_template_mapping(id,app_id,template_id,mapping_code,mapping_name,status,mapping_definition,definition_checksum,created_at,updated_at,created_by_type,created_by_id,updated_by_type,updated_by_id)
                    values(?,?,?,?,?,?, '{"fields":[]}',?, ?,?,'SYS_USER',71,'SYS_USER',71)
                    """,mapping.id(),app,templateId,mapping.mappingCode(),mapping.mappingName(),mapping.status().name(),codec.digest("{\"fields\":[]}"),java.sql.Timestamp.from(at),java.sql.Timestamp.from(at));
        });
        return draftId;
    }
    private static void appendRevision(JdbcTemplate jdbc,DocumentTemplateContentCodec codec,long app,Long template,Long id,long ordinal,
            io.saasforge.document.domain.DocumentTemplateContent content,Instant at) {
        var snapshot=codec.encode(content);
        jdbc.update("""
                insert into document_template_revision(id,app_id,template_id,revision_no,snapshot_json,digest,changed_by_type,changed_by,changed_at)
                values(?,?,?,?,?,?,'SYS_USER',1,?)
                """,id,app,template,ordinal,snapshot,codec.digest(snapshot),java.sql.Timestamp.from(at));
    }
    private static void assertRowActor(JdbcTemplate jdbc, long app, Long templateId, long creator, long editor, Instant createdAt) {
        assertThat(jdbc.queryForMap("select created_by_type,created_by_id,updated_by_type,updated_by_id from document_template where app_id=? and id=?", app, templateId))
                .containsEntry("created_by_type", "SYS_USER").containsEntry("created_by_id", creator)
                .containsEntry("updated_by_type", "SYS_USER").containsEntry("updated_by_id", editor);
        assertThat(jdbc.queryForObject("select created_at from document_template where app_id=? and id=?", java.sql.Timestamp.class, app, templateId).toInstant()).isEqualTo(createdAt);
    }
    private static DocumentTemplateDefinition definition() {
        return new DocumentTemplateDefinition(new DocumentTemplateIdentity("shared", "business:v1"), "Installed document", DocumentTemplateType.DOCX_TEXT,
                DocumentTemplateSource.fileAsset(970754L, "qualified-source"), "application/vnd.openxmlformats-officedocument.wordprocessingml.document", "a".repeat(64),
                DocumentTemplateStatus.ACTIVE, Map.of(), List.of(
                    new DocumentTemplateDefinition.Mapping("draft", "Draft mapping", DocumentTemplateMappingStatus.DRAFT, new DocumentTemplateMappingDefinition(List.of())),
                    new DocumentTemplateDefinition.Mapping("active", "Active mapping", DocumentTemplateMappingStatus.ACTIVE, new DocumentTemplateMappingDefinition(List.of())),
                    new DocumentTemplateDefinition.Mapping("retired", "Retired mapping", DocumentTemplateMappingStatus.RETIRED, new DocumentTemplateMappingDefinition(List.of()))));
    }
    private static SecurityContext caller(long app) {
        return new SecurityContext(new TenantContext(9L, "test", "TEST", "Test", 1L), new AppContext(app, "app-" + app, "App", 1L),
                new SecurityActor(PrincipalType.SYS_USER, 1L, "Admin", "INTERNAL"), Set.of("SUPER_ADMIN"), Set.of(), List.of(), "document-installation-test").withSessionId(77L);
    }
}
