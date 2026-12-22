package io.saasforge.credential.adapter.signing;

import com.sun.net.httpserver.HttpsConfigurator;
import com.sun.net.httpserver.HttpsServer;
import io.saasforge.common.http.BoundedPinnedHttpTransport;
import io.saasforge.credential.core.model.CredentialMaterial;
import io.saasforge.testsupport.ControlledHttpsIdentity;
import org.junit.jupiter.api.Test;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import static org.assertj.core.api.Assertions.assertThat;

class StandardSigningHttpsTest {
    private static final Instant NOW=Instant.parse("2026-11-06T00:00:00Z");
    private record Wire(String method,String uri,Map<String,String> headers,byte[] body) {
        @Override public String toString(){return "ControlledSigningWire[REDACTED]";}
    }
    @Test void actualPinnedHttpsBytesVerifyWithIndependentJcaRfc9421AndSigV4Calculations() throws Exception {
        try(var identity=ControlledHttpsIdentity.create(List.of("signing.test"));var executor=Executors.newVirtualThreadPerTaskExecutor()) {
            var received=new ArrayBlockingQueue<Wire>(2);
            var server=HttpsServer.create(new InetSocketAddress("127.0.0.1",0),0);
            server.setHttpsConfigurator(new HttpsConfigurator(identity.sslContext()));server.setExecutor(executor);
            server.createContext("/",exchange->{
                var headers=new LinkedHashMap<String,String>();exchange.getRequestHeaders().forEach((name,values)->headers.put(name.toLowerCase(Locale.ROOT),String.join(",",values)));
                received.add(new Wire(exchange.getRequestMethod(),exchange.getRequestURI().toASCIIString(),Map.copyOf(headers),exchange.getRequestBody().readAllBytes()));
                exchange.sendResponseHeaders(200,0);exchange.close();
            });server.start();
            try {
                String authority="signing.test:"+server.getAddress().getPort();
                var transport=new BoundedPinnedHttpTransport(identity.sslContext());
                byte[] body="controlled exact body\n中文".getBytes(StandardCharsets.UTF_8);
                var message=new SigningHttpMessage(URI.create("https://"+authority+"/a%2Fb?q=a%2Bb"),"POST",Map.of("Content-Type","text/plain; charset=UTF-8"),body);
                String shared=Base64.getEncoder().encodeToString(new byte[32]);
                var hmac=new HttpMessageSignature(Clock.fixed(NOW,ZoneOffset.UTC),()->"controlled-wire-nonce");
                var signed=hmac.sign(message,new CredentialMaterial.SigningKey(CredentialMaterial.SigningAlgorithm.HMAC_SHA256,shared),"controlled-key",List.of("content-type"),NOW.plusSeconds(10));
                send(transport,message,signed.headers());var wire=received.poll(5,TimeUnit.SECONDS);
                assertThat(wire).isNotNull();assertThat(wire.uri()).isEqualTo("/a%2Fb?q=a%2Bb");assertThat(wire.body()).isEqualTo(body);
                String digest="sha-256=:"+Base64.getEncoder().encodeToString(MessageDigest.getInstance("SHA-256").digest(wire.body()))+":";
                assertThat(wire.headers().get("content-digest")).isEqualTo(digest);
                String parameters=wire.headers().get("signature-input").substring("sig1=".length());
                String base="\"@method\": "+wire.method()+"\n\"@target-uri\": https://"+wire.headers().get("host")+wire.uri()
                        +"\n\"content-digest\": "+digest+"\n\"content-type\": "+wire.headers().get("content-type")+"\n\"@signature-params\": "+parameters;
                assertThat(wire.headers().get("signature")).isEqualTo("sig1=:"+Base64.getEncoder().encodeToString(mac(new byte[32],base))+":");

                var awsMessage=new SigningHttpMessage(URI.create("https://"+authority+"/callback?b=two&a=one"),"POST",Map.of("Content-Type","application/json"),body);
                var awsMaterial=new CredentialMaterial.AwsAccessKey("AKIDEXAMPLE","controlled-aws-secret",null,null);
                var aws=new AwsSigV4(Clock.fixed(NOW,ZoneOffset.UTC));
                send(transport,awsMessage,aws.sign(awsMessage,awsMaterial,"eu-west-1","execute-api",NOW.plusSeconds(10)).headers());
                var awsWire=received.poll(5,TimeUnit.SECONDS);assertThat(awsWire).isNotNull();
                assertThat(awsWire.uri()).isEqualTo("/callback?b=two&a=one");assertThat(awsWire.body()).isEqualTo(body);
                String authorization=awsWire.headers().get("authorization");
                String names=authorization.substring(authorization.indexOf("SignedHeaders=")+14,authorization.indexOf(", Signature="));
                var canonicalHeaders=new StringBuilder();for(String name:names.split(";"))canonicalHeaders.append(name).append(':').append(awsWire.headers().get(name).trim().replaceAll("[ \\t]+"," ")).append('\n');
                String payloadHash=hex(MessageDigest.getInstance("SHA-256").digest(awsWire.body()));
                assertThat(awsWire.headers().get("x-amz-content-sha256")).isEqualTo(payloadHash);
                String canonical=awsWire.method()+"\n/callback\na=one&b=two\n"+canonicalHeaders+"\n"+names+"\n"+payloadHash;
                String scope="20261106/eu-west-1/execute-api/aws4_request";
                String stringToSign="AWS4-HMAC-SHA256\n"+awsWire.headers().get("x-amz-date")+"\n"+scope+"\n"+hex(MessageDigest.getInstance("SHA-256").digest(canonical.getBytes(StandardCharsets.UTF_8)));
                byte[] key=mac(("AWS4"+awsMaterial.secretAccessKey()).getBytes(StandardCharsets.UTF_8),"20261106");key=mac(key,"eu-west-1");key=mac(key,"execute-api");key=mac(key,"aws4_request");
                assertThat(authorization).endsWith("Signature="+hex(mac(key,stringToSign)));
            } finally {server.stop(0);}
        }
    }
    private static void send(BoundedPinnedHttpTransport transport,SigningHttpMessage message,Map<String,String> generated) throws Exception {
        var headers=new LinkedHashMap<>(message.headers());headers.putAll(generated);
        assertThat(transport.send(message.method(),new BoundedPinnedHttpTransport.Request(message.uri(),List.of(InetAddress.getByName("127.0.0.1")),headers,message.body(),Duration.ofSeconds(5),1024)).status()).isEqualTo(200);
    }
    private static byte[] mac(byte[] key,String value) throws Exception {var mac=Mac.getInstance("HmacSHA256");mac.init(new SecretKeySpec(key,"HmacSHA256"));return mac.doFinal(value.getBytes(StandardCharsets.UTF_8));}
    private static String hex(byte[] value){return HexFormat.of().formatHex(value);}
}
