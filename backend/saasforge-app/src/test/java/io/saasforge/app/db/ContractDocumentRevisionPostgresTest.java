package io.saasforge.app.db;

import org.flywaydb.core.Flyway;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Testcontainers
class ContractDocumentRevisionPostgresTest {
    @Container static final PostgreSQLContainer DATABASE = new PostgreSQLContainer("postgres:16-alpine");

    @Test void publishedContractsKeepTheirExactDocumentRevisionAcrossLaterPublications() throws Exception {
        var source = new DriverManagerDataSource(DATABASE.getJdbcUrl(), DATABASE.getUsername(), DATABASE.getPassword());
        var jdbc = new JdbcTemplate(source);
        Flyway.configure().dataSource(source).locations("classpath:db/migration").load().migrate();
        io.saasforge.testsupport.PlatformSchemaFixture.seedScope(source, 2L, 2L);
        io.saasforge.testsupport.PlatformSchemaFixture.seedScope(source, 3L, 3L);
        new TransactionTemplate(new DataSourceTransactionManager(source)).executeWithoutResult(transaction -> {
            for (long app : new long[] {2L, 3L}) {
                long doc = app * 100, mapping = doc + 1, template = doc + 2;
                jdbc.update("""
                        insert into document_template(id,app_id,template_code,template_version,template_name,template_type,
                            source_type,local_path,content_type,status,config_payload,created_at,updated_at,version_no,
                            created_by_type,created_by_id,updated_by_type,updated_by_id)
                        values (?,?,'CONTRACT_DOC','v1','Contract document','DOCX_TEXT','LOCAL_PATH','/fixture.docx',
                            'application/vnd.openxmlformats-officedocument.wordprocessingml.document','ACTIVE','{}',now(),now(),0,
                            'SYS_USER',9,'SYS_USER',9)
                        """, doc, app);
                jdbc.update("""
                        insert into document_template_mapping(id,app_id,template_id,mapping_code,mapping_name,status,
                            mapping_definition,definition_checksum,created_at,updated_at,version_no,
                            created_by_type,created_by_id,updated_by_type,updated_by_id)
                        values (?,?,?,'DEFAULT','Default','ACTIVE','{"fields":[]}','fixture',now(),now(),0,
                            'SYS_USER',9,'SYS_USER',9)
                        """, mapping, app, doc);
                jdbc.update("""
                        insert into contract_template(id,app_id,template_code,template_name,biz_scene,status,created_at,updated_at)
                        values (?,?,'PIN_CONTRACT','Pin contract','TEST','ACTIVE',now(),now())
                        """, template, app);
                String snapshot = "{\"template\":{\"id\":\"" + doc + "\",\"appId\":\"" + app
                        + "\",\"templateCode\":\"CONTRACT_DOC\",\"templateVersion\":\"v1\",\"status\":\"ACTIVE\"},"
                        + "\"mappings\":[{\"id\":\"" + mapping + "\",\"appId\":\"" + app + "\",\"templateId\":\"" + doc + "\"}]}";
                jdbc.update("""
                        insert into document_template_revision(id,app_id,template_id,revision_no,snapshot_json,digest,changed_by_type,changed_by,changed_at)
                        values (?,?,?,1,?,encode(sha256(convert_to(?,'UTF8')),'hex'),'SYS_USER',9,now())
                        """, doc, app, doc, snapshot, snapshot);
                jdbc.update("update document_template set draft_revision_id=?,content_revision_no=1,version_no=version_no+1,updated_at=now() where id=?", doc, doc);
                jdbc.update("update document_template set published_revision_id=?,draft_revision_id=null,version_no=version_no+1,updated_at=now() where id=?", doc, doc);
                jdbc.update("insert into document_template_publication_action(id,app_id,template_id,revision_id,published_by,published_at) values (?,?,?,?,9,now())", doc + 10, app, doc, doc);
                for (int number : new int[] {1, 2}) jdbc.update("""
                        insert into contract_template_version(id,app_id,template_id,version_no,version_name,status,
                            document_template_id,document_mapping_id,document_revision_id,created_at,updated_at,
                            preview_input_hash,preview_pdf_checksum,preview_page_count,previewed_at)
                        values (?,?,?,?,?,?,?,?,?,now(),now(),?,?,1,now())
                        """, doc + 2 + number, app, template, number, "v" + number, number == 1 ? "PUBLISHED" : "DRAFT",
                        doc, mapping, doc, "a".repeat(64), "b".repeat(64));
            }
            assertThat(jdbc.queryForObject("select document_revision_id from contract_template_version where id=203", Long.class)).isEqualTo(200L);
            assertThat(jdbc.queryForObject("select document_revision_id from contract_template_version where id=303", Long.class)).isEqualTo(300L);
            assertThat(jdbc.queryForObject("select preview_input_hash from contract_template_version where id=204", String.class)).isEqualTo("a".repeat(64));
            assertThat(jdbc.queryForObject("select preview_input_hash from contract_template_version where id=203", String.class)).isEqualTo("a".repeat(64));
            jdbc.update("""
                    insert into document_template_revision(id,app_id,template_id,revision_no,snapshot_json,digest,changed_by_type,changed_by,changed_at)
                    select 205,app_id,template_id,2,snapshot_json,digest,'SYS_USER',9,now() from document_template_revision where id=200
                    """);
            jdbc.update("update document_template set draft_revision_id=205,content_revision_no=2,version_no=version_no+1,updated_at=now(),updated_by_type='SYS_USER',updated_by_id=9,updated_execution_reference=null where app_id=2 and id=200");
            jdbc.update("update document_template set published_revision_id=205,draft_revision_id=null,version_no=version_no+1,updated_at=now(),updated_by_type='SYS_USER',updated_by_id=9,updated_execution_reference=null where app_id=2 and id=200");
            jdbc.update("insert into document_template_publication_action(id,app_id,template_id,revision_id,published_by,published_at) values (206,2,200,205,9,now())");
            assertThat(jdbc.queryForObject("select document_revision_id from contract_template_version where id=203", Long.class)).isEqualTo(200L);
            assertRejectedWithoutAbortingTransaction(source, () -> jdbc.update("update contract_template_version set document_revision_id=205 where id=203"))
                    .hasMessageContaining("CONTRACT_PUBLISHED_DOCUMENT_PIN_IMMUTABLE");
            assertRejectedWithoutAbortingTransaction(source, () -> jdbc.update("update contract_template_version set document_revision_id=300 where id=204"))
                    .hasMessageContaining("CONTRACT_DOCUMENT_MAPPING_REVISION_MISMATCH");
            assertRejectedWithoutAbortingTransaction(source, () -> jdbc.update("update contract_template_version set document_mapping_id=301 where id=204"))
                    .hasMessageContaining("CONTRACT_DOCUMENT_MAPPING_REVISION_MISMATCH");
            jdbc.update("delete from document_template_mapping where id=201");
            assertThat(jdbc.queryForObject("select document_mapping_id from contract_template_version where id=203", Long.class)).isEqualTo(201L);
            jdbc.update("update contract_template_version set document_revision_id=205 where id=204");
            assertThat(jdbc.queryForObject("select document_revision_id from contract_template_version where id=204", Long.class)).isEqualTo(205L);
        });
    }
    private static org.assertj.core.api.AbstractThrowableAssert<?, ? extends Throwable> assertRejectedWithoutAbortingTransaction(DriverManagerDataSource source, Runnable mutation) {
        var nested = new TransactionTemplate(new DataSourceTransactionManager(source));
        nested.setPropagationBehavior(org.springframework.transaction.TransactionDefinition.PROPAGATION_NESTED);
        return assertThatThrownBy(() -> nested.executeWithoutResult(status -> mutation.run()));
    }
}
