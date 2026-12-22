package io.saasforge.payment.config;

import io.saasforge.payment.adapter.channel.manual.ManualTransferPaymentChannelAdapter;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class PaymentPropertiesTest {

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(PaymentRuntimeAutoConfiguration.class));

    @Test
    void enabledManualTransferNeedsInstructionsAndDisabledConfigurationNeedsNoSensitiveValue() {
        PaymentProperties properties = new PaymentProperties();
        properties.getManual().setEnabled(true);

        assertThatThrownBy(properties::validateManual).hasMessageContaining("transferInstructions");

        properties.getManual().setEnabled(false);

        assertThatCode(properties::validateManual).doesNotThrowAnyException();
    }

    @Test
    void registersManualTransferOnlyWhenEnabledWithInstructions() {
        contextRunner.run(context -> assertThat(context).doesNotHaveBean(ManualTransferPaymentChannelAdapter.class));

        contextRunner
                .withPropertyValues(
                        "saasforge.payment.manual.enabled=true",
                        "saasforge.payment.manual.transfer-instructions=Use the approved finance transfer details."
                )
                .run(context -> assertThat(context).hasSingleBean(ManualTransferPaymentChannelAdapter.class));
    }

    @Test
    void configurationStringRepresentationsRedactSensitiveValues() {
        PaymentProperties properties = new PaymentProperties();
        properties.getManual().setTransferInstructions("bank-account-sensitive");
        properties.getWechat().setApiV3Key("api-v3-key-sensitive");

        assertThat(properties.toString())
                .doesNotContain("bank-account-sensitive")
                .doesNotContain("api-v3-key-sensitive");
        assertThat(properties.getManual().toString()).doesNotContain("bank-account-sensitive");
        assertThat(properties.getWechat().toString()).doesNotContain("api-v3-key-sensitive");
    }
}
