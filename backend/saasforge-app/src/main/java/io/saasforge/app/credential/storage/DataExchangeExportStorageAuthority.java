package io.saasforge.app.credential.storage;

import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.dataexchange.adapter.file.DataExchangeExportStorageProof;
import io.saasforge.dataexchange.adapter.file.DataExchangeFileReferences;
import io.saasforge.dataexchange.application.common.ExchangePermissionCodes;
import io.saasforge.dataexchange.application.file.ExchangeFileRole;
import io.saasforge.dataexchange.application.port.DataSourceConfigurationRevisionRepository;
import io.saasforge.dataexchange.application.port.ExchangeTemplateRepository;
import io.saasforge.dataexchange.application.port.ExportAcceptanceRepository;
import io.saasforge.dataexchange.application.port.ExportExecutionContextResolver;
import io.saasforge.dataexchange.application.query.PublishedExchangeQueryReadService;
import io.saasforge.dataexchange.application.spreadsheet.SpreadsheetFormat;
import io.saasforge.dataexchange.domain.common.ExchangeVersionStatus;
import io.saasforge.dataexchange.domain.template.ExchangeDirection;
import io.saasforge.dataexchange.domain.template.ExchangeProcessingMode;
import io.saasforge.dataexchange.domain.template.ExchangeTemplateVersion;
import io.saasforge.file.application.FileStorageOperation;
import io.saasforge.file.domain.StorageWriteObligation;
import io.saasforge.security.PrincipalType;

import java.time.Clock;
import java.time.Instant;
import java.util.Locale;
import java.util.Objects;

import static io.saasforge.app.credential.storage.StorageExecutionAuthority.denied;

final class DataExchangeExportStorageAuthority {
    private final AsyncJobRepository jobs;
    private final ExchangeTemplateRepository templates;
    private final ExportExecutionContextResolver requesters;
    private final PublishedExchangeQueryReadService queries;
    private final DataSourceConfigurationRevisionRepository revisions;
    private final ExportAcceptanceRepository acceptances;
    private final Clock clock;

    DataExchangeExportStorageAuthority(AsyncJobRepository jobs, ExchangeTemplateRepository templates,
            ExportExecutionContextResolver requesters, PublishedExchangeQueryReadService queries,
            DataSourceConfigurationRevisionRepository revisions, ExportAcceptanceRepository acceptances, Clock clock) {
        this.jobs = jobs;
        this.templates = templates;
        this.requesters = requesters;
        this.queries = queries;
        this.revisions = revisions;
        this.acceptances = acceptances;
        this.clock = clock;
    }

    AsyncJob requireCurrentJob(DataExchangeExportStorageProof proof, FileStorageOperation operation, boolean lock) {
        var attempt = proof.attempt();
        var execution = operation.execution();
        var id = operation.identity();
        if (!attempt.tenantId().equals(execution.tenantId()) || !attempt.appId().equals(execution.sourceAppId())
                || !attempt.executionReference().equals(execution.executionReference())
                || !attempt.tenantId().equals(id.ownerTenantId())) throw denied();
        var actual = (lock ? jobs.findByIdForUpdate(attempt.tenantId(), attempt.appId(), attempt.jobId())
                : jobs.findById(attempt.tenantId(), attempt.appId(), attempt.jobId())).orElseThrow(StorageExecutionAuthority::denied);
        if (!attempt.matches(actual) || actual.requestedBy().actorType() != PrincipalType.SYS_USER
                || actual.timeoutAt() == null || !actual.timeoutAt().isAfter(clock.instant())
                || !acceptances.matches(actual)) throw denied();
        return actual;
    }

