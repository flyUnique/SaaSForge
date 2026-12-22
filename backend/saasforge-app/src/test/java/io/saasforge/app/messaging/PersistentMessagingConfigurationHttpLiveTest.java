package io.saasforge.app.messaging;

import io.saasforge.app.SaaSForgeApplication;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(classes=SaaSForgeApplication.class,webEnvironment=SpringBootTest.WebEnvironment.RANDOM_PORT,properties={
        "server.address=127.0.0.1","spring.main.keep-alive=false","saasforge.redis.enabled=false",
        "saasforge.messaging.enabled=true","saasforge.messaging.consumer.enabled=false","saasforge.messaging.outbox.enabled=false",
        "saasforge.ai.enabled=false","saasforge.ocr.enabled=false","saasforge.scheduled-task.bootstrap-enabled=false"})
@DirtiesContext(classMode=DirtiesContext.ClassMode.AFTER_CLASS)
@Testcontainers
class PersistentMessagingConfigurationHttpLiveTest {
    @Container static final PostgreSQLContainer DATABASE=new PostgreSQLContainer("postgres:18-alpine");
    private static final String ORIGIN="http://127.0.0.1:15293";
    private static final String PASSWORD="Synthetic-"+UUID.randomUUID();
    private static final String SECRET="Synthetic-Broker-"+UUID.randomUUID();
    private static final String KEY;
    static { byte[] key=new byte[32];new java.security.SecureRandom().nextBytes(key);KEY=Base64.getEncoder().encodeToString(key); }
    private static final JsonMapper JSON=new JsonMapper();
    @LocalServerPort int port;
    @Autowired JdbcTemplate jdbc;
    private final HttpClient http=HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
    private String token;
    @DynamicPropertySource static void properties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url",DATABASE::getJdbcUrl);registry.add("spring.datasource.username",DATABASE::getUsername);registry.add("spring.datasource.password",DATABASE::getPassword);
        registry.add("saasforge.bootstrap.admin.enabled",()->true);registry.add("saasforge.bootstrap.admin.username",()->"admin");registry.add("saasforge.bootstrap.admin.password",()->PASSWORD);
        registry.add("saasforge.bootstrap.admin.execution-id",()->"messaging-http-live");
        registry.add("saasforge.credential.keyring.active-version",()->"v1");registry.add("saasforge.credential.keyring.keys.v1",()->KEY);
    }
    @Test void realAuthenticationManagesOwnedRevisionsAndSubscriptionsWithoutCreatingBrokerClientsAtStartup() throws Exception {
        var health=http.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:"+port+"/actuator/health")).timeout(Duration.ofSeconds(15)).GET().build(),HttpResponse.BodyHandlers.ofString());
        assertThat(health.statusCode()).as("empty persistent MQ configuration must not create a failing default Broker health check").isEqualTo(200);
        request("GET","/api/v1/messaging/connections",null,401);
        jdbc.update("update sys_app_client set allowed_origins=cast(? as jsonb) where client_code='platform-admin-web'",JSON.writeValueAsString(List.of(ORIGIN)));
        token=request("POST","/api/v1/auth/login",Map.of("clientCode","platform-admin-web","account","admin","password",PASSWORD),200).path("accessToken").asText();
        var catalog=request("GET","/api/v1/messaging/bindings/catalog",null,200);
        assertThat(catalog.path("channels").toString()).contains("async-job","domain-event");
        assertThat(catalog.path("consumers").toString()).contains("async-job");
        assertThat(catalog.path("brokers").size()).isEqualTo(3);
        assertThat(catalog.path("brokers").toString()).contains("SCRAM-SHA-256","UNSUPPORTED_PER_CONNECTION");
        assertThat(jdbc.queryForObject("select count(*) from messaging_connection",Long.class)).isZero();
        var settings=new LinkedHashMap<String,Object>(Map.of("brokerType","KAFKA","endpoints",List.of("unused:9092"),"securityProtocol","SASL_SSL","authentication","PLAIN","timeoutSeconds",3));
        var material=request("POST","/api/v1/app-credentials",Map.of("code","broker-fixture","name","Broker fixture",
                "material",Map.of("kind","USERNAME_PASSWORD","username","fixture","password",SECRET)),200);
        String credentialId=material.path("id").asText();
        assertThat(material.toString()).doesNotContain(SECRET);
        var body=new LinkedHashMap<String,Object>(Map.of("code","primary","name","Primary","settings",settings,
                "credentials",Map.of("change","BIND","credentialId",credentialId)));
        var legacy=new LinkedHashMap<>(body);
        legacy.put("credentials",Map.of("change","REPLACE","kind","USERNAME_PASSWORD","principal","fixture","secret",SECRET));
        request("POST","/api/v1/messaging/connections",legacy,400);
        var attempted=new LinkedHashMap<>(body);attempted.put("actorId","999");request("POST","/api/v1/messaging/connections",attempted,400);
        var created=request("POST","/api/v1/messaging/connections",body,200);String id=created.path("id").asText();
        assertThat(created.path("id").isString()).isTrue();assertThat(created.path("owner").path("appId").asText()).isEqualTo("1");
        String actor=created.path("createdBy").asText();assertThat(Long.parseLong(actor)).isPositive();
        var history=request("GET","/api/v1/messaging/connections/"+id+"/revisions",null,200);
        String first=history.path("items").get(0).path("id").asText();assertThat(history.toString()).doesNotContain(SECRET,"ciphertext","nonce");
        assertThat(history.path("items").get(0).path("credentialConfigured").asBoolean()).isTrue();
        Long firstBinding=assertVaultLink(first, credentialId);
        var active=request("POST","/api/v1/messaging/connections/"+id+"/activate",Map.of("versionNo","0","revisionId",first),200);
        body.remove("code");body.put("name","Revised primary");body.put("versionNo",active.path("versionNo").asText());body.put("credentials",Map.of("change","KEEP"));settings.put("timeoutSeconds",4);
        var draft=request("PUT","/api/v1/messaging/connections/"+id,body,200);
        assertThat(draft.path("activeRevisionId").asText()).isEqualTo(first);
        request("PUT","/api/v1/messaging/connections/"+id,body,409);
        history=request("GET","/api/v1/messaging/connections/"+id+"/revisions",null,200);String second=history.path("items").get(0).path("id").asText();
        assertThat(assertVaultLink(second, credentialId)).isNotEqualTo(firstBinding);
        active=request("POST","/api/v1/messaging/connections/"+id+"/activate",Map.of("versionNo",draft.path("versionNo").asText(),"revisionId",second),200);
        var nativeHistory=request("GET","/api/v1/metadata-changes/MESSAGING_CONNECTION/primary/versions?metadataScope=APP",null,200);
        assertThat(nativeHistory.path("items").size()).isEqualTo(2);assertThat(nativeHistory.toString()).doesNotContain(SECRET,"credentialCiphertext");
        var invalidClear=new LinkedHashMap<>(body);invalidClear.put("versionNo",active.path("versionNo").asText());invalidClear.put("credentials",Map.of("change","CLEAR"));
        request("PUT","/api/v1/messaging/connections/"+id,invalidClear,409);
        var global=request("POST","/api/v1/messaging/connections?scope=GLOBAL",Map.of("code","primary","name","Global primary","settings",
                Map.of("brokerType","KAFKA","endpoints",List.of("unused-global:9092"),"securityProtocol","PLAINTEXT","authentication","NONE","timeoutSeconds",3),"credentials",Map.of("change","CLEAR")),200);
        assertThat(global.path("id").asText()).isNotEqualTo(id);assertThat(global.path("owner").path("scope").asText()).isEqualTo("GLOBAL");
        request("GET","/api/v1/messaging/connections/"+global.path("id").asText(),null,404);
        var binding=request("POST","/api/v1/messaging/bindings",Map.of("code","jobs","name","Jobs","channelCode","async-job","connectionScope","APP",
                "connectionRevisionId",second,"destination",Map.of("topic","jobs"),"publishMode","RELIABLE_OUTBOX"),200);
        String bindingId=binding.path("id").asText();String br=request("GET","/api/v1/messaging/bindings/"+bindingId+"/revisions",null,200).path("items").get(0).path("id").asText();
        binding=request("POST","/api/v1/messaging/bindings/"+bindingId+"/activate",Map.of("versionNo","0","revisionId",br),200);
        request("POST","/api/v1/messaging/bindings/"+bindingId+"/default",Map.of("versionNo",binding.path("versionNo").asText()),200);
        var sub=request("POST","/api/v1/messaging/subscriptions",Map.of("code","jobs-worker","name","Jobs worker","workerGroup","workers","bindingScope","APP","bindingRevisionId",br,
                "settings",Map.of("consumerCode","async-job","groupName","jobs","initialPosition","EARLIEST","concurrency",1)),200);
        String subId=sub.path("id").asText();String sr=request("GET","/api/v1/messaging/subscriptions/"+subId+"/revisions",null,200).path("items").get(0).path("id").asText();
        sub=request("POST","/api/v1/messaging/subscriptions/"+subId+"/activate",Map.of("versionNo","0","revisionId",sr),200);
        assertThat(request("GET","/api/v1/messaging/subscriptions/"+subId+"/observations",null,200).path("items").isEmpty()).isTrue();
        sub=request("POST","/api/v1/messaging/subscriptions/"+subId+"/drain",Map.of("versionNo",sub.path("versionNo").asText()),200);
        assertThat(request("GET","/api/v1/messaging/subscriptions/"+subId+"/draining",null,200).asBoolean()).isTrue();
        assertThat(request("GET","/api/v1/messaging/subscriptions/"+subId+"/actions",null,200).path("items").get(0).path("actorId").asText()).isEqualTo(actor);
        var refs=request("GET","/api/v1/messaging/bindings/"+bindingId+"/references",null,200);
        assertThat(refs.path("activeSubscriptions").asText()).isEqualTo("1");assertThat(refs.path("brokerBacklog").asText()).isEqualTo("UNKNOWN");
        sub=request("POST","/api/v1/messaging/subscriptions/"+subId+"/disable",Map.of("versionNo",sub.path("versionNo").asText()),200);
        assertThat(request("GET","/api/v1/messaging/subscriptions/"+subId+"/draining",null,200).asBoolean()).isFalse();
        request("POST","/api/v1/messaging/subscriptions/"+subId+"/archive",Map.of("versionNo",sub.path("versionNo").asText()),200);
        assertThat(request("GET","/api/v1/messaging/subscriptions/"+subId+"/actions",null,200).path("items").size()).isEqualTo(5);
        assertThat(jdbc.queryForObject("select count(*) from metadata_resource_revision where resource_type like 'MESSAGING_%'",Long.class)).isZero();
    }
    private Long assertVaultLink(String revisionId, String credentialId) {
        Long revision=Long.valueOf(revisionId);
        assertThat(jdbc.queryForObject("select credential_ciphertext from messaging_connection_revision where id=?",String.class,revision)).isNull();
        return jdbc.queryForObject("""
                select b.id from messaging_broker_credential_revision r join credential_binding b on b.id=r.binding_id
                where r.connection_revision_id=? and r.scope='APP' and r.app_id=1 and b.credential_id=?
                    and b.consumer_type='MESSAGING_KAFKA' and b.fixed_material_version=1
                """,Long.class,revision,Long.valueOf(credentialId));
    }
    private JsonNode request(String method,String path,Object body,int expected) throws Exception {
        var builder=HttpRequest.newBuilder(URI.create("http://127.0.0.1:"+port+path)).timeout(Duration.ofSeconds(30)).header("Origin",ORIGIN);
        if(token!=null) builder.header("Authorization","Bearer "+token);
        if(body!=null) builder.header("Content-Type","application/json");
        builder.method(method,body==null?HttpRequest.BodyPublishers.noBody():HttpRequest.BodyPublishers.ofString(JSON.writeValueAsString(body)));
        var response=http.send(builder.build(),HttpResponse.BodyHandlers.ofString());var root=JSON.readTree(response.body());
        assertThat(response.statusCode()).as(method+" "+path+" code="+root.path("code").asText()).isEqualTo(expected);
        return root.path("data");
    }
}
