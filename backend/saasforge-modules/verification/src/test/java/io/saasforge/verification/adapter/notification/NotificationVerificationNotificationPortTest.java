package io.saasforge.verification.adapter.notification;

import io.saasforge.notification.application.CreateNotificationFromTriggerCommand;
import io.saasforge.notification.application.MessageRequestResult;
import io.saasforge.notification.application.NotificationApplicationService;
import io.saasforge.notification.application.NotificationTriggerResult;
import io.saasforge.notification.domain.MessageChannel;
import io.saasforge.notification.domain.MessageDelivery;
import io.saasforge.notification.domain.MessageRequest;
import io.saasforge.notification.domain.MessageRequestSource;
import io.saasforge.notification.domain.MessageType;
import io.saasforge.notification.domain.RecipientType;
import io.saasforge.notification.domain.MessageTriggerKey;
import io.saasforge.security.AppContext;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import io.saasforge.verification.domain.VerificationChannel;
import io.saasforge.verification.domain.VerificationPurpose;

import static io.saasforge.verification.TestVerificationPurposes.SERVICE_REQUEST;
import static io.saasforge.verification.TestVerificationPurposes.ACTION_CONFIRM;
import static io.saasforge.verification.TestVerificationPurposes.CONTACT_VERIFY;
import static io.saasforge.verification.TestVerificationPurposes.LOGIN;
import static io.saasforge.verification.TestVerificationPurposes.ORDER_SUBMIT;
import static io.saasforge.verification.TestVerificationPurposes.EXTERNAL_ENROLLMENT;
import io.saasforge.verification.port.SendVerificationCodeCommand;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class NotificationVerificationNotificationPortTest {

    @Test
    void sendsCodeThroughNotificationTemplateRoute() {
        NotificationApplicationService notificationService = mock(NotificationApplicationService.class);
        when(notificationService.createFromTriggerInCurrentTransaction(any()))
                .thenReturn(NotificationTriggerResult.created(requestResult(
                        smsDelivery(4001L)
                )));
        NotificationVerificationNotificationPort port = new NotificationVerificationNotificationPort(
                notificationService
        );

        SendVerificationCodeCommand sendCommand = command();
        boolean accepted = port.send(sendCommand);

        assertThat(accepted).isTrue();
        ArgumentCaptor<CreateNotificationFromTriggerCommand> commandCaptor =
                ArgumentCaptor.forClass(CreateNotificationFromTriggerCommand.class);
        verify(notificationService).createFromTriggerInCurrentTransaction(commandCaptor.capture());
        CreateNotificationFromTriggerCommand triggerCommand = commandCaptor.getValue();
        assertThat(triggerCommand.context()).isSameAs(sendCommand.context());
        assertThat(triggerCommand.triggerId()).isEqualTo("3001:1");
        assertThat(triggerCommand.triggerKey()).isEqualTo(MessageTriggerKey.event("verification.sms-code-requested", 1));
        assertThat(triggerCommand.bizType()).isEqualTo("channel_onboarding_application");
        assertThat(triggerCommand.bizId()).isEqualTo("draft-1");
        assertThat(triggerCommand.variables()).contains(
                Map.entry("code", "123456"),
                Map.entry("challengeId", "3001"),
                Map.entry("recipientHash", "phone-hash"),
                Map.entry("recipientMask", "157****2637")
        );
    }

    @Test
    void sendsNewTenantContextThroughNotificationTrigger() {
        NotificationApplicationService notificationService = mock(NotificationApplicationService.class);
        when(notificationService.createFromTriggerInCurrentTransaction(any()))
                .thenReturn(NotificationTriggerResult.created(newTenantRequestResult(
                        newTenantSmsDelivery(4003L)
                )));
        NotificationVerificationNotificationPort port = new NotificationVerificationNotificationPort(notificationService);

        SendVerificationCodeCommand sendCommand = newTenantCommand();
        boolean accepted = port.send(sendCommand);

        assertThat(accepted).isTrue();
        ArgumentCaptor<CreateNotificationFromTriggerCommand> commandCaptor =
                ArgumentCaptor.forClass(CreateNotificationFromTriggerCommand.class);
        verify(notificationService).createFromTriggerInCurrentTransaction(commandCaptor.capture());
        assertThat(commandCaptor.getValue().context().tenantContext().tenantId())
                .isEqualTo(2093184399095910402L);
        assertThat(commandCaptor.getValue().context().appContext().appId()).isEqualTo(1L);
        assertThat(commandCaptor.getValue().triggerKey())
                .isEqualTo(MessageTriggerKey.event("verification.sms-code-requested", 1));
    }

    @Test
    void usesChallengeIdWhenBusinessIdIsMissing() {
        NotificationApplicationService notificationService = mock(NotificationApplicationService.class);
        when(notificationService.createFromTriggerInCurrentTransaction(any()))
                .thenReturn(NotificationTriggerResult.created(requestResult(
                        smsDelivery(4001L)
                )));
        NotificationVerificationNotificationPort port = new NotificationVerificationNotificationPort(
                notificationService
        );

        boolean accepted = port.send(command(null));

        assertThat(accepted).isTrue();
        ArgumentCaptor<CreateNotificationFromTriggerCommand> commandCaptor =
                ArgumentCaptor.forClass(CreateNotificationFromTriggerCommand.class);
        verify(notificationService).createFromTriggerInCurrentTransaction(commandCaptor.capture());
        assertThat(commandCaptor.getValue().bizId()).isEqualTo("3001");
    }

    @Test
    void returnsFalseWhenNotificationRouteIsMissing() {
        NotificationApplicationService notificationService = mock(NotificationApplicationService.class);
        when(notificationService.createFromTriggerInCurrentTransaction(any())).thenReturn(NotificationTriggerResult.noMatch());
        NotificationVerificationNotificationPort port = new NotificationVerificationNotificationPort(
                notificationService
        );

        assertThat(port.send(command())).isFalse();
    }

    @Test
    void returnsFalseWhenNotificationRouteCreatesNoSmsDelivery() {
        NotificationApplicationService notificationService = mock(NotificationApplicationService.class);
        when(notificationService.createFromTriggerInCurrentTransaction(any()))
                .thenReturn(NotificationTriggerResult.created(requestResult()));
        NotificationVerificationNotificationPort port = new NotificationVerificationNotificationPort(
                notificationService
        );

        assertThat(port.send(command())).isFalse();
    }

    @Test
    void emailChallengeUsesEmailTriggerAndRequiresEmailDelivery() {
        NotificationApplicationService notificationService = mock(NotificationApplicationService.class);
        when(notificationService.createFromTriggerInCurrentTransaction(any()))
                .thenReturn(NotificationTriggerResult.created(requestResult(emailDelivery(4002L))));
        NotificationVerificationNotificationPort port = new NotificationVerificationNotificationPort(
                notificationService
        );

        boolean accepted = port.send(emailCommand());

        assertThat(accepted).isTrue();
        ArgumentCaptor<CreateNotificationFromTriggerCommand> captor =
                ArgumentCaptor.forClass(CreateNotificationFromTriggerCommand.class);
        verify(notificationService).createFromTriggerInCurrentTransaction(captor.capture());
        assertThat(captor.getValue().triggerKey().code()).isEqualTo("verification.email-code-requested");
    }

    private static MessageRequestResult requestResult(MessageDelivery... deliveries) {
        return new MessageRequestResult(
                MessageRequest.create(5001L, 1L, 1L, MessageRequestSource.EVENT, "3001:1", "verification.sms-code-requested", 6001L, MessageType.SECURITY, "channel_onboarding_application", "draft-1", "verification.sms-code-requested:3001:1", "{\"code\":\"123456\"}", "{\"recipients\":[],\"strategies\":[]}", "trace-grant", "GRANT", 1001L, null, Instant.parse("2026-07-27T10:00:00Z")),
                List.of(deliveries)
        );
    }

    private static MessageRequestResult newTenantRequestResult(MessageDelivery... deliveries) {
        return new MessageRequestResult(
                MessageRequest.create(5002L, 1L, 2093184399095910402L, MessageRequestSource.EVENT, "3002:1", "verification.sms-code-requested", 6002L, MessageType.SECURITY, "channel_onboarding_application", "2093256465807593473", "verification.sms-code-requested:3002:1", "{\"code\":\"123456\"}", "{\"recipients\":[],\"strategies\":[]}", "trace-new-tenant", "GRANT", 1002L, null, Instant.parse("2026-08-28T08:00:00Z")),
                List.of(deliveries)
        );
    }

    private static MessageDelivery smsDelivery(Long id) {
        return MessageDelivery.pending(
                id,
                1L,
                5001L,
                MessageChannel.SMS,
                2001L,
                "verification_sms_code",
                1,
                RecipientType.PHONE_NUMBER,
                "3001",
                "phone-hash",
                "157****2637",
                null,
                "验证码 123456",
                0,
                Instant.parse("2026-07-27T10:00:00Z")
        );
    }

    private static MessageDelivery newTenantSmsDelivery(Long id) {
        return MessageDelivery.pending(
                id,
                2093184399095910402L,
                5002L,
                MessageChannel.SMS,
                2002L,
                "verification_sms_code",
                1,
                RecipientType.PHONE_NUMBER,
                "3002",
                "new-tenant-phone-hash",
                "158****0616",
                null,
                "验证码 123456",
                0,
                Instant.parse("2026-08-28T08:00:00Z")
        );
    }

    private static MessageDelivery emailDelivery(Long id) {
        return MessageDelivery.pending(
                id,
                1L,
                5001L,
                MessageChannel.EMAIL,
                2001L,
                "verification_email_code",
                1,
                RecipientType.EMAIL_ADDRESS,
                "3001",
                "email-hash",
                "c***@example.com",
                null,
                "Verification code 123456",
                0,
                Instant.parse("2026-07-27T10:00:00Z")
        );
    }

    private static SendVerificationCodeCommand command() {
        return command("draft-1");
    }

    private static SendVerificationCodeCommand command(String bizId) {
        return new SendVerificationCodeCommand(
                grantContext(),
                3001L,
                VerificationChannel.SMS,
                SERVICE_REQUEST,
                "15755362637",
                "15755362637",
                "phone-hash",
                "157****2637",
                "123456",
                1,
                Map.of("code", "123456"),
                "channel_onboarding_application",
                bizId, Instant.parse("2026-07-27T10:10:00Z")
        );
    }

    private static SendVerificationCodeCommand emailCommand() {
        return new SendVerificationCodeCommand(
                grantContext(),
                3001L,
                VerificationChannel.EMAIL,
                SERVICE_REQUEST,
                "customer@example.com",
                "customer@example.com",
                "email-hash",
                "c***@example.com",
                "123456",
                1,
                Map.of("code", "123456"),
                "channel_onboarding_application",
                "draft-1", Instant.parse("2026-07-27T10:10:00Z")
        );
    }

    private static SendVerificationCodeCommand newTenantCommand() {
        return new SendVerificationCodeCommand(
                newTenantGrantContext(),
                3002L,
                VerificationChannel.SMS,
                SERVICE_REQUEST,
                "15850570616",
                "15850570616",
                "new-tenant-phone-hash",
                "158****0616",
                "123456",
                1,
                Map.of("code", "123456"),
                "channel_onboarding_application",
                "2093256465807593473", Instant.parse("2026-07-27T10:10:00Z")
        );
    }

    private static SecurityContext grantContext() {
        return new SecurityContext(
                new TenantContext(1L, "grant", "GRANT", "Grant", 0L),
                new AppContext(1L, "app-one", "App One", 0L),
                new io.saasforge.security.SecurityActor(PrincipalType.GRANT, 1001L, "Grant", null),
                Set.of(),
                Set.of("verification:sms:create"),
                List.of(),
                null,
                Set.of(),
                Set.of(),
                "trace-grant",
                AuthenticationMethod.BEARER
        );
    }

    private static SecurityContext newTenantGrantContext() {
        return new SecurityContext(
                new TenantContext(2093184399095910402L, "new-tenant", "GRANT", "New Tenant", 0L),
                new AppContext(1L, "app-one", "App One", 0L),
                new io.saasforge.security.SecurityActor(PrincipalType.GRANT, 1002L, "New Tenant Grant", null),
                Set.of(),
                Set.of("verification:sms:create"),
                List.of(),
                null,
                Set.of(),
                Set.of(),
                "trace-new-tenant",
                AuthenticationMethod.BEARER
        );
    }
}
