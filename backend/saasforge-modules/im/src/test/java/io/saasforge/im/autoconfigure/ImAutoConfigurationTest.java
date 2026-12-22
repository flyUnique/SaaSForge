package io.saasforge.im.autoconfigure;

import io.saasforge.im.application.ImMessageService;
import io.saasforge.im.application.ImDispatchService;
import io.saasforge.im.application.ImDeliveryService;
import io.saasforge.im.port.ImContentCodec;
import io.saasforge.im.port.ImAttachmentPort;
import io.saasforge.im.port.ImAuthorizationPort;
import io.saasforge.im.port.ImIdentityPort;
import io.saasforge.im.port.ImConfigurationRepository;
import io.saasforge.im.port.ImConversationRepository;
import io.saasforge.im.port.ImDispatchRepository;
import io.saasforge.im.port.ImDeliveryRepository;
import io.saasforge.im.port.ImMessageRepository;
import io.saasforge.im.port.ImActionRepository;
import io.saasforge.im.port.ImWorkSchedulingPort;
import io.saasforge.im.application.ImConfigurationService;
import io.saasforge.im.core.ImChannelType;
import io.saasforge.im.port.ImChannelCredentials;
import io.saasforge.im.port.ImDeliveryPort;
import io.saasforge.security.AppContext;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityActor;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.mock;

