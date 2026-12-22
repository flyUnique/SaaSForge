package io.saasforge.agent.adapter.persistence.mybatis.metadata;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.MybatisSqlSessionFactoryBuilder;
import io.saasforge.agent.application.skill.AgentSkillImpactService;
import io.saasforge.agent.application.skill.AgentSkillImpactService.Mode;
import io.saasforge.agent.port.metadata.AgentSkillImpactRepository.Kind;
import io.saasforge.agent.port.metadata.AgentSkillImpactRepository.Reference;
import io.saasforge.error.ApplicationException;
import io.saasforge.metadata.MetadataOwner;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.security.AppContext;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.PermissionDecision;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityActor;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.SecurityRoles;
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
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.json.JsonMapper;

import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Testcontainers
class AgentSkillImpactPostgresTest {
    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:16-alpine");

    private static final String READ = "agent:skill:read";
    private static final String PUBLISH = "agent:skill:publish";
    private static final String SECURITY = "agent:skill:security-retire";
    private static final String DEFINITION = "agent:definition:read";
    private static final String RUN = "agent:run:read";
    private static JdbcTemplate jdbc;
    private static AgentSkillImpactService service;

    @BeforeAll
    static void schema() throws Exception {
        var source = new UnpooledDataSource("org.postgresql.Driver", POSTGRES.getJdbcUrl(),
                POSTGRES.getUsername(), POSTGRES.getPassword());
        PlatformSchemaFixture.initialize(source);
        var config = new MybatisConfiguration();
        config.setEnvironment(new Environment("impact", new SpringManagedTransactionFactory(), source));
        config.addMapper(AgentSkillImpactMapper.class);
        var sql = new SqlSessionTemplate(new MybatisSqlSessionFactoryBuilder().build(config));
        var repository = new MybatisAgentSkillImpactRepository(sql.getMapper(AgentSkillImpactMapper.class));
        service = new AgentSkillImpactService(repository, (context, request) ->
                request.requiredScope() == DataScopeType.ALL && request.resourceTenantId().equals(context.tenantId())
                        && context.permissionCodes().contains(request.permissionCode())
                        ? PermissionDecision.allowed() : PermissionDecision.denied("AUTH_FORBIDDEN", "not granted"));
        jdbc = new JdbcTemplate(source);
    }

    @BeforeEach
    void roots() {
        jdbc.execute("""
                truncate agent_scope_source_dependency, agent_scope_session, agent_approval, agent_policy,
                    agent_draft, agent_draft_skill, agent_metadata_installation_publication, agent_metadata_publication_selection,
                    agent_skill_release_skill, agent_skill_release, agent_skill_definition,
                    agent_definition, agent_release, agent_release_skill, agent_alias, agent_thread, agent_run
                """);
        skill(11, 101, null, "same-root");
        skill(12, 102, null, "same-root");
        publish(11);
        publish(12);
    }

