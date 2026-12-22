package io.saasforge.app.esign.web;

import io.saasforge.app.web.exception.GlobalExceptionHandler;
import io.saasforge.app.web.security.EndpointSecurityPolicy;
import io.saasforge.app.web.security.EndpointSecurityPolicyResolver;
import io.saasforge.esign.application.EsignCallbackApplicationService;
import io.saasforge.esign.application.EsignCallbackHandleResult;
import io.saasforge.esign.application.command.HandleEsignCallbackCommand;
import io.saasforge.esign.domain.EsignCallbackProcessedResult;
import io.saasforge.esign.domain.EsignProvider;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.method.HandlerMethod;

import jakarta.servlet.http.HttpServletRequest;

import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.nullValue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class EsignbaoCallbackWebMvcTest {

    private static final int MAX_CALLBACK_BODY_BYTES = 1024 * 1024;

    private final EsignCallbackApplicationService callbackService = mock(EsignCallbackApplicationService.class);

    @SuppressWarnings("unchecked")
    private final ObjectProvider<EsignCallbackApplicationService> callbackServiceProvider = mock(ObjectProvider.class);

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        when(callbackServiceProvider.getIfAvailable()).thenReturn(callbackService);
        mockMvc = MockMvcBuilders.standaloneSetup(new EsignbaoCallbackController(callbackServiceProvider))
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
    }

    @Test
    void callbackDelegatesRawHeadersQueryAndBodyToApplicationService() throws Exception {
        when(callbackService.handle(org.mockito.ArgumentMatchers.any()))
                .thenReturn(new EsignCallbackHandleResult(
                        false,
                        EsignCallbackProcessedResult.SUCCEEDED,
                        1888888888888888888L,
                        1888888888888888889L
                ));

        mockMvc.perform(post("/api/v1/esign/providers/esignbao/callback")
                        .queryParam("notifyId", "evt-1")
                        .header("X-Tsign-Open-SIGNATURE", "sig")
                        .header("X-Tsign-Open-TIMESTAMP", "1780000000000")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"eventId\":\"evt-1\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value("SUCCESS"))
                .andExpect(jsonPath("$.data").value(nullValue()))
                .andExpect(content().string(not(containsString("1888888888888888888"))))
                .andExpect(content().string(not(containsString("processedResult"))));

        ArgumentCaptor<HandleEsignCallbackCommand> captor = ArgumentCaptor.forClass(
                HandleEsignCallbackCommand.class
        );
        verify(callbackService).handle(captor.capture());
        HandleEsignCallbackCommand command = captor.getValue();
        assertThat(command.provider()).isEqualTo(EsignProvider.ESIGNBAO);
        assertThat(command.headers()).containsEntry("X-Tsign-Open-SIGNATURE", "sig");
        assertThat(command.queryParameters()).containsEntry("notifyId", List.of("evt-1"));
        assertThat(new String(command.rawBody(), StandardCharsets.UTF_8)).contains("evt-1");
    }

    @Test
    void callbackPreservesUriQuerySemanticsForSignatureVerification() throws Exception {
        when(callbackService.handle(org.mockito.ArgumentMatchers.any()))
                .thenReturn(new EsignCallbackHandleResult(
                        false,
                        EsignCallbackProcessedResult.SUCCEEDED,
                        1888888888888888888L,
                        1888888888888888889L
                ));

        mockMvc.perform(post("/api/v1/esign/providers/esignbao/callback")
                        .with(request -> {
                            request.setQueryString("notifyId=evt+1&notifyId=evt%2B2&token=a%2Bb");
                            return request;
                        })
                        .header("X-Tsign-Open-SIGNATURE", "sig")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"eventId\":\"evt-1\"}"))
                .andExpect(status().isOk());

        ArgumentCaptor<HandleEsignCallbackCommand> captor = ArgumentCaptor.forClass(
                HandleEsignCallbackCommand.class
        );
        verify(callbackService).handle(captor.capture());
        HandleEsignCallbackCommand command = captor.getValue();
        assertThat(command.queryParameters()).containsEntry("notifyId", List.of("evt+1", "evt+2"));
        assertThat(command.queryParameters()).containsEntry("token", List.of("a+b"));
    }

    @Test
    void invalidCallbackQueryEncodingReturnsBadRequestBeforeServiceCall() throws Exception {
        mockMvc.perform(post("/api/v1/esign/providers/esignbao/callback")
                        .with(request -> {
                            request.setQueryString("notifyId=evt%ZZ");
                            return request;
                        })
                        .header("X-Tsign-Open-SIGNATURE", "sig")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"eventId\":\"evt-1\"}"))
                .andExpect(status().isBadRequest());

        verify(callbackService, never()).handle(org.mockito.ArgumentMatchers.any());
    }

    @Test
    void callbackDoesNotReadFormBodyAsQueryParameters() throws Exception {
        when(callbackService.handle(org.mockito.ArgumentMatchers.any()))
                .thenReturn(new EsignCallbackHandleResult(
                        false,
                        EsignCallbackProcessedResult.SUCCEEDED,
                        1888888888888888888L,
                        1888888888888888889L
                ));

        mockMvc.perform(post("/api/v1/esign/providers/esignbao/callback")
                        .queryParam("notifyId", "evt-1")
                        .header("X-Tsign-Open-SIGNATURE", "sig")
                        .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                        .content("payloadField=body-value"))
                .andExpect(status().isOk());

        ArgumentCaptor<HandleEsignCallbackCommand> captor = ArgumentCaptor.forClass(
                HandleEsignCallbackCommand.class
        );
        verify(callbackService).handle(captor.capture());
        HandleEsignCallbackCommand command = captor.getValue();
        assertThat(command.queryParameters()).containsEntry("notifyId", List.of("evt-1"));
        assertThat(command.queryParameters()).doesNotContainKey("payloadField");
        assertThat(new String(command.rawBody(), StandardCharsets.UTF_8)).isEqualTo("payloadField=body-value");
    }

    @Test
    void oversizedPublicCallbackIsRejectedBeforeServiceCall() throws Exception {
        mockMvc.perform(post("/api/v1/esign/providers/esignbao/callback")
                        .header("X-Tsign-Open-SIGNATURE", "sig")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(new byte[MAX_CALLBACK_BODY_BYTES + 1]))
                .andExpect(status().isPayloadTooLarge())
                .andExpect(jsonPath("$.code").value("PAYLOAD_TOO_LARGE"));

        verify(callbackService, never()).handle(org.mockito.ArgumentMatchers.any());
    }

    @Test
    void callbackEndpointIsPublicApi() throws Exception {
        HandlerMethod method = new HandlerMethod(
                new EsignbaoCallbackController(callbackServiceProvider),
                EsignbaoCallbackController.class.getMethod("callback", HttpServletRequest.class)
        );

        EndpointSecurityPolicy policy = new EndpointSecurityPolicyResolver().resolve(method);

        assertThat(policy.publicApi()).isTrue();

        assertThat(policy.principalTypes()).isEmpty();
    }
}
