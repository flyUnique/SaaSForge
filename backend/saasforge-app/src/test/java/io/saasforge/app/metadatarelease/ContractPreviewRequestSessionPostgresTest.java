package io.saasforge.app.metadatarelease;

import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import io.saasforge.asynctask.core.AsyncJobRequester;
import io.saasforge.asynctask.core.AsyncJobService;
import io.saasforge.asynctask.core.AsyncJobTriggerMode;
import io.saasforge.asynctask.core.SubmitAsyncJobCommand;
import io.saasforge.contract.application.ContractInstallationPreviewInputs;
import io.saasforge.contract.application.ContractInstallationPreviewSubmissionService;
import io.saasforge.contract.port.ContractInstallationPreviewRepository;
import io.saasforge.metadatarelease.core.model.ArtifactKey;
import io.saasforge.metadatarelease.core.model.ExportRequest;
import io.saasforge.metadatarelease.core.model.InstallationState;
import io.saasforge.security.ExecutionScope;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Production migrations, real author/transport/preparation and real persisted sessions; SQL probes exercise only database guards. */
@Testcontainers
class ContractPreviewRequestSessionPostgresTest {
    @Container static final PostgreSQLContainer SOURCE = new PostgreSQLContainer("postgres:16-alpine");
    @Container static final PostgreSQLContainer TARGET = new PostgreSQLContainer("postgres:16-alpine");
    private static TwoEnvironmentMetadataReleaseFixture fixture;
    private static Map<String, Object> prepared;
    private static Map<String, Object> initial;
    private static SecurityContext current;

    @BeforeAll
    static void ordinaryPreparationAndCurrentSession() throws Exception {
        fixture = new TwoEnvironmentMetadataReleaseFixture(SOURCE, TARGET);
        var source = TwoEnvironmentContractNativeAcceptanceTest.createPublishedSource(fixture,
                fixture.source.appId, fixture.target.appId, "Request session boundary");
        TwoEnvironmentContractNativeAcceptanceTest.createSigningIdentities(fixture.target, fixture.target.appId, "Target request session boundary");
        var promotion = fixture.promote(java.util.List.of(new ExportRequest(new ArtifactKey("CONTRACT_TEMPLATE", "APP",
                fixture.source.access(fixture.source.appId, 1L).appCode(), null, source.nativeState().root().templateCode()),
                source.version().id(), "contract")), "request-session-schema");
        Long installation = fixture.bindAll(promotion, fixture.source.appId, fixture.target.appId);
        assertThat(fixture.target.prepare(installation)).isEqualTo(InstallationState.PREVIEW_REQUIRED);
        prepared = fixture.target.jdbc.queryForMap("select * from contract_template_installation_candidate where app_id=? and installation_id=?",
                fixture.target.appId, installation);
        initial = fixture.target.jdbc.queryForMap("select * from contract_installation_preview_request where app_id=? and candidate_version_id=?",
                fixture.target.appId, prepared.get("version_id"));
        // APP metadata has no tenant owner. This request belongs to another genuinely authenticated entry tenant.
        current = fixture.target.caller(fixture.target.appId, fixture.target.tenantA);
        assertThat(current.sessionId()).isNotEqualTo(prepared.get("session_id"));
        assertThat(current.tenantId()).isNotEqualTo(prepared.get("operation_tenant_id"));
        assertThat(current.hasPermission("contract:template:manage")).isTrue();
    }

    @AfterAll static void close() { if (fixture != null) fixture.close(); }

    @Test
    void anotherCurrentSessionAndEntryTenantCanRequestWithoutRewritingPreparationOrigin() {
        long id = insertRequest(Map.of());
        var request = row(id);
        assertThat(request).containsEntry("app_id", current.appId()).containsEntry("operation_tenant_id", current.tenantId())
                .containsEntry("requested_by", current.actor().actorId()).containsEntry("session_id", current.sessionId());
        long job = job(id, Map.of());
        attach(id, job);
        assertThat(row(id)).containsEntry("async_job_id", job);
        assertPreparationUnchanged();
    }

