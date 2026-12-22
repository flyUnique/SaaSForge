package io.saasforge.app.credential.storage;

import io.saasforge.document.application.DocumentTemplateContentCodec;
import io.saasforge.document.application.DocumentTemplateFiles;
import io.saasforge.document.domain.DocumentTemplateFileLimits;
import io.saasforge.document.domain.DocumentTemplateSourceType;
import io.saasforge.document.domain.DocumentTemplateStatus;
import io.saasforge.document.domain.DocumentTemplateView;
import io.saasforge.document.port.PublishedDocumentVariableSource;
import io.saasforge.file.application.FileStorageOperation;
import io.saasforge.file.domain.FileAsset;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.JdbcTemplate;

import static io.saasforge.app.credential.storage.StorageExecutionAuthority.denied;

/** Revalidates the owning Contract catalog route and the exact published Document source. */
final class ContractDocumentOptionsStorageAuthority {
    private final JdbcTemplate jdbc;
    private final ObjectProvider<DocumentTemplateContentCodec> codecs;

    ContractDocumentOptionsStorageAuthority(JdbcTemplate jdbc, ObjectProvider<DocumentTemplateContentCodec> codecs) {
        this.jdbc = jdbc;
        this.codecs = codecs;
    }

    void requirePublishedSource(PublishedDocumentVariableSource proof, FileStorageOperation operation, boolean lock) {
        requireViewer(proof, proof.viewer());
        var template = proof.template();
        var source = template.source();
        var binding = operation.validatedBinding();
        if (template.status() != DocumentTemplateStatus.ACTIVE || source.type() != DocumentTemplateSourceType.FILE_ASSET
                || operation.action() != FileStorageOperation.Action.READ
                || !PublishedDocumentVariableSource.PURPOSE.equals(operation.internalPurpose())
                || !source.fileTenantId().equals(operation.execution().tenantId())
                || !source.fileTenantId().equals(operation.ownerTenantId())
                || !template.appId().equals(operation.originalSourceAppId())
                || !template.appId().equals(operation.execution().sourceAppId())
                || binding == null || !source.fileTenantId().equals(binding.tenantId())
                || !template.appId().equals(binding.sourceAppId()) || binding.unboundAt() != null
                || !binding.matchesRole(DocumentTemplateFiles.BIZ_TYPE, template.id().toString(), DocumentTemplateFiles.BIZ_ROLE_SOURCE_FILE)
                || !source.fileCode().equals(operation.legacyRead() == null
                        ? operation.identity().fileCode() : operation.legacyRead().asset().fileCode())) throw denied();

        // The publishing/replace path locks the Document head before entering File.
        var revision = jdbc.query("""
                select r.snapshot_json,r.digest from document_template t join document_template_revision r
                    on r.app_id=t.app_id and r.template_id=t.id and r.id=t.published_revision_id
                where t.app_id=? and t.id=? and r.id=?
                    and (r.initially_published or exists(select 1 from document_template_publication_action p
                        where p.app_id=r.app_id and p.template_id=r.template_id and p.revision_id=r.id))
                """ + (lock ? " for share of t" : ""),
                (row, index) -> new Revision(row.getString(1), row.getString(2)),
                template.appId(), template.id(), proof.revisionId()).stream().findFirst().orElseThrow(StorageExecutionAuthority::denied);
        var codec = codecs.getIfAvailable();
        if (codec == null || !codec.digest(revision.snapshot()).equals(revision.digest())) throw denied();
        try {
            if (!codec.decode(revision.snapshot()).template().equals(template)) throw denied();
        } catch (IllegalArgumentException invalid) {
            throw denied();
        }
    }

    void requireViewer(PublishedDocumentVariableSource proof, SecurityContext viewer) {
        if (viewer.actor().actorType() != PrincipalType.SYS_USER || viewer.authMethod() != AuthenticationMethod.BEARER
                || viewer.sessionId() == null || viewer.sessionId() <= 0 || !proof.template().appId().equals(viewer.appId())
                || !viewer.hasPermission("contract:template:read") || !viewer.hasDataScope("contract:template", DataScopeType.ALL)) {
            throw denied();
        }
    }

    static void requireAsset(DocumentTemplateView template, FileAsset asset) {
        if (!asset.isAvailable() || !template.source().fileTenantId().equals(asset.tenantId())
                || !template.source().fileCode().equals(asset.fileCode()) || !template.contentType().equals(asset.contentType())
                || template.checksumSha256() == null || !template.checksumSha256().equals(asset.checksumSha256())
                || asset.sizeBytes() == null || asset.sizeBytes() < 1 || asset.sizeBytes() > DocumentTemplateFileLimits.MAXIMUM_SOURCE_BYTES) {
            throw denied();
        }
    }

    private record Revision(String snapshot, String digest) { }
}
