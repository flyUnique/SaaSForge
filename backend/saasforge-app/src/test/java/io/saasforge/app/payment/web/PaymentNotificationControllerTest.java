package io.saasforge.app.payment.web;

import io.saasforge.app.web.exception.GlobalExceptionHandler;
import io.saasforge.payment.application.PaymentApplicationService;
import io.saasforge.payment.domain.PaymentChannel;
import io.saasforge.payment.port.PaymentNotificationRequest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@ExtendWith(OutputCaptureExtension.class)
class PaymentNotificationControllerTest {

    private static final int MAX_CALLBACK_BODY_BYTES = 1024 * 1024;

    private final PaymentApplicationService paymentService = mock(PaymentApplicationService.class);

    @SuppressWarnings("unchecked")
    private final ObjectProvider<PaymentApplicationService> paymentServiceProvider = mock(ObjectProvider.class);

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        when(paymentServiceProvider.getIfAvailable()).thenReturn(paymentService);
        mockMvc = MockMvcBuilders.standaloneSetup(new PaymentNotificationController(paymentServiceProvider))
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
    }

    @Test
    void publicCallbackForwardsRawBodyAndKnownWechatHeadersOnly() throws Exception {
        String rawBody = "{\"resource\":{\"ciphertext\":\"masked\"},\"tenantId\":\"untrusted\"}";

        mockMvc.perform(post("/api/v1/payment/notifications/wechat")
                        .header("Wechatpay-Serial", "serial")
                        .header("Wechatpay-Nonce", "nonce")
                        .header("Wechatpay-Signature", "signature")
                        .header("Wechatpay-Timestamp", "1780000000")
                        .header("X-Tenant-Id", "untrusted")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(rawBody))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value("SUCCESS"))
                .andExpect(jsonPath("$.message").value("成功"));

        ArgumentCaptor<PaymentNotificationRequest> requestCaptor = ArgumentCaptor.forClass(
                PaymentNotificationRequest.class
        );
        verify(paymentService).handleNotification(eq(PaymentChannel.WECHAT_JSAPI), requestCaptor.capture());
        PaymentNotificationRequest request = requestCaptor.getValue();
        assertThat(request.rawBody()).isEqualTo(rawBody);
        assertThat(request.headers()).containsExactlyInAnyOrderEntriesOf(Map.of(
                "Wechatpay-Serial", "serial",
                "Wechatpay-Nonce", "nonce",
                "Wechatpay-Signature", "signature",
                "Wechatpay-Timestamp", "1780000000"
        ));
    }

    @Test
    void publicWechatCallbackWritesInfoLogWithoutNotificationMaterial(CapturedOutput output) throws Exception {
        String rawBody = "{\"resource\":{\"ciphertext\":\"sensitive-ciphertext\"}}";

        mockMvc.perform(post("/api/v1/payment/notifications/wechat")
                        .header("Wechatpay-Serial", "serial-notification-fixture")
                        .header("Wechatpay-Nonce", "nonce-notification-fixture")
                        .header("Wechatpay-Signature", "signature-sensitive")
                        .header("Wechatpay-Timestamp", "1780000000")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(rawBody))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value("SUCCESS"));

        assertThat(output.getOut())
                .contains("wechat payment notification received")
                .contains("payloadBytes=50")
                .doesNotContain("serial-notification-fixture", "nonce-notification-fixture", "1780000000")
                .doesNotContain("signature-sensitive")
                .doesNotContain("sensitive-ciphertext");
    }

    @Test
    void missingWechatHeaderReturnsControlledBadRequestWithoutEchoingNotificationMaterial() throws Exception {
        String rawBody = "{\"resource\":{\"ciphertext\":\"sensitive-ciphertext\"}}";

        mockMvc.perform(post("/api/v1/payment/notifications/wechat")
                        .header("Wechatpay-Serial", "serial")
                        .header("Wechatpay-Nonce", "nonce")
                        .header("Wechatpay-Signature", "signature")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(rawBody))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("PAYMENT_NOTIFICATION_HEADER_MISSING"))
                .andExpect(content().string(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString(
                        "sensitive-ciphertext"
                ))));

        verify(paymentService, never()).handleNotification(
                org.mockito.ArgumentMatchers.any(PaymentChannel.class),
                org.mockito.ArgumentMatchers.any(PaymentNotificationRequest.class)
        );
    }

    @Test
    void oversizedPublicCallbackIsRejectedBeforeSignatureVerification() throws Exception {
        mockMvc.perform(post("/api/v1/payment/notifications/wechat")
                        .header("Wechatpay-Serial", "serial")
                        .header("Wechatpay-Nonce", "nonce")
                        .header("Wechatpay-Signature", "signature")
                        .header("Wechatpay-Timestamp", "1780000000")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(new byte[MAX_CALLBACK_BODY_BYTES + 1]))
                .andExpect(status().isPayloadTooLarge())
                .andExpect(jsonPath("$.code").value("PAYLOAD_TOO_LARGE"));

        verify(paymentService, never()).handleNotification(
                org.mockito.ArgumentMatchers.any(PaymentChannel.class),
                org.mockito.ArgumentMatchers.any(PaymentNotificationRequest.class)
        );
    }

    @Test
    void unavailablePaymentApplicationServiceReturnsControlledChannelUnavailableResponse() throws Exception {
        when(paymentServiceProvider.getIfAvailable()).thenReturn(null);
        mockMvc = MockMvcBuilders.standaloneSetup(new PaymentNotificationController(paymentServiceProvider))
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();

        mockMvc.perform(post("/api/v1/payment/notifications/wechat")
                        .header("Wechatpay-Serial", "serial")
                        .header("Wechatpay-Nonce", "nonce")
                        .header("Wechatpay-Signature", "signature")
                        .header("Wechatpay-Timestamp", "1780000000")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"resource\":{\"ciphertext\":\"masked\"}}"))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("PAYMENT_CHANNEL_UNAVAILABLE"));
    }
}
