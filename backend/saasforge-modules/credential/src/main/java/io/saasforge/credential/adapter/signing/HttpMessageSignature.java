package io.saasforge.credential.adapter.signing;

import io.saasforge.common.crypto.HmacSha256Signatures;
import io.saasforge.common.crypto.Sha256Digests;
import io.saasforge.credential.core.model.CredentialMaterial;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.util.Arrays;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;

/** RFC9421 hmac-sha256 with mandatory request and content coverage, fixed time window and independent nonce. */
public final class HttpMessageSignature {
    private static final Set<String> RESERVED = Set.of("signature", "signature-input", "content-digest");
    private final Clock clock;
    private final Supplier<String> nonces;
    public HttpMessageSignature(Clock clock, Supplier<String> nonces) { this.clock = java.util.Objects.requireNonNull(clock); this.nonces = java.util.Objects.requireNonNull(nonces); }

    public SignedHttpHeaders sign(SigningHttpMessage message, CredentialMaterial.SigningKey material, String keyId, List<String> requested, Instant deadline) {
        byte[] key = null;
        try {
            if (material.algorithm() != CredentialMaterial.SigningAlgorithm.HMAC_SHA256 || keyId == null || !keyId.matches("[A-Za-z0-9._:/-]{1,128}")) throw invalid();
            key = Base64.getDecoder().decode(material.key());
            if (key.length < 32 || key.length > 128 * 1024 || message.headers().keySet().stream().map(name -> name.toLowerCase(Locale.ROOT)).anyMatch(RESERVED::contains)) throw invalid();
            long created = clock.instant().getEpochSecond(); long expires = Math.min(created + 60, deadline.getEpochSecond());
            String nonce = nonces.get();
            if (!clock.instant().isBefore(deadline) || expires <= created || nonce == null || !nonce.matches("[A-Za-z0-9._~-]{16,128}")) throw invalid();
            var components = new LinkedHashSet<>(List.of("@method", "@target-uri", "content-digest"));
            if (requested == null || requested.size() != requested.stream().distinct().count()
                    || !Set.of("@method", "@target-uri", "@authority", "content-digest", "content-type").containsAll(requested)) throw invalid();
            components.addAll(requested);
            var headers = new LinkedHashMap<>(message.headers());
            headers.put("Content-Digest", "sha-256=:" + Base64.getEncoder().encodeToString(Sha256Digests.rawBytes(message.body())) + ":");
            String parameters = components.stream().map(name -> "\"" + name + "\"").collect(java.util.stream.Collectors.joining(" ", "(", ")"))
                    + ";created=" + created + ";expires=" + expires + ";nonce=\"" + nonce + "\";keyid=\"" + keyId + "\";alg=\"hmac-sha256\"";
            String base = canonicalBase(new SigningHttpMessage(message.uri(), message.method(), headers, message.body()), List.copyOf(components), parameters);
            String signature = Base64.getEncoder().encodeToString(HmacSha256Signatures.signBytes(key, base));
            if (!clock.instant().isBefore(deadline)) throw invalid();
            return new SignedHttpHeaders(Map.of("Content-Digest", headers.get("Content-Digest"), "Signature-Input", "sig1=" + parameters, "Signature", "sig1=:" + signature + ":"));
        } catch (RuntimeException rejected) { throw invalid(); }
        finally { if (key != null) Arrays.fill(key, (byte) 0); }
    }

    static String canonicalBase(SigningHttpMessage message, List<String> components, String parameters) {
        var lines = new java.util.ArrayList<String>();
        if (components.size() != components.stream().distinct().count()) throw invalid();
        for (String component : components) {
            String value = switch (component) {
                case "@method" -> message.method();
                case "@target-uri" -> message.uri().toASCIIString();
                case "@authority" -> message.uri().getRawAuthority().toLowerCase(Locale.ROOT);
                default -> {
                    if (!component.matches("[a-z0-9-]+")) throw invalid();
                    yield message.headers().entrySet().stream().filter(entry -> entry.getKey().equalsIgnoreCase(component))
                            .map(Map.Entry::getValue).map(HttpMessageSignature::trimOptionalWhitespace).findFirst().orElseThrow(HttpMessageSignature::invalid);
                }
            };
            lines.add("\"" + component + "\": " + value);
        }
        lines.add("\"@signature-params\": " + parameters);
        String base = String.join("\n", lines);
        if (base.getBytes(StandardCharsets.UTF_8).length > 128 * 1024) throw invalid();
        return base;
    }
    private static String trimOptionalWhitespace(String value) {
        int from = 0; int to = value.length();
        while (from < to && (value.charAt(from) == ' ' || value.charAt(from) == '\t')) from++;
        while (to > from && (value.charAt(to - 1) == ' ' || value.charAt(to - 1) == '\t')) to--;
        return value.substring(from, to);
    }
    private static IllegalArgumentException invalid() { return new IllegalArgumentException("SIGNING_HMAC_INVALID"); }
}
