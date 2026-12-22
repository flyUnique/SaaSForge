package io.saasforge.credential.adapter.signing;

import io.saasforge.common.crypto.HmacSha256Signatures;
import io.saasforge.credential.core.model.CredentialMaterial;
import org.junit.jupiter.api.Test;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class HttpMessageSignatureTest {
    // RFC9421 Appendix B.1.5/B.2.5 public test key and expected signature.
    private static final String SHARED="uzvJfB4u3N0Jy4T7NZ75MDVcr8zSTInedJtkgcu46YW4XByzNJjxBdtjUkdJPBtbmHhIDi6pcl8jsasjlTMtDQ==";
    private static final Instant NOW=Instant.parse("2026-11-06T00:00:00Z");
    @Test void matchesTheRfc9421HmacVectorIncludingCanonicalComponentSerialization() {
        var request=new SigningHttpMessage(URI.create("https://example.com/foo?param=Value&Pet=dog"),"POST",
                Map.of("Date","Tue, 20 Apr 2021 02:07:55 GMT","Content-Type","application/json"),"{\"hello\": \"world\"}".getBytes(StandardCharsets.UTF_8));
        String parameters="(\"date\" \"@authority\" \"content-type\");created=1618884473;keyid=\"test-shared-secret\"";
        String base=HttpMessageSignature.canonicalBase(request,List.of("date","@authority","content-type"),parameters);
        assertThat(base).isEqualTo("\"date\": Tue, 20 Apr 2021 02:07:55 GMT\n\"@authority\": example.com\n\"content-type\": application/json\n\"@signature-params\": "+parameters);
        assertThat(Base64.getEncoder().encodeToString(HmacSha256Signatures.signBytes(Base64.getDecoder().decode(SHARED),base)))
                .isEqualTo("pxcQw6G3AjtMBQjwo8XzkZf/bws5LelbaMk5rGIGtE8=");
    }
    @Test void canonicalFieldValuesTrimOnlyHttpOptionalWhitespace() {
        var request=new SigningHttpMessage(URI.create("https://example.com/"),"GET",Map.of("X-Text"," \t\u2003value\u2003\t "),new byte[0]);
        assertThat(HttpMessageSignature.canonicalBase(request,List.of("x-text"),"params")).startsWith("\"x-text\": \u2003value\u2003\n");
    }
    @Test void productionSignaturesAlwaysCoverFinalMethodUriAndBodyAndHaveFixedNonceAndExpiry() {
        var signer=new HttpMessageSignature(Clock.fixed(NOW,ZoneOffset.UTC),()->"synthetic-signature-nonce");
        var key=new CredentialMaterial.SigningKey(CredentialMaterial.SigningAlgorithm.HMAC_SHA256,SHARED);
        var request=message("/a%2Fb?q=a%2Bb","POST","body");
        var signed=signer.sign(request,key,"partner-key",List.of("content-type"),NOW.plusSeconds(15));
        assertThat(signed.headers()).containsKey("Content-Digest");
        assertThat(signed.headers().get("Signature-Input")).contains("\"@method\"","\"@target-uri\"","\"content-digest\"","\"content-type\"",
                "created="+NOW.getEpochSecond(),"expires="+NOW.plusSeconds(15).getEpochSecond(),"nonce=\"synthetic-signature-nonce\"");
        assertThat(signed.headers().get("Signature")).isNotEqualTo(signer.sign(message("/a/b?q=a%2Bb","POST","body"),key,"partner-key",List.of("content-type"),NOW.plusSeconds(15)).headers().get("Signature"));
        assertThat(signed.headers().get("Signature")).isNotEqualTo(signer.sign(message("/a%2Fb?q=a%2Bb","POST","changed"),key,"partner-key",List.of("content-type"),NOW.plusSeconds(15)).headers().get("Signature"));
        assertThat(signed.headers().get("Signature")).isNotEqualTo(signer.sign(message("/a%2Fb?q=a%2Bb","PUT","body"),key,"partner-key",List.of("content-type"),NOW.plusSeconds(15)).headers().get("Signature"));
        assertThat(signed.toString()).doesNotContain(SHARED,signed.headers().get("Signature"),"body");
    }
    @Test void rejectsCallerAuthenticationHeadersDuplicateCaseAndExpiredOrWeakSigningMaterial() {
        var signer=new HttpMessageSignature(Clock.fixed(NOW,ZoneOffset.UTC),()->"synthetic-signature-nonce");
        var key=new CredentialMaterial.SigningKey(CredentialMaterial.SigningAlgorithm.HMAC_SHA256,SHARED);
        assertThatThrownBy(()->signer.sign(message("/","POST","body"),key,"key",List.of(),NOW)).hasMessageContaining("SIGNING_");
        assertThatThrownBy(()->signer.sign(message("/","POST","body"),new CredentialMaterial.SigningKey(CredentialMaterial.SigningAlgorithm.HMAC_SHA256,"c2hvcnQ="),"key",List.of(),NOW.plusSeconds(5))).hasMessageContaining("SIGNING_");
        assertThatThrownBy(()->new SigningHttpMessage(URI.create("https://example.com/"),"POST",Map.of("X-Test","a","x-test","b"),new byte[0])).hasMessageContaining("SIGNING_");
        assertThatThrownBy(()->signer.sign(new SigningHttpMessage(URI.create("https://example.com/"),"POST",Map.of("Signature","untrusted"),new byte[0]),key,"key",List.of(),NOW.plusSeconds(5))).hasMessageContaining("SIGNING_");
    }
    @Test void cannotSignABodyThatTheBoundedTransportDoesNotSend() {
        assertThatThrownBy(()->message("/","GET","body")).hasMessageContaining("SIGNING_MESSAGE_INVALID");
    }
    private SigningHttpMessage message(String path,String method,String body) { return new SigningHttpMessage(URI.create("https://example.com"+path),method,Map.of("Content-Type","text/plain"),body.getBytes(StandardCharsets.UTF_8)); }
}
