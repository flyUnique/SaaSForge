package io.saasforge.app.payment.web;

import io.saasforge.app.web.security.EndpointSecurityPolicy;
import io.saasforge.app.web.security.EndpointSecurityPolicyResolver;
import io.saasforge.payment.application.PaymentApplicationService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.web.method.HandlerMethod;

import jakarta.servlet.http.HttpServletRequest;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class PaymentNotificationSecurityMetadataTest {

    @Test
    @SuppressWarnings("unchecked")
    void endpointSecurityMetadataIsPublicWithoutPrincipalRequirement() throws Exception {
        ObjectProvider<PaymentApplicationService> paymentServiceProvider = mock(ObjectProvider.class);
        when(paymentServiceProvider.getIfAvailable()).thenReturn(mock(PaymentApplicationService.class));
        HandlerMethod method = new HandlerMethod(
                new PaymentNotificationController(paymentServiceProvider),
                PaymentNotificationController.class.getMethod("wechat", HttpServletRequest.class)
        );

        EndpointSecurityPolicy policy = new EndpointSecurityPolicyResolver().resolve(method);

        assertThat(policy.publicApi()).isTrue();

        assertThat(policy.principalTypes()).isEmpty();
    }
}
