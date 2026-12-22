package io.saasforge.app.payment.web;

import io.saasforge.app.web.response.WebResponse;
import io.saasforge.app.web.security.PublicApi;
import io.saasforge.app.web.support.BoundedRequestBodyReader;
import io.saasforge.payment.application.PaymentApplicationService;
import io.saasforge.payment.application.PaymentException;
import io.saasforge.payment.domain.PaymentChannel;
import io.saasforge.payment.port.PaymentNotificationRequest;
import io.saasforge.security.TraceContext;
import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.Objects;

@RestController
@RequestMapping("/api/v1/payment/notifications")
public class PaymentNotificationController {

    private static final Logger LOGGER = LoggerFactory.getLogger(PaymentNotificationController.class);
    private static final int MAX_CALLBACK_BODY_BYTES = 1024 * 1024;

    private final ObjectProvider<PaymentApplicationService> paymentServiceProvider;

    public PaymentNotificationController(ObjectProvider<PaymentApplicationService> paymentServiceProvider) {
        this.paymentServiceProvider = Objects.requireNonNull(
                paymentServiceProvider,
                "paymentServiceProvider must not be null"
        );
    }

    @PublicApi
    @PostMapping(value = "/wechat", produces = MediaType.APPLICATION_JSON_VALUE)
    public WebResponse<Void> wechat(HttpServletRequest request) throws IOException {
        byte[] bodyBytes = BoundedRequestBodyReader.read(request, MAX_CALLBACK_BODY_BYTES);
        String rawBody;
        try {
            rawBody = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bodyBytes)).toString();
        } catch (CharacterCodingException invalid) {
            throw PaymentException.notificationInvalid();
        }
        PaymentNotificationRequest notification = new PaymentNotificationRequest(
                Map.of(
                        "Wechatpay-Serial", requireHeader(request, "Wechatpay-Serial"),
                        "Wechatpay-Nonce", requireHeader(request, "Wechatpay-Nonce"),
                        "Wechatpay-Signature", requireHeader(request, "Wechatpay-Signature"),
                        "Wechatpay-Timestamp", requireHeader(request, "Wechatpay-Timestamp")
                ),
                rawBody
        );
        LOGGER.info("wechat payment notification received payloadBytes={}", bodyBytes.length);
        PaymentApplicationService paymentService = paymentServiceProvider.getIfAvailable();
        if (paymentService == null) {
            throw PaymentException.channelUnavailable();
        }
        paymentService.handleNotification(PaymentChannel.WECHAT_JSAPI, notification);
        return new WebResponse<>(true, WebResponse.SUCCESS_CODE, "成功", null, Map.of(), TraceContext.currentTraceId());
    }

    private static String requireHeader(HttpServletRequest request, String name) {
        String value = request.getHeader(name);
        if (value == null || value.isBlank()) {
            throw PaymentException.notificationHeaderMissing();
        }
        return value;
    }
}
