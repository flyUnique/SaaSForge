package io.saasforge.app.httpclient.web;
import io.saasforge.app.web.AbstractWebMvcSliceTest;
import io.saasforge.httpclient.core.model.HttpAuthType;
import io.saasforge.httpclient.core.model.HttpEndpointProfile;
import io.saasforge.httpclient.core.service.HttpEndpointProfileService;
import io.saasforge.httpclient.core.service.CreateHttpEndpointProfileCommand;
import org.junit.jupiter.api.Test;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.http.MediaType;
import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.verify;
import static org.mockito.ArgumentMatchers.argThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
@WebMvcTest(HttpEndpointProfileController.class)
class HttpEndpointProfileWebMvcTest extends AbstractWebMvcSliceTest {
    @MockitoBean HttpEndpointProfileService profiles;
    @MockitoBean io.saasforge.app.credential.http.HttpProfileCredentialService credentials;
    @org.junit.jupiter.api.BeforeEach void selections() {
        when(credentials.selection(any())).thenReturn(io.saasforge.app.credential.http.HttpCredentialSelection.empty());
    }
    private static final String BODY="{\"profileCode\":\"test\",\"profileName\":\"Test\",\"baseUrl\":\"https://example.com\",\"allowedPathPatterns\":[\"/*\"],\"allowedMethods\":[\"POST\"],\"allowedHeaderNames\":[],\"allowPrivateNetwork\":false,\"authType\":\"NONE\",\"timeoutSeconds\":20}";
    private HttpEndpointProfile profile() { return HttpEndpointProfile.create(301L,1L,1L,"test","Test",URI.create("https://example.com"),List.of("/*"),Set.of("POST"),Set.of(),false,HttpAuthType.NONE,null,Duration.ofSeconds(20),Instant.EPOCH,1001L); }
    @Test void createsWithTrustedScopeMaintainerAndStringIds() throws Exception {
        when(credentials.create(any(),any())).thenReturn(profile());
        mockMvc.perform(post("/api/v1/http-endpoint-profiles").header("Authorization",bearer()).contentType(MediaType.APPLICATION_JSON).content(BODY))
            .andExpect(status().isOk()).andExpect(jsonPath("$.data.id").value("301")).andExpect(jsonPath("$.data.versionNo").value("0"));
        verify(credentials).create(argThat(context->context.appId().equals(1L)&&context.tenantId().equals(1L)
                &&context.actor().actorId().equals(1001L)),argThat(command->command.authType()==HttpAuthType.NONE));
    }
    @Test void rejectsClientScopeAndActorFields() throws Exception {
        for(var field:List.of("appId","tenantId","createdBy","updatedBy","actorId","secretRef","credentialBindingId","tlsBindingId"))
            mockMvc.perform(post("/api/v1/http-endpoint-profiles").header("Authorization",bearer()).contentType(MediaType.APPLICATION_JSON).content(BODY.substring(0,BODY.length()-1)+",\""+field+"\":\"999\"}"))
                .andExpect(status().isBadRequest());
    }
    @Test void credentialIdsMustBeStringsAndNestedOptionsRejectUnknownSecretFields() throws Exception {
        mockMvc.perform(post("/api/v1/http-endpoint-profiles").header("Authorization",bearer()).contentType(MediaType.APPLICATION_JSON)
                .content(BODY.substring(0,BODY.length()-1)+",\"tlsCredentialId\":9007199254740993}"))
                .andExpect(status().isBadRequest());
        mockMvc.perform(post("/api/v1/http-endpoint-profiles").header("Authorization",bearer()).contentType(MediaType.APPLICATION_JSON)
                .content(BODY.substring(0,BODY.length()-1)+",\"authOptions\":{\"token\":\"sentinel\"}}"))
                .andExpect(status().isBadRequest());
    }
    @Test void activateRequiresStringCas() throws Exception {
        mockMvc.perform(post("/api/v1/http-endpoint-profiles/301/activate").header("Authorization",bearer()).contentType(MediaType.APPLICATION_JSON).content("{}"))
            .andExpect(status().isBadRequest());
    }
}
