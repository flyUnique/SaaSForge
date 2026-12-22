package io.saasforge.notification.application.recipient;

import io.saasforge.notification.port.MessageRecipientStrategyResolverPort;
import io.saasforge.notification.domain.MessageChannel;
import io.saasforge.notification.domain.MessageTriggerKind;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class MessageRecipientStrategyCatalogTest {

    @Test
    void rejectsDuplicateStrategyTypes() {
        MessageRecipientStrategyResolverPort first = resolver("FIXED_RECIPIENTS");
        MessageRecipientStrategyResolverPort second = resolver("FIXED_RECIPIENTS");

        assertThatThrownBy(() -> new MessageRecipientStrategyCatalog(List.of(first, second)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("FIXED_RECIPIENTS");
    }

    @Test
    void dispatchesBindingsWithResolvedChannelsAndConfig() {
        List<ResolveMessageRecipientsCommand> commands = new ArrayList<>();
        MessageRecipientStrategyResolverPort resolver = resolver("FIXED_RECIPIENTS", command -> {
            commands.add(command);
            return new RecipientStrategyResolution(
                    List.of(),
                    new RecipientStrategyResolutionSummary(
                            "FIXED_RECIPIENTS",
                            command.requestedChannels(),
                            0,
                            RecipientStrategyResolutionStatus.EMPTY,
                            null,
                            null
                    )
            );
        });
        MessageRecipientStrategyCatalog catalog = new MessageRecipientStrategyCatalog(List.of(resolver));

        List<RecipientStrategyResolution> resolutions = catalog.resolve(
                new ResolveMessageRecipientsCommand(null, "trigger-1", null, "order", "1001", Map.of(), List.of(), Map.of()),
                List.of(new RecipientStrategyBinding(
                        "FIXED_RECIPIENTS",
                        List.of(),
                        null,
                        Map.of("selection", "primary")
                )),
                List.of(io.saasforge.notification.domain.MessageChannel.INBOX)
        );

        assertThat(resolutions).hasSize(1);
        assertThat(commands).hasSize(1);
        assertThat(commands.getFirst().requestedChannels())
                .containsExactly(io.saasforge.notification.domain.MessageChannel.INBOX);
        assertThat(commands.getFirst().configPayload()).containsExactly(Map.entry("selection", "primary"));
    }

    @Test
    void skipsBindingsWithoutRequestedChannels() {
        MessageRecipientStrategyCatalog catalog = new MessageRecipientStrategyCatalog(List.of(resolver("FIXED_RECIPIENTS")));

        List<RecipientStrategyResolution> resolutions = catalog.resolve(
                new ResolveMessageRecipientsCommand(null, "trigger-1", null, "order", "1001", Map.of(), List.of(), Map.of()),
                List.of(new RecipientStrategyBinding("FIXED_RECIPIENTS", List.of(), null, Map.of())),
                List.of(io.saasforge.notification.domain.MessageChannel.EMAIL)
        );

        assertThat(resolutions).singleElement().satisfies(resolution -> {
            assertThat(resolution.resolvedRecipients()).isEmpty();
            assertThat(resolution.summary().status()).isEqualTo(RecipientStrategyResolutionStatus.SKIPPED);
            assertThat(resolution.summary().requestedChannels()).isEmpty();
        });
    }

    @Test
    void sanitizesResolverFailureMessage() {
        MessageRecipientStrategyResolverPort resolver = resolver(
                "FIXED_RECIPIENTS",
                ignored -> {
                    throw new IllegalStateException("delivery to private-contact failed");
                }
        );
        MessageRecipientStrategyCatalog catalog = new MessageRecipientStrategyCatalog(List.of(resolver));

        List<RecipientStrategyResolution> resolutions = catalog.resolve(
                new ResolveMessageRecipientsCommand(null, "trigger-1", null, "order", "1001", Map.of(), List.of(), Map.of()),
                List.of(new RecipientStrategyBinding("FIXED_RECIPIENTS", List.of(), null, Map.of())),
                List.of(io.saasforge.notification.domain.MessageChannel.INBOX)
        );

        assertThat(resolutions).singleElement().satisfies(resolution -> {
            assertThat(resolution.resolvedRecipients()).isEmpty();
            assertThat(resolution.summary().status()).isEqualTo(RecipientStrategyResolutionStatus.FAILED);
            assertThat(resolution.summary().errorMessage()).isEqualTo("recipient strategy resolution failed");
        });
    }

    @Test
    void strategyDefinitionDefaultsUiMetadataForExistingConstructor() {
        MessageRecipientStrategyDefinition definition = new MessageRecipientStrategyDefinition(
                "FIXED_RECIPIENTS",
                "固定收件人",
                "规则配置中指定的固定收件人",
                "notification",
                List.of(MessageChannel.INBOX),
                List.of(MessageChannel.INBOX),
                Map.of("type", "object"),
                false
        );

        assertThat(definition.defaultConfigPayload()).isEmpty();
        assertThat(definition.configUiSchema()).isEmpty();
        assertThat(definition.applicableTriggers()).isEmpty();
        assertThat(definition.examples()).isEmpty();
        assertThat(definition.warnings()).isEmpty();
    }

    @Test
    void strategyDefinitionCopiesUiMetadata() {
        Map<String, Object> defaultConfigPayload = new LinkedHashMap<>();
        defaultConfigPayload.put("recipients", List.of());
        Map<String, Object> configUiSchema = new LinkedHashMap<>();
        configUiSchema.put("editor", "FIXED_RECIPIENTS");
        RecipientStrategyTriggerReference trigger = new RecipientStrategyTriggerReference(
                MessageTriggerKind.EVENT,
                "payment.succeeded",
                1,
                null
        );
        RecipientStrategyExample example = new RecipientStrategyExample(
                "通知平台用户",
                "向平台内部用户发站内信",
                Map.of("recipients", List.of())
        );

        MessageRecipientStrategyDefinition definition = new MessageRecipientStrategyDefinition(
                "FIXED_RECIPIENTS",
                "固定收件人",
                "规则配置中指定的固定收件人",
                "notification",
                List.of(MessageChannel.INBOX),
                List.of(MessageChannel.INBOX),
                Map.of("type", "object"),
                false,
                defaultConfigPayload,
                configUiSchema,
                List.of(trigger),
                List.of(example),
                List.of("仅适合少量固定收件人")
        );
        defaultConfigPayload.clear();
        configUiSchema.clear();

        assertThat(definition.defaultConfigPayload()).containsKey("recipients");
        assertThat(definition.configUiSchema()).containsEntry("editor", "FIXED_RECIPIENTS");
        assertThat(definition.applicableTriggers()).containsExactly(trigger);
        assertThat(definition.examples()).containsExactly(example);
        assertThat(definition.warnings()).containsExactly("仅适合少量固定收件人");
        assertThatThrownBy(() -> definition.defaultConfigPayload().clear())
                .isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> definition.configUiSchema().clear())
                .isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> definition.applicableTriggers().clear())
                .isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> definition.examples().clear())
                .isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> definition.warnings().clear())
                .isInstanceOf(UnsupportedOperationException.class);
    }

    private static MessageRecipientStrategyResolverPort resolver(String strategyType) {
        return resolver(strategyType, command -> {
            throw new UnsupportedOperationException("not used by this test");
        });
    }

    private static MessageRecipientStrategyResolverPort resolver(
            String strategyType,
            Function<ResolveMessageRecipientsCommand, RecipientStrategyResolution> resolution
    ) {
        return new MessageRecipientStrategyResolverPort() {
            @Override
            public MessageRecipientStrategyDefinition definition() {
                return new MessageRecipientStrategyDefinition(
                        strategyType,
                        strategyType,
                        "test strategy",
                        "notification",
                        List.of(io.saasforge.notification.domain.MessageChannel.INBOX),
                        List.of(io.saasforge.notification.domain.MessageChannel.INBOX),
                        java.util.Map.of(),
                        false
                );
            }

            @Override
            public RecipientStrategyResolution resolve(ResolveMessageRecipientsCommand command) {
                return resolution.apply(command);
            }
        };
    }
}
