package io.saasforge.notification.adapter.binding;

import io.saasforge.metadata.MetadataScope;

import io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort;
import io.saasforge.metadata.installation.NativeMetadataOwner;
import io.saasforge.notification.adapter.channel.dingtalk.DingTalkRobotMessageChannelPort;
import io.saasforge.notification.domain.MessageChannel;
import io.saasforge.notification.domain.MessageChannelAccount;
import io.saasforge.notification.domain.MessageChannelAccountStatus;
import io.saasforge.notification.port.DingTalkRobotCredentialPort;
import io.saasforge.notification.port.NotificationRepository;
import io.saasforge.security.AppContext;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityActor;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.Test;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class OwnedNotificationProviderBindingTest {
    @Test void nativeDingTalkSelectionUsesTheTargetTenantAndRechecksItsRightsWithoutReplacingTheCaller() {
        var repository = mock(NotificationRepository.class);
        var credentials = mock(DingTalkRobotCredentialPort.class);
        var channel = mock(DingTalkRobotMessageChannelPort.class);
        when(channel.channel()).thenReturn(MessageChannel.DINGTALK);
        when(channel.providerCode()).thenReturn("controlled-dingtalk-runtime");
        var authorization = mock(MetadataOwnerAuthorizationPort.class);
        var catalog = new ConfiguredNotificationProviderBindingCatalog(repository, credentials, List.of(channel), List.of(),
                null, null, null, authorization);
        var original = new SecurityContext(new TenantContext(11L,"operation","INTERNAL","Operation",1),
                new AppContext(21L,"saasforge","SaaSForge",1),new SecurityActor(PrincipalType.SYS_USER,31L,"Operator","INTERNAL"),
                Set.of(),Set.of("notification:message:read"),List.of(),"owner-test");
        var owner = new NativeMetadataOwner(MetadataScope.TENANT,21L,17L);
        var account = new MessageChannelAccount(41L,21L,17L,MessageChannel.DINGTALK,"target-room","Room",null,null,0,
                MessageChannelAccountStatus.ENABLED,"{}","secret://target",null,null,null,null,Instant.EPOCH,Instant.EPOCH,2L);
        when(repository.findChannelAccountByProviderCode(21L,17L,MessageChannel.DINGTALK,"target-room")).thenReturn(Optional.of(account));
        when(repository.findChannelAccounts(eq(21L),eq(17L),eq(MessageChannel.DINGTALK),anyString(),any(),anyInt(),anyInt()))
                .thenReturn(List.of(account));
        when(repository.countChannelAccounts(21L,17L,MessageChannel.DINGTALK,"",MessageChannelAccountStatus.ENABLED)).thenReturn(1L);
        when(credentials.readyPolicy(account)).thenReturn(
                new io.saasforge.notification.port.DingTalkRobotCredentialPort.NativePolicy(1L, "41:2", "a".repeat(64)));
        assertThat(catalog.findExact(original,owner,MessageChannel.DINGTALK,owner,"target-room","41:2")).isPresent();
        assertThat(catalog.candidates(original,owner,MessageChannel.DINGTALK,0,20,"").items())
                .extracting(io.saasforge.notification.port.NotificationProviderBindingCatalog.Definition::owner)
                .containsExactly(new NativeMetadataOwner(MetadataScope.GLOBAL, null, null), owner);
        verify(authorization,org.mockito.Mockito.atLeastOnce()).requireAllowed(original,owner,"notification:message:read");
        assertThat(original.tenantId()).isEqualTo(11L);
        doThrow(new IllegalArgumentException("METADATA_OWNER_ACCESS_DENIED")).when(authorization)
                .requireAllowed(original,owner,"notification:message:read");
        assertThatThrownBy(() -> catalog.findExact(original,owner,MessageChannel.DINGTALK,owner,"target-room","41:2"))
                .hasMessage("METADATA_OWNER_ACCESS_DENIED");
    }
}
