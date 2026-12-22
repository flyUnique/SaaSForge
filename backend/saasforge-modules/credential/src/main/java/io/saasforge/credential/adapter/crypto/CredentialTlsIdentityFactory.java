package io.saasforge.credential.adapter.crypto;

import io.saasforge.common.crypto.Sha256Digests;
import io.saasforge.credential.core.model.CredentialMaterial;
import io.saasforge.credential.core.model.CredentialValues;
import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import javax.net.ssl.TrustManagerFactory;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import java.security.PrivateKey;
import java.security.Signature;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.Collections;
import java.util.Date;
import java.util.List;

/** Independent client identity. Client certificate chains never become trusted server authorities. */
public final class CredentialTlsIdentityFactory implements io.saasforge.credential.port.CredentialTlsIdentityPort {
    public record Identity(SSLContext sslContext, String fingerprint, Instant expiresAt) implements io.saasforge.credential.port.CredentialTlsIdentityPort.Identity {
        @Override public String toString() { return "CredentialTlsIdentity[REDACTED]"; }
    }
    private record Parsed(PrivateKey key, List<X509Certificate> chain) { }
    private final Clock clock;
    private final KeyStore trustedServers;
    public CredentialTlsIdentityFactory(Clock clock) { this(clock, null); }
    /** An explicitly trusted deployment/test authority; no public credential request can supply it. */
    public CredentialTlsIdentityFactory(Clock clock, KeyStore trustedServers) {
        this.clock = java.util.Objects.requireNonNull(clock); this.trustedServers = trustedServers;
    }
    public Identity create(CredentialMaterial.ClientCertificate material) {
        byte[] encoded = null; char[] password = material.password() == null ? new char[0] : material.password().toCharArray();
        try {
            Parsed parsed;
            if (material.format() == CredentialMaterial.CertificateFormat.PKCS12) {
                encoded = Base64.getDecoder().decode(material.certificate());
                if (encoded.length == 0 || encoded.length > CredentialValues.MAX_MATERIAL_BYTES) throw invalid();
                var container = KeyStore.getInstance("PKCS12"); container.load(new ByteArrayInputStream(encoded), password);
                var aliases = Collections.list(container.aliases()).stream().filter(alias -> {
                    try { return container.isKeyEntry(alias); } catch (Exception rejected) { throw invalid(); }
                }).toList();
                if (aliases.size() != 1) throw invalid();
                String alias = aliases.getFirst();
                if (!(container.getKey(alias, password) instanceof PrivateKey key)) throw invalid();
                var certificates = container.getCertificateChain(alias);
                if (certificates == null) throw invalid();
                var chain = new ArrayList<X509Certificate>();
                for (var certificate : certificates) { if (!(certificate instanceof X509Certificate x509)) throw invalid(); chain.add(x509); }
                parsed = new Parsed(key, List.copyOf(chain));
            } else {
                if (material.password() != null) throw invalid();
                String pem = material.certificate().strip();
                if (!pem.matches("(?s)(-----BEGIN CERTIFICATE-----[A-Za-z0-9+/=\\s]+-----END CERTIFICATE-----\\s*)+")) throw invalid();
                encoded = pem.getBytes(StandardCharsets.US_ASCII);
                var certificates = CertificateFactory.getInstance("X.509").generateCertificates(new ByteArrayInputStream(encoded));
                var chain = certificates.stream().map(certificate -> (X509Certificate) certificate).toList();
                if (chain.isEmpty()) throw invalid();
                parsed = new Parsed(CredentialPrivateKeys.parseTls(material.privateKey(), chain.getFirst().getPublicKey().getAlgorithm()), chain);
            }
            var chain = parsed.chain();
            if (chain.isEmpty() || chain.size() > 16) throw invalid();
            CredentialPrivateKeys.validateTls(parsed.key());
            for (var certificate : chain) certificate.checkValidity(Date.from(clock.instant()));
            var leaf = chain.getFirst();
            boolean[] usage = leaf.getKeyUsage();
            if (leaf.getBasicConstraints() >= 0 || usage != null && (usage.length == 0 || !usage[0])) throw invalid();
            var extended = leaf.getExtendedKeyUsage();
            if (extended != null && !extended.contains("1.3.6.1.5.5.7.3.2") && !extended.contains("2.5.29.37.0")) throw invalid();
            for (int index = 0; index + 1 < chain.size(); index++) {
                var certificate = chain.get(index); var issuer = chain.get(index + 1);
                if (!certificate.getIssuerX500Principal().equals(issuer.getSubjectX500Principal()) || issuer.getBasicConstraints() < 0) throw invalid();
                certificate.verify(issuer.getPublicKey());
            }
            requireMatchingKey(parsed.key(), leaf);
            // Keep private identity and trust source separate; a new context/pool is owned by each admission.
            var keys = KeyStore.getInstance("PKCS12"); keys.load(null, null);
            char[] internalPassword = new char[0];
            keys.setKeyEntry("identity", parsed.key(), internalPassword, chain.toArray(X509Certificate[]::new));
            var managers = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm()); managers.init(keys, internalPassword);
            var trust = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm()); trust.init(trustedServers);
            var ssl = SSLContext.getInstance("TLS"); ssl.init(managers.getKeyManagers(), trust.getTrustManagers(), null);
            Instant expiry = chain.stream().map(certificate -> certificate.getNotAfter().toInstant()).min(Instant::compareTo).orElseThrow();
            return new Identity(ssl, Sha256Digests.bytes(leaf.getEncoded()), expiry);
        } catch (Exception rejected) { throw invalid(); }
        finally { if (encoded != null) Arrays.fill(encoded, (byte) 0); Arrays.fill(password, '\0'); }
    }
    private static void requireMatchingKey(PrivateKey key, X509Certificate certificate) throws Exception {
        String algorithm = switch (key.getAlgorithm()) {
            case "RSA" -> "SHA256withRSA";
            case "EC" -> "SHA256withECDSA";
            case "EdDSA", "Ed25519", "Ed448" -> key.getAlgorithm();
            default -> throw invalid();
        };
        byte[] challenge = new byte[32]; new java.security.SecureRandom().nextBytes(challenge);
        var signer = Signature.getInstance(algorithm); signer.initSign(key); signer.update(challenge); byte[] signature = signer.sign();
        try {
            var verifier = Signature.getInstance(algorithm); verifier.initVerify(certificate.getPublicKey()); verifier.update(challenge);
            if (!verifier.verify(signature)) throw invalid();
        } finally { Arrays.fill(signature, (byte) 0); Arrays.fill(challenge, (byte) 0); }
    }
    private static IllegalArgumentException invalid() { return new IllegalArgumentException("CREDENTIAL_CERTIFICATE_INVALID"); }
}
