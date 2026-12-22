package io.saasforge.app.metadatarelease.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;

@ConfigurationProperties("saasforge.metadata-release")
public class MetadataReleaseProperties {

    private boolean allowLoopbackHttp;
    private Duration connectTimeout = Duration.ofSeconds(5);
    private Duration requestTimeout = Duration.ofSeconds(30);
    private int maxBundleBytes = 16 * 1024 * 1024;
    private int maxAttachments = 64;
    private long maxAttachmentTotalBytes = 128L * 1024 * 1024;
    private int maxAttachmentFileBytes = 128 * 1024 * 1024;
    private int maxDocumentFileBytes = 16 * 1024 * 1024;
    private int maxDocumentMetadataBytes = 256 * 1024;


    public boolean isAllowLoopbackHttp() {
        return allowLoopbackHttp;
    }

    public void setAllowLoopbackHttp(boolean allowLoopbackHttp) {
        this.allowLoopbackHttp = allowLoopbackHttp;
    }

    public Duration getConnectTimeout() {
        return connectTimeout;
    }

    public void setConnectTimeout(Duration connectTimeout) {
        this.connectTimeout = connectTimeout;
    }

    public Duration getRequestTimeout() {
        return requestTimeout;
    }

    public void setRequestTimeout(Duration requestTimeout) {
        this.requestTimeout = requestTimeout;
    }

    public int getMaxBundleBytes() {
        return maxBundleBytes;
    }

    public void setMaxBundleBytes(int maxBundleBytes) {
        if (maxBundleBytes < 1 || maxBundleBytes > 16 * 1024 * 1024)
            throw new IllegalArgumentException("Release manifest limit may only tighten 16 MiB");
        this.maxBundleBytes = maxBundleBytes;
    }

    public int getMaxAttachments() { return maxAttachments; }
    public void setMaxAttachments(int value) { maxAttachments = value; }
    public long getMaxAttachmentTotalBytes() { return maxAttachmentTotalBytes; }
    public void setMaxAttachmentTotalBytes(long value) { maxAttachmentTotalBytes = value; }
    public int getMaxAttachmentFileBytes() { return maxAttachmentFileBytes; }
    public void setMaxAttachmentFileBytes(int value) { maxAttachmentFileBytes = value; }
    public int getMaxDocumentFileBytes() { return maxDocumentFileBytes; }
    public void setMaxDocumentFileBytes(int value) { maxDocumentFileBytes = value; }
    public int getMaxDocumentMetadataBytes() { return maxDocumentMetadataBytes; }
    public void setMaxDocumentMetadataBytes(int value) { maxDocumentMetadataBytes = value; }

    public io.saasforge.metadatarelease.core.ReleaseAttachmentLimits attachmentLimits() {
        return new io.saasforge.metadatarelease.core.ReleaseAttachmentLimits(maxAttachments,maxAttachmentTotalBytes,
                maxAttachmentFileBytes,maxDocumentFileBytes,maxDocumentMetadataBytes);
    }

}
