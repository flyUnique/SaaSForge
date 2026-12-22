package io.saasforge.app.im;

import io.saasforge.app.im.web.ImApiService;
import io.saasforge.app.im.web.ImController;
import io.saasforge.app.im.web.ImWebhookController;
import io.saasforge.app.im.web.ImIngressService;
import io.saasforge.app.im.web.ImUiQueries;
import io.saasforge.app.web.AbstractWebMvcSliceTest;
import io.saasforge.security.PermissionDecision;
import io.saasforge.security.SecurityContextHolder;
import org.junit.jupiter.api.Test;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.http.MediaType;
import java.util.List;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers={ImController.class,ImWebhookController.class},properties={
        "saasforge.auth.token-secret=im-web-test-secret-with-enough-length", "saasforge.auth.token-ttl=30m"})
class ImWebMvcTest extends AbstractWebMvcSliceTest {
    @MockitoBean ImApiService api;
    @MockitoBean ImIngressService ingress;
    @Test void businessScopeCatalogUsesStringIdsAndNativeDtoRejectsActorAndRoutingOverrides() throws Exception {
        when(api.nativeChannels(any(),anyLong(),anyInt())).thenReturn(List.of(new ImUiQueries.NativeChannel(9007199254740993L,"Assistant",88L,"main")));
        var bearer=bearer(ImIdentityAdapterTest.context(11L,22L,33L,44L));
        mockMvc.perform(get("/api/v1/im/channels/native").header("Authorization",bearer)).andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].id").value("9007199254740993"));
        mockMvc.perform(post("/api/v1/im/conversations").header("Authorization",bearer).contentType(MediaType.APPLICATION_JSON)
                .content("{\"channelId\":\"99\",\"actorId\":\"33\",\"externalBindingId\":\"44\"}"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("IM_REQUEST_INVALID"));
    }
    @Test void historySupportsExclusiveBackwardCursorAndRejectsAmbiguousDirection() throws Exception {
        var bearer = bearer(ImIdentityAdapterTest.context(11L,22L,33L,44L));
        when(api.recentMessages(any(),anyLong(),anyLong(),anyInt())).thenReturn(List.of());
        mockMvc.perform(get("/api/v1/im/conversations/66/messages?before=9007199254740993&limit=20")
                .header("Authorization",bearer)).andExpect(status().isOk()).andExpect(jsonPath("$.data").isArray());
        org.mockito.Mockito.verify(api).recentMessages(any(),org.mockito.ArgumentMatchers.eq(66L),
                org.mockito.ArgumentMatchers.eq(9007199254740993L),org.mockito.ArgumentMatchers.eq(20));
        mockMvc.perform(get("/api/v1/im/conversations/66/messages?before=1&after=0")
                .header("Authorization",bearer)).andExpect(status().isBadRequest());
        mockMvc.perform(get("/api/v1/im/conversations/66/messages?before=-1")
                .header("Authorization",bearer)).andExpect(status().isBadRequest());
    }
    @Test void deniedPermissionCannotReachImApplicationService() throws Exception {
        when(authorizationPort.authorize(any(),any())).thenReturn(PermissionDecision.denied("IM_PERMISSION_DENIED","denied"));
        mockMvc.perform(get("/api/v1/im/channels/native").header("Authorization",bearer(ImIdentityAdapterTest.context(11L,22L,33L,44L))))
                .andExpect(status().isForbidden());
        verifyNoInteractions(api);
    }
    @Test void publicWebhookHasNoAnonymousFakeSecurityContextAndRejectsOversizedBytes() throws Exception {
        when(ingress.signed(any(),any(),any(),any())).thenAnswer(call->{
            assertThat(SecurityContextHolder.getContext()).isEmpty();
            return null;
        });
        mockMvc.perform(post("/api/v1/im/webhooks/opaque").header("X-Im-Timestamp","1").header("X-Im-Signature","a".repeat(64))
                .contentType(MediaType.APPLICATION_JSON).content("{}")) .andExpect(status().isOk());
        mockMvc.perform(post("/api/v1/im/webhooks/opaque").header("X-Im-Timestamp","1").header("X-Im-Signature","a".repeat(64))
                .contentType(MediaType.APPLICATION_JSON).content(new byte[65537])).andExpect(status().isPayloadTooLarge());
    }
}
