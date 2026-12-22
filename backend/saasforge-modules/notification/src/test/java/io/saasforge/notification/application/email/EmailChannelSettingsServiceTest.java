package io.saasforge.notification.application.email;

import io.saasforge.notification.adapter.memory.InMemoryNotificationRepository;
import io.saasforge.notification.application.NotificationException;
import io.saasforge.notification.domain.MessageChannel;
import io.saasforge.notification.domain.MessageChannelAccount;
import io.saasforge.notification.domain.MessageChannelAccountStatus;
import io.saasforge.security.AppContext;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.SecurityDataScope;
import io.saasforge.security.SecurityRoles;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

class EmailChannelSettingsServiceTest {

    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-08-02T00:00:00Z"), ZoneOffset.UTC);

    private final InMemoryNotificationRepository repository = new InMemoryNotificationRepository();
    private final AtomicLong ids = new AtomicLong(9100L);
    private final EmailChannelSettingsService service = new EmailChannelSettingsService(
            repository,
            new EmailHtmlSanitizer(),
            ids::incrementAndGet,
            CLOCK
    );

    @Test
    void updateCreatesTenantEmailAccountWhenAbsent() {
        EmailChannelSettings settings = service.update(new UpdateEmailChannelSettingsCommand(
                context(1L),
                "smtp",
                "Platform Console",
                "notice@example.com",
                new EmailDefaultSignature(
                        "Regards {{senderName}}",
                        "<p>{{senderAddress}}</p><img src=\"cid:signature-logo\" alt=\"Platform Console\">",
                        List.of(new EmailInlineImageRule("signature-logo", "FILE_EMAIL_LOGO"))
                )
        ));

        assertThat(settings.accountId()).isEqualTo(9101L);
        assertThat(settings.defaultSignature().textTemplate()).isEqualTo("Regards {{senderName}}");
        assertThat(settings.defaultSignature().htmlTemplate())
                .contains("src=\"cid:signature-logo\"");
        assertThat(settings.defaultSignature().inlineImages())
                .containsExactly(new EmailInlineImageRule("signature-logo", "FILE_EMAIL_LOGO"));
        Optional<MessageChannelAccount> account =
                repository.findEnabledChannelAccount(1L, 1L, MessageChannel.EMAIL, "smtp");
        assertThat(account).isPresent();
        assertThat(account.orElseThrow().createdBy()).isEqualTo(1001L);
        assertThat(account.orElseThrow().updatedBy()).isEqualTo(1001L);
        assertThat(account.orElseThrow().secretRef()).isNull();
        assertThat(account.orElseThrow().configPayload()).contains("defaultSignature");
        assertThat(account.orElseThrow().configPayload()).contains("inlineImages");
    }

    @Test
    void updatePreservesUnrelatedConfigAndSanitizesHtmlSignature() {
        repository.saveChannelAccount(account(
                9201L,
                1L,
                "{\"throttle\":{\"daily\":100},\"defaultSignature\":{\"textTemplate\":\"old\"}}"
        ));

        EmailChannelSettings settings = service.update(new UpdateEmailChannelSettingsCommand(
                context(1L),
                "smtp",
                "Platform Console",
                "notice@example.com",
                new EmailDefaultSignature(null, "<p onclick=\"x()\">Hi<script>x()</script></p>", List.of())
        ));

        MessageChannelAccount account =
                repository.findEnabledChannelAccount(1L, 1L, MessageChannel.EMAIL, "smtp").orElseThrow();
        assertThat(settings.accountId()).isEqualTo(9201L);
        assertThat(settings.defaultSignature().htmlTemplate()).isEqualTo("<p>Hi</p>");
        assertThat(account.configPayload()).contains("\"throttle\"");
        assertThat(account.configPayload()).contains("<p>Hi</p>");
        assertThat(account.configPayload()).doesNotContain("onclick", "script");
    }

    @Test
    void getSettingsDoesNotReturnAnotherTenantAccount() {
        repository.saveChannelAccount(account(9202L, 2L, "{\"defaultSignature\":{\"textTemplate\":\"Other\"}}"));

        EmailChannelSettings settings = service.getOrCreate(
                context(1L),
                "smtp",
                "Platform Console",
                "notice@example.com"
        );

        assertThat(settings.accountId()).isEqualTo(9101L);
        assertThat(settings.defaultSignature().textTemplate()).isNull();
        assertThat(repository.findEnabledChannelAccount(1L, 2L, MessageChannel.EMAIL, "smtp").orElseThrow().id())
                .isEqualTo(9202L);
    }

    @Test
    void rejectsUnsupportedDefaultSignatureVariables() {
        NotificationException exception = catchThrowableOfType(
                () -> service.update(new UpdateEmailChannelSettingsCommand(
                        context(1L),
                        "smtp",
                        "Platform Console",
                        "notice@example.com",
                        new EmailDefaultSignature("Regards {{customerName}}", null, List.of())
                )),
                NotificationException.class
        );

        assertThat(exception).isNotNull();
        assertThat(exception.errorCode()).isEqualTo("EMAIL_CHANNEL_SETTINGS_INVALID");
    }

    @Test
    void rejectsInvalidDefaultSignatureInlineImages() {
        NotificationException exception = catchThrowableOfType(
                () -> service.update(new UpdateEmailChannelSettingsCommand(
                        context(1L),
                        "smtp",
                        "Platform Console",
                        "notice@example.com",
                        new EmailDefaultSignature(
                                null,
                                "<img src=\"cid:signature-logo\" alt=\"Platform Console\">",
                                List.of(new EmailInlineImageRule("bad cid", "FILE_EMAIL_LOGO"))
                        )
                )),
                NotificationException.class
        );

        assertThat(exception).isNotNull();
        assertThat(exception.errorCode()).isEqualTo("EMAIL_CHANNEL_SETTINGS_INVALID");
    }

    private static MessageChannelAccount account(Long id, Long tenantId, String configPayload) {
        Instant now = Instant.parse("2026-08-01T00:00:00Z");
        return new MessageChannelAccount(
                id,
                1L,
                tenantId,
                MessageChannel.EMAIL,
                "smtp",
                "SMTP",
                "Platform Console",
                "notice@example.com",
                0,
                MessageChannelAccountStatus.ENABLED,
                configPayload,
                "property:saasforge.notification.email",
                null,
                null,
                null,
                null,
                now,
                now,
                0L
        );
    }

    private static SecurityContext context(Long tenantId) {
        return new SecurityContext(
                new TenantContext(tenantId, "platform", "BUSINESS", "Platform Console", 0L),
                new AppContext(1L, "app-one", "App One", 0L),
                new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, 1001L, "admin", "INTERNAL"),
                Set.of(SecurityRoles.SUPER_ADMIN),
                Set.of("notification:message:manage"),
                List.of(new SecurityDataScope("notification:message", DataScopeType.ALL, null)),
                "trace-1"
        );
    }
}
