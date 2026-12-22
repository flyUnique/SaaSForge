package io.saasforge.notification.application.context;

import io.saasforge.notification.application.NotificationException;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class NotificationContextEnrichmentJsonCodecTest {
    private final NotificationContextEnrichmentJsonCodec codec = new NotificationContextEnrichmentJsonCodec();

    @Test
    void rejectsDuplicateTrailingAndScalarCoercionRatherThanDroppingSourceContent() {
        for (var payload : java.util.List.of(
                "[{\"enricherType\":\"first\",\"enricherType\":\"second\"}]",
                "[{\"enricherType\":12}]", "[] {}", "null")) {
            assertThatThrownBy(() -> codec.parse(payload)).isInstanceOf(NotificationException.class);
        }
    }

    @Test
    void keepsDeclaredTypedExtensionConfigurationAndOptionalEmptyBindingList() {
        var payload = "[{\"enricherType\":\"registered\",\"idField\":\"actorCode\",\"variables\":[\"name\"],\"configPayload\":{\"nested\":{\"enabled\":true},\"budget\":3}}]";
        var bindings = codec.parse(payload);
        assertThat(codec.parse(codec.serialize(bindings))).isEqualTo(bindings);
        assertThat(codec.parse("[]")).isEmpty();
    }
}
