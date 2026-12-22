package io.saasforge.ai.adapter.persistence.mybatis;

import com.baomidou.mybatisplus.spring.MybatisSqlSessionFactoryBean;
import io.saasforge.ai.application.AiModelCatalogApplicationService;
import io.saasforge.ai.autoconfigure.AiProperties;
import io.saasforge.ai.core.AiInputModality;
import io.saasforge.ai.core.AiManagedModelProfile;
import io.saasforge.ai.core.AiModelProfileRevision;
import io.saasforge.ai.core.AiModelProfileSettings;
import io.saasforge.ai.port.AiGatewayModelSource;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.security.AppContext;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityActor;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.SecurityDataScope;
import io.saasforge.security.TenantContext;
import io.saasforge.testsupport.PlatformSchemaFixture;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Set;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Testcontainers
class AiModelCatalogPostgresTest {
    @Container static final PostgreSQLContainer DATABASE=new PostgreSQLContainer("postgres:16-alpine");
    private MybatisAiModelProfileCatalogRepository repository;
    private JdbcTemplate jdbc;
    private TransactionTemplate transactions;
    private static final Instant NOW=Instant.parse("2026-10-15T01:00:00Z");
    @BeforeEach void setup() throws Exception {
        var source=new DriverManagerDataSource(DATABASE.getJdbcUrl(),DATABASE.getUsername(),DATABASE.getPassword());
        jdbc=new JdbcTemplate(source); transactions=new TransactionTemplate(new DataSourceTransactionManager(source));
        jdbc.execute("drop schema public cascade"); jdbc.execute("create schema public");
        PlatformSchemaFixture.initialize(source);
        PlatformSchemaFixture.seedScope(source,11L,21L); PlatformSchemaFixture.seedScope(source,22L,21L);
        jdbc.update("""
                insert into sys_user(id,user_type,username,password_hash,display_name,status,mfa_enabled,created_at,updated_at,
                    created_by_type,created_by_id,updated_by_type,updated_by_id)
                values(2,'INTERNAL','model-operator','!TEST','Model operator','ACTIVE',false,now(),now(),
                    'SYS_USER',1,'SYS_USER',1)
                """);
        var factory=new MybatisSqlSessionFactoryBean(); factory.setDataSource(source);
        var session=new SqlSessionTemplate(factory.getObject()); session.getConfiguration().addMapper(AiModelProfileMapper.class);
        repository=new MybatisAiModelProfileCatalogRepository(session.getMapper(AiModelProfileMapper.class));
    }
    @Test void importsGlobalModelsAndTheirCreationRevisionsIntoTheExistingTables() {
        insert(profile(11L, "app-model"));
        var properties = new AiProperties();
        properties.setEnabled(true);
        properties.setProvider("test-gateway");
        properties.getOpenaiCompatible().setBaseUrl("https://gateway.example.test/v1");
        properties.getOpenaiCompatible().setProviderId(1L);
        var service = new AiModelCatalogApplicationService(repository, properties, Clock.fixed(NOW, ZoneOffset.UTC));
        var user = context(11L, PrincipalType.SYS_USER, AuthenticationMethod.BEARER);
        var administrator = new SecurityContext(user.tenantContext(), user.appContext(), user.actor(),
                Set.of("SUPER_ADMIN"), user.permissionCodes(), user.dataScopes(), "model-sync");
        String gatewayKey = properties.gatewayModelCatalogKey().orElseThrow();
        var source = new AiGatewayModelSource.Catalog(gatewayKey, List.of("model"));

        assertThat(transactions.execute(status -> service.importGatewayModels(administrator, source)).imported()).isEqualTo(1);
        assertThat(transactions.execute(status -> service.importGatewayModels(administrator, source)).imported()).isZero();
        assertThat(jdbc.queryForList("""
                select p.app_id, r.app_id as revision_app_id, r.metadata_scope, r.gateway_key, r.action, r.actor_id,
                       r.max_input_tokens, r.max_output_tokens, r.enabled
                from ai_model_profile p join ai_model_profile_revision r on r.model_id = p.id
                where p.metadata_scope = 'GLOBAL' and p.code = 'model'
                """)).singleElement().satisfies(row -> assertThat(row)
                .containsEntry("app_id", null).containsEntry("revision_app_id", null)
                .containsEntry("metadata_scope", "GLOBAL").containsEntry("gateway_key", gatewayKey)
                .containsEntry("action", "CREATE").containsEntry("actor_id", 2L)
                .containsEntry("max_input_tokens", 16000).containsEntry("max_output_tokens", 2000)
                .containsEntry("enabled", true));
        assertThat(repository.find(11L, "model")).contains(profile(11L, "app-model"));
        assertThat(repository.find(22L, "model")).isEmpty();
        assertThatThrownBy(() -> jdbc.update("""
                update ai_model_profile set gateway_key = ? where metadata_scope = 'GLOBAL' and code = 'model'
                """, "e".repeat(64))).hasMessageContaining("AI_MODEL_CREATION_IMMUTABLE");

        var conflicting = new AiManagedModelProfile(11L, null, "global-collision", settings("other"),
                true, 0L, 2L, 2L, NOW, NOW, MetadataScope.GLOBAL, gatewayKey);
        assertThatThrownBy(() -> transactions.executeWithoutResult(status -> repository.insertGlobalGatewayModelIfAbsent(
                conflicting, revision(8765L, conflicting, AiModelProfileRevision.Action.CREATE))))
                .isInstanceOf(DuplicateKeyException.class);
        assertThat(repository.findGlobalGatewayModel(gatewayKey, "global-collision")).isEmpty();
    }

