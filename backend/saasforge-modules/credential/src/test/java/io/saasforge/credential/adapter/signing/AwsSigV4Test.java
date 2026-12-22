package io.saasforge.credential.adapter.signing;

import io.saasforge.credential.core.model.CredentialMaterial;
import org.junit.jupiter.api.Test;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Map;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AwsSigV4Test {
    private static final Instant NOW=Instant.parse("2015-08-30T12:36:00Z");
    // AWS botocore public aws4_testsuite/get-vanilla, with the mandatory modern SDK
    // x-amz-content-sha256 header. Derived independently with Python hashlib/hmac;
    // the original unmodified fixture (without this extra signed header) is 5fa00fa3... .
    @Test void matchesAwsGetVanillaWithTheMandatoryPayloadHashHeader() {
        var signer=new AwsSigV4(Clock.fixed(NOW,ZoneOffset.UTC));
        var material=new CredentialMaterial.AwsAccessKey("AKIDEXAMPLE","wJalrXUtnFEMI/K7MDENG+bPxRfiCYEXAMPLEKEY",null,null);
        var signed=signer.sign(message("/","GET",""),material,"us-east-1","service",NOW.plusSeconds(30));
        assertThat(signed.headers().get("Authorization")).isEqualTo("AWS4-HMAC-SHA256 Credential=AKIDEXAMPLE/20150830/us-east-1/service/aws4_request, SignedHeaders=host;x-amz-content-sha256;x-amz-date, Signature=726c5c4879a6b4ccbbd3b24edbd6b8826d34f87450fbbf4e85546fc7ba9c1642");
        assertThat(signed.headers()).containsEntry("X-Amz-Date","20150830T123600Z");
        assertThat(signed.toString()).doesNotContain(material.secretAccessKey(),signed.headers().get("Authorization"));
    }
    @Test void temporaryTokenAndFinalEncodedPathQueryMethodAndBytesParticipateInTheSignature() {
        var signer=new AwsSigV4(Clock.fixed(NOW,ZoneOffset.UTC));
        var material=new CredentialMaterial.AwsAccessKey("AKIDEXAMPLE","synthetic-secret","synthetic-session-token",NOW.plusSeconds(3600));
        var first=signer.sign(message("/a%2Fb?x=a%2Bb&z=2","POST","body"),material,"us-east-1","execute-api",NOW.plusSeconds(30));
        assertThat(first.headers()).containsEntry("X-Amz-Security-Token","synthetic-session-token");
        for(var change:new SigningHttpMessage[]{message("/a/b?x=a%2Bb&z=2","POST","body"),message("/a%2Fb?x=a%20b&z=2","POST","body"),message("/a%2Fb?x=a%2Bb&z=2","POST","changed"),message("/a%2Fb?x=a%2Bb&z=2","PUT","body")}) {
            assertThat(signer.sign(change,material,"us-east-1","execute-api",NOW.plusSeconds(30)).headers().get("Authorization")).isNotEqualTo(first.headers().get("Authorization"));
        }
        // SDK URI reconstruction treats a literal '+' as form-encoded space. Keep the final target immutable.
        assertThatThrownBy(()->signer.sign(message("/a%2Fb?x=a+b&z=2","POST","body"),material,"us-east-1","execute-api",NOW.plusSeconds(30))).hasMessageContaining("SIGNING_AWS_INVALID");
    }
    @Test void expiredMaterialAndCallerSuppliedAwsAuthenticationAreRejectedBeforeAnyNetwork() {
        var signer=new AwsSigV4(Clock.fixed(NOW,ZoneOffset.UTC));
        assertThatThrownBy(()->signer.sign(message("/","GET",""),new CredentialMaterial.AwsAccessKey("key","secret",null,NOW),"us-east-1","s3",NOW.plusSeconds(30))).hasMessageContaining("SIGNING_");
        assertThatThrownBy(()->signer.sign(new SigningHttpMessage(URI.create("https://example.amazonaws.com/"),"GET",Map.of("X-Amz-Security-Token","untrusted"),new byte[0]),new CredentialMaterial.AwsAccessKey("key","secret",null,null),"us-east-1","s3",NOW.plusSeconds(30))).hasMessageContaining("SIGNING_");
    }
    private SigningHttpMessage message(String path,String method,String body) { return new SigningHttpMessage(URI.create("https://example.amazonaws.com"+path),method,Map.of(),body.getBytes(StandardCharsets.UTF_8)); }
}
