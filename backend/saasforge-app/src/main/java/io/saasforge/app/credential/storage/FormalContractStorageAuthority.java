package io.saasforge.app.credential.storage;

import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.contract.port.ContractFileReferences;
import io.saasforge.contract.application.ContractException;
import io.saasforge.contract.application.ContractGenerationAttemptFence;
import io.saasforge.contract.port.FormalContractOutputProof;
import io.saasforge.contract.port.FormalContractSourceProof;
import io.saasforge.document.application.DocumentTemplateContentCodec;
import io.saasforge.document.application.DocumentTemplateFiles;
import io.saasforge.document.domain.DocumentTemplateContent;
import io.saasforge.document.domain.DocumentTemplateSourceType;
import io.saasforge.file.application.ExpectedFileBinding;
import io.saasforge.file.application.FileStorageOperation;
import io.saasforge.file.domain.StorageWriteObligation.Execution;
import io.saasforge.file.domain.StorageWriteObligation.Mode;
import io.saasforge.file.port.DirectFileStorageAuthority;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.Clock;
import java.time.Instant;

import static io.saasforge.app.credential.storage.StorageExecutionAuthority.denied;

final class FormalContractStorageAuthority implements DirectFileStorageAuthority {
    private final ContractGenerationAttemptFence attempts;
    private final JdbcTemplate jdbc;
    private final ObjectProvider<DocumentTemplateContentCodec> codecs;
    private final Clock clock;

    FormalContractStorageAuthority(AsyncJobRepository jobs, JdbcTemplate jdbc,
            ObjectProvider<DocumentTemplateContentCodec> codecs, Clock clock) {
        this.attempts = new ContractGenerationAttemptFence(jobs, clock);
        this.jdbc = jdbc;
        this.codecs = codecs;
        this.clock = clock;
    }

    Instant requireCurrent(FormalContractSourceProof proof, FileStorageOperation operation, boolean lock) {
        var owner = proof.owner();
        var appId = owner.app().appId();
        var tenantId = owner.tenantId();
        var template = proof.template();
        var source = template.source();
        var binding = operation.validatedBinding();
        if (operation.action() != FileStorageOperation.Action.READ
                || !FormalContractSourceProof.PURPOSE.equals(operation.internalPurpose())
                || !proof.reference().equals(operation.execution().executionReference())
                || !tenantId.equals(operation.execution().tenantId()) || !appId.equals(operation.execution().sourceAppId())
                || !appId.equals(template.appId()) || !appId.equals(operation.originalSourceAppId())
                || source.type() != DocumentTemplateSourceType.FILE_ASSET || !source.fileTenantId().equals(operation.ownerTenantId())
                || binding == null || !source.fileTenantId().equals(binding.tenantId()) || !appId.equals(binding.sourceAppId())
                || binding.unboundAt() != null
                || !binding.matchesRole(DocumentTemplateFiles.BIZ_TYPE, template.id().toString(), DocumentTemplateFiles.BIZ_ROLE_SOURCE_FILE)
                || !source.fileCode().equals(operation.legacyRead() == null
                        ? operation.identity().fileCode() : operation.legacyRead().asset().fileCode())) throw denied();

        var deadline = requireAttempt(owner, lock, false);
        requireContractVersion(owner, template.id(), proof.revisionId(), proof.mappingId(), lock);
        if (!requireDocument(appId, template.id(), proof.revisionId(), proof.mappingId(), lock).template().equals(template)) {
            throw denied();
        }
        return deadline;
    }

    @Override
    public boolean protects(String bizType, String bizRole) {
        return ContractFileReferences.GENERATED_ROLE.equals(bizRole);
    }

    @Override
    public boolean protectsKey(String idempotencyKey) {
        return idempotencyKey != null && idempotencyKey.startsWith(FormalContractOutputProof.KEY_PREFIX);
    }

