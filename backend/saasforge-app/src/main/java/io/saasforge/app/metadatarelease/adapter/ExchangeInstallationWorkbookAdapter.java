package io.saasforge.app.metadatarelease.adapter;

import io.saasforge.dataexchange.application.port.ExchangeInstallationWorkbookSource;
import io.saasforge.metadatarelease.core.ReleaseAttachmentService;
import io.saasforge.metadatarelease.core.model.InstallationMaterial;
import io.saasforge.metadatarelease.core.model.ReleaseAccess;
import io.saasforge.security.SecurityContext;

import java.io.InputStream;
import java.util.Objects;

/** Bridges frozen installation files to owned workbook preparation without leaking storage locations. */
public final class ExchangeInstallationWorkbookAdapter {
    private final ReleaseAttachmentService attachments;

    public ExchangeInstallationWorkbookAdapter(ReleaseAttachmentService attachments) {
        this.attachments = Objects.requireNonNull(attachments);
    }

    public ExchangeInstallationWorkbookSource source(ReleaseAccess access, InstallationMaterial material, String logicalKey) {
        if (!material.appId().equals(access.appId()) || !material.operationTenantId().equals(access.operationTenantId())
                || !material.requestedBy().equals(access.actor())
                || !"EXCHANGE_TEMPLATE".equals(material.artifact().ref().key().resourceType()))
            throw new IllegalArgumentException("EXCHANGE_INSTALLATION_FILE_MATERIAL_DENIED");
        var file = Objects.requireNonNull(material.files().get(logicalKey), "EXCHANGE_INSTALLATION_FILE_REQUIRED");
        var portable = file.descriptor();
        var descriptor = new ExchangeInstallationWorkbookSource.Descriptor(file.sourceAppId(), file.tenantId(), logicalKey,
                file.fileCode(), portable.filename(), portable.contentType(), portable.sizeBytes(), portable.checksumSha256());
        return new ExchangeInstallationWorkbookSource() {
            @Override
            public Descriptor descriptor() { return descriptor; }

            @Override
            public InputStream open(SecurityContext original, int maxBytes) {
                if (!access.securityContext().equals(original))
                    throw new IllegalArgumentException("EXCHANGE_INSTALLATION_FILE_CONTEXT_CHANGED");
                return attachments.openMaterialized(access, material.installationId(), material.artifact().ref().portableDigest(),
                        material.owner(), file, maxBytes);
            }
        };
    }
}
