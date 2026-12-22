package io.saasforge.app.messaging.web;

import io.saasforge.app.web.AbstractWebMvcSliceTest;
import io.saasforge.metadata.MetadataOwner;
import io.saasforge.messaging.core.MessageBrokerType;
import io.saasforge.messaging.core.config.CredentialUpdate;
import io.saasforge.messaging.core.config.KafkaConnectionSettings;
import io.saasforge.messaging.core.config.KafkaAuthentication;
import io.saasforge.messaging.core.config.KafkaSecurityProtocol;
import io.saasforge.messaging.core.config.MessagingConfigurationStatus;
import io.saasforge.messaging.core.config.MessagingConnection;
import io.saasforge.messaging.core.config.MessagingConnectionRevision;
import io.saasforge.messaging.core.config.MessagingPage;
import io.saasforge.messaging.core.config.service.MessagingBindingService;
import io.saasforge.messaging.core.config.service.MessagingConnectionService;
import io.saasforge.messaging.core.config.service.MessagingSubscriptionService;
import io.saasforge.security.crypto.EncryptedCredential;
import org.junit.jupiter.api.Test;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.containsString;

@WebMvcTest({MessagingConnectionController.class,MessagingBindingController.class,MessagingSubscriptionController.class})
class MessagingConfigurationWebMvcTest extends AbstractWebMvcSliceTest {
    @MockitoBean MessagingConnectionService connections;
    @MockitoBean MessagingBindingService bindings;
    @MockitoBean MessagingSubscriptionService subscriptions;
    @MockitoBean io.saasforge.messaging.core.config.service.MessagingConfigurationInspectionService inspection;
    @MockitoBean io.saasforge.messaging.core.config.service.MessagingConfigurationQueryService queries;
    private static final String CONNECTION="""
            {"code":"primary","name":"Primary","settings":{"brokerType":"KAFKA","endpoints":["broker:9092"],
            "securityProtocol":"PLAINTEXT","authentication":"NONE","timeoutSeconds":3},"credentials":{"change":"CLEAR"}}
            """;
    private MessagingConnection connection(MetadataOwner owner) {
        return new MessagingConnection(301L,owner,"primary","Primary",MessageBrokerType.KAFKA,MessagingConfigurationStatus.DISABLED,
                null,1,0,1001L,Instant.EPOCH,1001L,Instant.EPOCH);
    }
    @Test void clearDefaultUsesTrustedOwnerActorAndStringCasAndRequiresExistingDefaultPermission() throws Exception {
        var cleared = new io.saasforge.messaging.core.config.MessagingBinding(301L, MetadataOwner.app(1L), "jobs", "Jobs", "async-job",
                false, MessagingConfigurationStatus.DISABLED, 302L, 1L, 4L, 1001L, Instant.EPOCH, 1001L, Instant.EPOCH);
        when(bindings.clearDefault(any(), any(), eq(301L), eq(3L))).thenReturn(cleared);
        mockMvc.perform(post("/api/v1/messaging/bindings/301/clear-default?scope=APP").header("Authorization", bearer())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"versionNo\":\"3\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.defaultTarget").value(false))
                .andExpect(jsonPath("$.data.versionNo").value("4"));
        verify(bindings).clearDefault(argThat(c -> c.appId().equals(1L) && c.actor().actorId().equals(1001L)), eq(MetadataOwner.app(1L)), eq(301L), eq(3L));
        org.mockito.Mockito.clearInvocations(bindings);
        for (String body : List.of("{}", "{\"versionNo\":3}", "{\"versionNo\":\"3\",\"actorId\":\"99\"}")) {
            mockMvc.perform(post("/api/v1/messaging/bindings/301/clear-default").header("Authorization", bearer())
                    .contentType(MediaType.APPLICATION_JSON).content(body)).andExpect(status().isBadRequest());
        }
        when(authorizationPort.authorize(any(), any())).thenReturn(io.saasforge.security.PermissionDecision.denied("AUTH_FORBIDDEN", "denied"));
        mockMvc.perform(post("/api/v1/messaging/bindings/301/clear-default").header("Authorization", bearer())
                .contentType(MediaType.APPLICATION_JSON).content("{\"versionNo\":\"3\"}")).andExpect(status().isForbidden());
        verifyNoInteractions(bindings);
    }
    @Test void createUsesTrustedAppAndActorAndReturnsStringIdentifiers() throws Exception {
        when(connections.create(any(),any(),any(),any(),any(),any())).thenReturn(connection(MetadataOwner.app(1L)));
        mockMvc.perform(post("/api/v1/messaging/connections").header("Authorization",bearer()).contentType(MediaType.APPLICATION_JSON).content(CONNECTION))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.id").value("301")).andExpect(jsonPath("$.data.versionNo").value("0"));
        verify(connections).create(argThat(c -> c.appId().equals(1L)&&c.actor().actorId().equals(1001L)),eq(MetadataOwner.app(1L)),
                eq("primary"),eq("Primary"),any(KafkaConnectionSettings.class),eq(CredentialUpdate.clear()));
    }
    @Test void kafkaMaterialSelectionAcceptsOnlyAStringReferenceAndNoInlineValue() throws Exception {
        when(connections.create(any(),any(),any(),any(),any(),any())).thenReturn(connection(MetadataOwner.app(1L)));
        String authenticated = CONNECTION.replace("PLAINTEXT", "SASL_PLAINTEXT").replace("NONE", "PLAIN");
        String selected = authenticated.replace("\"change\":\"CLEAR\"", "\"change\":\"BIND\",\"credentialId\":\"812\"");
        mockMvc.perform(post("/api/v1/messaging/connections").header("Authorization",bearer())
                        .contentType(MediaType.APPLICATION_JSON).content(selected))
                .andExpect(status().isOk());
        verify(connections).create(any(), eq(MetadataOwner.app(1L)), eq("primary"), eq("Primary"),
                any(KafkaConnectionSettings.class), eq(CredentialUpdate.bind(812L)));
        for (String invalid : List.of(selected.replace("\"812\"", "812"),
                selected.replace("\"812\"", "\"812\",\"secret\":\"fixture\""),
                authenticated.replace("\"change\":\"CLEAR\"", "\"change\":\"REPLACE\",\"kind\":\"USERNAME_PASSWORD\",\"principal\":\"fixture\",\"secret\":\"fixture\""),
                authenticated.replace("\"change\":\"CLEAR\"", "\"change\":\"REPLACE\""))) {
            mockMvc.perform(post("/api/v1/messaging/connections").header("Authorization",bearer())
                            .contentType(MediaType.APPLICATION_JSON).content(invalid))
                    .andExpect(status().isBadRequest());
        }
        org.mockito.Mockito.verifyNoMoreInteractions(connections);
    }
    @Test void defaultAndExplicitGlobalOwnersRemainDistinct() throws Exception {
        when(connections.page(any(),any(),any())).thenReturn(new MessagingPage<>(List.of(),0,1,20));
        mockMvc.perform(get("/api/v1/messaging/connections").header("Authorization",bearer())).andExpect(status().isOk());
        mockMvc.perform(get("/api/v1/messaging/connections?scope=GLOBAL").header("Authorization",bearer())).andExpect(status().isOk());
        verify(connections).page(any(),eq(MetadataOwner.app(1L)),any());
        verify(connections).page(any(),eq(MetadataOwner.global()),any());
    }
    @Test void allResourcesRejectClientOwnerActorAndUnknownFields() throws Exception {
        for(String resource:List.of("connections","bindings","subscriptions")) {
            for(String field:List.of("appId","tenantId","actorId","createdBy","updatedBy","unknown")) {
                mockMvc.perform(post("/api/v1/messaging/"+resource).header("Authorization",bearer()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\""+field+"\":\"999\"}")).andExpect(status().isBadRequest());
            }
            mockMvc.perform(get("/api/v1/messaging/"+resource+"?appId=999").header("Authorization",bearer())).andExpect(status().isBadRequest());
            mockMvc.perform(get("/api/v1/messaging/"+resource+"?pageSize=101").header("Authorization",bearer())).andExpect(status().isBadRequest());
            mockMvc.perform(get("/api/v1/messaging/"+resource+"?scope=TENANT").header("Authorization",bearer())).andExpect(status().isBadRequest());
        }
        verifyNoInteractions(connections,bindings,subscriptions);
    }
    @Test void nestedSettingsAndCredentialObjectsRejectUnknownInputs() throws Exception {
        for(String invalid:List.of(CONNECTION.replace("\"timeoutSeconds\":3","\"timeoutSeconds\":3,\"sasl.jaas.config\":\"untrusted\""),
                CONNECTION.replace("\"change\":\"CLEAR\"","\"change\":\"CLEAR\",\"token\":\"untrusted\""))) {
            mockMvc.perform(post("/api/v1/messaging/connections").header("Authorization",bearer()).contentType(MediaType.APPLICATION_JSON).content(invalid))
                    .andExpect(status().isBadRequest());
        }
        verifyNoInteractions(connections);
    }
    @Test void actionCasAndRevisionReferencesRequireStringsForEveryResource() throws Exception {
        for(String resource:List.of("connections","bindings","subscriptions")) {
            for(String body:List.of("{}","{\"versionNo\":0,\"revisionId\":\"302\"}","{\"versionNo\":\"0\",\"revisionId\":302}")) {
                mockMvc.perform(post("/api/v1/messaging/"+resource+"/301/activate").header("Authorization",bearer()).contentType(MediaType.APPLICATION_JSON).content(body))
                        .andExpect(status().isBadRequest());
            }
        }
        verifyNoInteractions(connections,bindings,subscriptions);
    }
    @Test void connectionRevisionHistoryNeverSerializesSecretOrCiphertext() throws Exception {
        var revision=new MessagingConnectionRevision(302L,MetadataOwner.app(1L),301L,1,
                new KafkaConnectionSettings(List.of("broker:9092"),KafkaSecurityProtocol.SASL_SSL,KafkaAuthentication.PLAIN,Duration.ofSeconds(3)),
                new EncryptedCredential("never-expose-ciphertext","never-expose-nonce","v1"),1001L,Instant.EPOCH);
        when(connections.revisions(any(),any(),eq(301L),eq(1),eq(20))).thenReturn(new MessagingPage<>(List.of(revision),1,1,20));
        when(connections.credentialConfigured(revision)).thenReturn(true);
        mockMvc.perform(get("/api/v1/messaging/connections/301/revisions").header("Authorization",bearer()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.items[0].id").value("302"))
                .andExpect(jsonPath("$.data.items[0].credentialConfigured").value(true))
                .andExpect(content().string(not(containsString("never-expose"))));
    }
    @Test void allResourcesRequireAuthenticatedSysUser() throws Exception {
        for(String resource:List.of("connections","bindings","subscriptions")) {
            mockMvc.perform(get("/api/v1/messaging/"+resource)).andExpect(status().isUnauthorized());
            mockMvc.perform(get("/api/v1/messaging/"+resource).header("Authorization",bearer(customerContext()))).andExpect(status().isForbidden());
        }
        verifyNoInteractions(connections,bindings,subscriptions);
    }
    @Test void deniedRbacAndApiKeyCannotReachAnyManagementService() throws Exception {
        when(authorizationPort.authorize(any(),any())).thenReturn(io.saasforge.security.PermissionDecision.denied("AUTH_FORBIDDEN","denied"));
        for (String resource:List.of("connections","bindings","subscriptions")) {
            mockMvc.perform(get("/api/v1/messaging/"+resource).header("Authorization",bearer())).andExpect(status().isForbidden());
        }
        when(authorizationPort.authorize(any(),any())).thenReturn(io.saasforge.security.PermissionDecision.allowed());
        when(apiKeyApplicationService.authenticateApiKey(any())).thenReturn(apiKeyContext());
        for (String resource:List.of("connections","bindings","subscriptions")) {
            mockMvc.perform(get("/api/v1/messaging/"+resource).header("Authorization","ApiKey test-management-key")).andExpect(status().isForbidden());
        }
        verifyNoInteractions(connections,bindings,subscriptions);
    }
    @Test void exactRevisionProbeAndScopedInspectionAreExposedWithoutSecretInputs() throws Exception {
        when(inspection.probe(any(),any(),eq(301L),eq(302L))).thenReturn(new io.saasforge.messaging.core.config.service.MessagingConfigurationInspectionService.ProbeResult(true,null,Instant.EPOCH,2));
        mockMvc.perform(post("/api/v1/messaging/connections/301/test").header("Authorization",bearer()).contentType(MediaType.APPLICATION_JSON).content("{\"revisionId\":\"302\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.connected").value(true));
        mockMvc.perform(post("/api/v1/messaging/connections/301/test").header("Authorization",bearer()).contentType(MediaType.APPLICATION_JSON).content("{\"revisionId\":302}"))
                .andExpect(status().isBadRequest());
        when(queries.actions(any(),any(),any(),any(),eq(1),eq(20))).thenReturn(new MessagingPage<>(List.of(),0,1,20));
        for(String resource:List.of("connections","bindings","subscriptions")) {
            mockMvc.perform(get("/api/v1/messaging/"+resource+"/301/actions").header("Authorization",bearer())).andExpect(status().isOk());
        }
        when(queries.references(any(),any(),any(),eq(301L))).thenReturn(new io.saasforge.messaging.core.config.MessagingReferenceSummary(1,2,3,"UNKNOWN"));
        mockMvc.perform(get("/api/v1/messaging/bindings/301/references").header("Authorization",bearer()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.brokerBacklog").value("UNKNOWN"));
        when(queries.observations(any(),any(),eq(301L),eq(1),eq(20))).thenReturn(new MessagingPage<>(List.of(),0,1,20));
        mockMvc.perform(get("/api/v1/messaging/subscriptions/301/observations").header("Authorization",bearer())).andExpect(status().isOk());
        verify(inspection).probe(any(),eq(MetadataOwner.app(1L)),eq(301L),eq(302L));
    }
    @Test void drainIsAnExplicitVersionedActionAndItsDesiredFlagIsReadFromTheServer() throws Exception {
        var row=new io.saasforge.messaging.core.config.MessagingSubscription(301L,MetadataOwner.app(1L),"worker","Worker","workers",
                MessagingConfigurationStatus.ACTIVE,302L,1,2,1001L,Instant.EPOCH,1001L,Instant.EPOCH);
        when(subscriptions.drain(any(),any(),eq(301L),eq(1L))).thenReturn(row);
        mockMvc.perform(post("/api/v1/messaging/subscriptions/301/drain").header("Authorization",bearer()).contentType(MediaType.APPLICATION_JSON).content("{\"versionNo\":\"1\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.status").value("ACTIVE"));
        when(queries.draining(any(),any(),eq(301L))).thenReturn(true);
        mockMvc.perform(get("/api/v1/messaging/subscriptions/301/draining").header("Authorization",bearer())).andExpect(status().isOk()).andExpect(jsonPath("$.data").value(true));
    }
}
