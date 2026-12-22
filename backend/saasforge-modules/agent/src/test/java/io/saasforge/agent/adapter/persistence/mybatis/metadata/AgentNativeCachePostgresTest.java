package io.saasforge.agent.adapter.persistence.mybatis.metadata;

import io.saasforge.agent.core.scope.AgentMetadataLookup;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.MybatisSqlSessionFactoryBuilder;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.metadata.MetadataOwner;
import io.saasforge.agent.core.capability.AgentCapability;
import io.saasforge.agent.core.capability.AgentCapabilityKind;
import io.saasforge.agent.core.capability.AgentCapabilityStatus;
import io.saasforge.agent.core.capability.AgentCapabilityVersion;
import io.saasforge.agent.core.definition.AgentDefinition;
import io.saasforge.agent.core.definition.AgentDefinitionStatus;
import io.saasforge.agent.core.definition.AgentRelease;
import io.saasforge.agent.core.definition.AgentReleaseStatus;
import io.saasforge.agent.core.skill.AgentSkillDefinition;
import io.saasforge.agent.core.skill.AgentSkillContent;
import io.saasforge.agent.core.skill.AgentSkillRelease;
import io.saasforge.agent.core.policy.AgentPolicy;
import io.saasforge.testsupport.PlatformSchemaFixture;
import io.saasforge.security.PrincipalType;
import java.time.Instant;
import java.sql.Connection;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import org.apache.ibatis.datasource.unpooled.UnpooledDataSource;
import org.apache.ibatis.executor.statement.StatementHandler;
import org.apache.ibatis.mapping.Environment;
import org.apache.ibatis.plugin.Interceptor;
import org.apache.ibatis.plugin.Intercepts;
import org.apache.ibatis.plugin.Signature;
import org.apache.ibatis.plugin.Invocation;
import org.apache.ibatis.session.LocalCacheScope;
import org.mybatis.spring.SqlSessionTemplate;
import org.mybatis.spring.transaction.SpringManagedTransactionFactory;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.transaction.TransactionDefinition;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Testcontainers
class AgentNativeCachePostgresTest {
    enum Type { CAPABILITY, RELEASE, SKILL_RELEASE, POLICY }
    @Container static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:16-alpine");
    static UnpooledDataSource source;
    static SqlSessionTemplate sql;
    static final SqlCounter counter = new SqlCounter();
    private final NativeCacheFixture cacheFixture = new NativeCacheFixture();
    private MybatisAgentCapabilityRepository capabilities;
    private MybatisAgentReleaseRepository releases;
    private MybatisAgentSkillReleaseRepository skills;
    private MybatisAgentPolicyRepository policies;
    private MybatisAgentDefinitionRepository definitions;
    private MybatisAgentSkillDefinitionRepository skillDefinitions;
    private MybatisAgentAliasRepository aliases;
    private JdbcTemplate jdbc;
    private static final Instant NOW = Instant.parse("2026-08-26T08:00:00Z");
    private static final String HEX = "c".repeat(64);
    private final AgentMetadataEntityConverter converter = new AgentMetadataEntityConverter();
    private final AgentSkillEntityConverter skillConverter = new AgentSkillEntityConverter();
    @BeforeAll static void schema() throws Exception {
        source = new UnpooledDataSource("org.postgresql.Driver", POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
        PlatformSchemaFixture.initialize(source);
        PlatformSchemaFixture.seedScope(source, 101L, 202L);
        PlatformSchemaFixture.seedScope(source, 102L, 203L);
        var config = new MybatisConfiguration(); config.setMapUnderscoreToCamelCase(true);
        config.setEnvironment(new Environment("test", new SpringManagedTransactionFactory(), source)); config.addInterceptor(counter);
        for (Class<?> mapper : List.of(AgentCapabilityMapper.class, AgentCapabilityVersionMapper.class, AgentDefinitionMapper.class,
                AgentReleaseMapper.class, AgentReleaseCapabilityMapper.class, AgentReleaseSkillMapper.class,
                AgentSkillDefinitionMapper.class, AgentSkillReleaseMapper.class, AgentSkillReleaseSkillMapper.class, AgentSkillReleaseCapabilityMapper.class,
                AgentPolicyMapper.class, AgentAliasMapper.class)) config.addMapper(mapper);
        assertThat(config.getLocalCacheScope()).isEqualTo(LocalCacheScope.SESSION);
        sql = new SqlSessionTemplate(new MybatisSqlSessionFactoryBuilder().build(config));
    }
    @BeforeEach void reset() {
        jdbc = new JdbcTemplate(source);
        jdbc.execute("truncate agent_metadata_publication_selection, agent_release_capability, agent_release_skill, agent_skill_release_capability, agent_skill_release_skill, agent_release, agent_skill_release, agent_capability_version, agent_capability, agent_definition, agent_skill_definition, agent_policy, agent_alias cascade");
        capabilities = new MybatisAgentCapabilityRepository(sql.getMapper(AgentCapabilityMapper.class), sql.getMapper(AgentCapabilityVersionMapper.class), converter, cacheFixture.cache);
        releases = new MybatisAgentReleaseRepository(sql.getMapper(AgentReleaseMapper.class), sql.getMapper(AgentReleaseCapabilityMapper.class), sql.getMapper(AgentReleaseSkillMapper.class), converter, cacheFixture.cache);
        skills = new MybatisAgentSkillReleaseRepository(sql.getMapper(AgentSkillDefinitionMapper.class), sql.getMapper(AgentSkillReleaseMapper.class), sql.getMapper(AgentSkillReleaseSkillMapper.class), sql.getMapper(AgentSkillReleaseCapabilityMapper.class), skillConverter, cacheFixture.cache);
        policies = new MybatisAgentPolicyRepository(sql.getMapper(AgentPolicyMapper.class), converter, cacheFixture.cache);
        definitions = new MybatisAgentDefinitionRepository(sql.getMapper(AgentDefinitionMapper.class), converter);
        skillDefinitions = new MybatisAgentSkillDefinitionRepository(sql.getMapper(AgentSkillDefinitionMapper.class), skillConverter);
        aliases = new MybatisAgentAliasRepository(sql.getMapper(AgentAliasMapper.class), converter);
        counter.reset();
    }
    @Test
    void catalogPaginatesSummaryRowsAndChecksExactReleasesWithoutCrossingOwners() {
        var tenant = MetadataOwner.tenant(101L, 202L);
        var lookup = AgentMetadataLookup.forOwner(tenant);
        seed(Type.SKILL_RELEASE, 1L, MetadataOwner.app(101L), 1);
        seed(Type.SKILL_RELEASE, 2L, tenant, 1);
        seed(Type.SKILL_RELEASE, 3L, tenant, 2);
        seed(Type.SKILL_RELEASE, 4L, MetadataOwner.tenant(102L, 202L), 1);
        seed(Type.SKILL_RELEASE, 5L, MetadataOwner.tenant(101L, 203L), 1);
        selectSkill(MetadataOwner.app(101L), 1L);
        selectSkill(tenant, 3L);
        selectSkill(MetadataOwner.tenant(102L, 202L), 4L);
        var rows = skillDefinitions.catalog(lookup, 0, 101, "STAND", List.of());
        assertThat(rows).hasSize(1);
        assertThat(rows.getFirst().releaseId()).isEqualTo(3L);
        assertThat(rows.getFirst().available()).isTrue();
        assertThat(skillDefinitions.catalog(lookup, rows.getFirst().definitionId(), 101, null, List.of())).isEmpty();
        assertThat(skillDefinitions.catalog(lookup, 0, 101, null, List.of(2L, 4L, 5L)))
                .extracting(item -> item.releaseId()).containsExactly(2L);
        assertThat(skillDefinitions.catalog(new AgentMetadataLookup(102L, 202L), 0, 101, null, List.of()))
                .extracting(item -> item.releaseId()).containsExactly(4L);
    }

    @Test
    void studioDefaultsOnlyToCurrentAndKeepsExactPinnedReadsAfterCurrentIsCleared() {
        for (var owner : List.of(MetadataOwner.app(101L), MetadataOwner.tenant(102L, 202L))) {
            var lookup = new AgentMetadataLookup(owner.appId(), 202L);
            var current = owner.appId() * 100;
            var pinned = current + 1;
            seed(Type.SKILL_RELEASE, current, owner, 1);
            seed(Type.SKILL_RELEASE, pinned, owner, 2);
            assertThat(skillDefinitions.catalog(lookup, 0, 101, null, List.of())).isEmpty();
            selectSkill(owner, current);
            assertThat(skillDefinitions.catalog(lookup, 0, 101, null, List.of()))
                    .extracting(item -> item.releaseId()).containsExactly(current);
            jdbc.update("update agent_metadata_publication_selection set selected_version_id = null, revision = revision + 1 "
                    + "where app_id = ? and parent_id = ? and resource_type = 'AGENT_SKILL_RELEASE'", owner.appId(), parent(owner));
            jdbc.update("update agent_skill_release set status = 'RETIRED', retired_at = now(), retired_by_type = 'SYS_USER', "
                    + "retired_by_id = 9001, version_no = version_no + 1 where app_id = ? and id = ?", owner.appId(), current);
            assertThat(skillDefinitions.catalog(lookup, 0, 101, null, List.of())).isEmpty();
            var bound = skillDefinitions.catalog(lookup, 0, 101, null, List.of(current, pinned));
            assertThat(bound).extracting(item -> item.releaseId()).containsExactly(current, pinned);
            assertThat(bound).extracting(item -> item.available()).containsExactly(false, true);
        }
    }

    private void selectSkill(MetadataOwner owner, Long releaseId) {
        jdbc.update("""
                insert into agent_metadata_publication_selection(
                    resource_type, app_id, tenant_id, resource_code, parent_id, selected_version_id,
                    author_absent, revision, selected_by, selected_at)
                values ('AGENT_SKILL_RELEASE', ?, ?, 'standard', ?, ?, false, 0, 9001, now())
                """, owner.appId(), owner.tenantId(), parent(owner), releaseId);
    }

    @AfterEach void closeCache() { cacheFixture.close(); }
    @ParameterizedTest @EnumSource(Type.class)
    void exactBodyReusedWithActualSharedTenantOwnersAcrossAppsAndRetainedVersions(Type type) {
        var app = io.saasforge.agent.core.scope.AgentMetadataOwners.fromCoordinates(101L, null); var tenantA = io.saasforge.agent.core.scope.AgentMetadataOwners.fromCoordinates(101L, 202L);
        var tenantB = io.saasforge.agent.core.scope.AgentMetadataOwners.fromCoordinates(101L, 203L); var appB = io.saasforge.agent.core.scope.AgentMetadataOwners.fromCoordinates(102L, 202L);
        seed(type, 1L, app, 1); seed(type, 2L, tenantA, 1); seed(type, 3L, tenantB, 1); seed(type, 4L, appB, 1); seed(type, 5L, tenantA, 2);
        counter.reset();
        for (int repeat = 0; repeat < 2; repeat++) {
            assertThat(owner(read(type, tenantA, 1L))).isEqualTo(app);
            assertThat(id(read(type, tenantA, 2L))).isEqualTo(2);
            assertThat(id(read(type, tenantB, 3L))).isEqualTo(3);
            assertThat(id(read(type, appB, 4L))).isEqualTo(4);
            assertThat(id(read(type, tenantA, 5L))).isEqualTo(5);
            assertThat(read(type, tenantB, 2L)).isNull(); assertThat(read(type, appB, 2L)).isNull();
        }
        assertThat(counter.exact(type)).isEqualTo(5); assertThat(counter.descriptor(type)).isEqualTo(14);
    }
    @ParameterizedTest @EnumSource(Type.class)
    void liveStatusAndNativeRowRevisionAreRefreshedAfterWarmBodyHit(Type type) {
        var scope = io.saasforge.agent.core.scope.AgentMetadataOwners.fromCoordinates(101L, 202L); seed(type, 1L, scope, 1); counter.reset();
        assertThat(status(read(type, scope, 1L))).isEqualTo("ACTIVE"); read(type, scope, 1L);
        retire(type);
        assertThat(status(read(type, scope, 1L))).isEqualTo("RETIRED");
        assertThat(counter.exact(type)).isEqualTo(2); assertThat(counter.descriptor(type)).isEqualTo(3);
    }
    @ParameterizedTest @EnumSource(Type.class)
    void sourceOffAndWritableTransactionsNeverUseSharedBody(Type type) {
        var scope = io.saasforge.agent.core.scope.AgentMetadataOwners.fromCoordinates(101L, 202L); seed(type, 1L, scope, 1); read(type, scope, 1L);
        cacheFixture.off.set(true); counter.reset(); read(type, scope, 1L); read(type, scope, 1L);
        assertThat(counter.full(type)).isEqualTo(2); assertThat(counter.exact(type)).isZero();
        cacheFixture.off.set(false); counter.reset();
        tx(false, TransactionDefinition.ISOLATION_READ_COMMITTED).executeWithoutResult(status -> {
            assertThat(status(read(type, scope, 1L))).isEqualTo("ACTIVE"); read(type, scope, 1L);
            retire(type); assertThat(status(read(type, scope, 1L))).isEqualTo("RETIRED");
        });
        assertThat(counter.full(type)).isEqualTo(3); assertThat(counter.exact(type)).isZero();
    }
    @ParameterizedTest @EnumSource(Type.class)
    void readonlyReadCommittedWarmBodyRefreshesLiveHeaderOnExternalCommit(Type type) {
        var scope = io.saasforge.agent.core.scope.AgentMetadataOwners.fromCoordinates(101L, 202L); seed(type, 1L, scope, 1); counter.reset();
        tx(true, TransactionDefinition.ISOLATION_READ_COMMITTED).executeWithoutResult(status -> {
            long thread = Thread.currentThread().threadId();
            assertThat(status(read(type, scope, 1L))).isEqualTo("ACTIVE"); read(type, scope, 1L);
            externalRetire(type);
            assertThat(status(read(type, scope, 1L))).isEqualTo("RETIRED"); assertThat(counter.lastThread).isEqualTo(thread);
        });
        assertThat(counter.exact(type)).isEqualTo(2); assertThat(counter.descriptor(type)).isEqualTo(3);
    }
    @ParameterizedTest @EnumSource(Type.class)
    void readonlyRepeatableReadPreservesSnapshotAfterExternalStatusChange(Type type) {
        var scope = io.saasforge.agent.core.scope.AgentMetadataOwners.fromCoordinates(101L, 202L); seed(type, 1L, scope, 1); counter.reset();
        tx(true, TransactionDefinition.ISOLATION_REPEATABLE_READ).executeWithoutResult(status -> {
            assertThat(status(read(type, scope, 1L))).isEqualTo("ACTIVE"); read(type, scope, 1L); externalRetire(type);
            assertThat(status(read(type, scope, 1L))).isEqualTo("ACTIVE");
        });
        assertThat(counter.exact(type)).isEqualTo(1); assertThat(counter.descriptor(type)).isEqualTo(3);
        assertThat(status(read(type, scope, 1L))).isEqualTo("RETIRED");
    }
    @ParameterizedTest @EnumSource(Type.class)
    void nativeColdPageLoadsExactBodiesInOneBatch(Type type) {
        var scope = io.saasforge.agent.core.scope.AgentMetadataOwners.fromCoordinates(101L, 202L); seed(type, 1L, scope, 1); seed(type, 2L, scope, 2); counter.reset();
        assertThat(list(type, scope)).hasSize(2); assertThat(list(type, scope)).hasSize(2);
        assertThat(counter.exact(type)).isEqualTo(1); assertThat(counter.descriptor(type)).isEqualTo(2);
    }
    @Test void parentAndAliasAuthorityRefreshesInsideDefaultSessionReadCommitted() {
        var scope = io.saasforge.agent.core.scope.AgentMetadataOwners.fromCoordinates(101L, 202L); seed(Type.RELEASE, 1L, scope, 1);
        long parent = parent(scope);
        aliases.insert(new io.saasforge.agent.core.definition.AgentAlias(900L, scope, parent, "prod", 1L,
                io.saasforge.agent.core.definition.AgentAliasStatus.ACTIVE, 9001L, NOW, 9001L, NOW, 0L));
        tx(true, TransactionDefinition.ISOLATION_READ_COMMITTED).executeWithoutResult(state -> {
            assertThat(definitions.findExactById(scope, parent).orElseThrow().status().name()).isEqualTo("ACTIVE");
            assertThat(aliases.findVisibleByCode(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(scope), parent, "prod").orElseThrow().status().name()).isEqualTo("ACTIVE");
            externalSql("update agent_definition set status='DISABLED',version_no=version_no+1 where id=" + parent);
            externalSql("update agent_alias set status='DISABLED',version_no=version_no+1 where id=900");
            assertThat(definitions.findExactById(scope, parent).orElseThrow().status().name()).isEqualTo("DISABLED");
            assertThat(aliases.findVisibleByCode(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(scope), parent, "prod").orElseThrow().status().name()).isEqualTo("DISABLED");
        });
    }
    @Test void emptyParentDoesNotRemainSessionCachedAfterExternalCreation() {
        var scope = io.saasforge.agent.core.scope.AgentMetadataOwners.fromCoordinates(101L, 202L);
        tx(true, TransactionDefinition.ISOLATION_READ_COMMITTED).executeWithoutResult(state -> {
            assertThat(definitions.findExactById(scope, parent(scope))).isEmpty();
            externalSql("insert into agent_definition(id,app_id,tenant_id,agent_code,agent_name,status,last_release_no,created_by,updated_by,created_at,updated_at,version_no) values (" + parent(scope) + ",101,202,'standard','Standard','ACTIVE',0,9001,9001,now(),now(),0)");
            assertThat(definitions.findExactById(scope, parent(scope))).isPresent();
        });
    }
    @ParameterizedTest @EnumSource(Type.class)
    void sourceFailurePropagatesAndNeverBecomesCachedBody(Type type) {
        var scope = io.saasforge.agent.core.scope.AgentMetadataOwners.fromCoordinates(101L, 202L); seed(type, 1L, scope, 1); counter.reset(); counter.failExact = true;
        assertThatThrownBy(() -> read(type, scope, 1L)).hasStackTraceContaining("fixture source failure");
        counter.failExact = false;
        assertThat(read(type, scope, 1L)).isNotNull(); assertThat(read(type, scope, 1L)).isNotNull();
        assertThat(counter.exact(type)).isEqualTo(2);
    }
    @Test void nativeSkillCatalogAndReleaseReadsReuseSemanticBindingsAndRejectLiveRetirement() {
        var owner = io.saasforge.agent.core.scope.AgentMetadataOwners.fromCoordinates(101L, 202L);
        seed(Type.CAPABILITY, 100L, owner, 1);
        seed(Type.SKILL_RELEASE, 200L, owner, 1);
        var capRef = new io.saasforge.agent.core.capability.AgentCapabilityRef("standard", 1);
        var baseSkillRef = new io.saasforge.agent.core.skill.AgentSkillRef("standard", 1);
        var dependencies = List.of(new io.saasforge.agent.core.skill.AgentSkillDependency(200L, baseSkillRef));
        var capabilities = List.of(new io.saasforge.agent.core.skill.AgentSkillCapabilityDependency(100L, capRef));
        var json = new tools.jackson.databind.json.JsonMapper();
        long rootParent = parent(owner) + 10;
        skillDefinitions.insert(AgentSkillDefinition.create(rootParent, owner, "root", "Root", "desc", PrincipalType.SYS_USER, 9001L, NOW));
        var skill = AgentSkillRelease.stage(201L, owner, rootParent, 1,
                new AgentSkillContent("Root skill body", json.createArrayNode(), json.createObjectNode()), dependencies, capabilities,
                "bound-skill", HEX, PrincipalType.SYS_USER, 9001L, NOW);
        sql.getMapper(AgentSkillReleaseMapper.class).insert(skillConverter.toReleaseEntity(skill));
        sql.getMapper(AgentSkillReleaseSkillMapper.class).insert(skillConverter.toReleaseSkillDependencyEntity(401L, owner, 201L, dependencies.getFirst(), 0, NOW));
        sql.getMapper(AgentSkillReleaseCapabilityMapper.class).insert(skillConverter.toReleaseCapabilityDependencyEntity(402L, owner, 201L, capabilities.getFirst(), 0, NOW));
        tx(false, TransactionDefinition.ISOLATION_READ_COMMITTED).executeWithoutResult(status ->
                assertThat(skills.updateStatusIfVersionMatches(skill.activate(PrincipalType.SYS_USER, 9001L, NOW.plusSeconds(5)), skill.versionNo())).isTrue());
        seed(Type.RELEASE, 301L, owner, 1);
        var capBinding = new io.saasforge.agent.core.definition.AgentReleaseCapabilityBinding(100L, capRef,
                io.saasforge.agent.core.capability.AgentCapabilityRiskLevel.REVERSIBLE_WRITE, io.saasforge.agent.core.approval.AgentApprovalMode.SINGLE);
        var skillBinding = new io.saasforge.agent.core.definition.AgentReleaseSkillBinding(201L,
                new io.saasforge.agent.core.skill.AgentSkillRef("root", 1), skill.contentHash());
        var release = AgentRelease.stage(300L, owner, parent(owner), 2, AgentNativeMetadataCacheTest.validReleaseContent(),
                List.of(capBinding), List.of(skillBinding), "bound-release", HEX, 9001L, NOW);
        sql.getMapper(AgentReleaseMapper.class).insert(converter.toReleaseEntity(release));
        sql.getMapper(AgentReleaseCapabilityMapper.class).insert(converter.toReleaseCapabilityEntity(403L, owner, 300L, capBinding, 0, NOW));
        sql.getMapper(AgentReleaseSkillMapper.class).insert(converter.toReleaseSkillEntity(404L, owner, 300L, skillBinding, 0, NOW));
        tx(false, TransactionDefinition.ISOLATION_READ_COMMITTED).executeWithoutResult(status ->
                assertThat(releases.updateStatusIfVersionMatches(release.activate(9001L, NOW.plusSeconds(5)), release.versionNo())).isTrue());
        counter.reset();
        var loaded = releases.findVisibleById(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(owner), 300L).orElseThrow();
        assertThat(loaded.capabilityBindings()).containsExactly(capBinding);
        assertThat(loaded.skillBindings()).containsExactly(skillBinding);
        assertThat(releases.findVisibleById(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(owner), 300L).orElseThrow().capabilityBindings()).containsExactly(capBinding);
        assertThat(counter.exact(Type.RELEASE)).isEqualTo(1);
        var catalog = new io.saasforge.agent.adapter.agentscope.skill.ReleasedAgentSkillRepository(owner, loaded, skills);
        assertThat(catalog.getAllSkillNames()).containsExactly("root", "standard");
        assertThat(catalog.getSkill("root").getSkillContent()).isEqualTo("Root skill body");
        assertThat(catalog.getSkill("standard").getSkillContent()).isEqualTo("Skill body 1");
        assertThat(catalog.getSkill("root").getSkillContent()).isEqualTo("Root skill body");
        assertThat(counter.exact(Type.SKILL_RELEASE)).isEqualTo(2);
        assertThat(skills.findVisibleById(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(owner), 201L).orElseThrow().skillDependencies()).containsExactly(dependencies.getFirst());
        assertThat(skills.findVisibleById(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(owner), 201L).orElseThrow().capabilityDependencies()).containsExactly(capabilities.getFirst());
        jdbc.update("update agent_capability set capability_code='renamed', updated_at=?, version_no=version_no+1 where id=?", java.sql.Timestamp.from(NOW.plusSeconds(60)), parent(owner));
        assertThat(releases.findVisibleById(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(owner), 300L).orElseThrow().capabilityBindings().getFirst().capabilityRef().capabilityCode()).isEqualTo("renamed");
        jdbc.update("update agent_skill_release set status='RETIRED', retired_by_type='SYS_USER', retired_by_id=9001, retired_at=?, updated_at=?, version_no=version_no+1 where id=201", java.sql.Timestamp.from(NOW.plusSeconds(60)), java.sql.Timestamp.from(NOW.plusSeconds(60)));
        assertThatThrownBy(catalog::getAllSkills).hasMessage("AGENT_SKILL_BINDING_UNAVAILABLE");
    }

    @Test void currentPolicyTargetIsRecheckedAfterWarmExactBodyRetirement() {
        var scope = io.saasforge.agent.core.scope.AgentMetadataOwners.fromCoordinates(101L, 202L); seed(Type.POLICY, 1L, scope, 1);
        assertThat(policies.findVisibleActiveByTarget(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(scope), io.saasforge.agent.core.policy.AgentPolicyScope.TENANT, null, "standard")).isPresent();
        assertThat(policies.findVisibleActiveByTarget(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(scope), io.saasforge.agent.core.policy.AgentPolicyScope.TENANT, null, "standard")).isPresent();
        retire(Type.POLICY);
        assertThat(policies.findVisibleActiveByTarget(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(scope), io.saasforge.agent.core.policy.AgentPolicyScope.TENANT, null, "standard")).isEmpty();
    }
    @ParameterizedTest @EnumSource(Type.class)
    void autoConfigurationInjectsSharedCacheByDefault(Type type) {
        var scope = io.saasforge.agent.core.scope.AgentMetadataOwners.fromCoordinates(101L, 202L);
        seed(type, 1L, scope, 1);
        {
            new org.springframework.boot.test.context.runner.ApplicationContextRunner()
                    .withConfiguration(org.springframework.boot.autoconfigure.AutoConfigurations.of(
                            io.saasforge.cache.autoconfigure.CacheCoreAutoConfiguration.class,
                            io.saasforge.agent.autoconfigure.AgentMetadataCacheAutoConfiguration.class,
                            io.saasforge.agent.autoconfigure.AgentFoundationAutoConfiguration.class,
                            io.saasforge.agent.autoconfigure.AgentPersistenceAutoConfiguration.class))

                    .withBean(ObjectMapper.class, () -> new tools.jackson.databind.json.JsonMapper().rebuild().findAndAddModules().build())
                    .withBean(io.saasforge.agent.port.payload.AgentPayloadCodec.class,
                            () -> org.mockito.Mockito.mock(io.saasforge.agent.port.payload.AgentPayloadCodec.class))
                    .withBean(javax.sql.DataSource.class, () -> source)
                    .withBean(org.apache.ibatis.session.SqlSessionFactory.class, sql::getSqlSessionFactory)
                    .withBean(org.springframework.transaction.PlatformTransactionManager.class,
                            () -> new DataSourceTransactionManager(source))
                    .run(context -> {
                        assertThat(context).hasNotFailed();
                        {
                            var store = context.getBean(io.saasforge.cache.core.AtomicCachePolicySnapshotStore.class);
                            store.install(new io.saasforge.cache.core.CachePolicySnapshot(java.util.Map.of(), java.util.Map.of(),
                                    context.getBean(java.time.Clock.class).instant(), true));
                        }
                        capabilities = (MybatisAgentCapabilityRepository) context.getBean(io.saasforge.agent.port.metadata.AgentCapabilityRepository.class);
                        releases = (MybatisAgentReleaseRepository) context.getBean(io.saasforge.agent.port.metadata.AgentReleaseRepository.class);
                        skills = (MybatisAgentSkillReleaseRepository) context.getBean(io.saasforge.agent.port.metadata.AgentSkillReleaseRepository.class);
                        policies = (MybatisAgentPolicyRepository) context.getBean(io.saasforge.agent.port.metadata.AgentPolicyRepository.class);
                        counter.reset();
                        assertThat(read(type, scope, 1L)).isNotNull(); assertThat(read(type, scope, 1L)).isNotNull();
                        assertThat(counter.exact(type)).isEqualTo(1);
                        assertThat(counter.descriptor(type)).isEqualTo(2);
                        assertThat(counter.full(type)).isEqualTo(0);
                    });
        }
    }

    @ParameterizedTest @EnumSource(Type.class)
    void offReadonlyDefaultSessionReadsFreshSourceAfterExternalCommit(Type type) {
        var scope = io.saasforge.agent.core.scope.AgentMetadataOwners.fromCoordinates(101L, 202L); seed(type, 1L, scope, 1);
        read(type, scope, 1L); cacheFixture.off.set(true); counter.reset();
        tx(true, TransactionDefinition.ISOLATION_READ_COMMITTED).executeWithoutResult(state -> {
            assertThat(status(read(type, scope, 1L))).isEqualTo("ACTIVE"); read(type, scope, 1L);
            externalRetire(type);
            assertThat(status(read(type, scope, 1L))).isEqualTo("RETIRED");
        });
        assertThat(counter.full(type)).isEqualTo(3); assertThat(counter.exact(type)).isZero();
    }

    @Test void emptyParentRepeatableReadPreservesSnapshotAfterExternalCreation() {
        var scope = io.saasforge.agent.core.scope.AgentMetadataOwners.fromCoordinates(101L, 202L);
        tx(true, TransactionDefinition.ISOLATION_REPEATABLE_READ).executeWithoutResult(state -> {
            assertThat(definitions.findExactById(scope, parent(scope))).isEmpty();
            externalSql("insert into agent_definition(id,app_id,tenant_id,agent_code,agent_name,status,last_release_no,created_by,updated_by,created_at,updated_at,version_no) values (" + parent(scope) + ",101,202,'standard','Standard','ACTIVE',0,9001,9001,now(),now(),0)");
            assertThat(definitions.findExactById(scope, parent(scope))).isEmpty();
        });
        assertThat(definitions.findExactById(scope, parent(scope))).isPresent();
    }

    private static long parent(MetadataOwner scope) { return scope.appId()*10000 + (scope.tenantId() == null ? 0 : scope.tenantId()); }
    private void seed(Type type, Long id, MetadataOwner scope, int version) {
        long parent = parent(scope);
        switch (type) {
            case CAPABILITY -> {
                if (jdbc.queryForObject("select count(*) from agent_capability where id=?", Integer.class, parent) == 0)
                    capabilities.insert(new AgentCapability(parent, scope, "standard", "Standard", AgentCapabilityKind.TOOL, AgentCapabilityStatus.ACTIVE, 9001L, NOW, 9001L, NOW, 0L));
                var row = converter.toCapabilityVersionEntity(AgentNativeMetadataCacheTest.validCapabilityVersion());
                row.id=id; row.appId=scope.appId(); row.tenantId=scope.tenantId(); row.capabilityId=parent; row.capabilityVersion=version;
                sql.getMapper(AgentCapabilityVersionMapper.class).insert(row);
            }
            case RELEASE -> {
                if (jdbc.queryForObject("select count(*) from agent_definition where id=?", Integer.class, parent) == 0)
                    definitions.insert(new AgentDefinition(parent, scope, "standard", "Standard", "desc", AgentDefinitionStatus.ACTIVE, 2, 9001L, NOW, 9001L, NOW, 0L));
                var release = AgentRelease.rehydrate(id, scope, parent, version, AgentReleaseStatus.ACTIVE,
                        AgentNativeMetadataCacheTest.validReleaseContent(), List.of(), List.of(), "release-"+id, HEX, HEX,
                        9001L, NOW, 9001L, NOW.plusSeconds(5), null, null, 0L);
                sql.getMapper(AgentReleaseMapper.class).insert(converter.toReleaseEntity(release));
            }
            case SKILL_RELEASE -> {
                if (jdbc.queryForObject("select count(*) from agent_skill_definition where id=?", Integer.class, parent) == 0)
                    skillDefinitions.insert(AgentSkillDefinition.create(parent, scope, "standard", "Standard", "desc", PrincipalType.SYS_USER, 9001L, NOW));
                var json = new tools.jackson.databind.json.JsonMapper();
                var release = AgentSkillRelease.stage(id, scope, parent, version, new AgentSkillContent("Skill body " + version, json.createArrayNode(), json.createObjectNode()),
                        List.of(), List.of(), "skill-"+id, HEX, PrincipalType.SYS_USER, 9001L, NOW).activate(PrincipalType.SYS_USER, 9001L, NOW.plusSeconds(5));
                sql.getMapper(AgentSkillReleaseMapper.class).insert(skillConverter.toReleaseEntity(release));
            }
            case POLICY -> {
                var row = converter.toPolicyEntity(AgentNativeMetadataCacheTest.validPolicy());
                row.id=id; row.appId=scope.appId(); row.tenantId=scope.tenantId(); row.policyScope=scope.tenantId()==null?"APP":"TENANT"; row.scopeRefId=null; row.policyCode="standard"; row.policyVersion=version;
                if (version > 1) { row.status="RETIRED"; row.retiredBy=9001L; row.retiredAt=NOW.plusSeconds(60); }
                sql.getMapper(AgentPolicyMapper.class).insert(row);
            }
        }
    }
    private Object read(Type type, MetadataOwner scope, Long id) { return switch(type) {
        case CAPABILITY -> capabilities.findVisibleVersionById(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(scope), id).orElse(null); case RELEASE -> releases.findVisibleById(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(scope), id).orElse(null);
        case SKILL_RELEASE -> skills.findVisibleById(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(scope), id).orElse(null); case POLICY -> policies.findVisibleById(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(scope), id).orElse(null);
    }; }
    private List<?> list(Type type, MetadataOwner scope) { return switch(type) {
        case CAPABILITY -> capabilities.listVisiblePublishedVersions(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(scope), 0L, 100); case RELEASE -> releases.listVisibleByDefinition(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(scope), parent(scope), null, 100);
        case SKILL_RELEASE -> skills.listVisibleByDefinition(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(scope), parent(scope), null, 100); case POLICY -> policies.listVisible(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(scope), java.util.Set.of(), 0L, 100);
    }; }
    private static long id(Object row) { return switch(row) { case AgentCapabilityVersion r -> r.id(); case AgentRelease r -> r.id(); case AgentSkillRelease r -> r.id(); case AgentPolicy r -> r.id(); default -> throw new IllegalArgumentException(); }; }
    private static MetadataOwner owner(Object row) { return switch(row) { case AgentCapabilityVersion r -> r.scope(); case AgentRelease r -> r.scope(); case AgentSkillRelease r -> r.scope(); case AgentPolicy r -> r.scope(); default -> throw new IllegalArgumentException(); }; }
    private static String status(Object row) { return switch(row) { case AgentCapabilityVersion r -> r.status().name(); case AgentRelease r -> r.status().name(); case AgentSkillRelease r -> r.status().name(); case AgentPolicy r -> r.status().name(); default -> throw new IllegalArgumentException(); }; }
    private static String table(Type type) { return "agent_" + (type==Type.CAPABILITY ? "capability_version" : type.name().toLowerCase(java.util.Locale.ROOT)); }
    private static String retirementSql(Type type) { return "update " + table(type) + " set status='RETIRED',retired_at='2026-08-26T08:01:00Z'," + (type==Type.SKILL_RELEASE ? "retired_by_type='SYS_USER',retired_by_id=9001," : "retired_by=9001,") + "updated_at='2026-08-26T08:01:00Z',version_no=version_no+1 where id=1"; }
    private void retire(Type type) { jdbc.update(retirementSql(type)); }
    private static void externalRetire(Type type) { externalSql(retirementSql(type)); }
    private static void externalSql(String statement) { try (var connection=source.getConnection(); var sql=connection.createStatement()) { sql.execute(statement); } catch(java.sql.SQLException error) { throw new IllegalStateException(error); } }
    private static TransactionTemplate tx(boolean readOnly, int isolation) { var tx=new TransactionTemplate(new DataSourceTransactionManager(source)); tx.setReadOnly(readOnly); tx.setIsolationLevel(isolation); return tx; }
    @Intercepts(@Signature(type = StatementHandler.class, method = "prepare", args = {Connection.class, Integer.class}))
    static class SqlCounter implements Interceptor {
        final ConcurrentHashMap<String,Integer> statements=new ConcurrentHashMap<>(); volatile long lastThread;
        volatile boolean failExact;
        @Override public Object intercept(Invocation call) throws Throwable {
            String query=((StatementHandler)call.getTarget()).getBoundSql().getSql().toLowerCase(java.util.Locale.ROOT); lastThread=Thread.currentThread().threadId();
            for(Type type:Type.values()) {
                if(!query.startsWith("select") || !query.contains("from " + table(type) + " ")) continue;
                String kind=query.contains("r.version_no=") ? "exact" : query.contains(switch(type){case CAPABILITY -> "input_schema";case POLICY -> "execution_enabled";default -> "content_payload";})?"full":"descriptor";
                statements.merge(type+":"+kind,1,Integer::sum);
                if (failExact && kind.equals("exact")) throw new IllegalStateException("fixture source failure");
            }
            return call.proceed();
        }
        int exact(Type type){return statements.getOrDefault(type+":exact",0);} int full(Type type){return statements.getOrDefault(type+":full",0);} int descriptor(Type type){return statements.getOrDefault(type+":descriptor",0);} void reset(){statements.clear(); failExact=false;}
    }
}