    @Test void storesScopedModelsAndExactAuditHistoryWithCompareAndSet() {
        var first=profile(11L,"one"); var other=profile(22L,"other");
        transactions.executeWithoutResult(status -> { repository.insert(first,revision(1001L,first,AiModelProfileRevision.Action.CREATE));
            repository.insert(other,revision(1002L,other,AiModelProfileRevision.Action.CREATE)); });
        assertThat(repository.find(11L,"model")).contains(first); assertThat(repository.find(22L,"model")).contains(other);
        var changed=first.change(settings("two"),true,2L,NOW.plusSeconds(1));
        transactions.executeWithoutResult(status -> assertThat(repository.update(0L,changed,revision(1003L,changed,AiModelProfileRevision.Action.UPDATE))).isTrue());
        transactions.executeWithoutResult(status -> assertThat(repository.update(0L,changed,revision(1004L,changed,AiModelProfileRevision.Action.UPDATE))).isFalse());
        assertThat(repository.revisions(11L,"model",0,20)).extracting(r -> r.profile().settings().modelName()).containsExactly("two","one");
        assertThat(repository.revisions(22L,"model",0,20)).hasSize(1);
        assertThat(repository.revisionCount(11L,"model")).isEqualTo(2);
        assertThat(repository.find(11L,"model").orElseThrow().createdBy()).isEqualTo(1L);
        assertThat(repository.find(11L,"model").orElseThrow().updatedBy()).isEqualTo(2L);
        assertThat(repository.revisions(11L,"model",0,1).getFirst().actorId()).isEqualTo(2L);
        assertThat(repository.search(11L,"TWO",0,1)).containsExactly(changed);
        assertThat(repository.search(11L,"",1,1)).isEmpty();
        assertThat(repository.count(11L,"TWO")).isEqualTo(1);
    }
    @Test void databaseRejectsCreationFactMutationAndImmutableRevisionMutation() {
        insert(profile(11L,"one"));
        assertThatThrownBy(() -> jdbc.update("update ai_model_profile set created_by=2,version_no=version_no+1 where app_id=11"))
                .hasMessageContaining("AI_MODEL_CREATION_IMMUTABLE");
        assertThatThrownBy(() -> jdbc.update("update ai_model_profile_revision set model_name='changed' where app_id=11"))
                .hasMessageContaining("AI_MODEL_REVISION_IMMUTABLE");
        assertThatThrownBy(() -> jdbc.update("delete from ai_model_profile_revision where app_id=11"))
                .hasMessageContaining("AI_MODEL_REVISION_IMMUTABLE");
        assertThatThrownBy(() -> jdbc.update("update ai_model_profile set model_name='two',version_no=version_no+1 where app_id=11"))
                .hasMessageContaining("AI_MODEL_REVISION_REQUIRED");
        assertThat(repository.find(11L,"model").orElseThrow().settings().modelName()).isEqualTo("one");
    }
    @Test void rejectsCrossAppRevisionMismatchAndMissingRevisionAndRollsBackHead() {
        var first=profile(11L,"one"); insert(first);
        assertThatThrownBy(() -> transactions.executeWithoutResult(status -> jdbc.update("""
                insert into ai_model_profile_revision (id,model_id,app_id,code,model_name,max_input_tokens,max_output_tokens,
                    input_modalities,image_input_token_reserve,audio_input_token_reserve,enabled,version_no,created_by,updated_by,
                    created_at,updated_at,action,actor_id,occurred_at,metadata_scope,gateway_key)
                select 9999,model_id,22,code,model_name,max_input_tokens,max_output_tokens,
                    input_modalities,image_input_token_reserve,audio_input_token_reserve,enabled,version_no,created_by,updated_by,
                    created_at,updated_at,action,actor_id,occurred_at,metadata_scope,gateway_key
                from ai_model_profile_revision where app_id=11
                """))).hasMessageContaining("AI_MODEL_REVISION_MISMATCH");
        assertThatThrownBy(() -> transactions.executeWithoutResult(status -> jdbc.update("""
                insert into ai_model_profile (id,app_id,metadata_scope,code,model_name,max_input_tokens,max_output_tokens,input_modalities,
                    image_input_token_reserve,audio_input_token_reserve,enabled,version_no,created_by,updated_by,created_at,updated_at)
                values(888,22,'APP','no-revision','x',100,20,array['TEXT'],1,1,true,0,1,1,now(),now())
                """))).rootCause().hasMessageContaining("AI_MODEL_REVISION_REQUIRED");
        assertThat(repository.find(22L,"no-revision")).isEmpty();
    }