    @Test
    void projectsDistinctShortestPathsAndAllBlockersBeforePagingWithoutLeakingAnInvisiblePath() {
        skill(13, 101, null, "left");
        skill(14, 101, null, "right");
        skill(15, 101, 201L, "diamond");
        skill(16, 101, 202L, "private-other");
        edge(13, 11);
        edge(14, 11);
        edge(15, 13);
        edge(15, 14);
        edge(13, 14);
        edge(14, 13);
        edge(16, 11);
        // A malformed binding must not cross either an App or a private owner.
        assertThatThrownBy(() -> edge(16, 12)).isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
        assertThatThrownBy(() -> edge(16, 15)).isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
        publish(16);
        var operator = caller(101, 201, 301, READ, PUBLISH);
        var first = page(operator, 1, 2);
        assertThat(first.total()).isEqualTo(3);
        assertThat(first.hasNext()).isTrue();
        assertThat(first.hasOtherBlockers()).isTrue();
        assertThat(first.references()).extracting(Reference::resourceCode).containsExactly("left", "right");
        assertThat(first.references()).extracting(Reference::depth).containsOnly(1);
        var second = page(operator, 2, 2);
        assertThat(second.references()).containsExactly(new Reference(Kind.AGENT_SKILL_RELEASE,
                "TENANT", "diamond", 15L, "STAGED", 2, false, false));
        assertThat(second.hasNext()).isFalse();
        var empty = page(operator, 3, 2);
        assertThat(empty.canRetire()).isFalse();
        assertThat(empty.references()).isEmpty();
        assertThat(empty.total()).isEqualTo(3);
        var snapshot = service.snapshot(MetadataOwner.app(101L), 1011L, 11L);
        assertThat(snapshot.blocked()).isTrue();
        assertThat(new JsonMapper().readTree(snapshot.impactJson()).path("references").size()).isEqualTo(4);
        assertThat(snapshot.impactJson()).contains("private-other").doesNotContain("sensitive-body", "same-root");
        assertThat(service.snapshot(MetadataOwner.tenant(101L, 201L), 1015L, 15L).blocked()).isFalse();
        assertThatThrownBy(() -> page(caller(102, 201, 301, READ, PUBLISH), 1, 2))
                .isInstanceOf(ApplicationException.class).extracting("errorCode").isEqualTo("AGENT_SKILL_RELEASE_NOT_FOUND");
        assertThat(service.preview(caller(102, 201, 301, READ, PUBLISH), MetadataScope.APP,
                1012L, 12L, Mode.ORDINARY, 1, 2).canRetire()).isTrue();
    }

    @Test
    void traversesSharedAndPrivateBranchesThroughToAnUnfinishedRunWithoutExposingCrossTenantSteps() {
        int parent = 11;
        for (int id = 30; id <= 35; id++) {
            skill(id, 101, id < 32 ? null : 201L, "guide-" + id);
            edge(id, parent);
            publish(id);
            parent = id;
        }
        stagedAgent(35);
        queuedPreview();
        var local = page(caller(101, 201, 301, READ, PUBLISH, DEFINITION, RUN), 1, 20);
        assertThat(local.references()).extracting(Reference::depth).containsExactly(1, 2, 3, 4, 5, 6, 7, 8);
        assertThat(local.references().getLast().inFlight()).isTrue();
        var other = page(caller(101, 202, 301, READ, PUBLISH, DEFINITION, RUN), 1, 20);
        assertThat(other.references()).extracting(Reference::resourceCode).containsExactly("guide-30", "guide-31");
        assertThat(other.total()).isEqualTo(2);
        assertThat(other.blockingTotal()).isEqualTo(2);
        assertThat(other.inFlightTotal()).isZero();
        assertThat(other.hasOtherBlockers()).isTrue();
        assertThat(other.hasNext()).isFalse();
        var evidence = new JsonMapper().readTree(service.snapshot(MetadataOwner.app(101L), 1011L, 11L).impactJson());
        assertThat(evidence.path("references").size()).isEqualTo(8);
        assertThat(evidence.path("references").get(7).path("versionId").asString()).isEqualTo("82");
    }

