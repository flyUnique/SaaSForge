package io.saasforge.app.document;

import io.saasforge.document.adapter.persistence.mybatis.DocumentTemplateMapper;
import io.saasforge.document.adapter.persistence.mybatis.DocumentTemplateMappingMapper;
import org.apache.ibatis.mapping.Environment;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.MybatisSqlSessionFactoryBuilder;
import org.apache.ibatis.transaction.jdbc.JdbcTransactionFactory;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Current configuration audit and exact App/CAS behavior. */
@Testcontainers
class DocumentConfigurationActorPostgresTest {
    @Container static final PostgreSQLContainer DATABASE = new PostgreSQLContainer("postgres:16-alpine");
    private static boolean migrated;

    @Test void creatorIsImmutableAndInvalidOrAuditOnlyMutationsAreRejected() {
        var jdbc = schema(); insert(jdbc, 764101, 1, 71);
        for (String table : List.of("document_template", "document_template_mapping")) {
            long id = table.equals("document_template") ? 764101 : 764102;
            String column = table.equals("document_template") ? "template_name" : "mapping_name";
            for (String assignment : List.of("created_by_id=72", "updated_by_type='CUSTOMER'", "updated_by_id=0", "updated_by_id=null", "updated_by_type='SYSTEM',updated_by_id=99", "updated_execution_reference='job:spoofed-user-source'",
                "updated_by_type='SYSTEM',updated_by_id=null,updated_execution_reference=' '",
                "updated_by_type='SYSTEM',updated_by_id=null,updated_execution_reference=' job:72'",
                "updated_by_type='SYSTEM',updated_by_id=null,updated_execution_reference=E'job:\\n72'"))
                assertThatThrownBy(() -> jdbc.update("update " + table + " set " + column + "='Invalid',version_no=version_no+1," + assignment + " where id=" + id)).isInstanceOf(RuntimeException.class);
            assertThatThrownBy(() -> jdbc.update("update " + table + " set updated_by_id=72,version_no=version_no+1 where id=" + id)).isInstanceOf(RuntimeException.class);
            jdbc.update("update " + table + " set " + column + "='Explicit system maintenance',updated_by_type='SYSTEM',updated_by_id=null,updated_execution_reference='migration:test-document-maintenance',updated_at=now(),version_no=version_no+1 where id=" + id);
            assertThat(jdbc.queryForMap("select created_by_id,updated_by_type,updated_by_id,version_no from " + table + " where id=?", id))
                    .containsEntry("created_by_id", 71L).containsEntry("updated_by_type", "SYSTEM").containsEntry("updated_by_id", null).containsEntry("version_no", 1L);
        }
    }

    @Test void exactMapperUpdatesCarryActualEditorAndRejectStaleAndCrossAppRows() throws Exception {
        var jdbc = schema();
        io.saasforge.testsupport.PlatformSchemaFixture.seedScope(jdbc.getDataSource(), 2L, 2L);
        insert(jdbc, 764201, 1, 71); insert(jdbc, 764211, 2, 81);
        var configuration = new MybatisConfiguration();
        configuration.setEnvironment(new Environment("document-actor", new JdbcTransactionFactory(), jdbc.getDataSource()));
        configuration.setMapUnderscoreToCamelCase(true);
        configuration.addMapper(DocumentTemplateMapper.class); configuration.addMapper(DocumentTemplateMappingMapper.class);
        var session = new SqlSessionTemplate(new MybatisSqlSessionFactoryBuilder().build(configuration));
        var templates = session.getMapper(DocumentTemplateMapper.class); var mappings = session.getMapper(DocumentTemplateMappingMapper.class);
        var row = templates.selectById(764201L); row.setTemplateName("App one editor"); row.setUpdatedById(72L); row.setUpdatedAt(Instant.now()); row.setVersionNo(1L);
        assertThat(templates.updateByAppIdAndVersion(row, 0)).isEqualTo(1);
        assertThat(templates.updateByAppIdAndVersion(row, 0)).isZero();
        var foreign = templates.selectById(764211L); foreign.setAppId(1L); foreign.setTemplateName("Cross App"); foreign.setUpdatedById(72L); foreign.setUpdatedAt(Instant.now()); foreign.setVersionNo(1L);
        assertThat(templates.updateByAppIdAndVersion(foreign, 0)).isZero();
        var mapping = mappings.selectById(764202L); mapping.setMappingName("App one mapping editor"); mapping.setUpdatedById(72L); mapping.setUpdatedAt(Instant.now()); mapping.setVersionNo(1L);
        assertThat(mappings.updateByAppIdAndVersion(mapping, 0)).isEqualTo(1);
        assertThat(mappings.updateByAppIdAndVersion(mapping, 0)).isZero();
        var foreignMapping = mappings.selectById(764212L); foreignMapping.setAppId(1L); foreignMapping.setTemplateId(764201L); foreignMapping.setMappingName("Cross mapping"); foreignMapping.setUpdatedById(72L); foreignMapping.setUpdatedAt(Instant.now()); foreignMapping.setVersionNo(1L);
        assertThat(mappings.updateByAppIdAndVersion(foreignMapping, 0)).isZero();
        for (String table : List.of("document_template", "document_template_mapping")) {
            assertThat(jdbc.queryForMap("select created_by_id,updated_by_id,version_no from " + table + " where id=?", table.equals("document_template") ? 764211 : 764212))
                    .containsEntry("created_by_id", 81L).containsEntry("updated_by_id", 81L).containsEntry("version_no", 0L);
            assertThat(jdbc.queryForMap("select created_by_id,updated_by_id,version_no from " + table + " where id=?", table.equals("document_template") ? 764201 : 764202))
                    .containsEntry("created_by_id", 71L).containsEntry("updated_by_id", 72L).containsEntry("version_no", 1L);
        }
    }

    private static synchronized JdbcTemplate schema() {
        var source = new DriverManagerDataSource(DATABASE.getJdbcUrl(), DATABASE.getUsername(), DATABASE.getPassword()); var jdbc = new JdbcTemplate(source);
        if (!migrated) {
            Flyway.configure().dataSource(source).locations("classpath:db/migration").load().migrate();
            migrated = true;
        }
        jdbc.update("delete from document_template_mapping where id between 764100 and 764299");
        jdbc.update("delete from document_template where id between 764100 and 764299"); return jdbc;
    }
    private static void insert(JdbcTemplate jdbc, long id, long app, long actor) {
        jdbc.update("""
                insert into document_template(id,app_id,template_code,template_version,template_name,template_type,source_type,local_path,content_type,status,config_payload,created_at,updated_at,version_no,
                    created_by_type,created_by_id,updated_by_type,updated_by_id)
                values(?,?,'same-document','v1','Document','DOCX_TEXT','LOCAL_PATH','/fixture.docx','application/vnd.openxmlformats-officedocument.wordprocessingml.document','DRAFT','{}',now(),now(),0,'SYS_USER',?,'SYS_USER',?)
                """, id, app, actor, actor);
        jdbc.update("""
                insert into document_template_mapping(id,app_id,template_id,mapping_code,mapping_name,status,mapping_definition,definition_checksum,created_at,updated_at,version_no,
                    created_by_type,created_by_id,updated_by_type,updated_by_id)
                values(?,?,?,'same-mapping','Mapping','DRAFT','{"fields":[]}','fixture',now(),now(),0,'SYS_USER',?,'SYS_USER',?)
                """, id + 1, app, id, actor, actor);
    }
}
