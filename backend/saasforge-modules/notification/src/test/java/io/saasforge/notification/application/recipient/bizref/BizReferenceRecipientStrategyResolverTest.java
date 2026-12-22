package io.saasforge.notification.application.recipient.bizref;

import io.saasforge.notification.application.recipient.RecipientStrategyBinding;
import io.saasforge.notification.application.recipient.RecipientStrategyResolution;
import io.saasforge.notification.application.recipient.RecipientStrategyResolutionStatus;
import io.saasforge.notification.application.recipient.RecipientStrategyResolutionSummary;
import io.saasforge.notification.application.recipient.ResolveMessageRecipientsCommand;
import io.saasforge.notification.application.recipient.ResolvedMessageRecipient;
import io.saasforge.notification.domain.MessageChannel;
import io.saasforge.notification.domain.MessageTriggerKey;
import io.saasforge.notification.domain.RecipientType;
import io.saasforge.notification.port.BizReferenceRecipientLookupPort;
import io.saasforge.security.AppContext;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class BizReferenceRecipientStrategyResolverTest {

    @Test
    void exposesStructuredDefinition() {
        BizReferenceRecipientStrategyResolver resolver = resolver();

        assertThat(resolver.definition().strategyType()).isEqualTo("BIZ_REFERENCE_RECIPIENT");
        assertThat(resolver.definition().requiresBizReference()).isTrue();
        assertThat(resolver.definition().configUiSchema()).containsEntry("editor", "BIZ_REFERENCE_RECIPIENT");
        assertThat(resolver.definition().defaultConfigPayload()).containsEntry("recipients", List.of());
    }

    @Test
    void rejectsUnknownLookup() {
        BizReferenceRecipientStrategyResolver resolver = resolver();
        RecipientStrategyBinding binding = binding(Map.of(
                "lookupKey", "missing",
                "recipients", List.of(Map.of("fieldKey", "ownerUserId", "channels", List.of("INBOX")))
        ));

        assertThatThrownBy(() -> resolver.validateConfigPayload(binding))
                .isInstanceOf(RuntimeException.class)
                .hasMessageContaining("unknown lookupKey");
    }

    @Test
    void rejectsUnknownField() {
        BizReferenceRecipientStrategyResolver resolver = resolver();
        RecipientStrategyBinding binding = binding(Map.of(
                "lookupKey", "customer_profile",
                "recipients", List.of(Map.of("fieldKey", "missing", "channels", List.of("INBOX")))
        ));

        assertThatThrownBy(() -> resolver.validateConfigPayload(binding))
                .isInstanceOf(RuntimeException.class)
                .hasMessageContaining("unknown fieldKey");
    }

    @Test
    void rejectsUnsupportedChannelForField() {
        BizReferenceRecipientStrategyResolver resolver = resolver();
        RecipientStrategyBinding binding = binding(Map.of(
                "lookupKey", "customer_profile",
                "recipients", List.of(Map.of("fieldKey", "ownerUserId", "channels", List.of("SMS")))
        ));

        assertThatThrownBy(() -> resolver.validateConfigPayload(binding))
                .isInstanceOf(RuntimeException.class)
                .hasMessageContaining("unsupported channel");
    }

    @Test
    void delegatesResolutionToLookup() {
        CapturingLookup lookup = new CapturingLookup();
        BizReferenceRecipientStrategyResolver resolver = new BizReferenceRecipientStrategyResolver(
                new BizReferenceRecipientLookupCatalog(List.of(lookup)));

        RecipientStrategyResolution resolution = resolver.resolve(new ResolveMessageRecipientsCommand(
                context(),
                "trigger-1",
                MessageTriggerKey.event("customer.updated", 1),
                "CUSTOMER",
                "1001",
                Map.of("customerId", "1001"),
                List.of(MessageChannel.INBOX),
                Map.of(
                        "lookupKey", "customer_profile",
                        "recipients", List.of(Map.of(
                                "fieldKey", "ownerUserId",
                                "channels", List.of("INBOX"),
                                "required", true
                        ))
                )
        ));

        assertThat(resolution.summary().status()).isEqualTo(RecipientStrategyResolutionStatus.RESOLVED);
        assertThat(resolution.resolvedRecipients()).extracting(ResolvedMessageRecipient::recipientId)
                .containsExactly("9001");
        assertThat(lookup.command.bizType()).isEqualTo("CUSTOMER");
        assertThat(lookup.command.bizId()).isEqualTo("1001");
        assertThat(lookup.command.requestedFields()).extracting(BizReferenceRecipientRequest::fieldKey)
                .containsExactly("ownerUserId");
    }

    @Test
    void returnsEmptyWhenBizReferenceIsMissing() {
        BizReferenceRecipientStrategyResolver resolver = resolver();

        RecipientStrategyResolution resolution = resolver.resolve(new ResolveMessageRecipientsCommand(
                context(),
                "trigger-1",
                MessageTriggerKey.event("customer.updated", 1),
                null,
                null,
                Map.of(),
                List.of(MessageChannel.INBOX),
                Map.of("lookupKey", "customer_profile", "recipients", List.of(Map.of(
                        "fieldKey", "ownerUserId",
                        "channels", List.of("INBOX")
                )))
        ));

        assertThat(resolution.summary().status()).isEqualTo(RecipientStrategyResolutionStatus.EMPTY);
        assertThat(resolution.summary().errorCode()).isEqualTo("BIZ_REFERENCE_MISSING");
    }

    private static BizReferenceRecipientStrategyResolver resolver() {
        return new BizReferenceRecipientStrategyResolver(new BizReferenceRecipientLookupCatalog(List.of(new CapturingLookup())));
    }

    private static RecipientStrategyBinding binding(Map<String, Object> configPayload) {
        return new RecipientStrategyBinding(
                "BIZ_REFERENCE_RECIPIENT",
                List.of(MessageChannel.INBOX),
                true,
                configPayload
        );
    }

    private static SecurityContext context() {
        return new SecurityContext(
                new TenantContext(2L, "tenant-2", "TCSP", "Tenant 2", 0L),
                new AppContext(1L, "app-one", "App One", 0L),
                new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, 1L, "operator", "INTERNAL"),
                Set.of(),
                Set.of(),
                List.of(),
                "trace-1"
        );
    }

    private static final class CapturingLookup implements BizReferenceRecipientLookupPort {
        private BizReferenceRecipientLookupCommand command;

        @Override
        public BizReferenceRecipientLookupDefinition definition() {
            return new BizReferenceRecipientLookupDefinition(
                    "customer_profile",
                    "客户档案",
                    "按客户档案解析内部负责人",
                    "customer",
                    List.of("CUSTOMER"),
                    List.of(new BizReferenceRecipientFieldDefinition(
                            "ownerUserId",
                            "负责人",
                            RecipientType.SYS_USER,
                            List.of(MessageChannel.INBOX),
                            true,
                            "客户档案上的负责人用户"
                    ))
            );
        }

        @Override
        public RecipientStrategyResolution resolve(BizReferenceRecipientLookupCommand command) {
            this.command = command;
            return new RecipientStrategyResolution(
                    List.of(new ResolvedMessageRecipient(
                            RecipientType.SYS_USER,
                            "9001",
                            null,
                            null,
                            List.of(MessageChannel.INBOX),
                            "BIZ_REFERENCE_RECIPIENT"
                    )),
                    new RecipientStrategyResolutionSummary(
                            "BIZ_REFERENCE_RECIPIENT",
                            List.of(MessageChannel.INBOX),
                            1,
                            RecipientStrategyResolutionStatus.RESOLVED,
                            null,
                            null
                    )
            );
        }
    }
}
