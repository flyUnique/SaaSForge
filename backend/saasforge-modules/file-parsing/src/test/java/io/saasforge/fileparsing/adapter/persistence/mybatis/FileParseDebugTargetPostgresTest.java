package io.saasforge.fileparsing.adapter.persistence.mybatis;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.MybatisSqlSessionFactoryBuilder;
import io.saasforge.fileparsing.application.debug.FileParseDebugTargetService;
import io.saasforge.fileparsing.application.profile.FileParseProfileDefinitionValidator;
import io.saasforge.fileparsing.core.crypto.CanonicalJson;
import io.saasforge.fileparsing.core.profile.FileParseProfile;
import io.saasforge.fileparsing.core.profile.FileParseProfileDefinition;
import io.saasforge.fileparsing.core.profile.FileParseProfileVersion;
import io.saasforge.fileparsing.port.FileParseProfilePublication;
import io.saasforge.security.AppContext;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityActor;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import io.saasforge.testsupport.PlatformSchemaFixture;
import org.apache.ibatis.datasource.unpooled.UnpooledDataSource;
import org.apache.ibatis.mapping.Environment;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.SqlSessionTemplate;
import org.mybatis.spring.transaction.SpringManagedTransactionFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.json.JsonMapper;

import java.time.Instant;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** Native row/CAS/publication integration; configuration validation itself is covered by the validator suite. */
@Testcontainers(disabledWithoutDocker = true)
class FileParseDebugTargetPostgresTest {
    @Container static final PostgreSQLContainer DATABASE = new PostgreSQLContainer("postgres:18-alpine");
    private static final Instant NOW = Instant.parse("2026-10-27T15:00:00Z");
    private static final JsonMapper JSON = new JsonMapper();
    private static JdbcTemplate jdbc;
    private static MybatisFileParseProfileRepository profiles;
    private static TransactionTemplate transactions;
    private static FileParseDebugTargetService targets;

    @BeforeAll static void setup() throws Exception {
        var source = new UnpooledDataSource("org.postgresql.Driver", DATABASE.getJdbcUrl(), DATABASE.getUsername(), DATABASE.getPassword());
        PlatformSchemaFixture.initialize(source);
        jdbc = new JdbcTemplate(source);
        transactions = new TransactionTemplate(new DataSourceTransactionManager(source));
        var config = new MybatisConfiguration();
        config.setMapUnderscoreToCamelCase(true);
        config.setEnvironment(new Environment("test",new SpringManagedTransactionFactory(),source));
        config.addMapper(FileParseProfileMapper.class); config.addMapper(FileParseProfileVersionMapper.class);
        var session = new SqlSessionTemplate(new MybatisSqlSessionFactoryBuilder().build(config));
        profiles = new MybatisFileParseProfileRepository(session.getMapper(FileParseProfileMapper.class),
                session.getMapper(FileParseProfileVersionMapper.class),new FileParsingEntityConverter(JSON));
        var validator = mock(FileParseProfileDefinitionValidator.class);
        when(validator.freezeImplementations(any())).thenAnswer(call -> call.getArgument(0));
        targets = new FileParseDebugTargetService(profiles,validator);
    }
    @BeforeEach void reset() { jdbc.execute("truncate file_parse_profile_version,file_parse_profile"); }

    @Test void nativeDraftAuthorAndCasAreRequiredButAcceptedContentSurvivesLaterEdits() {
        var definition = definition(10L,1);
        var version = version(10L,31L,30L,definition,FileParseProfileVersion.Status.DRAFT);
        transactions.executeWithoutResult(status -> profiles.insertDraftProfile(profile(10L,30L,FileParseProfile.Status.DRAFT),version,9L,NOW));
        var frozen = targets.draft(context(10L,7L,9L),31L,0,version.contentHash());
        assertThatThrownBy(() -> targets.draft(context(10L,7L,8L),31L,0,version.contentHash())).hasMessageContaining("TARGET");
        assertThatThrownBy(() -> targets.draft(context(20L,7L,9L),31L,0,version.contentHash())).hasMessageContaining("TARGET");
        // APP metadata is shared across tenants; source Handler authorization remains a separate check.
        targets.revalidate(context(10L,8L,9L),frozen);
        transactions.executeWithoutResult(status -> assertThat(profiles.updateDraftVersion(version,0,8L,NOW.plusSeconds(1))).isTrue());
        targets.revalidate(context(10L,7L,9L),frozen);
        assertThatThrownBy(() -> targets.revalidatePrepared(context(10L,7L,9L),frozen)).hasMessageContaining("TARGET");
        assertThat(frozen.authorId()).isEqualTo(9L);
        assertThat(frozen.rowVersion()).isZero();
    }

    @Test void publicationReadsExactNativeVersionAcrossHeadChangesAndRejectsScopeOrDisabledProfile() {
        var first = definition(10L,1);
        var version = version(10L,31L,30L,first,FileParseProfileVersion.Status.PUBLISHED);
        transactions.executeWithoutResult(status -> profiles.savePublishedSnapshot(new FileParseProfile(null,10L,"debug","Debug","handler",null,FileParseProfile.Status.ACTIVE),version,
                FileParseProfilePublication.system(10L,"test-debug-publication"),NOW));
        var frozen = targets.published(context(10L,7L,9L),31L);
        transactions.executeWithoutResult(status -> profiles.savePublishedSnapshot(profiles.findProfile(10L,"debug").orElseThrow(),
                version(10L,32L,30L,definition(10L,2),FileParseProfileVersion.Status.PUBLISHED),
                FileParseProfilePublication.system(10L,"test-debug-publication-2"),NOW.plusSeconds(1)));
        targets.revalidate(context(10L,7L,9L),frozen);
        assertThat(frozen.versionId()).isEqualTo(31L);
        assertThatThrownBy(() -> targets.published(context(20L,7L,9L),31L)).hasMessageContaining("TARGET");
        jdbc.update("update file_parse_profile set status='DISABLED' where app_id=10 and profile_code='debug'");
        assertThatThrownBy(() -> targets.revalidate(context(10L,7L,9L),frozen)).hasMessageContaining("TARGET");
    }
    private static FileParseProfileDefinition definition(long app,int version) {
        return new FileParseProfileDefinition(app,"debug","Debug",version,"handler",
                new FileParseProfileDefinition.InputPolicy(Set.of("image/png","application/pdf"),1000,2,1000),List.of(),
                JSON.createObjectNode().put("type","object"),new FileParseProfileDefinition.QualityPolicy(0),
                new FileParseProfileDefinition.ReviewPolicy(false),new FileParseProfileDefinition.RetentionPolicy(1));
    }
    private static FileParseProfileVersion version(long app,long id,long profile,FileParseProfileDefinition definition,FileParseProfileVersion.Status status) {
        return new FileParseProfileVersion(id,profile,app,"debug",definition.versionNo(),"handler",status,definition.inputPolicy(),definition.stages(),
                definition.outputSchema(),definition.qualityPolicy(),definition.reviewPolicy(),definition.retentionPolicy(),
                CanonicalJson.sha256Hex(definition.toSnapshotJson(JSON)));
    }
    private static FileParseProfile profile(long app,long id,FileParseProfile.Status status) {
        return new FileParseProfile(id,app,"debug","Debug","handler",null,status);
    }
    private static SecurityContext context(long app,long tenant,long actor) {
        return new SecurityContext(new TenantContext(tenant,"tenant","GENERIC","Tenant",0L),new AppContext(app,"app","App",0L),
                new SecurityActor(PrincipalType.SYS_USER,actor,"User","INTERNAL"),Set.of(),Set.of(),List.of(),"trace");
    }
}