    @Test
    void requestsRequireTheirOwnExactUsableSysUserSession() {
        var otherApp = fixture.target.caller(fixture.target.otherAppId, current.tenantId());
        var otherTenant = fixture.target.caller(current.appId(), fixture.target.tenantB);
        for (var invalid : java.util.List.of(Map.<String, Object>of("session_id", IdWorker.getId()),
                Map.<String, Object>of("session_id", otherApp.sessionId()), Map.<String, Object>of("session_id", otherTenant.sessionId()),
                Map.<String, Object>of("requested_by", current.actor().actorId() + 1))) {
            rejected(() -> insertRequest(invalid), "CONTRACT_INSTALLATION_PREVIEW_SESSION_MISMATCH");
        }
        long customerSession = IdWorker.getId();
        fixture.target.jdbc.update("""
                insert into auth_refresh_session(id,app_id,tenant_id,principal_type,principal_id,client_type,client_code,status,
                    absolute_expires_at,idle_expires_at,last_refreshed_at,last_used_at,created_at,updated_at,version_no,
                    authentication_origin,origin_source_code,external_identity_id,authentication_version)
                select ?,app_id,tenant_id,'CUSTOMER',principal_id,client_type,client_code,status,
                    absolute_expires_at,idle_expires_at,last_refreshed_at,last_used_at,created_at,updated_at,0,
                    authentication_origin,origin_source_code,external_identity_id,authentication_version
                from auth_refresh_session where id=?
                """, customerSession, current.sessionId());
        rejected(() -> insertRequest(Map.of("session_id", customerSession)), "CONTRACT_INSTALLATION_PREVIEW_SESSION_MISMATCH");
        rejected(() -> fixture.target.jdbc.update("update auth_refresh_session set principal_type='CUSTOMER' where id=?",
                current.sessionId()), "AUTH_REFRESH_SESSION_ORIGIN_IMMUTABLE");
        for (String change : java.util.List.of("status='REVOKED'", "revoked_at=now()",
                "idle_expires_at=now()-interval '1 second'", "absolute_expires_at=now()-interval '1 second'")) {
            var before = fixture.target.jdbc.queryForMap("select * from auth_refresh_session where id=?", current.sessionId());
            try {
                fixture.target.jdbc.update("update auth_refresh_session set " + change + " where id=?", current.sessionId());
                rejected(() -> insertRequest(Map.of()), "CONTRACT_INSTALLATION_PREVIEW_SESSION_MISMATCH");
            } finally {
                fixture.target.jdbc.update("update auth_refresh_session set principal_type=?,status=?,revoked_at=?,idle_expires_at=?,absolute_expires_at=? where id=?",
                        before.get("principal_type"), before.get("status"), before.get("revoked_at"), before.get("idle_expires_at"),
                        before.get("absolute_expires_at"), current.sessionId());
            }
        }
        assertPreparationUnchanged();
    }

    @Test
    void oneTimeAttachmentRequiresTheExactJobAndImmutableRequest() {
        rejected(() -> insertRequest(Map.of("app_id", fixture.target.otherAppId)), "CONTRACT_INSTALLATION_PREVIEW_REQUEST_MISMATCH");
        rejected(() -> insertRequest(Map.of("candidate_version_id", IdWorker.getId())), "CONTRACT_INSTALLATION_PREVIEW_REQUEST_MISMATCH");
        rejected(() -> insertRequest(Map.of("async_job_id", initial.get("async_job_id"))), "CONTRACT_INSTALLATION_PREVIEW_REQUEST_MISMATCH");
        for (var invalid : java.util.List.of(Map.<String, Object>of("app", fixture.target.otherAppId),
                Map.<String, Object>of("tenant", fixture.target.tenantB), Map.<String, Object>of("requester", current.actor().actorId() + 1),
                Map.<String, Object>of("jobType", "other_preview"), Map.<String, Object>of("bizType", "OTHER_PREVIEW"),
                Map.<String, Object>of("bizId", "another-request"), Map.<String, Object>of("payloadMode", "extra"),
                Map.<String, Object>of("payloadMode", "missing"))) {
            long id = insertRequest(Map.of());
            long job = job(id, invalid);
            rejected(() -> attach(id, job), "CONTRACT_INSTALLATION_PREVIEW_JOB_MISMATCH");
            assertThat(row(id).get("async_job_id")).isNull();
        }
        long id = insertRequest(Map.of());
        long job = job(id, Map.of());
        var before = row(id);
        fixture.target.jdbc.update("update auth_refresh_session set revoked_at=now() where id=?", current.sessionId());
        try { rejected(() -> attach(id, job), "CONTRACT_INSTALLATION_PREVIEW_SESSION_MISMATCH"); }
        finally { fixture.target.jdbc.update("update auth_refresh_session set revoked_at=null where id=?", current.sessionId()); }
        assertThat(row(id)).isEqualTo(before);
        attach(id, job);
        var attached = row(id);
        rejected(() -> attach(id, job), "CONTRACT_INSTALLATION_PREVIEW_REQUEST_IMMUTABLE");
        for (String change : java.util.List.of("requested_by=requested_by+1", "session_id=session_id+1", "operation_tenant_id=operation_tenant_id+1",
                "input_digest=repeat('f',64)", "baseline_digest=repeat('f',64)", "content_digest=repeat('f',64)",
                "dependencies_digest=repeat('f',64)", "purpose='RESTORE_PUBLISHED'", "target_version_id=target_version_id+1")) {
            rejected(() -> fixture.target.jdbc.update("update contract_installation_preview_request set " + change + " where id=?", id),
                    "CONTRACT_INSTALLATION_PREVIEW_REQUEST_IMMUTABLE");
        }
        rejected(() -> fixture.target.jdbc.update("delete from contract_installation_preview_request where id=?", id),
                "CONTRACT_INSTALLATION_PREVIEW_REQUEST_IMMUTABLE");
        assertThat(row(id)).isEqualTo(attached);
        rejected(() -> fixture.target.jdbc.update("update contract_template_installation_candidate set prepared_by=prepared_by+1 where version_id=?",
                prepared.get("version_id")), "CONTRACT_INSTALLATION_CANDIDATE_IMMUTABLE");
        assertPreparationUnchanged();
    }

