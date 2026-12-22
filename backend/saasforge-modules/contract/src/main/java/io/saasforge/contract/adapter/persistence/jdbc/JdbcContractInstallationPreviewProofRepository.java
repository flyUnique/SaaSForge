package io.saasforge.contract.adapter.persistence.jdbc;

import io.saasforge.metadata.MetadataScope;

import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.contract.application.ContractPdfDocument;
import io.saasforge.contract.application.ContractTemplateInstallationService;
import io.saasforge.contract.port.ContractInstallationPreviewFiles;
import io.saasforge.contract.port.ContractInstallationPreviewExecutionAccessPort;
import io.saasforge.contract.port.ContractInstallationPreviewProofRepository;
import io.saasforge.contract.port.ContractInstallationPreviewRepository;
import io.saasforge.contract.port.ContractTemplateInstallationRepository;
import io.saasforge.metadata.installation.NativeMetadataOwner;
import io.saasforge.security.SecurityContext;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Supplier;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionOperations;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Independent short native proof transaction. Rendering/storage/conversion never run here. */
public final class JdbcContractInstallationPreviewProofRepository implements ContractInstallationPreviewProofRepository {
    private final JdbcTemplate jdbc;
    private final ContractTemplateInstallationRepository candidates;
    private final ContractTemplateInstallationService contracts;
    private final ContractInstallationPreviewRepository requests;
    private final TransactionOperations transactions;
    private final Supplier<Long> ids;
    private final Clock clock;
    private final ContractInstallationPreviewExecutionAccessPort access;
    public JdbcContractInstallationPreviewProofRepository(JdbcTemplate jdbc,ContractTemplateInstallationRepository candidates,ContractTemplateInstallationService contracts,
            ContractInstallationPreviewRepository requests,TransactionOperations transactions,Supplier<Long> ids,Clock clock,ContractInstallationPreviewExecutionAccessPort access) {
        this.jdbc=Objects.requireNonNull(jdbc);this.candidates=Objects.requireNonNull(candidates);this.contracts=Objects.requireNonNull(contracts);
        this.requests=Objects.requireNonNull(requests);this.transactions=Objects.requireNonNull(transactions);this.ids=Objects.requireNonNull(ids);this.clock=Objects.requireNonNull(clock);
        this.access=Objects.requireNonNull(access);
    }
    @Override public void record(ContractInstallationPreviewRepository.Request request,AsyncJob job,ContractPdfDocument document,ContractInstallationPreviewFiles.Stored file,Instant validatedAt,io.saasforge.metadata.installation.NativeExecutionFence fence) {
        if (TransactionSynchronizationManager.isActualTransactionActive()) throw new IllegalStateException("Preview proof requires an independent transaction boundary");
        Objects.requireNonNull(request);Objects.requireNonNull(job);Objects.requireNonNull(document);Objects.requireNonNull(file);
        if (!request.jobId().equals(job.jobId()) || !request.inputDigest().equals(job.payload().get("inputDigest"))
                || !document.checksumSha256().equals(file.checksumSha256())) throw changed();
        transactions.executeWithoutResult(status -> {
            fence.requireCurrent(true);
            var actual=requests.findByJob(request.appId(),job.jobId()).orElseThrow(JdbcContractInstallationPreviewProofRepository::changed);
            if (!actual.equals(request)) throw changed();
            var candidate=candidates.findById(request.appId(),request.candidateVersionId()).orElseThrow(JdbcContractInstallationPreviewProofRepository::changed);
            var requester=currentRequester(request);
            var prepared=contracts.describePreparation(requester,new NativeMetadataOwner(MetadataScope.APP,request.appId(),null),candidate.reference(),candidate.definition().templateCode());
            contracts.lock(requester,prepared);var target=contracts.requirePreviewTarget(requester,prepared,request);
            var now=clock.instant();
            if (!request.dependenciesDigest().equals(requests.lockDependencies(target.definition()))
                    || !request.inputDigest().equals(io.saasforge.contract.application.ContractInstallationPreviewInputs.calculate(requester,prepared.versionId(),
                    request.purpose(),request.targetVersionId(),request.publicationActionId(),request.baselineDigest(),request.contentDigest(),request.dependenciesDigest())) || !request.expiresAt().isAfter(now)
                    || validatedAt==null || validatedAt.isBefore(request.requestedAt()) || validatedAt.isAfter(now)) throw changed();
            var id=ids.get();if (id==null || id<=0) throw changed();
            jdbc.update("""
                    insert into contract_installation_preview_proof(id,app_id,request_id,async_job_id,attempt,input_digest,file_id,file_code,pdf_checksum,page_count,
                        validated_at,expires_at,executed_by_type,executed_by_id,execution_reference)
                    values(?,?,?,?,?,?,?,?,?,?,?,?,'SYSTEM',null,?)
                    """,id,request.appId(),request.id(),job.jobId(),job.attempts(),request.inputDigest(),file.fileId(),file.fileCode(),document.checksumSha256(),document.pages().size(),
                    Timestamp.from(validatedAt),Timestamp.from(request.expiresAt()),"async_job:"+job.jobId());
        });
    }
    @Override public Optional<Proof> successful(Long app,Long requestId,Instant now) {
        if (app==null || app<=0 || requestId==null || requestId<=0) throw changed();Objects.requireNonNull(now);
        return jdbc.query("""
                select p.* from contract_installation_preview_proof p join contract_installation_preview_request r on r.app_id=p.app_id and r.id=p.request_id
                join async_job j on j.job_id=p.async_job_id
                join file_asset f on f.id=p.file_id and f.tenant_id=r.operation_tenant_id
                where p.app_id=? and p.request_id=? and p.expires_at>? and j.status='SUCCEEDED' and j.attempts=p.attempt
                    and j.source_app_id=p.app_id and j.tenant_id=r.operation_tenant_id and j.execution_scope='APP'
                    and j.result_payload->>'inputDigest'=p.input_digest and j.result_payload->>'previewRequestId'=r.id::text
                    and j.result_payload->>'fileCode'=p.file_code and j.result_payload->>'pdfChecksum'=p.pdf_checksum
                    and f.status='AVAILABLE' and f.deleted_at is null and f.file_code=p.file_code and f.checksum_sha256=p.pdf_checksum
                    and exists(select 1 from file_binding b where b.file_id=f.id and b.tenant_id=r.operation_tenant_id and b.source_app_id=p.app_id
                        and b.biz_type='CONTRACT_INSTALLATION_PREVIEW' and b.biz_id=r.id::text and b.biz_role='CONTRACT_INSTALLATION_PREVIEW_PDF'
                        and b.unbound_at is null and b.bound_by_type='SYSTEM' and b.bound_by_id is null and b.bound_execution_reference=p.execution_reference)
                order by p.validated_at desc,p.id desc limit 1
                """,(row,index)->proof(row),app,requestId,Timestamp.from(now)).stream().findFirst();
    }
    private static Proof proof(ResultSet row) throws SQLException {
        return new Proof(row.getLong("id"),row.getLong("app_id"),row.getLong("request_id"),row.getLong("async_job_id"),row.getInt("attempt"),row.getString("input_digest"),
                row.getLong("file_id"),row.getString("file_code"),row.getString("pdf_checksum"),row.getInt("page_count"),row.getTimestamp("validated_at").toInstant(),row.getTimestamp("expires_at").toInstant());
    }
    private SecurityContext currentRequester(ContractInstallationPreviewRepository.Request request) {
        try {
            var requester=access.resolve(request);
            access.requireCurrent(requester,request.purpose());
            return requester;
        } catch (RuntimeException revoked) {
            throw new IllegalStateException("CONTRACT_INSTALLATION_PREVIEW_CHANGED",revoked);
        }
    }
    private static IllegalStateException changed() { return new IllegalStateException("CONTRACT_INSTALLATION_PREVIEW_CHANGED"); }
}