    @Override
    public Admission lockCurrent(Intent intent) {
        FormalContractOutputProof.Generation generation;
        if (intent.proof() instanceof FormalContractOutputProof proof) {
            requireOutputContent(proof, intent.content());
            generation = proof.generation();
        } else if (intent.proof() instanceof FormalContractOutputProof.Generation recovery && intent.content() == null) {
            generation = recovery;
        } else {
            throw denied();
        }
        var deadline = requireOutput(generation, intent, true);
        var owner = generation.owner();
        requireRow("""
                select g.id from sys_tenant_app g join sys_tenant t on t.id=g.tenant_id join sys_app a on a.id=g.app_id
                where g.tenant_id=? and g.app_id=? and g.status='ACTIVE' and t.status='ACTIVE' and a.status='ACTIVE'
                for share of t,a,g
                """, owner.tenantId(), owner.app().appId());
        return () -> {
            if (!deadline.isAfter(clock.instant())) throw denied();
            requireNoUnresolvedPredecessor(owner, generation.idempotencyKey());
        };
    }

    Instant requireWrite(FormalContractOutputProof proof, FileStorageOperation operation, boolean lock) {
        var identity = operation.identity();
        if (operation.action() != FileStorageOperation.Action.WRITE || identity == null || identity.mode() != Mode.DIRECT
                || !operation.execution().tenantId().equals(identity.ownerTenantId())
                || !operation.execution().sourceAppId().equals(identity.sourceAppId())) throw denied();
        var content = new Content(identity.contentType(), identity.sizeBytes(), identity.checksumSha256());
        requireOutputContent(proof, content);
        var generation = proof.generation();
        var deadline = requireOutput(generation, new Intent(operation.execution(),
                new ExpectedFileBinding(identity.bizType(), identity.bizId(), identity.bizRole()), identity.idempotencyKey(),
                content, proof, operation.internalPurpose()), lock);
        requireNoUnresolvedPredecessor(generation.owner(), generation.idempotencyKey());
        return deadline;
    }

    private static void requireOutputContent(FormalContractOutputProof proof, Content content) {
        if (content == null || !"application/pdf".equals(content.contentType())
                || proof.sizeBytes() != content.sizeBytes() || !proof.checksumSha256().equals(content.checksumSha256())) {
            throw denied();
        }
    }

    private Instant requireOutput(FormalContractOutputProof.Generation generation, Intent intent, boolean lock) {
        var owner = generation.owner();
        var binding = intent.binding();
        if (!Execution.system(owner.tenantId(), owner.app().appId(), generation.executionReference()).equals(intent.execution())
                || !ContractFileReferences.INSTANCE_BIZ_TYPE.equals(binding.bizType())
                || !owner.instanceId().toString().equals(binding.bizId())
                || !ContractFileReferences.GENERATED_ROLE.equals(binding.bizRole())
                || !ContractFileReferences.GENERATED_ROLE.equals(intent.purpose())
                || !generation.idempotencyKey().equals(intent.idempotencyKey())) throw denied();
        var deadline = requireAttempt(owner, lock, true);
        requireContractVersion(owner, generation.documentTemplateId(), generation.documentRevisionId(), generation.documentMappingId(), lock);
        requireDocument(owner.app().appId(), generation.documentTemplateId(), generation.documentRevisionId(), generation.documentMappingId(), lock);
        return deadline;
    }