    @Test
    void protectsAStagedPreviewAcrossCreatorAndDefinitionPermissionsAndRereadsEveryRevision() {
        stagedAgent(11);
        var owner = caller(101, 201, 301, READ, PUBLISH, DEFINITION, RUN);
        assertThat(page(owner, 1, 1).canRetire()).isTrue();
        queuedPreview();
        var staged = page(owner, 1, 1);
        assertThat(staged.references()).extracting(Reference::blocking).containsExactly(false);
        assertThat(staged.canRetire()).isFalse();
        assertThat(staged.hasOtherBlockers()).isFalse();
        assertThat(staged.blockingTotal()).isEqualTo(1);
        assertThat(staged.inFlightTotal()).isEqualTo(1);
        assertThat(page(owner, 2, 1).references()).containsExactly(new Reference(Kind.AGENT_RUN, "TENANT",
                "PREVIEW", 82L, "QUEUED", 2, true, true));
        var restricted = page(caller(101, 201, 302, READ, PUBLISH, DEFINITION, RUN), 1, 20);
        assertThat(restricted.total()).isEqualTo(1);
        assertThat(restricted.hasOtherBlockers()).isTrue();
        assertThat(restricted.blockingTotal()).isZero();
        assertThat(restricted.inFlightTotal()).isZero();
        var hidden = page(caller(101, 201, 301, READ, PUBLISH, RUN), 1, 20);
        assertThat(hidden.total()).isZero();
        assertThat(hidden.canRetire()).isFalse();
        assertThat(hidden.hasOtherBlockers()).isTrue();
        var security = caller(101, 201, 301, READ, SECURITY);
        assertThat(service.preview(security, MetadataScope.APP, 1011L, 11L, Mode.SECURITY, 1, 1).canRetire()).isTrue();
        for (var caller : List.of(security, caller(101, 201, 301, PUBLISH))) {
            assertThatThrownBy(() -> page(caller, 1, 20)).isInstanceOf(ApplicationException.class)
                    .extracting("errorCode").isEqualTo("AUTH_FORBIDDEN");
        }
        assertThatThrownBy(() -> service.preview(owner, MetadataScope.APP, 1011L, 11L, Mode.SECURITY, 1, 1))
                .isInstanceOf(ApplicationException.class).extracting("errorCode").isEqualTo("AUTH_FORBIDDEN");
        jdbc.update("update agent_run set status = 'SUCCEEDED', terminal_at = now(), terminal_reason_code = 'DONE'");
        assertThat(page(owner, 1, 20).canRetire()).isTrue();
        assertThat(page(owner, 1, 20).references()).extracting(Reference::status).containsExactly("STAGED", "SUCCEEDED");
        jdbc.update("""
                update agent_skill_release set version_no = 3, status = 'RETIRED', retired_by_type = 'SYS_USER',
                    retired_by_id = 301, retired_at = now() where id = 11
                """);
        assertThat(page(owner, 1, 20).versionNo()).isEqualTo(3);
        assertThat(service.preview(security, MetadataScope.APP, 1011L, 11L, Mode.SECURITY, 1, 1).canRetire()).isFalse();
    }

    @Test
    void doesNotLoseTheOnlyBlockerBeyondTheOldReferenceLimit() {
        stagedAgent(11);
        jdbc.update("""
                insert into agent_alias(id, app_id, tenant_id, definition_id, alias_code, release_id,
                    status, created_by, created_at, updated_at, version_no)
                select 10000 + i, 101, 201, 71, 'alias-' || i, 72,
                    'DISABLED', 301, now(), now(), 1
                from generate_series(1, 1099) i
                """);
        queuedPreview();
        var operator = caller(101, 201, 301, READ, PUBLISH, DEFINITION, RUN);
        assertThat(page(operator, 1, 100).canRetire()).isFalse();
        var penultimate = page(operator, 11, 100);
        assertThat(penultimate.references()).hasSize(100);
        assertThat(penultimate.references().getFirst().versionId()).isEqualTo(11000L);
        assertThat(penultimate.references().getLast().versionId()).isEqualTo(11099L);
        assertThat(penultimate.hasNext()).isTrue();
        assertThat(page(operator, 12, 100).references()).extracting(Reference::versionId).containsExactly(82L);
        var restricted = page(caller(101, 201, 301, READ, PUBLISH, DEFINITION), 12, 100);
        assertThat(restricted.references()).isEmpty();
        assertThat(restricted.total()).isEqualTo(1100L);
        assertThat(restricted.hasOtherBlockers()).isTrue();
        assertThat(restricted.canRetire()).isFalse();
        var snapshot = service.snapshot(MetadataOwner.app(101L), 1011L, 11L);
        assertThat(snapshot.blocked()).isTrue();
        assertThat(new JsonMapper().readTree(snapshot.impactJson()).path("references").size()).isEqualTo(1101);
        var rejected = service.ordinarySnapshot(MetadataOwner.app(101L), 1011L, 11L);
        assertThat(rejected.blocked()).isTrue();
        assertThat(rejected.impactJson()).isNull();
    }

    private static AgentSkillImpactService.Preview page(SecurityContext context, int pageNo, int pageSize) {
        return service.preview(context, MetadataScope.APP, 1011L, 11L, Mode.ORDINARY, pageNo, pageSize);
    }