    @Test
    void installAndHistoricalRestorationStillRequireTheirExactTargets() {
        rejected(() -> insertRequest(Map.of("target_version_id", IdWorker.getId())), "ck_contract_preview_target");
        rejected(() -> insertRequest(Map.of("purpose", "UNKNOWN")), "ck_contract_preview_target");
        rejected(() -> insertRequest(Map.of("purpose", "RESTORE_PUBLISHED", "target_version_id", IdWorker.getId(),
                "publication_action_id", IdWorker.getId())), "CONTRACT_RESTORATION_PUBLICATION_MISMATCH");
        rejected(() -> insertRequest(Map.of("purpose", "RESTORE_PUBLISHED", "publication_action_id", IdWorker.getId())),
                "CONTRACT_RESTORATION_PUBLICATION_MISMATCH");
        assertPreparationUnchanged();
    }

    private static long insertRequest(Map<String, Object> changes) {
        var values = new LinkedHashMap<String, Object>(initial);
        long id = IdWorker.getId();
        values.put("operation_tenant_id", current.tenantId()); values.put("requested_by", current.actor().actorId());
        values.put("session_id", current.sessionId()); values.put("async_job_id", null);
        values.put("input_digest", ContractInstallationPreviewInputs.calculate(current, ((Number) prepared.get("version_id")).longValue(),
                ContractInstallationPreviewRepository.Purpose.INSTALL, ((Number) initial.get("target_version_id")).longValue(), null,
                initial.get("baseline_digest").toString(), initial.get("content_digest").toString(), initial.get("dependencies_digest").toString()));
        values.putAll(changes);
        fixture.target.jdbc.update("""
                insert into contract_installation_preview_request(id,app_id,candidate_version_id,operation_tenant_id,requested_by,session_id,
                    purpose,target_version_id,publication_action_id,input_digest,baseline_digest,content_digest,dependencies_digest,requested_at,expires_at,async_job_id)
                values(?,?,?,?,?,?,?,?,?,?,?,?,?,now(),now()+interval '600 seconds',?)
                """, id, values.get("app_id"), values.get("candidate_version_id"), values.get("operation_tenant_id"), values.get("requested_by"),
                values.get("session_id"), values.get("purpose"), values.get("target_version_id"), values.get("publication_action_id"),
                values.get("input_digest"), values.get("baseline_digest"), values.get("content_digest"), values.get("dependencies_digest"), values.get("async_job_id"));
        return id;
    }

    private static long job(long requestId, Map<String, Object> changes) {
        var request = row(requestId);
        var payload = new LinkedHashMap<String, Object>();
        payload.put("previewRequestId", Long.toString(requestId)); payload.put("inputDigest", request.get("input_digest"));
        if ("extra".equals(changes.get("payloadMode"))) payload.put("otherAuthority", "forbidden");
        if ("missing".equals(changes.get("payloadMode"))) payload.remove("inputDigest");
        return fixture.target.bean(AsyncJobService.class).submit(new SubmitAsyncJobCommand(
                ((Number) changes.getOrDefault("tenant", current.tenantId())).longValue(),
                ((Number) changes.getOrDefault("app", current.appId())).longValue(),
                changes.getOrDefault("jobType", ContractInstallationPreviewSubmissionService.JOB_TYPE).toString(),
                changes.getOrDefault("bizType", ContractInstallationPreviewSubmissionService.BIZ_TYPE).toString(),
                changes.getOrDefault("bizId", Long.toString(requestId)).toString(), payload, 3, "schema-request:" + requestId,
                AsyncJobTriggerMode.SCHEDULED, 0, Duration.ofMinutes(5), null, false, ExecutionScope.APP),
                new AsyncJobRequester(PrincipalType.SYS_USER, ((Number) changes.getOrDefault("requester", current.actor().actorId())).longValue())).jobId();
    }

    private static void attach(long requestId, long jobId) {
        fixture.target.jdbc.update("update contract_installation_preview_request set async_job_id=? where id=?", jobId, requestId);
    }
    private static Map<String, Object> row(long id) {
        return fixture.target.jdbc.queryForMap("select * from contract_installation_preview_request where id=?", id);
    }
    private static void assertPreparationUnchanged() {
        assertThat(fixture.target.jdbc.queryForMap("select * from contract_template_installation_candidate where version_id=?", prepared.get("version_id")))
                .isEqualTo(prepared);
    }
    private static void rejected(Runnable mutation, String error) {
        assertThatThrownBy(mutation::run).isInstanceOf(DataIntegrityViolationException.class).rootCause().hasMessageContaining(error);
    }
}