    private void requireNoUnresolvedPredecessor(FormalContractSourceProof.Owner owner, String key) {
        var app = owner.app().appId();
        var tenant = owner.tenantId();
        var instance = owner.instanceId().toString();
        if (Boolean.TRUE.equals(jdbc.queryForObject("""
                select exists(select 1 from file_binding b join file_asset a on a.tenant_id=b.tenant_id and a.id=b.file_id
                    where b.tenant_id=? and b.source_app_id=? and b.biz_type=? and b.biz_id=? and b.biz_role=?
                        and a.idempotency_key is distinct from ? and a.upload_mode='DIRECT'
                        and (a.status in ('PENDING_UPLOAD','UPLOADING','UPLOADED')
                            or a.status='AVAILABLE' and b.unbound_at is null))
                or exists(select 1 from file_storage_write_obligation w
                    where w.tenant_id=? and w.source_app_id=? and w.biz_type=? and w.biz_id=? and w.biz_role=?
                        and w.idempotency_key is distinct from ? and w.write_mode='DIRECT'
                        and (w.wire_result='RETURNED' and w.ownership='ADOPTED'
                            or w.ownership in ('UNADOPTED','CLEANUP_CLAIMED') and w.wire_started_at is not null
                            and (w.wire_result<>'NONE' or w.drained_at is null)))
                """, Boolean.class, tenant, app, ContractFileReferences.INSTANCE_BIZ_TYPE, instance, ContractFileReferences.GENERATED_ROLE, key,
                tenant, app, ContractFileReferences.INSTANCE_BIZ_TYPE, instance, ContractFileReferences.GENERATED_ROLE, key))) {
            throw denied();
        }
    }

    private Instant requireAttempt(FormalContractSourceProof.Owner owner, boolean lock, boolean writing) {
        var tenantId = owner.tenantId();
        var appId = owner.app().appId();
        // retryGeneration mutates the instance before retrying its Job.
        String instanceLock = lock ? (writing ? " for update" : " for share") : "";
        requireRow("""
                select id from contract_instance
                where tenant_id=? and source_app_id=? and id=? and status='PREPARING' and version_no=?
                    and template_id=? and template_version_id=?
                """ + instanceLock, tenantId, appId, owner.instanceId(), owner.instanceVersion(),
                owner.templateId(), owner.templateVersionId());
        try {
            return attempts.requireCurrent(tenantId, appId, owner.instanceId(), owner.attempt(), lock, false);
        } catch (ContractException expiredOrReplaced) {
            throw denied();
        }
    }

    private void requireContractVersion(FormalContractSourceProof.Owner owner, Long templateId, Long revisionId,
            Long mappingId, boolean lock) {
        requireRow("""
                select id from contract_template_version
                where app_id=? and template_id=? and id=? and status in ('PUBLISHED','RETIRED') and published_at is not null
                    and document_template_id=? and document_revision_id=? and document_mapping_id=?
                """ + (lock ? " for share" : ""), owner.app().appId(), owner.templateId(), owner.templateVersionId(),
                templateId, revisionId, mappingId);
    }

    private DocumentTemplateContent requireDocument(Long appId, Long templateId, Long revisionId, Long mappingId, boolean lock) {
        var revision = jdbc.query("""
                select r.snapshot_json,r.digest from document_template_revision r
                where r.app_id=? and r.template_id=? and r.id=?
                    and (r.initially_published or exists (select 1 from document_template_publication_action p
                        where p.app_id=r.app_id and p.template_id=r.template_id and p.revision_id=r.id))
                """ + (lock ? " for share of r" : ""), (row, index) -> new Revision(row.getString(1), row.getString(2)),
                appId, templateId, revisionId).stream().findFirst().orElseThrow(StorageExecutionAuthority::denied);
        var codec = codecs.getIfAvailable();
        if (codec == null || !codec.digest(revision.snapshot()).equals(revision.digest())) throw denied();
        try {
            var content = codec.decode(revision.snapshot());
            if (!appId.equals(content.template().appId()) || !templateId.equals(content.template().id())
                    || content.mappings().stream().noneMatch(mapping -> mappingId.equals(mapping.id()))) throw denied();
            return content;
        } catch (IllegalArgumentException invalid) {
            throw denied();
        }
    }

    private void requireRow(String sql, Object... parameters) {
        if (jdbc.queryForList(sql, Long.class, parameters).size() != 1) throw denied();
    }

    private record Revision(String snapshot, String digest) { }
}
