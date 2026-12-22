package io.saasforge.credential.adapter.signing;

import io.saasforge.credential.core.model.CredentialMaterial;
import software.amazon.awssdk.http.ContentStreamProvider;
import software.amazon.awssdk.http.SdkHttpMethod;
import software.amazon.awssdk.http.SdkHttpRequest;
import software.amazon.awssdk.http.auth.aws.signer.AwsV4HttpSigner;
import software.amazon.awssdk.identity.spi.AwsCredentialsIdentity;
import software.amazon.awssdk.identity.spi.AwsSessionCredentialsIdentity;
import java.time.Clock;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** AWS's standalone SDK signer; no credential provider chain, HTTP client, STS, presign or streaming path. */
public final class AwsSigV4 {
    private static final Set<String> RESERVED = Set.of("authorization", "host", "x-amz-date", "x-amz-security-token", "x-amz-content-sha256");
    private final Clock clock;
    public AwsSigV4(Clock clock) { this.clock = java.util.Objects.requireNonNull(clock); }
    public SignedHttpHeaders sign(SigningHttpMessage message, CredentialMaterial.AwsAccessKey material, String region, String service, Instant deadline) {
        try {
            if (!clock.instant().isBefore(deadline) || material.expiresAt() != null && !clock.instant().isBefore(material.expiresAt())
                    || region == null || !region.matches("[a-z0-9-]{1,64}") || service == null || !service.matches("[a-z0-9-]{1,64}")
                    || message.headers().keySet().stream().map(name -> name.toLowerCase(Locale.ROOT)).anyMatch(RESERVED::contains)) throw invalid();
            var request = SdkHttpRequest.builder().uri(message.uri()).method(SdkHttpMethod.fromValue(message.method()));
            message.headers().forEach(request::putHeader);
            AwsCredentialsIdentity identity = material.sessionToken() == null ? AwsCredentialsIdentity.create(material.accessKeyId(), material.secretAccessKey())
                    : AwsSessionCredentialsIdentity.create(material.accessKeyId(), material.secretAccessKey(), material.sessionToken());
            var result = AwsV4HttpSigner.create().sign(builder -> builder.identity(identity).request(request.build())
                    .payload(ContentStreamProvider.fromByteArray(message.body())).putProperty(AwsV4HttpSigner.SERVICE_SIGNING_NAME, service)
                    .putProperty(AwsV4HttpSigner.REGION_NAME, region).putProperty(AwsV4HttpSigner.SIGNING_CLOCK, clock)
                    .putProperty(AwsV4HttpSigner.CHUNK_ENCODING_ENABLED, false).putProperty(AwsV4HttpSigner.PAYLOAD_SIGNING_ENABLED, true)
                    .putProperty(AwsV4HttpSigner.DOUBLE_URL_ENCODE, !service.equals("s3")).putProperty(AwsV4HttpSigner.NORMALIZE_PATH, !service.equals("s3")));
            if (!sameSignedTarget(message.uri(), result.request().getUri()) || !clock.instant().isBefore(deadline)) throw invalid();
            var generated = new LinkedHashMap<String,String>();
            for (var entry : result.request().headers().entrySet()) {
                var original = message.headers().entrySet().stream().filter(header -> header.getKey().equalsIgnoreCase(entry.getKey())).findFirst();
                if (entry.getValue().size() != 1) throw invalid();
                if (original.isPresent()) { if (!entry.getValue().getFirst().equals(original.get().getValue())) throw invalid(); }
                else generated.put(canonicalHeader(entry.getKey()), entry.getValue().getFirst());
            }
            return new SignedHttpHeaders(generated);
        } catch (RuntimeException rejected) { throw invalid(); }
    }
    private static boolean sameSignedTarget(java.net.URI original, java.net.URI reconstructed) {
        if (original.equals(reconstructed)) return true;
        // SigV4 sorts query pairs for signing. The original wire URI is retained; any encoding/path/value rewrite is rejected.
        return original.getScheme().equalsIgnoreCase(reconstructed.getScheme())
                && original.getRawAuthority().equalsIgnoreCase(reconstructed.getRawAuthority())
                && java.util.Objects.equals(original.getRawPath(), reconstructed.getRawPath())
                && java.util.Objects.equals(original.getRawFragment(), reconstructed.getRawFragment())
                && original.getRawQuery() != null && reconstructed.getRawQuery() != null
                && java.util.Arrays.stream(original.getRawQuery().split("&", -1)).sorted().toList()
                    .equals(java.util.Arrays.stream(reconstructed.getRawQuery().split("&", -1)).sorted().toList());
    }
    private static String canonicalHeader(String name) {
        return switch (name.toLowerCase(Locale.ROOT)) {
            case "authorization" -> "Authorization";
            case "x-amz-date" -> "X-Amz-Date";
            case "x-amz-security-token" -> "X-Amz-Security-Token";
            case "x-amz-content-sha256" -> "X-Amz-Content-Sha256";
            case "host" -> "Host";
            default -> name;
        };
    }
    private static IllegalArgumentException invalid() { return new IllegalArgumentException("SIGNING_AWS_INVALID"); }
}
