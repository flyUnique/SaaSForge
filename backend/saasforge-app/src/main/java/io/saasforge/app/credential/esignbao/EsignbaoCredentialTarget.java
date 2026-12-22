package io.saasforge.app.credential.esignbao;

import io.saasforge.common.crypto.Sha256Digests;
import io.saasforge.common.http.HttpsOrigins;
import io.saasforge.credential.core.model.CredentialAuthenticationScheme;
import io.saasforge.credential.core.model.CredentialBinding;
import io.saasforge.credential.core.model.CredentialConsumerPolicy;
import io.saasforge.credential.core.model.CredentialConsumerRef;
import io.saasforge.credential.core.model.CredentialScope;
import io.saasforge.credential.core.model.CredentialTarget;
import io.saasforge.esign.adapter.provider.esignbao.EsignbaoProperties;

import java.net.URI;
import java.time.Duration;
import java.util.List;
import java.util.Set;

public record EsignbaoCredentialTarget(Long id, long revision, String providerAppId, URI apiOrigin, URI callbackUrl,
        Configuration configuration) {
    public static final String TYPE = "ESIGNBAO_PROVIDER";
    public static final String OUTBOUND = "ESIGNBAO_OUTBOUND_HMAC";
    public static final String CALLBACK = "ESIGNBAO_CALLBACK_HMAC";
    public static final CredentialScope GLOBAL = CredentialScope.global();
    public static final CredentialAuthenticationScheme SCHEME = CredentialAuthenticationScheme.NATIVE_HMAC_SHA256;

    public EsignbaoCredentialTarget {
        if (id == null || id <= 0 || revision <= 0 || providerAppId == null
                || !providerAppId.matches("[A-Za-z0-9_-]{1,128}") || configuration == null) {
            throw new IllegalArgumentException("ESIGNBAO_REGISTRATION_INVALID");
        }
        apiOrigin = URI.create(HttpsOrigins.requireOrigin(apiOrigin));
        HttpsOrigins.canonical(callbackUrl);
        if (!"/api/v1/esign/providers/esignbao/callback".equals(callbackUrl.getRawPath())
                || callbackUrl.toASCIIString().length() > 1024) {
            throw new IllegalArgumentException("ESIGNBAO_REGISTRATION_INVALID");
        }
    }

    public CredentialConsumerRef consumer() {
        return new CredentialConsumerRef(TYPE, id);
    }

    public CredentialConsumerPolicy policy(String purpose) {
        URI uri = switch (purpose) {
            case OUTBOUND -> apiOrigin;
            case CALLBACK -> callbackUrl;
            default -> throw new IllegalArgumentException("ESIGNBAO_PURPOSE_INVALID");
        };
        return new CredentialConsumerPolicy(CredentialTarget.https(uri), revision, Sha256Digests.framed(
                TYPE, purpose, providerAppId, apiOrigin.toASCIIString(), callbackUrl.toASCIIString(), configuration.identity()));
    }

    public boolean owns(CredentialBinding binding, String purpose) {
        return GLOBAL.equals(binding.scope()) && GLOBAL.equals(binding.consumerScope()) && consumer().equals(binding.consumer())
                && purpose.equals(binding.purpose()) && SCHEME == binding.scheme() && binding.fixedMaterialVersion() != null
                && policy(purpose).equals(binding.consumerPolicy()) && binding.status() == CredentialBinding.Status.ACTIVE;
    }

    EsignbaoProperties properties() {
        return new EsignbaoProperties(apiOrigin, providerAppId, null, null, Duration.ofMillis(configuration.timeoutMillis()),
                Duration.ofMillis(configuration.urlTtlMillis()), callbackUrl, configuration.downloadHosts(),
                configuration.uploadHosts(), configuration.maxDownloadBytes(), Duration.ofMillis(configuration.tlsMillis()),
                configuration.smsNotice());
    }

    public record Configuration(long timeoutMillis, long urlTtlMillis, long tlsMillis, long maxDownloadBytes,
            Set<String> downloadHosts, Set<String> uploadHosts, boolean smsNotice) {
        public Configuration {
            if (timeoutMillis < 1 || timeoutMillis > 300_000 || urlTtlMillis < 1 || tlsMillis < 1 || tlsMillis > 300_000
                    || maxDownloadBytes < 1 || maxDownloadBytes > Integer.MAX_VALUE) {
                throw new IllegalArgumentException("ESIGNBAO_REGISTRATION_INVALID");
            }
            downloadHosts = Set.copyOf(downloadHosts);
            uploadHosts = Set.copyOf(uploadHosts);
        }

        String identity() {
            return Sha256Digests.framed(Long.toString(timeoutMillis), Long.toString(urlTtlMillis), Long.toString(tlsMillis),
                    Long.toString(maxDownloadBytes), String.join(",", sorted(downloadHosts)), String.join(",", sorted(uploadHosts)),
                    Boolean.toString(smsNotice));
        }

        private static List<String> sorted(Set<String> values) {
            return values.stream().sorted().toList();
        }
    }
}
