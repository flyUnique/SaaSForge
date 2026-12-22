package io.saasforge.iam.adapter.directory.dingtalk;

import io.saasforge.iam.core.directory.DirectorySourceKey;
import io.saasforge.common.http.UriQueryParameters;

import java.net.URI;
import java.time.Duration;
import java.util.Objects;

public final class DingtalkDirectoryConnection {
    private final DirectorySourceKey key;
    private final URI url;
    private final String privateKeyBase64;
    private final Duration timeout;
    private final int maxResponseBytes;

    public DingtalkDirectoryConnection(DirectorySourceKey key, URI url,
            String privateKeyBase64, Duration timeout, int maxResponseBytes) {
        this.key = Objects.requireNonNull(key, "key");
        this.url = Objects.requireNonNull(url, "url");
        this.privateKeyBase64 = Objects.requireNonNull(privateKeyBase64, "privateKeyBase64");
        this.timeout = Objects.requireNonNull(timeout, "timeout");
        this.maxResponseBytes = maxResponseBytes;
        if (!url.isAbsolute() || url.getHost() == null || url.getUserInfo() != null || url.getFragment() != null
                || !("http".equals(url.getScheme()) || "https".equals(url.getScheme()))
                || url.getPath() == null || !url.getPath().endsWith("/dingTalk/api/v1/open/getDingUser")
                || !url.normalize().equals(url) || privateKeyBase64.isBlank()
                || timeout.isNegative() || timeout.isZero() || timeout.compareTo(Duration.ofSeconds(60)) > 0
                || maxResponseBytes < 1024 || maxResponseBytes > 16 * 1024 * 1024) {
            throw new IllegalArgumentException("Directory connection configuration is incomplete or invalid");
        }
        var parameters = UriQueryParameters.singleValues(url);
        if (parameters.containsKey("pageNo") || parameters.containsKey("pageSize")) {
            throw new IllegalArgumentException("Directory pagination is managed by the service");
        }
    }

    public DirectorySourceKey key() { return key; }
    public URI url() { return url; }
    public String privateKeyBase64() { return privateKeyBase64; }
    public Duration timeout() { return timeout; }
    public int maxResponseBytes() { return maxResponseBytes; }
}
