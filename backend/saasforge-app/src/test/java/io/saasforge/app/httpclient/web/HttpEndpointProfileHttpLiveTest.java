package io.saasforge.app.httpclient.web;

import io.saasforge.app.SaaSForgeApplication;
import io.saasforge.scheduledtask.core.model.ScheduledTaskDefinition;
import io.saasforge.scheduledtask.core.model.ScheduledTaskDefinitionDescriptor;
import io.saasforge.scheduledtask.core.model.ScheduledTaskSource;
import io.saasforge.scheduledtask.core.model.ScheduledTaskExecutionMode;
import io.saasforge.scheduledtask.core.model.ScheduledTaskScheduleType;
import io.saasforge.scheduledtask.port.ScheduledTaskDefinitionRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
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
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(classes=SaaSForgeApplication.class,webEnvironment=SpringBootTest.WebEnvironment.RANDOM_PORT,properties={
        "server.address=127.0.0.1","spring.main.keep-alive=false","saasforge.redis.enabled=false",
        "saasforge.messaging.enabled=false","saasforge.ai.enabled=false","saasforge.ocr.enabled=false",
        "saasforge.scheduled-task.bootstrap-enabled=false"})
@DirtiesContext(classMode=DirtiesContext.ClassMode.AFTER_CLASS)
@Testcontainers
class HttpEndpointProfileHttpLiveTest {
    @Container static final PostgreSQLContainer DATABASE=new PostgreSQLContainer("postgres:18-alpine");
    private static final String ORIGIN="http://127.0.0.1:15191";
    private static final String PASSWORD="Synthetic-"+UUID.randomUUID();
    private static final JsonMapper JSON=new JsonMapper();
    @LocalServerPort int port;
    @Autowired JdbcTemplate jdbc;
    @Autowired ScheduledTaskDefinitionRepository definitions;
    @Autowired org.springframework.context.ApplicationContext applicationContext;
    @Autowired Clock clock;
    @Autowired io.saasforge.scheduledtask.adapter.http.ScheduledHttpCallbackAsyncJobHandler callbackHandler;
    @MockitoBean io.saasforge.httpclient.core.service.HttpInvocationService invocation;
    private final HttpClient http=HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
    private String token;
    @DynamicPropertySource static void properties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url",DATABASE::getJdbcUrl);
        registry.add("spring.datasource.username",DATABASE::getUsername);
        registry.add("spring.datasource.password",DATABASE::getPassword);
        registry.add("saasforge.bootstrap.admin.enabled",()->true);
        registry.add("saasforge.bootstrap.admin.username",()->"admin");
        registry.add("saasforge.bootstrap.admin.password",()->PASSWORD);
        registry.add("saasforge.bootstrap.admin.execution-id",()->"http-profile-http-live");
        registry.add("saasforge.credential.oauth.public-origin",()->"https://console.example");
        registry.add("saasforge.credential.oauth.query-logging-sanitized",()->true);
        registry.add("saasforge.credential.keyring.active-version",()->"v1");
        registry.add("saasforge.credential.keyring.keys.v1",()->java.util.Base64.getEncoder().encodeToString(new byte[32]));
    }
    @Test void managesProfilesThroughRealAuthenticationHttpAndPersistence() throws Exception {
        jdbc.update("UPDATE sys_app_client SET allowed_origins=cast(? AS jsonb) WHERE client_code='platform-admin-web'",JSON.writeValueAsString(List.of(ORIGIN)));
        token=request("POST","/api/v1/auth/login",Map.of("clientCode","platform-admin-web","account","admin","password",PASSWORD),200).path("accessToken").asText();
        assertThat(token).isNotBlank();
        assertThat(applicationContext.getBean(io.saasforge.httpclient.core.service.HttpCallbackService.class)).isNotNull();
        assertThat(applicationContext.getBean(io.saasforge.httpclient.adapter.asynctask.HttpCallbackAsyncJobHandler.class)).isNotNull();
        assertThat(applicationContext.getBean(io.saasforge.httpclient.port.HttpCallbackExecutionContextResolver.class).getClass().getName()).contains("HttpCallbackConfiguration");
        var payload=new LinkedHashMap<String,Object>();
        payload.put("profileCode","http-live");payload.put("profileName","HTTP 验证端点");payload.put("baseUrl","https://example.com");
        payload.put("allowedPathPatterns",List.of("/callbacks/*"));payload.put("allowedMethods",List.of("POST"));payload.put("allowedHeaderNames",List.of());
        payload.put("allowPrivateNetwork",false);payload.put("authType","NONE");payload.put("timeoutSeconds",20);
        for (String field:List.of("allowedPathPatterns","allowedMethods","allowedHeaderNames","authType")) {
            var missing=new LinkedHashMap<>(payload);missing.remove(field);request("POST","/api/v1/http-endpoint-profiles",missing,400);
        }
        var created=request("POST","/api/v1/http-endpoint-profiles",payload,200);
        assertThat(created.path("id").isString()).isTrue();assertThat(created.path("versionNo").asText()).isEqualTo("0");
        assertThat(created.path("createdBy").asText()).isNotBlank();
        String id=created.path("id").asText();
        payload.put("versionNo","0");
        assertThat(request("PUT","/api/v1/http-endpoint-profiles/"+id,payload,200).path("versionNo").asText()).isEqualTo("0");
        payload.put("profileName","HTTP 验证端点 已更新");
        assertThat(request("PUT","/api/v1/http-endpoint-profiles/"+id,payload,200).path("versionNo").asText()).isEqualTo("1");
        request("PUT","/api/v1/http-endpoint-profiles/"+id,payload,409);
        assertThat(request("POST","/api/v1/http-endpoint-profiles/"+id+"/disable",Map.of("versionNo","1"),200).path("enabled").asBoolean()).isFalse();
        assertThat(request("GET","/api/v1/http-endpoint-profiles?status=ACTIVE&pageNo=1&pageSize=20",null,200).path("items")).isEmpty();
        request("POST","/api/v1/http-endpoint-profiles/"+id+"/activate",Map.of("versionNo","2"),200);
        definitions.insert(ScheduledTaskDefinition.create(880001L,1L,new ScheduledTaskDefinitionDescriptor(
                "http-browser-callback","HTTP 回调验收",ScheduledTaskSource.HTTP_ENDPOINT,"scheduled-http-callback",
                ScheduledTaskExecutionMode.ASYNC_JOB,ScheduledTaskScheduleType.CRON,"0 0 3 * * *",null,"Asia/Shanghai",Map.of(),Map.of(),true),clock.instant()));
        var scheduleBody=new LinkedHashMap<String,Object>();
        scheduleBody.put("definitionId","880001");scheduleBody.put("scheduleCode","http-selection");scheduleBody.put("scheduleName","HTTP selection");
        scheduleBody.put("executionMode","ASYNC_JOB");scheduleBody.put("triggerType","CRON");scheduleBody.put("cronExpression","0 0 3 * * *");scheduleBody.put("timezone","Asia/Shanghai");
        scheduleBody.put("httpEndpointProfileId",id);scheduleBody.put("parameters",Map.of("profileId","999999","path","/callbacks/run","method","POST"));
        var saved=request("POST","/api/v1/scheduled-tasks/schedules",scheduleBody,200);
        String scheduleId=saved.path("id").asText();
        assertThat(saved.path("parameters").path("profileId").asText()).isEqualTo(id);
        var secondPayload=new LinkedHashMap<>(payload);secondPayload.put("profileCode","http-live-second");secondPayload.remove("versionNo");
        String secondId=request("POST","/api/v1/http-endpoint-profiles",secondPayload,200).path("id").asText();
        scheduleBody.put("httpEndpointProfileId",secondId);scheduleBody.put("parameters",Map.of("profileId",id,"path","/callbacks/run","method","POST"));
        request("PUT","/api/v1/scheduled-tasks/schedules/"+scheduleId,scheduleBody,200);
        assertThat(request("GET","/api/v1/scheduled-tasks/schedules?pageSize=20",null,200).path("items").get(0).path("httpEndpointProfileId").asText()).isEqualTo(secondId);
        org.mockito.Mockito.when(invocation.invoke(org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.any())).thenReturn(new io.saasforge.httpclient.core.model.HttpCallResponse(204,Map.of(),new byte[0],1));
        request("POST","/api/v1/scheduled-tasks/schedules/"+scheduleId+"/trigger",null,200);
        var jobs=jdbc.queryForList("SELECT job_id FROM async_job WHERE job_type='scheduled-http-callback' AND biz_id=?",Long.class,scheduleId);
        assertThat(jobs).hasSize(1);
        // Execute the persisted scheduler-created job directly to keep worker timing deterministic.
        var repository=applicationContext.getBean(io.saasforge.asynctask.port.AsyncJobRepository.class);
        var job=repository.findById(1L,1L,jobs.getFirst()).orElseThrow();
        assertThat(callbackHandler.handle(job).outcome()).isEqualTo(io.saasforge.asynctask.core.AsyncJobResultOutcome.SUCCEEDED);
        org.mockito.Mockito.verify(invocation,org.mockito.Mockito.atLeastOnce()).invoke(org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.argThat(call->call.profileId().toString().equals(secondId)));
        verifiesCredentialConsoleThroughRealHttp();
        verifiesCredentialOpenApiContract();
        verifiesManagedCredentialsThroughRealScopeSessionAndPersistence();
        String ready=System.getProperty("saasforge.http.browser.ready");
        if(ready!=null) {
            Path readyPath=Path.of(ready);Files.createDirectories(readyPath.getParent());
            Files.writeString(readyPath,JSON.writeValueAsString(Map.of("port",port,"origin",ORIGIN,"account","admin","password",PASSWORD)));
            Files.setPosixFilePermissions(readyPath,java.nio.file.attribute.PosixFilePermissions.fromString("rw-------"));
            long deadline=System.nanoTime()+Duration.ofMinutes(20).toNanos();
            while(!Files.exists(Path.of(ready+".done"))&&System.nanoTime()<deadline) Thread.sleep(100);
            assertThat(Files.exists(Path.of(ready+".done"))).as("browser validation completed").isTrue();
            Files.deleteIfExists(readyPath);
        }
    }
    private void verifiesCredentialOpenApiContract() throws Exception {
        var response=http.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:"+port+"/v3/api-docs"))
                .timeout(Duration.ofSeconds(60)).header("Authorization","Bearer "+token).header("Origin",ORIGIN).GET().build(),HttpResponse.BodyHandlers.ofString());
        assertThat(response.statusCode()).isEqualTo(200);
        var schemas=JSON.readTree(response.body()).path("components").path("schemas");
        assertThat(schemas.path("CredentialVersionRequest").path("properties").path("versionNo").path("type").asText()).isEqualTo("string");
        assertThat(schemas.path("CredentialBindingRequest").path("properties").path("credentialId").path("type").asText()).isEqualTo("string");
        assertThat(schemas.path("CredentialBinding").path("properties").path("targetOrigin").path("type").asText()).isEqualTo("string");
    }
    private void verifiesCredentialConsoleThroughRealHttp() throws Exception {
        String secret="synthetic-console-private-material";
        var created=request("POST","/api/v1/credentials",Map.of("code","console-key","name","控制台凭据","material",Map.of("kind","API_KEY","key",secret)),200);
        String id=created.path("id").asText();
        assertThat(created.path("id").isString()).isTrue();assertThat(created.path("versionNo").asText()).isEqualTo("0");
        assertThat(created.toString()).doesNotContain(secret,"ciphertext");
        var page=request("GET","/api/v1/credentials?kind=API_KEY&pageNo=1&pageSize=20",null,200);
        assertThat(page.path("hasNext").isBoolean()).isTrue();assertThat(page.path("totalPages").isString()).isTrue();
        assertThat(page.toString()).doesNotContain(secret);
        request("POST","/api/v1/credentials",Map.of("code","spoof","name","invalid","createdBy","999","material",Map.of("kind","API_KEY","key",secret)),400);
        request("POST","/api/v1/credentials/"+id+"/versions",Map.of("versionNo",0,"material",Map.of("kind","API_KEY","key","replacement")),400);
        var rotated=request("POST","/api/v1/credentials/"+id+"/versions",Map.of("versionNo","0","material",Map.of("kind","API_KEY","key","synthetic-replacement")),200);
        assertThat(rotated.path("currentVersion").asText()).isEqualTo("2");
        request("POST","/api/v1/credentials/"+id+"/disable",Map.of("versionNo","0"),409);
        for(String suffix:List.of("","/versions","/actions","/bindings"))assertThat(request("GET","/api/v1/credentials/"+id+suffix,null,200).toString()).doesNotContain(secret,"synthetic-replacement","ciphertext");
        var client=request("POST","/api/v1/credentials",Map.of("code","console-oauth","name","控制台 OAuth","material",Map.of("kind","OAUTH2_CLIENT","authentication","NONE")),200);
        String clientId=client.path("id").asText();
        var configuration=Map.of("issuer","https://authorization.example","clientId","synthetic-public-client","grantType","AUTHORIZATION_CODE","clientAuthentication","NONE",
            "endpoints",Map.of("authorization","https://authorization.example/authorize","token","https://authorization.example/token"),"allowedScopes",List.of("read"),"allowedAudiences",List.of(),
            "tokenPolicy",Map.of("timeoutSeconds",10,"maximumResponseBytes",65536,"allowPrivateNetwork",false,"certificateBoundAccessTokens",false),
            "authorizationPolicy",Map.of("responseMode","QUERY","supportsIssuerParameter",false,"audienceParameter","NONE","parameters",Map.of()));
        var registration=request("PUT","/api/v1/credentials/"+clientId+"/oauth-registration",Map.of("versionNo","0","registrationVersionNo","0","configuration",configuration),200);
        assertThat(registration.path("callbackUri").asText()).isEqualTo("https://console.example/api/v1/credential-oauth/callback/"+registration.path("id").asText());
        assertThat(registration.path("configuration").path("endpoints").path("redirect").asText()).isEqualTo(registration.path("callbackUri").asText());
        var connection=request("POST","/api/v1/credentials/"+clientId+"/oauth-connections",Map.of("code","primary","scopes",List.of("read"),"audiences",List.of()),200);
        assertThat(connection.path("status").asText()).isEqualTo("PENDING_AUTHORIZATION");assertThat(connection.path("id").isString()).isTrue();
        request("POST","/api/v1/credentials/"+clientId+"/oauth-connections",Map.of("code","excess","scopes",List.of("admin"),"audiences",List.of()),409);
        var oauth=applicationContext.getBean(io.saasforge.credential.port.oauth.OAuthRepository.class);
        Long registrationId=Long.valueOf(registration.path("id").asText());
        assertThat(oauth.registrationById(new io.saasforge.credential.core.model.CredentialScope(1L,1L),registrationId,false)).isPresent();
        assertThat(oauth.registrationById(new io.saasforge.credential.core.model.CredentialScope(2L,1L),registrationId,false)).isEmpty();
        assertThat(oauth.registrationById(new io.saasforge.credential.core.model.CredentialScope(1L,2L),registrationId,false)).isEmpty();
        assertThat(jdbc.queryForObject("""
                select count(*) from sys_permission
                where permission_code like 'credential:%' and metadata_scope='GLOBAL' and app_id is null
                  and api_key_enabled=false and created_by_type='SYSTEM' and created_by_id is null
                  and created_execution_reference='migration:V20261117102501'
                """, Integer.class)).isEqualTo(25);
        assertThat(jdbc.queryForObject("select count(*) from sys_role_permission rp join sys_permission p on p.id=rp.permission_id where p.permission_code like 'credential:%'",Integer.class)).isZero();
        try(var certificate=io.saasforge.testsupport.ControlledHttpsIdentity.create(List.of("synthetic-client.example"))) {
            var store=java.security.KeyStore.getInstance("PKCS12");
            try(var input=Files.newInputStream(certificate.keyStorePath())){store.load(input,io.saasforge.testsupport.ControlledHttpsIdentity.PASSWORD.toCharArray());}
            byte[] signingKey=store.getKey("test",io.saasforge.testsupport.ControlledHttpsIdentity.PASSWORD.toCharArray()).getEncoded();
            try {
                var privateJwt=request("POST","/api/v1/credentials",Map.of("code","console-private-jwt","name","控制台私钥客户端","material",Map.of("kind","OAUTH2_CLIENT","authentication","PRIVATE_KEY_JWT",
                        "privateKey",Map.of("kind","SIGNING_KEY","algorithm","RSA_PKCS8","key",java.util.Base64.getEncoder().encodeToString(signingKey)))),200);
                assertThat(privateJwt.path("kind").asText()).isEqualTo("OAUTH2_CLIENT");
                assertThat(privateJwt.toString()).doesNotContain("privateKey","clientSecret","ciphertext");
            } finally {java.util.Arrays.fill(signingKey,(byte)0);}
            var cert=request("POST","/api/v1/credentials",Map.of("code","console-client-cert","name","控制台证书","material",Map.of("kind","CLIENT_CERTIFICATE","format","PKCS12",
                    "certificate",java.util.Base64.getEncoder().encodeToString(Files.readAllBytes(certificate.keyStorePath())),"password",io.saasforge.testsupport.ControlledHttpsIdentity.PASSWORD)),200);
            var bind=new LinkedHashMap<String,Object>();bind.put("credentialId",cert.path("id").asText());bind.put("consumerType","OAUTH_CLIENT_REGISTRATION");bind.put("consumerId",registration.path("id").asText());
            bind.put("purpose","OAUTH_TOKEN_TLS");bind.put("target","https://attacker.example");bind.put("scheme","TLS_CLIENT_CERTIFICATE");bind.put("scopes",List.of());
            request("POST","/api/v1/credential-bindings",bind,403);
            bind.put("target","https://authorization.example/token");
            var nativeTls=request("POST","/api/v1/credential-bindings",bind,200);
            assertThat(nativeTls.path("targetOrigin").asText()).isEqualTo("https://authorization.example:443");
            assertThat(request("GET","/api/v1/credentials/"+cert.path("id").asText()+"/bindings",null,200)
                    .get(0).path("targetOrigin").asText()).isEqualTo("https://authorization.example:443");
            var tlsConfiguration=new LinkedHashMap<String,Object>(configuration);
            tlsConfiguration.put("tokenPolicy",Map.of("timeoutSeconds",10,"maximumResponseBytes",65536,"allowPrivateNetwork",false,"certificateBoundAccessTokens",true,"tlsBindingId",nativeTls.path("id").asText()));
            request("PUT","/api/v1/credentials/"+clientId+"/oauth-registration",Map.of("versionNo","0","registrationVersionNo","0","configuration",tlsConfiguration),200);
            assertThat(applicationContext.getBean(io.saasforge.credential.core.service.OAuthTlsSupport.class).identity(new io.saasforge.credential.core.model.CredentialScope(1L,1L),Long.valueOf(clientId),true)).isNotBlank();
            assertThat(request("GET","/api/v1/credentials/"+clientId+"/oauth-connections",null,200).get(0).path("status").asText()).isEqualTo("REAUTH_REQUIRED");
        }
    }
    private void verifiesManagedCredentialsThroughRealScopeSessionAndPersistence() throws Exception {
        var claims=applicationContext.getBean(io.saasforge.app.auth.token.AuthTokenService.class).parse(token);
        var user=applicationContext.getBean(io.saasforge.iam.application.IamAuthenticationService.class).createSecurityContext(
                claims.principalId(),claims.tenantId(),applicationContext.getBean(io.saasforge.security.AppContextResolver.class)
                        .requireAppContext(claims.appId())).withSessionId(claims.sessionId());
        var scope=new io.saasforge.credential.core.model.CredentialScope(user.appId(),user.tenantId());
        var vault=applicationContext.getBean(io.saasforge.credential.core.service.CredentialManagementService.class);
        String key="synthetic-http-managed-key";
        var credential=vault.create(user,new io.saasforge.credential.core.service.CreateCredentialCommand(scope,
                "http-managed-key","Managed HTTP key",new io.saasforge.credential.core.model.CredentialMaterial.ApiKey(key),null));
        var invalid=vault.create(user,new io.saasforge.credential.core.service.CreateCredentialCommand(scope,
                "http-wrong-kind","Wrong kind",new io.saasforge.credential.core.model.CredentialMaterial.UsernamePassword("test-user","test-password"),null));
        var body=new LinkedHashMap<String,Object>();
        body.put("profileCode","managed-rollback");body.put("profileName","Managed credential");body.put("baseUrl","https://example.com");
        body.put("allowedPathPatterns",List.of("/*"));body.put("allowedMethods",List.of("POST"));body.put("allowedHeaderNames",List.of());
        body.put("allowPrivateNetwork",false);body.put("authType","API_KEY");body.put("credentialId",invalid.id().toString());
        body.put("authOptions",Map.of("apiKeyHeader","X-Partner-Secret"));body.put("timeoutSeconds",20);
        request("POST","/api/v1/http-endpoint-profiles",body,400);
        assertThat(jdbc.queryForObject("select count(*) from http_endpoint_profile where profile_code='managed-rollback'",Integer.class)).isZero();
        body.put("profileCode", "managed-unbound"); body.put("authType", "NONE"); body.remove("credentialId"); body.remove("authOptions");
        var unboundProfile = request("POST", "/api/v1/http-endpoint-profiles", body, 200);
        var directBinding = Map.of("credentialId", credential.id().toString(), "consumerType", "HTTP_ENDPOINT_PROFILE",
                "consumerId", unboundProfile.path("id").asText(), "purpose", "HTTP_AUTH", "target", "https://example.com",
                "scheme", "API_KEY");
        request("POST", "/api/v1/credential-bindings", directBinding, 403);
        assertThat(jdbc.queryForObject("select count(*) from credential_binding where consumer_type='HTTP_ENDPOINT_PROFILE' and consumer_id=?",
                Integer.class, Long.valueOf(unboundProfile.path("id").asText()))).isZero();
        body.put("authType", "API_KEY"); body.put("authOptions", Map.of("apiKeyHeader", "X-Partner-Secret"));
        body.put("profileCode","managed-auth");body.put("credentialId",credential.id().toString());
        var saved=request("POST","/api/v1/http-endpoint-profiles",body,200);
        String id=saved.path("id").asText();
        String bindingId=saved.path("credentialBindingId").asText();
        assertThat(saved.path("credentialId").asText()).isEqualTo(credential.id().toString());
        assertThat(saved.path("versionNo").asText()).isEqualTo("1");
        assertThat(saved.toString()).doesNotContain(key);
        var profiles=applicationContext.getBean(io.saasforge.httpclient.core.service.HttpEndpointProfileService.class);
        var profile=profiles.get(user.appId(),user.tenantId(),Long.valueOf(id));
        var auth=applicationContext.getBean(io.saasforge.httpclient.port.HttpAuthenticationPort.class);
        var context=new io.saasforge.httpclient.core.model.HttpCallContext(user,"request:http-managed");
        var unsigned=new io.saasforge.httpclient.port.UnsignedHttpRequest(profile.resolveTargetUri("/run"),"POST",Map.of(),new byte[0]);
        try(var prepared=auth.prepare(context,profile,unsigned,clock.instant().plusSeconds(20))) {
            body.put("versionNo","1");body.put("authOptions",Map.of("apiKeyHeader","X-New-Partner-Secret"));
            var updated=request("PUT","/api/v1/http-endpoint-profiles/"+id,body,200);
            assertThat(updated.path("credentialBindingId").asText()).isEqualTo(bindingId);
            assertThat(updated.path("versionNo").asText()).isEqualTo("2");
            org.assertj.core.api.Assertions.assertThatThrownBy(prepared::admitDispatch).hasMessageContaining("CREDENTIAL_CONSUMER_CHANGED");
        }
        var sends=new java.util.concurrent.atomic.AtomicInteger();
        var responseStatus=new java.util.concurrent.atomic.AtomicInteger(401);
        var actual=new io.saasforge.httpclient.core.service.HttpInvocationService(
                applicationContext.getBean(io.saasforge.httpclient.port.HttpEndpointProfileRepository.class),auth,
                (host,timeout)->List.of(java.net.InetAddress.getByAddress(new byte[]{93,(byte)184,(byte)216,34})),transportRequest->{
                    sends.incrementAndGet();
                    assertThat(transportRequest.headers()).containsEntry("X-New-Partner-Secret",key);
                    return new io.saasforge.httpclient.core.model.HttpCallResponse(responseStatus.get(),Map.of(),new byte[0],0);
                },clock);
        assertThat(actual.invoke(context,new io.saasforge.httpclient.core.model.HttpCallRequest(Long.valueOf(id),"/run","POST",Map.of(),new byte[0])).statusCode()).isEqualTo(401);
        assertThat(sends).hasValue(1);
        responseStatus.set(204);
        org.mockito.Mockito.when(invocation.invoke(org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.argThat(
                call->call!=null&&call.profileId().equals(Long.valueOf(id)))))
                .thenAnswer(call->actual.invoke(call.getArgument(0),call.getArgument(1)));
        var schedule=new LinkedHashMap<String,Object>();
        schedule.put("definitionId","880001");schedule.put("scheduleCode","managed-credential-dispatch");schedule.put("scheduleName","Managed dispatch");
        schedule.put("executionMode","ASYNC_JOB");schedule.put("triggerType","CRON");schedule.put("cronExpression","0 0 3 * * *");
        schedule.put("timezone","Asia/Shanghai");schedule.put("httpEndpointProfileId",id);schedule.put("parameters",Map.of("path","/run","method","POST"));
        String scheduleId=request("POST","/api/v1/scheduled-tasks/schedules",schedule,200).path("id").asText();
        request("POST","/api/v1/scheduled-tasks/schedules/"+scheduleId+"/trigger",null,200);
        Long jobId=jdbc.queryForObject("select job_id from async_job where job_type='scheduled-http-callback' and biz_id=?",Long.class,scheduleId);
        var worker=applicationContext.getBean(io.saasforge.asynctask.core.AsyncJobWorker.class);
        org.awaitility.Awaitility.await().atMost(Duration.ofSeconds(10)).untilAsserted(() ->
                assertThat(jdbc.queryForObject("select status from async_job where job_id=?",String.class,jobId)).isEqualTo("SUCCEEDED"));
        assertThat(worker.runById(jobId)).isFalse();
        assertThat(jdbc.queryForObject("select trigger_mode from async_job where job_id=?",String.class,jobId)).isEqualTo("THREAD");
        assertThat(sends).hasValue(2);
        long triggerCount = jdbc.queryForObject("select count(*) from scheduled_task_trigger_record",Long.class);
        var callbackBody = Map.of("path","/run","method","POST","headers",Map.of(),"body","", "idempotencyKey","direct-callback-live-1");
        String directJob = request("POST","/api/v1/http-endpoint-profiles/"+id+"/async-invocations",callbackBody,200).path("jobId").asText();
        assertThat(request("POST","/api/v1/http-endpoint-profiles/"+id+"/async-invocations",callbackBody,200).path("jobId").asText()).isEqualTo(directJob);
        org.awaitility.Awaitility.await().atMost(Duration.ofSeconds(10)).untilAsserted(() ->
                assertThat(jdbc.queryForObject("select status from async_job where job_id=?",String.class,Long.valueOf(directJob))).isEqualTo("SUCCEEDED"));
        assertThat(jdbc.queryForObject("select trigger_mode from async_job where job_id=?",String.class,Long.valueOf(directJob))).isEqualTo("THREAD");
        assertThat(jdbc.queryForObject("select count(*) from scheduled_task_trigger_record",Long.class)).isEqualTo(triggerCount);
        assertThat(sends).hasValue(3);
        assertThat(jdbc.queryForObject("select count(*) from credential_use_log where actor_type='SYSTEM' and actor_id is null "
                + "and execution_reference=? and admission_phase='DISPATCH_ADMITTED'",Integer.class,"async-job:"+jobId)).isEqualTo(1);
        body.put("versionNo","2");body.put("baseUrl","https://changed.partner.example");
        var moved=request("PUT","/api/v1/http-endpoint-profiles/"+id,body,200);
        assertThat(moved.path("credentialBindingId").asText()).isNotEqualTo(bindingId);
        assertThat(jdbc.queryForObject("select status from credential_binding where id=?",String.class,Long.valueOf(bindingId))).isEqualTo("UNBOUND");
        assertThat(jdbc.queryForObject("select count(*) from credential_use_log where admission_phase='DENIED' and binding_id=?",Integer.class,Long.valueOf(bindingId))).isGreaterThan(0);
    }
    private JsonNode request(String method,String path,Object body,int expected) throws Exception {
        var builder=HttpRequest.newBuilder(URI.create("http://127.0.0.1:"+port+path)).timeout(Duration.ofSeconds(30)).header("Origin",ORIGIN);
        if(token!=null)builder.header("Authorization","Bearer "+token);
        if(body!=null)builder.header("Content-Type","application/json");
        builder.method(method,body==null?HttpRequest.BodyPublishers.noBody():HttpRequest.BodyPublishers.ofString(JSON.writeValueAsString(body)));
        var response=http.send(builder.build(),HttpResponse.BodyHandlers.ofString());
        assertThat(response.statusCode()).as(method+" "+path).isEqualTo(expected);
        return JSON.readTree(response.body()).path("data");
    }
}