class ImAutoConfigurationTest {
    private ApplicationContextRunner runtime() {
        return new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(ImFoundationAutoConfiguration.class,
                        ImApplicationAutoConfiguration.class, ImDispatchAutoConfiguration.class))
                .withBean("imTransactions", ImTransactions.class, () -> new ImTransactions(
                        org.springframework.transaction.support.TransactionOperations.withoutTransaction()))
                .withBean(ImIdentityPort.class, () -> mock(ImIdentityPort.class))
                .withBean(ImAuthorizationPort.class, () -> mock(ImAuthorizationPort.class))
                .withBean(ImAttachmentPort.class, () -> mock(ImAttachmentPort.class))
                .withBean(ImContentCodec.class, () -> new io.saasforge.im.adapter.json.JsonImContentCodec(new tools.jackson.databind.json.JsonMapper()))
                .withBean(ImConfigurationRepository.class, () -> mock(ImConfigurationRepository.class))
                .withBean(ImConversationRepository.class, () -> mock(ImConversationRepository.class))
                .withBean(ImDispatchRepository.class, () -> mock(ImDispatchRepository.class))
                .withBean(ImDeliveryRepository.class, () -> mock(ImDeliveryRepository.class))
                .withBean(ImActionRepository.class, () -> mock(ImActionRepository.class))
                .withBean(ImMessageRepository.class, () -> mock(ImMessageRepository.class));
    }

    @Test
    void messageAcceptanceRequiresAnExplicitDurableScheduler() {
        runtime().run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context).doesNotHaveBean(ImMessageService.class);
        });
        runtime().withBean(ImWorkSchedulingPort.class, () -> mock(ImWorkSchedulingPort.class))
                .run(context -> assertThat(context).hasNotFailed().hasSingleBean(ImMessageService.class));
    }

    @Test
    void dispatchAndDeliveryUseTheRequiredCurrentAuthorizationAccess() {
        runtime().withConfiguration(AutoConfigurations.of(ImDeliveryAutoConfiguration.class))
                .withBean(ImWorkSchedulingPort.class, () -> mock(ImWorkSchedulingPort.class))
                .withBean(io.saasforge.im.port.ImAgentPort.class,
                        () -> mock(io.saasforge.im.port.ImAgentPort.class))
                .withBean(io.saasforge.im.port.ImDeliveryPort.class,
                        () -> mock(io.saasforge.im.port.ImDeliveryPort.class))
                .run(context -> {
                    assertThat(context).hasNotFailed().hasSingleBean(ImDispatchService.class)
                            .hasSingleBean(ImDeliveryService.class);
                    var access = context.getBean(io.saasforge.im.application.ImAccess.class);
                    assertThat(org.springframework.test.util.ReflectionTestUtils.getField(
                            context.getBean(ImDispatchService.class), "access")).isSameAs(access);
                    assertThat(org.springframework.test.util.ReflectionTestUtils.getField(
                            context.getBean(ImDeliveryService.class), "access")).isSameAs(access);
                });
    }

    @Test
    void managedPortIsUsedForSignedChannelCreationAndActualDeliveryAssembly() {
        var credentials = mock(ImChannelCredentials.class);
        channelsAndDelivery().withBean(ImChannelCredentials.class, () -> credentials).run(context -> {
            assertThat(context).hasNotFailed().hasSingleBean(ImConfigurationService.class).hasSingleBean(ImDeliveryService.class);
            var repository = context.getBean(ImConfigurationRepository.class);
            when(repository.insertChannel(any())).thenReturn(1);
            var manager = manager();
            var selection = new ImChannelCredentials.Selection(101L, 102L);
            var channel = context.getBean(ImConfigurationService.class).create(manager,
                    new ImConfigurationService.CreateChannel(ImChannelType.SIGNED_HTTP, 501L, "main",
                            "https://receiver.example/im", false, selection));
            verify(credentials).bind(manager, channel, selection);
            assertThat(org.springframework.test.util.ReflectionTestUtils.getField(
                    context.getBean(ImDeliveryService.class), "credentials")).isSameAs(credentials);
        });
    }

    @Test
    void missingManagedPortAssemblesNativeOnlyChannelManagementAndDelivery() {
        channelsAndDelivery().run(context -> {
            assertThat(context).hasNotFailed().hasSingleBean(ImConfigurationService.class).hasSingleBean(ImDeliveryService.class)
                    .doesNotHaveBean(ImChannelCredentials.class);
            var repository = context.getBean(ImConfigurationRepository.class);
            when(repository.insertChannel(any())).thenReturn(1);
            var service = context.getBean(ImConfigurationService.class);
            var nativeChannel = service.create(manager(), new ImConfigurationService.CreateChannel(
                    ImChannelType.NATIVE, 501L, "main", null, true, null));
            assertThat(nativeChannel.type()).isEqualTo(ImChannelType.NATIVE);
            assertThatThrownBy(() -> service.create(manager(), new ImConfigurationService.CreateChannel(
                    ImChannelType.SIGNED_HTTP, 501L, "main", "https://receiver.example/im", false,
                    new ImChannelCredentials.Selection(101L, 102L)))).hasMessage("IM_CHANNEL_CREDENTIAL_UNAVAILABLE");
            assertThat(org.springframework.test.util.ReflectionTestUtils.getField(
                    context.getBean(ImDeliveryService.class), "credentials")).isNull();
        });
    }

    private ApplicationContextRunner channelsAndDelivery() {
        return runtime().withConfiguration(AutoConfigurations.of(ImDeliveryAutoConfiguration.class))
                .withBean(ImWorkSchedulingPort.class, () -> mock(ImWorkSchedulingPort.class))
                .withBean(ImDeliveryPort.class, () -> mock(ImDeliveryPort.class));
    }

    private static SecurityContext manager() {
        return new SecurityContext(new TenantContext(11L, "tenant", "BUSINESS", "Tenant", 1L),
                new AppContext(22L, "im", "IM", 1L), Set.of(11L),
                new SecurityActor(PrincipalType.SYS_USER, 33L, "Operator", "INTERNAL"),
                Set.of(), Set.of(), List.of(), null, Set.of(), Set.of(), "im-config-test",
                AuthenticationMethod.BEARER, 44L);
    }

    @Test
    void missingRequiredPortsDoNotCreatePermissiveRuntime() {
        new ApplicationContextRunner().withConfiguration(AutoConfigurations.of(ImFoundationAutoConfiguration.class,
                ImPersistenceAutoConfiguration.class, ImApplicationAutoConfiguration.class,
                ImDispatchAutoConfiguration.class, ImDeliveryAutoConfiguration.class)).run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context).hasBean("imClock").hasBean("imIds");
            assertThat(context).doesNotHaveBean(ImMessageService.class).doesNotHaveBean(ImDispatchService.class)
                    .doesNotHaveBean(io.saasforge.im.application.ImSubmissionGuard.class).doesNotHaveBean(ImDeliveryService.class).doesNotHaveBean(ImContentCodec.class);
        });
    }
}