    private static SecurityContext caller(long app, long tenant, long actor, String... permissions) {
        return new SecurityContext(new TenantContext(tenant, "admin", "ADMIN", "Admin", 1L),
                new AppContext(app, "test", "Test", 1L), Set.of(tenant),
                new SecurityActor(PrincipalType.SYS_USER, actor, "Tester", "INTERNAL"),
                Set.of(SecurityRoles.SUPER_ADMIN), Set.of(permissions), List.of(), null, Set.of(), Set.of(),
                "trace-impact", AuthenticationMethod.BEARER, 404L);
    }

    private static void skill(long id, long app, Long tenant, String code) {
        jdbc.update("""
                insert into agent_skill_definition(id, app_id, tenant_id, skill_code, skill_name, status,
                    last_release_no, created_by_type, created_by_id, created_at, updated_at, version_no)
                values (?, ?, ?, ?, ?, 'ACTIVE', 1, 'SYS_USER', 301, now(), now(), 1)
                """, id + 1000, app, tenant, code, code);
        jdbc.update("""
                insert into agent_skill_release(id, app_id, tenant_id, definition_id, release_no, idempotency_key,
                    request_hash, status, content_payload, content_hash, validated_at, created_by_type, created_by_id,
                    published_by_type, published_by_id, published_at, created_at, updated_at, version_no)
                values (?, ?, ?, ?, 1, 'create', repeat('a', 64), 'STAGED',
                    '{"body":"sensitive-body","resourceRefs":[],"applicability":{}}',
                    repeat('a', 64), now(), 'SYS_USER', 301, null, null, null, now(), now(), 1)
                """, id, app, tenant, id + 1000);
    }

    private static void publish(long releaseId) {
        jdbc.update("update agent_skill_release set status = 'ACTIVE', published_by_type = 'SYS_USER', "
                + "published_by_id = 301, published_at = now(), version_no = 2 where id = ?", releaseId);
    }

    private static void edge(int consumer, int source) {
        jdbc.update("""
                insert into agent_skill_release_skill(id, app_id, tenant_id, skill_release_id,
                    dependency_release_id, dependency_skill_code, dependency_release_no, sort_no, created_at, updated_at)
                select ?, r.app_id, r.tenant_id, r.id, ?, d.skill_code, 1, ?, now(), now()
                from agent_skill_release r, agent_skill_definition d where r.id = ? and d.id = ?
                """, consumer * 100L + source, source, source, consumer, source + 1000);
    }

    private static void stagedAgent(int skillId) {
        jdbc.update("""
                insert into agent_definition(id, app_id, tenant_id, agent_code, agent_name, status, last_release_no,
                    created_by, created_at, updated_at, version_no)
                values (71, 101, 201, 'consumer', 'Consumer', 'ACTIVE', 1, 301, now(), now(), 1)
                """);
        jdbc.update("""
                insert into agent_release(id, app_id, tenant_id, definition_id, release_no, idempotency_key,
                    request_hash, status, content_payload, content_hash, validated_at, created_by, created_at, updated_at, version_no)
                values (72, 101, 201, 71, 1, 'stage', repeat('a', 64), 'STAGED', '{}', repeat('a', 64),
                    now(), 301, now(), now(), 1)
                """);
        jdbc.update("""
                insert into agent_release_skill(id, app_id, tenant_id, agent_release_id, skill_release_id,
                    skill_code, skill_release_no, skill_content_hash, sort_no, created_at, updated_at)
                select 73, 101, 201, 72, ?, skill_code, 1, repeat('a', 64), 0, now(), now()
                from agent_skill_definition where id = ?
                """, skillId, skillId + 1000);
    }

