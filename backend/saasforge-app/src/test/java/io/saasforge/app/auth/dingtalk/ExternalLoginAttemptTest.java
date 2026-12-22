package io.saasforge.app.auth.dingtalk;
import org.junit.jupiter.api.Test;
import java.time.Instant;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
class ExternalLoginAttemptTest {
    @Test void consumesExchangeCodeExactlyOnceAndKeepsOriginalCredentialDeadline() {
        var now = Instant.parse("2026-10-14T00:00:00Z");
        var policy = DingtalkSsoTokenDecoderTest.policy(new io.saasforge.iam.core.directory.DirectorySourceKey("employees", "company-a"));
        var created = ExternalLoginAttempt.created(11L, policy, "a".repeat(43), "b".repeat(64), now);
        var verified = created.verified(31L, 21L, 2L, now.plusSeconds(30), "c".repeat(64), now);
        assertThat(verified.exchangeExpiresAt()).isEqualTo(now.plusSeconds(30));
        assertThatThrownBy(() -> created.verified(31L, 21L, 2L, now.plusSeconds(700), "c".repeat(64), now.plusSeconds(600)))
                .isInstanceOf(RuntimeException.class);
        var fullMinute = created.verified(31L, 21L, 2L, now.plusSeconds(700), "c".repeat(64), now);
        assertThat(fullMinute.exchangeExpiresAt()).isEqualTo(now.plusSeconds(60));
        assertThat(created.expiresAt()).isEqualTo(now.plusSeconds(600));
        var consumed = verified.consume(now.plusSeconds(1));
        assertThat(consumed.status()).isEqualTo(ExternalLoginAttempt.Status.CONSUMED);
        assertThatThrownBy(() -> consumed.consume(now.plusSeconds(2))).isInstanceOf(RuntimeException.class);
        assertThatThrownBy(() -> verified.consume(now.plusSeconds(30))).isInstanceOf(RuntimeException.class);
    }
}
