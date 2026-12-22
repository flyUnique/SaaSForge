package io.saasforge.esign.adapter.provider.esignbao;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.ConstructorBinding;

import java.net.IDN;
import java.net.URI;
import java.time.Duration;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Set;

@ConfigurationProperties(prefix = "saasforge.esign.esignbao")
public record EsignbaoProperties(
        URI baseUrl,
        String appId,
        String appSecret,
        String callbackSecret,
        Duration requestTimeout,
        Duration signUrlTtl,
        URI notifyUrl,
        Set<String> allowedDownloadHosts,
        Set<String> allowedUploadHosts,
        long maxDownloadBytes,
        Duration tlsHandshakeTimeout,
        Boolean smsNoticeEnabled
) {

    public static final long DEFAULT_MAX_DOWNLOAD_BYTES = 25L * 1024L * 1024L;

    @ConstructorBinding
    public EsignbaoProperties {
        requestTimeout = requestTimeout == null ? Duration.ofSeconds(10) : requestTimeout;
        if (requestTimeout.isZero() || requestTimeout.isNegative()) {
            throw new IllegalArgumentException("requestTimeout must be positive");
        }
        tlsHandshakeTimeout = tlsHandshakeTimeout == null ? requestTimeout : tlsHandshakeTimeout;
        if (tlsHandshakeTimeout.isZero() || tlsHandshakeTimeout.isNegative()) {
            throw new IllegalArgumentException("tlsHandshakeTimeout must be positive");
        }
        signUrlTtl = signUrlTtl == null ? Duration.ofMinutes(30) : signUrlTtl;
        allowedDownloadHosts = normalizeHosts(allowedDownloadHosts, "allowedDownloadHosts");
        allowedUploadHosts = normalizeHosts(allowedUploadHosts, "allowedUploadHosts");
        if (maxDownloadBytes == 0) {
            maxDownloadBytes = DEFAULT_MAX_DOWNLOAD_BYTES;
        }
        if (maxDownloadBytes < 0 || maxDownloadBytes > Integer.MAX_VALUE) {
            throw new IllegalArgumentException("maxDownloadBytes must be between 1 and " + Integer.MAX_VALUE);
        }
        smsNoticeEnabled = smsNoticeEnabled == null ? Boolean.TRUE : smsNoticeEnabled;
    }

    public EsignbaoProperties(URI baseUrl, String appId, String appSecret, String callbackSecret,
                              Duration requestTimeout, Duration signUrlTtl) {
        this(baseUrl, appId, appSecret, callbackSecret, requestTimeout, signUrlTtl,
                null, Set.of(), Set.of(), 0, null, true);
    }

    public EsignbaoProperties(URI baseUrl, String appId, String appSecret, String callbackSecret,
                              Duration requestTimeout, Duration signUrlTtl, URI notifyUrl) {
        this(baseUrl, appId, appSecret, callbackSecret, requestTimeout, signUrlTtl,
                notifyUrl, Set.of(), Set.of(), 0, null, true);
    }

    public EsignbaoProperties(URI baseUrl, String appId, String appSecret, String callbackSecret,
                              Duration requestTimeout, Duration signUrlTtl, URI notifyUrl,
                              Set<String> allowedDownloadHosts, long maxDownloadBytes) {
        this(baseUrl, appId, appSecret, callbackSecret, requestTimeout, signUrlTtl,
                notifyUrl, allowedDownloadHosts, Set.of(), maxDownloadBytes, null, true);
    }

    public EsignbaoProperties(URI baseUrl, String appId, String appSecret, String callbackSecret,
                              Duration requestTimeout, Duration signUrlTtl, URI notifyUrl,
                              Set<String> allowedDownloadHosts, Set<String> allowedUploadHosts,
                              long maxDownloadBytes, Duration tlsHandshakeTimeout) {
        this(baseUrl, appId, appSecret, callbackSecret, requestTimeout, signUrlTtl,
                notifyUrl, allowedDownloadHosts, allowedUploadHosts, maxDownloadBytes, tlsHandshakeTimeout, true);
    }

    @Override
    public String toString() {
        return "EsignbaoProperties[baseUrl=<redacted>, appId=" + appId + ", appSecret=<redacted>"
                + ", callbackSecret=<redacted>, requestTimeout=" + requestTimeout + ", signUrlTtl=" + signUrlTtl
                + ", notifyUrl=<redacted>, allowedDownloadHosts=" + allowedDownloadHosts
                + ", allowedUploadHosts=" + allowedUploadHosts + ", maxDownloadBytes=" + maxDownloadBytes
                + ", tlsHandshakeTimeout=" + tlsHandshakeTimeout + ", smsNoticeEnabled=" + smsNoticeEnabled + "]";
    }

    private static Set<String> normalizeHosts(Set<String> hosts, String propertyName) {
        if (hosts == null || hosts.isEmpty()) {
            return Set.of();
        }
        Set<String> normalized = new LinkedHashSet<>();
        for (String host : hosts) {
            if (host == null || host.isBlank()) {
                throw new IllegalArgumentException(propertyName + " must not contain blank hosts");
            }
            String ascii = IDN.toASCII(host, IDN.USE_STD3_ASCII_RULES).toLowerCase(Locale.ROOT);
            if (ascii.isBlank() || ascii.endsWith(".")) {
                throw new IllegalArgumentException(propertyName + " contains an invalid host");
            }
            normalized.add(ascii);
        }
        return Set.copyOf(normalized);
    }
}