    private static void queuedPreview() {
        jdbc.update("""
                insert into agent_thread(id, tenant_id, source_app_id, agent_definition_id, agent_release_id,
                    created_by_type, created_by_id, authentication_method, idempotency_key, request_hash,
                    last_message_sequence, created_at, updated_at, version_no, execution_purpose)
                values (81, 201, 101, 71, 72, 'SYS_USER', 301, 'BEARER', 'thread', repeat('a', 64),
                    1, now(), now(), 1, 'PREVIEW')
                """);
        jdbc.update("""
                insert into agent_run(id, tenant_id, source_app_id, thread_id, agent_release_id, input_message_id,
                    async_job_id, idempotency_key, request_hash, status, app_code, app_name, app_version, principal_type,
                    principal_id, authentication_method, session_id, trace_id, role_digest, permission_digest,
                    data_scope_digest, org_context_digest, deadline_at, last_event_sequence, queued_at, created_at,
                    updated_at, version_no, execution_purpose)
                values (82, 201, 101, 81, 72, 83, 84, 'preview', repeat('a', 64), 'QUEUED', 'test', 'Test', 1,
                    'SYS_USER', 301, 'BEARER', 'session', 'trace', repeat('a', 64), repeat('a', 64), repeat('a', 64),
                    repeat('a', 64), now() + interval '60 seconds', 1, now(), now(), now(), 1, 'PREVIEW')
                """);
    }

    @Test
    void permissionsCannotReplaceTheAdminTenantBearerAndRegisteredSysUserRequirements() {
        var caller = caller(101, 201, 301, READ, PUBLISH, SECURITY);
        for (int i = 0; i < 3; i++) {
            var tenant = i == 0 ? new TenantContext(201L, "company", "COMPANY", "Company", 1L) : caller.tenantContext();
            var actor = i == 1 ? new SecurityActor(PrincipalType.CUSTOMER, 301L, "Viewer", null) : caller.actor();
            var auth = i == 2 ? AuthenticationMethod.API_KEY : AuthenticationMethod.BEARER;
            var invalid = new SecurityContext(tenant, caller.appContext(), caller.tenantIds(), actor, caller.roleCodes(),
                    caller.permissionCodes(), List.of(), null, Set.of(), Set.of(), "trace", auth, 404L);
            for (Mode mode : Mode.values()) {
                assertThatThrownBy(() -> service.preview(invalid, MetadataScope.TENANT, 1011L, 11L, mode, 1, 20))
                        .isInstanceOf(ApplicationException.class).extracting("errorCode").isEqualTo("AUTH_FORBIDDEN");
            }
        }
    }

    @Test
    void readsOnlyOwnedSessionsAndDeduplicatesLoadedSkillAndAgentSourcesAtTheirShortestDistance() {
        stagedAgent(11);
        queuedPreview();
        jdbc.update("""
                insert into agent_scope_session(id, tenant_id, source_app_id, requested_by_type, requested_by_id,
                    thread_id, agent_release_id, active_run_id, async_job_id, fence, lease_until, created_at, updated_at)
                values (90, 201, 101, 'SYS_USER', 301, 81, 72, 82, 84, 1, now() + interval '1 hour', now(), now())
                """);
        jdbc.update("""
                insert into agent_scope_source_dependency(id, tenant_id, source_app_id, session_id, target_kind,
                    target_id, source_kind, source_id, source_version, run_id, occurred_at, expires_at)
                values (91, 201, 101, 90, 'SESSION', 90, 'AGENT_RELEASE', 72, 'agent', 82, now(), now() + interval '1 hour'),
                       (92, 201, 101, 90, 'SESSION', 90, 'SKILL', 11, 'skill', 82, now(), now() + interval '1 hour')
                """);
        var local = page(caller(101, 201, 301, READ, PUBLISH, DEFINITION, RUN), 1, 20);
        assertThat(local.references()).filteredOn(row -> row.resourceType() == Kind.AGENT_SESSION)
                .containsExactly(new Reference(Kind.AGENT_SESSION, "TENANT", "SESSION", 90L, "ACTIVE", 1, true, true));
        var hidden = page(caller(101, 201, 302, READ, PUBLISH, DEFINITION, RUN), 1, 20);
        assertThat(hidden.references()).extracting(Reference::resourceType).containsExactly(Kind.AGENT_RELEASE);
        assertThat(hidden.hasOtherBlockers()).isTrue();
    }

