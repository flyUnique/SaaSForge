package io.saasforge.dataexchange.application.port;

import tools.jackson.databind.annotation.JsonSerialize;
import tools.jackson.databind.ser.std.ToStringSerializer;
import io.saasforge.dataexchange.domain.common.ExchangeContentDigest;
import io.saasforge.security.SecurityContext;

import java.io.IOException;
import java.io.InputStream;
import java.util.Objects;

/** The app bridge must reauthorize the exact received native file; storage locations never enter this contract. */
public interface ExchangeInstallationWorkbookSource {
    int MAX_BYTES = 16 * 1024 * 1024;
    Descriptor descriptor();
    InputStream open(SecurityContext original, int maxBytes) throws IOException;

    record Descriptor(@JsonSerialize(using = ToStringSerializer.class) Long appId,
                      @JsonSerialize(using = ToStringSerializer.class) Long tenantId, String logicalKey, String fileCode, String filename, String contentType,
                      long sizeBytes, String checksumSha256) {
        public Descriptor {
            if (appId == null || appId <= 0 || tenantId == null || tenantId <= 0) throw new IllegalArgumentException("EXCHANGE_INSTALLATION_FILE_OWNER_INVALID");
            for (String text : new String[]{logicalKey, fileCode, filename, contentType}) {
                Objects.requireNonNull(text);
                if (text.isBlank() || text.length() > 320 || !text.equals(text.trim())) throw new IllegalArgumentException("EXCHANGE_INSTALLATION_FILE_DESCRIPTOR_INVALID");
            }
            if (sizeBytes <= 0 || sizeBytes > MAX_BYTES) throw new IllegalArgumentException("EXCHANGE_INSTALLATION_FILE_SIZE_INVALID");
            ExchangeContentDigest.requireLowercaseSha256(checksumSha256, "checksumSha256");
        }
    }
}