    Instant requireCurrentArtifact(DataExchangeExportStorageProof proof, FileStorageOperation operation, AsyncJob job, boolean lock) {
        var attempt = proof.attempt();
        var payload = attempt.payload();
        var template = templates.findVersion(attempt.appId(), attempt.tenantId(), payload.templateVersionId())
                .filter(version -> (version.status() == ExchangeVersionStatus.PUBLISHED || version.status() == ExchangeVersionStatus.ARCHIVED)
                        && payload.templateDigest().equals(version.contentDigest()) && payload.queryVersionId().equals(version.queryVersionId()))
                .orElseThrow(StorageExecutionAuthority::denied);
        templates.findForManagement(attempt.appId(), attempt.tenantId(), template.templateId())
                .or(() -> templates.findAppShared(attempt.appId(), template.templateId()))
                .filter(owner -> owner.direction() == ExchangeDirection.EXPORT)
                .orElseThrow(StorageExecutionAuthority::denied);

        switch (proof) {
            case DataExchangeExportStorageProof.Result result -> requireResult(result, operation, template);
            case DataExchangeExportStorageProof.Template source -> requireTemplate(source, operation, template);
        }

        var requester = requesters.resolve(job);
        if (!attempt.tenantId().equals(requester.tenantId()) || !attempt.appId().equals(requester.appId())
                || requester.actor().actorType() != PrincipalType.SYS_USER
                || !attempt.requester().actorId().equals(requester.actor().actorId())
                || !requester.hasPermission(ExchangePermissionCodes.JOB_EXPORT)) throw denied();
        var stamp = queries.requireExportFileStamp(requester, payload.queryVersionId(), payload.executionStampDigest());
        if (!payload.queryDigest().equals(stamp.queryVersionDigest())
                || !payload.dataSourceVersionId().equals(stamp.dataSourceVersionId())
                || !payload.dataSourceDigest().equals(stamp.dataSourceVersionDigest())) throw denied();
        if (lock) {
            // Match native JDBC's source/grant then query order without locking JDBC credential rows.
            if (stamp.configRevisionId() != null) {
                revisions.lock(attempt.appId(), attempt.tenantId(), stamp.configRevisionId())
                        .filter(revision -> !revision.revoked() && stamp.dataSourceId().equals(revision.dataSourceId())
                                && stamp.dataSourceVersionId().equals(revision.dataSourceVersionId())
                                && stamp.dataSourceVersionDigest().equals(revision.dataSourceVersionDigest()))
                        .orElseThrow(StorageExecutionAuthority::denied);
            } else {
                queries.lockOrdinaryExportSource(stamp);
            }
            queries.requireLockedExecutionStamp(requester, stamp.queryVersionId(), stamp.configRevisionId(), stamp.digest());
        }
        return job.timeoutAt();
    }

    private static void requireResult(DataExchangeExportStorageProof.Result proof,
            FileStorageOperation operation, ExchangeTemplateVersion template) {
        var id = operation.identity();
        String expectedType = switch (template.processingMode()) {
            case DIRECT_WRITE -> SpreadsheetFormat.valueOf(proof.attempt().payload().outputFormat().toUpperCase(Locale.ROOT)).contentType();
            case TEMPLATE_FILL -> SpreadsheetFormat.XLSX.contentType();
            default -> throw denied();
        };
        if (operation.action() != FileStorageOperation.Action.WRITE || operation.validatedBinding() != null
                || !DataExchangeExportStorageProof.RESULT_PURPOSE.equals(operation.internalPurpose())
                || id.mode() != StorageWriteObligation.Mode.DIRECT || !proof.attempt().appId().equals(id.sourceAppId())
                || !DataExchangeFileReferences.ASYNC_JOB_BIZ_TYPE.equals(id.bizType())
                || !proof.attempt().jobId().toString().equals(id.bizId()) || !ExchangeFileRole.EXPORT_RESULT.name().equals(id.bizRole())
                || !(id.bizType() + ":" + id.bizId() + ":" + id.bizRole()).equals(id.idempotencyKey())
                || !expectedType.equals(proof.contentType()) || !expectedType.equals(id.contentType())
                || proof.sizeBytes() != id.sizeBytes() || !Objects.equals(proof.checksumSha256(), id.checksumSha256())) throw denied();
    }

    private static void requireTemplate(DataExchangeExportStorageProof.Template proof,
            FileStorageOperation operation, ExchangeTemplateVersion template) {
        var binding = operation.validatedBinding();
        if (operation.action() != FileStorageOperation.Action.SIGN_ACCESS || binding == null
                || !DataExchangeExportStorageProof.TEMPLATE_PURPOSE.equals(operation.internalPurpose())
                || template.processingMode() != ExchangeProcessingMode.TEMPLATE_FILL
                || !proof.fileCode().equals(template.templateFileCode()) || !proof.fileCode().equals(operation.identity().fileCode())
                || !proof.bindingId().equals(binding.bindingId()) || !proof.attempt().tenantId().equals(binding.tenantId())
                || !proof.attempt().appId().equals(binding.sourceAppId())
                || !binding.matchesRole(DataExchangeFileReferences.TEMPLATE_VERSION_BIZ_TYPE,
                        template.versionId().toString(), ExchangeFileRole.EXCHANGE_TEMPLATE_SOURCE.name())) throw denied();
    }
}
