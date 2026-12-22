package io.saasforge.payment.application;

import io.saasforge.payment.domain.PaymentChannel;
import io.saasforge.payment.port.PaymentChannelPort;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class PaymentChannelRegistryTest {

    @Test
    void requireReturnsRegisteredChannel() {
        PaymentChannelPort channel = mock(PaymentChannelPort.class);
        when(channel.channel()).thenReturn(PaymentChannel.WECHAT_JSAPI);

        PaymentChannelRegistry registry = new PaymentChannelRegistry(List.of(channel));

        assertThat(registry.require(PaymentChannel.WECHAT_JSAPI)).isSameAs(channel);
    }

    @Test
    void requireRejectsUnavailableChannelWithStableCode() {
        PaymentChannelRegistry registry = new PaymentChannelRegistry(List.of());

        assertThatThrownBy(() -> registry.require(PaymentChannel.WECHAT_JSAPI))
                .isInstanceOf(PaymentException.class)
                .extracting(error -> ((PaymentException) error).errorCode())
                .isEqualTo("PAYMENT_CHANNEL_UNAVAILABLE");
    }

    @Test
    void duplicateChannelRegistrationIsRejected() {
        PaymentChannelPort first = mock(PaymentChannelPort.class);
        PaymentChannelPort second = mock(PaymentChannelPort.class);
        when(first.channel()).thenReturn(PaymentChannel.WECHAT_JSAPI);
        when(second.channel()).thenReturn(PaymentChannel.WECHAT_JSAPI);

        assertThatThrownBy(() -> new PaymentChannelRegistry(List.of(first, second)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("duplicate payment channel");
    }
}