    @Test
    void anUnconsumedApprovalBecomesHistoryOnceTheRunHasTerminated() {
        stagedAgent(11);
        queuedPreview();
        jdbc.update("""
                insert into agent_approval(id, tenant_id, source_app_id, run_id, run_step_id, tool_call_id,
                    approval_mode, status, risk_level, required_decisions, accepted_decisions, frozen_arguments_payload,
                    frozen_arguments_digest, frozen_arguments_retention_expires_at, policy_payload, expires_at,
                    decided_at, created_at, updated_at, version_no)
                values (95, 201, 101, 82, 96, 97, 'SINGLE', 'APPROVED', 'READ_ONLY', 1, 1,
                    '{"fixture":"private-arguments"}', repeat('a', 64), now() + interval '1 hour',
                    '{}', now() + interval '30 seconds', now(), now(), now(), 1)
                """);
        var caller = caller(101, 201, 301, READ, PUBLISH, DEFINITION, RUN, "agent:approval:read");
        assertThat(page(caller, 1, 20).references().getLast().inFlight()).isTrue();
        jdbc.update("update agent_run set status = 'CANCELLED', terminal_at = now(), terminal_reason_code = 'STOPPED'");
        var history = page(caller, 1, 20);
        assertThat(history.canRetire()).isTrue();
        assertThat(history.references().getLast()).isEqualTo(new Reference(Kind.AGENT_APPROVAL,
                "TENANT", "APPROVAL", 95L, "APPROVED", 3, false, false));
        var ordinary = service.ordinarySnapshot(MetadataOwner.app(101L), 1011L, 11L);
        assertThat(ordinary.blocked()).isFalse();
        assertThat(ordinary.impactJson()).contains("AGENT_APPROVAL", "APPROVED").doesNotContain("private-arguments");
    }

    @Test
    void distinguishesEditableDraftsFromActivePolicyBindingsAcrossPermissionBoundaries() {
        stagedAgent(11);
        jdbc.update("""
                insert into agent_draft(id, app_id, tenant_id, definition_id, content_payload, content_digest,
                    safe_summary, created_by, updated_by, created_at, updated_at, version_no)
                values (101, 101, 201, 71, '{}', repeat('a', 64), '{}', 301, 301, now(), now(), 1)
                """);
        jdbc.update("""
                insert into agent_draft_skill(id, app_id, tenant_id, draft_id, skill_release_id, sort_no)
                values (102, 101, 201, 101, 11, 0)
                """);
        var editor = caller(101, 201, 301, READ, PUBLISH, DEFINITION);
        var draft = page(editor, 1, 20);
        assertThat(draft.references()).extracting(Reference::resourceType)
                .containsExactly(Kind.AGENT_DRAFT, Kind.AGENT_RELEASE);
        assertThat(draft.canRetire()).isTrue();
        jdbc.update("""
                insert into agent_policy(id, app_id, tenant_id, policy_scope, scope_ref_id, policy_code, policy_version,
                    status, execution_enabled, minimum_risk_level, minimum_approval_mode, max_model_turns, max_tool_calls,
                    max_write_actions, max_wall_clock_millis, max_input_tokens, max_output_tokens, max_output_bytes,
                    content_hash, created_by, activated_by, activated_at, created_at, updated_at, version_no)
                values (103, 101, 201, 'AGENT_RELEASE', 72, 'bound-policy', 1, 'ACTIVE', true, 'READ_ONLY', 'NONE',
                    1, 1, 1, 1000, 1000, 1000, 1000, repeat('a', 64), 301, 301, now(), now(), now(), 1)
                """);
        var restricted = page(editor, 1, 20);
        assertThat(restricted.references()).isEqualTo(draft.references());
        assertThat(restricted.canRetire()).isFalse();
        assertThat(restricted.hasOtherBlockers()).isTrue();
        assertThat(restricted.blockingTotal()).isZero();
        assertThat(restricted.inFlightTotal()).isZero();
        var operator = caller(101, 201, 301, READ, PUBLISH, DEFINITION, "agent:policy:read");
        assertThat(page(operator, 1, 20).references().getLast())
                .isEqualTo(new Reference(Kind.AGENT_POLICY, "TENANT", "bound-policy", 103L, "ACTIVE", 2, true, false));
    }
}
