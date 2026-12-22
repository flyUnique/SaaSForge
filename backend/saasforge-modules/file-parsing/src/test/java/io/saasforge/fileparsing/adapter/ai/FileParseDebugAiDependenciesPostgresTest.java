package io.saasforge.fileparsing.adapter.ai;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.MybatisSqlSessionFactoryBuilder;
import io.saasforge.ai.adapter.config.CatalogAiModelProfileRegistry;
import io.saasforge.ai.adapter.persistence.mybatis.AiUseCaseMapper;
import io.saasforge.ai.adapter.persistence.mybatis.AiPromptTemplateMapper;
import io.saasforge.ai.adapter.persistence.mybatis.AiModelProfileMapper;
import io.saasforge.ai.adapter.persistence.mybatis.MybatisAiModelProfileCatalogRepository;
import io.saasforge.ai.adapter.persistence.mybatis.MybatisPlusAiUseCaseRepository;
import io.saasforge.ai.adapter.persistence.mybatis.MybatisPlusAiPromptTemplateRepository;
import io.saasforge.ai.application.DefaultAiModelProfileCapabilityResolver;
import io.saasforge.ai.autoconfigure.AiProperties;
import io.saasforge.ai.core.AiExecutionMode;
import io.saasforge.ai.core.AiInputModality;
import io.saasforge.ai.core.AiManagedModelProfile;
import io.saasforge.ai.core.AiModelProfileRevision;
import io.saasforge.ai.core.AiModelProfileSettings;
import io.saasforge.ai.core.AiPromptTemplate;
import io.saasforge.ai.core.AiUseCase;
import io.saasforge.ai.port.AiModelProvider;
import io.saasforge.ai.port.AiModelRequest;
import io.saasforge.ai.port.AiModelResponse;
import io.saasforge.ai.port.AiProviderCapability;
import io.saasforge.fileparsing.config.FileParsingProperties;
import io.saasforge.fileparsing.core.debug.FileParseDebugRecords.Mode;
import io.saasforge.fileparsing.core.debug.FileParseDebugRecords.Scope;
import io.saasforge.fileparsing.core.debug.FileParseDebugTarget;
import io.saasforge.fileparsing.core.profile.FileParseProfileDefinition;
import io.saasforge.metadata.MetadataScope;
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
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Testcontainers
class FileParseDebugAiDependenciesPostgresTest {
    @Container static final PostgreSQLContainer DATABASE = new PostgreSQLContainer("postgres:18-alpine");
    static JdbcTemplate jdbc;
    static TransactionTemplate tx;
    static MybatisPlusAiUseCaseRepository useCases;
    static MybatisPlusAiPromptTemplateRepository templates;
    static MybatisAiModelProfileCatalogRepository catalog;
    static AiModuleFileParseDebugAiDependencies service;
    @BeforeAll static void initialize() throws Exception {
        var source=new UnpooledDataSource("org.postgresql.Driver",DATABASE.getJdbcUrl(),DATABASE.getUsername(),DATABASE.getPassword());
        PlatformSchemaFixture.initialize(source);
        jdbc=new JdbcTemplate(source); tx=new TransactionTemplate(new DataSourceTransactionManager(source));
        var config=new MybatisConfiguration(); config.setMapUnderscoreToCamelCase(true);
        config.setEnvironment(new Environment("test",new SpringManagedTransactionFactory(),source));
        config.addMapper(AiUseCaseMapper.class); config.addMapper(AiPromptTemplateMapper.class); config.addMapper(AiModelProfileMapper.class);
        var session=new SqlSessionTemplate(new MybatisSqlSessionFactoryBuilder().build(config));
        useCases=new MybatisPlusAiUseCaseRepository(session.getMapper(AiUseCaseMapper.class));
        templates=new MybatisPlusAiPromptTemplateRepository(session.getMapper(AiPromptTemplateMapper.class));
        catalog=new MybatisAiModelProfileCatalogRepository(session.getMapper(AiModelProfileMapper.class));
        var properties=new AiProperties(); properties.setProvider("gateway");
        var provider=new AiModelProvider() {
            public String providerCode() { return "gateway"; }
            public Set<AiProviderCapability> capabilities() { return Set.of(AiProviderCapability.MULTI_MESSAGE,AiProviderCapability.STRUCTURED_OUTPUT); }
            public AiModelResponse generate(AiModelRequest request) { throw new AssertionError("metadata preparation must not call provider"); }
        };
        service=new AiModuleFileParseDebugAiDependencies(useCases,templates,
                new DefaultAiModelProfileCapabilityResolver(new CatalogAiModelProfileRegistry(catalog,properties),List.of(provider)),new FileParsingProperties.Ai());
    }
    @BeforeEach void seed() {
        jdbc.execute("truncate ai_use_case,ai_prompt_template,ai_model_profile_revision,ai_model_profile");
        for (long app : List.of(10L,20L)) {
            useCases.insert(new AiUseCase(app*100,app,null,"extract",AiExecutionMode.SYNC,false,null,"vision",1,true,9L,9L,Instant.EPOCH,Instant.EPOCH,0L));
            templates.insert(template(app*100+1,app,null,1,"prompt-"+app,AiPromptTemplate.Status.ACTIVE));
            var model=new AiManagedModelProfile(app*100+2,app,"vision",new AiModelProfileSettings("model-"+app,1000,500,Set.of(AiInputModality.TEXT,AiInputModality.IMAGE),100,100),true,0L,9L,9L,Instant.EPOCH,Instant.EPOCH, MetadataScope.APP, null);
            tx.executeWithoutResult(s -> catalog.insert(model,new AiModelProfileRevision(app*100+3,model,AiModelProfileRevision.Action.CREATE,9L,Instant.EPOCH)));
        }
    }
    @Test void realAppSharedAndTenantOverridesNeverMixNativeTemplatesOrModelPolicies() {
        var a=service.freeze(new Scope(7L,10L),target(10L),Mode.PARSE_COMPARE,List.of());
        var b=service.freeze(new Scope(7L,20L),target(20L),Mode.PARSE_COMPARE,List.of());
        assertThat(a.require("extract").template().systemPromptTemplate()).isEqualTo("prompt-10");
        assertThat(b.require("extract").template().systemPromptTemplate()).isEqualTo("prompt-20");
        assertThat(b.require("extract").binding().profile().modelName()).isEqualTo("model-20");
        useCases.insert(new AiUseCase(7000L,10L,7L,"extract",AiExecutionMode.SYNC,false,null,"vision",1,true,9L,9L,Instant.EPOCH,Instant.EPOCH,0L));
        templates.insert(template(7001L,10L,7L,1,"tenant-seven",AiPromptTemplate.Status.ACTIVE));
        var privateProof=service.freeze(new Scope(7L,10L),target(10L),Mode.PARSE_COMPARE,List.of());
        assertThat(privateProof.require("extract").template().id()).isEqualTo(7001L);
        assertThat(service.freeze(new Scope(8L,10L),target(10L),Mode.PARSE_COMPARE,List.of()).require("extract").template().id()).isEqualTo(1001L);
        assertThatThrownBy(() -> service.revalidate(new Scope(7L,10L),target(10L),a)).hasMessageContaining("AI_DEPENDENCIES");
        assertThatThrownBy(() -> service.revalidate(new Scope(8L,10L),target(10L),privateProof)).hasMessageContaining("AI_DEPENDENCIES");
        jdbc.update("update ai_use_case set enabled=false where id=7000");
        assertThatThrownBy(() -> service.freeze(new Scope(7L,10L),target(10L),Mode.PARSE_COMPARE,List.of())).hasMessageContaining("AI_DEPENDENCIES");
    }
    @Test void realExactOlderPublicationSurvivesPointerMoveButNotNativeContentOrModelDrift() {
        var scope=new Scope(7L,10L); var target=target(10L);
        var proof=service.freeze(scope,target,Mode.PARSE_COMPARE,List.of());
        jdbc.update("update ai_prompt_template set status='RETIRED',version_no=version_no+1 where id=1001");
        templates.insert(template(1004L,10L,null,2,"new-head",AiPromptTemplate.Status.ACTIVE));
        jdbc.update("update ai_use_case set active_template_version=2,version_no=version_no+1 where id=1000");
        service.revalidate(scope,target,proof);
        assertThat(service.freeze(scope,target,Mode.PARSE_COMPARE,List.of(new AiModuleFileParseDebugAiDependencies.TemplateSelection("extract",1001L,null))).require("extract").template().systemPromptTemplate()).isEqualTo("prompt-10");
        assertThatThrownBy(() -> service.freeze(scope,target,Mode.PARSE_COMPARE,List.of(new AiModuleFileParseDebugAiDependencies.TemplateSelection("extract",2001L,null))))
                .hasMessageContaining("AI_DEPENDENCIES");
        changeModel(300);
        assertThatThrownBy(() -> service.revalidate(scope,target,proof)).hasMessageContaining("AI_DEPENDENCIES");
        changeModel(500);
        assertThatThrownBy(() -> jdbc.update("update ai_prompt_template set system_prompt_template='corrupted' where id=1001"))
                .hasMessageContaining("immutable");
        service.revalidate(scope,target,proof);
        jdbc.update("update ai_use_case set enabled=false where id=1000");
        assertThatThrownBy(() -> service.revalidate(scope,target,proof)).hasMessageContaining("AI_DEPENDENCIES");
    }
    @Test void revalidationMustNotReuseMybatisMetadataFromEarlierInTheSameTransaction() {
        var scope=new Scope(7L,10L); var target=target(10L); var proof=service.freeze(scope,target,Mode.PARSE_COMPARE,List.of());
        tx.executeWithoutResult(status -> {
            useCases.findEffectiveEnabled(10L,7L,"extract").orElseThrow();
            jdbc.update("update ai_use_case set enabled=false where id=1000");
            assertThatThrownBy(() -> service.revalidate(scope,target,proof)).hasMessageContaining("AI_DEPENDENCIES");
            status.setRollbackOnly();
        });
    }
    @Test void nativeExactTemplateAndModelQueriesObserveChangesInsideAnExistingTransaction() {
        tx.executeWithoutResult(status -> {
            assertThat(templates.findExactById(10L,null,"extract",1001L).orElseThrow().status()).isEqualTo(AiPromptTemplate.Status.ACTIVE);
            jdbc.update("update ai_prompt_template set status='RETIRED',version_no=version_no+1 where id=1001");
            assertThat(templates.findExactById(10L,null,"extract",1001L).orElseThrow().status()).isEqualTo(AiPromptTemplate.Status.RETIRED);
            assertThat(catalog.find(10L,"vision").orElseThrow().settings().maxOutputTokens()).isEqualTo(500);
            jdbc.update("update ai_model_profile set max_output_tokens=300,version_no=version_no+1 where app_id=10");
            assertThat(catalog.find(10L,"vision").orElseThrow().settings().maxOutputTokens()).isEqualTo(300);
            status.setRollbackOnly();
        });
    }
    private void changeModel(int maximum) {
        var previous=catalog.find(10L,"vision").orElseThrow(); var settings=previous.settings();
        var next=previous.change(new AiModelProfileSettings(settings.modelName(),settings.maxInputTokens(),maximum,settings.inputModalities(),settings.imageInputTokenReserve(),settings.audioInputTokenReserve()),true,9L,Instant.now());
        tx.executeWithoutResult(status -> assertThat(catalog.update(previous.versionNo(),next,
                new AiModelProfileRevision(9000L+maximum,next,AiModelProfileRevision.Action.UPDATE,9L,next.updatedAt()))).isTrue());
    }
    static FileParseDebugTarget target(long app) {
        var original=FileParseDebugAiDependenciesTest.target(FileParseDebugTarget.Kind.PUBLISHED); var d=original.definition();
        var definition=new FileParseProfileDefinition(app,d.profileCode(),d.displayName(),d.versionNo(),d.businessHandlerCode(),d.inputPolicy(),d.stages(),d.outputSchema(),d.qualityPolicy(),d.reviewPolicy(),d.retentionPolicy());
        return new FileParseDebugTarget(original.kind(),original.profileId(),original.versionId(),0,null,original.originalContentHash(),definition);
    }
    static AiPromptTemplate template(long id,long app,Long tenant,int version,String text,AiPromptTemplate.Status status) {
        return new AiPromptTemplate(id,app,tenant,"extract",version,text,"read {{locale}}","{\"type\":\"object\"}","{\"type\":\"object\"}",BigDecimal.ZERO,100,status,9L,9L,Instant.EPOCH,Instant.EPOCH,0L);
    }
}