    @Test void revisionPrimaryKeyConflictRollsBackHeadAndPreservesOtherApp() {
        var first = profile(11L, "one");
        var other = profile(22L, "other");
        insert(first);
        insert(other);
        var changed = first.change(settings("changed"), true, 2L, NOW.plusSeconds(1));

        assertThatThrownBy(() -> transactions.executeWithoutResult(status -> repository.update(0L, changed,
                revision(first.id() + 10000, changed, AiModelProfileRevision.Action.UPDATE))))
                .isInstanceOf(DuplicateKeyException.class);

        assertThat(repository.find(11L, "model")).contains(first);
        assertThat(repository.revisions(11L, "model", 0, 20))
                .singleElement().satisfies(revision -> assertThat(revision.profile()).isEqualTo(first));
        assertThat(repository.find(22L, "model")).contains(other);
        assertThat(repository.revisions(22L, "model", 0, 20))
                .singleElement().satisfies(revision -> assertThat(revision.profile()).isEqualTo(other));
    }

    @Test void applicationUsesTrustedActorAndAppAndRejectsUnsupportedPrincipalsBeforeWriting() {
        var service = new AiModelCatalogApplicationService(repository, new AiProperties(), Clock.fixed(NOW, ZoneOffset.UTC));
        var firstContext = context(11L, PrincipalType.SYS_USER, AuthenticationMethod.BEARER);
        var otherContext = context(22L, PrincipalType.SYS_USER, AuthenticationMethod.BEARER);
        var first = transactions.execute(status -> service.create(firstContext, "model", settings("one"), true));
        var other = transactions.execute(status -> service.create(otherContext, "model", settings("other"), true));
        assertThat(first.appId()).isEqualTo(11L);
        assertThat(first.createdBy()).isEqualTo(2L);
        assertThat(other.appId()).isEqualTo(22L);
        assertThat(other.createdBy()).isEqualTo(2L);

        for (SecurityContext denied : List.of(context(11L, PrincipalType.CUSTOMER, AuthenticationMethod.BEARER),
                context(11L, PrincipalType.SYS_USER, AuthenticationMethod.API_KEY))) {
            assertThatThrownBy(() -> transactions.execute(status ->
                    service.update(denied, "model", settings("forbidden"), true, 0L)))
                    .extracting("errorCode").isEqualTo("AI_MODEL_ACCESS_DENIED");
        }
        assertThat(repository.find(11L, "model")).contains(first);
        assertThat(repository.revisionCount(11L, "model")).isEqualTo(1);

        var later = new AiModelCatalogApplicationService(repository, new AiProperties(),
                Clock.fixed(NOW.plusSeconds(1), ZoneOffset.UTC));
        var changed = transactions.execute(status -> later.update(firstContext, "model", settings("changed"), true, 0L));
        assertThat(changed.updatedBy()).isEqualTo(2L);
        assertThat(repository.revisions(11L, "model", 0, 20)).extracting(AiModelProfileRevision::actorId)
                .containsExactly(2L, 2L);
        assertThat(repository.find(22L, "model")).contains(other);
        assertThat(repository.revisionCount(22L, "model")).isEqualTo(1);
    }

    private static SecurityContext context(Long appId, PrincipalType principal, AuthenticationMethod authentication) {
        return new SecurityContext(new TenantContext(21L, "admin", "ADMIN", "Admin", 0L),
                new AppContext(appId, "app-" + appId, "App", 0L),
                new SecurityActor(principal, 2L, "Model operator", principal == PrincipalType.SYS_USER ? "INTERNAL" : null),
                Set.of(), Set.of("ai:model:read", "ai:model:write", "ai:model:disable"),
                List.of(new SecurityDataScope("ai:model", DataScopeType.ALL, null)), null, Set.of(), Set.of(),
                "ai-model-scope-test", authentication);
    }
    private void insert(AiManagedModelProfile p) {
        transactions.executeWithoutResult(status -> repository.insert(p,revision(p.id()+10000,p,AiModelProfileRevision.Action.CREATE)));
    }
    private static AiManagedModelProfile profile(Long app,String model) {
        return new AiManagedModelProfile(app,app,"model",settings(model),true,0L,1L,1L,NOW,NOW, MetadataScope.APP, null);
    }
    private static AiModelProfileRevision revision(Long id,AiManagedModelProfile p,AiModelProfileRevision.Action action) {
        return new AiModelProfileRevision(id,p,action,p.updatedBy(),p.updatedAt());
    }
    private static AiModelProfileSettings settings(String name) {
        return new AiModelProfileSettings(name,16000,2000,Set.of(AiInputModality.TEXT,AiInputModality.IMAGE),4096,8192);
    }
}
