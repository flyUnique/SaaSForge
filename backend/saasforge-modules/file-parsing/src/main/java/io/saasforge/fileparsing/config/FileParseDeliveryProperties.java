package io.saasforge.fileparsing.config;

import io.saasforge.fileparsing.core.delivery.FileParseDeliverySubscription;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.net.URI;
import java.time.Duration;
import java.util.List;

@ConfigurationProperties("saasforge.file-parsing.delivery")
public class FileParseDeliveryProperties {
    private List<ApprovedLoopbackEndpoint> approvedLoopbackEndpoints = List.of();
    private int maxAttempts = 5;
    private Duration requestTimeout = Duration.ofSeconds(10);
    private int maxBodyBytes = 16384;
    public record ApprovedLoopbackEndpoint(Long appId, Long tenantId, URI endpoint) {
        public ApprovedLoopbackEndpoint {
            if (appId == null || appId <= 0 || tenantId == null || tenantId <= 0) {
                throw new IllegalArgumentException("FILE_PARSE_DELIVERY_LOOPBACK_SCOPE_REQUIRED");
            }
            endpoint = FileParseDeliverySubscription.Definition.canonicalEndpoint(endpoint, true);
        }
    }

    public List<ApprovedLoopbackEndpoint> getApprovedLoopbackEndpoints() {
        return approvedLoopbackEndpoints;
    }

    public void setApprovedLoopbackEndpoints(List<ApprovedLoopbackEndpoint> endpoints) {
        approvedLoopbackEndpoints = List.copyOf(endpoints);
    }

    public int getMaxAttempts() { return maxAttempts; }
    public void setMaxAttempts(int value) {
        if (value < 1 || value > 20) { throw new IllegalArgumentException("delivery maxAttempts out of bounds"); }
        maxAttempts = value;
    }
    public Duration getRequestTimeout() { return requestTimeout; }
    public void setRequestTimeout(Duration value) {
        if (value == null || value.isNegative() || value.isZero() || value.compareTo(Duration.ofSeconds(60)) > 0) {
            throw new IllegalArgumentException("delivery timeout out of bounds");
        }
        requestTimeout = value;
    }
    public int getMaxBodyBytes() { return maxBodyBytes; }
    public void setMaxBodyBytes(int value) {
        if (value < 512 || value > 65536) { throw new IllegalArgumentException("delivery body limit out of bounds"); }
        maxBodyBytes = value;
    }
}
