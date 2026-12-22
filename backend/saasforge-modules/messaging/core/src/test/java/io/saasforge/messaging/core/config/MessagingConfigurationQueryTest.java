package io.saasforge.messaging.core.config;

import io.saasforge.metadata.MetadataOwner;
import io.saasforge.messaging.core.MessageBrokerType;
import io.saasforge.messaging.core.MessagingNodeIdentity;
import io.saasforge.messaging.core.MessagingSubscriptionObservation;
import io.saasforge.messaging.core.SubscriptionNodeState;
import io.saasforge.messaging.core.config.service.MessagingConfigurationQueryService;
import io.saasforge.messaging.port.config.MessagingBindingRepository;
import io.saasforge.messaging.port.config.MessagingConfigurationReadRepository;
import io.saasforge.messaging.port.config.MessagingConnectionRepository;
import io.saasforge.messaging.port.config.MessagingSubscriptionRepository;
import io.saasforge.security.AppContext;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityActor;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.SecurityRoles;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.Test;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class MessagingConfigurationQueryTest {
    private final MetadataOwner owner=MetadataOwner.app(11L);
    private final MessagingConnectionRepository connections=mock(MessagingConnectionRepository.class);
    private final MessagingBindingRepository bindings=mock(MessagingBindingRepository.class);
    private final MessagingSubscriptionRepository subscriptions=mock(MessagingSubscriptionRepository.class);
    private final MessagingConfigurationReadRepository reads=mock(MessagingConfigurationReadRepository.class);
    private final Clock clock=Clock.fixed(Instant.ofEpochSecond(1000),ZoneOffset.UTC);
    private final MessagingConfigurationQueryService service=new MessagingConfigurationQueryService(connections,bindings,subscriptions,reads,clock,Duration.ofSeconds(60));
    private SecurityContext security(boolean allowed) {
        return new SecurityContext(new TenantContext(1L,"admin","ADMIN","Admin",1L),new AppContext(11L,"app-11","App",1L),
                new SecurityActor(PrincipalType.SYS_USER,9001L,"Maintainer","INTERNAL"),allowed?Set.of(SecurityRoles.SUPER_ADMIN):Set.of(),Set.of(),List.of(),"query");
    }
    @Test void exactOwnerAndPermissionAreCheckedBeforeAnyHistoryOrReferenceRead() {
        assertThatThrownBy(() -> service.actions(security(false),owner,MessagingResourceKind.CONNECTION,301L,1,20)).isInstanceOf(RuntimeException.class);
        assertThatThrownBy(() -> service.references(security(true),MetadataOwner.app(22L),MessagingResourceKind.CONNECTION,301L)).isInstanceOf(RuntimeException.class);
        assertThatThrownBy(() -> service.draining(security(false),owner,301L)).isInstanceOf(RuntimeException.class);
        assertThatThrownBy(() -> service.draining(security(true),MetadataOwner.app(22L),301L)).isInstanceOf(RuntimeException.class);
        verifyNoInteractions(connections,bindings,subscriptions,reads);
    }
    @Test void ownedRootMustExistBeforeItsHistoryOrReferencesCanBeRead() {
        when(connections.find(owner,301L)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.actions(security(true),owner,MessagingResourceKind.CONNECTION,301L,1,20)).isInstanceOf(RuntimeException.class);
        assertThatThrownBy(() -> service.references(security(true),owner,MessagingResourceKind.CONNECTION,301L)).isInstanceOf(RuntimeException.class);
        verifyNoInteractions(reads);
        when(connections.find(owner,301L)).thenReturn(Optional.of(new MessagingConnection(301L,owner,"query","Query",MessageBrokerType.KAFKA,
                MessagingConfigurationStatus.DISABLED,null,1,0,9001L,Instant.EPOCH,9001L,Instant.EPOCH)));
        when(reads.actions(any(),any(),any(),anyInt(),anyInt())).thenReturn(new MessagingPage<>(List.of(),0,1,20));
        service.actions(security(true),owner,MessagingResourceKind.CONNECTION,301L,1,20);
        verify(reads).actions(owner,MessagingResourceKind.CONNECTION,301L,1,20);
    }
    @Test void desiredActiveDoesNotTurnAStaleNodeHeartbeatIntoRunning() {
        when(subscriptions.find(owner,301L)).thenReturn(Optional.of(new MessagingSubscription(301L,owner,"worker","Worker","workers",
                MessagingConfigurationStatus.ACTIVE,302L,1,0,9001L,Instant.EPOCH,9001L,Instant.EPOCH)));
        var node=new MessagingNodeIdentity(1L,"node","boot","workers");
        var observation=new MessagingSubscriptionObservation(401L,owner,301L,302L,node,SubscriptionNodeState.RUNNING,null,Instant.EPOCH,Instant.EPOCH);
        when(reads.observations(owner,301L,1,20)).thenReturn(new MessagingPage<>(List.of(observation),1,1,20));
        var result=service.observations(security(true),owner,301L,1,20);
        assertThat(result.items().getFirst().effectiveStatus()).isEqualTo("STALE");
        assertThat(result.items().getFirst().observation().state()).isEqualTo(SubscriptionNodeState.RUNNING);
    }
}
