package io.saasforge.messaging.core.config;

import io.saasforge.metadata.MetadataOwner;
import io.saasforge.messaging.core.ConnectionAccess;
import io.saasforge.messaging.core.MessageBrokerType;
import io.saasforge.messaging.core.MessagingProbeRegistry;
import io.saasforge.messaging.core.config.service.MessagingConfigurationInspectionService;
import io.saasforge.messaging.port.BrokerClientFactory;
import io.saasforge.messaging.port.BrokerProbeHandle;
import io.saasforge.messaging.port.config.MessagingConnectionRepository;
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
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class MessagingConfigurationInspectionTest {
    private final MetadataOwner owner=MetadataOwner.app(11L);
    private final MessagingConnectionRepository connections=mock(MessagingConnectionRepository.class);
    private final BrokerClientFactory factory=mock(BrokerClientFactory.class);
    private final BrokerProbeHandle handle=mock(BrokerProbeHandle.class);
    private final Clock clock=Clock.fixed(Instant.EPOCH,ZoneOffset.UTC);
    private MessagingConfigurationInspectionService service() {
        when(factory.brokerType()).thenReturn(MessageBrokerType.KAFKA);
        when(factory.openProbe(any())).thenReturn(handle);
        return new MessagingConfigurationInspectionService(connections,List.of(factory),clock,null,new MessagingProbeRegistry(1));
    }
    private SecurityContext context(boolean allowed) {
        return new SecurityContext(new TenantContext(1L,"admin","ADMIN","Admin",1L),new AppContext(11L,"app-11","App",1L),
                new SecurityActor(PrincipalType.SYS_USER,9001L,"Maintainer","INTERNAL"),allowed?Set.of(SecurityRoles.SUPER_ADMIN):Set.of(),Set.of(),List.of(),"probe");
    }
    private void configured() {
        when(connections.find(owner,301L)).thenReturn(Optional.of(new MessagingConnection(301L,owner,"probe","Probe",MessageBrokerType.KAFKA,
                MessagingConfigurationStatus.DISABLED,null,1,0,9001L,Instant.EPOCH,9001L,Instant.EPOCH)));
        when(connections.findRevision(owner,302L)).thenReturn(Optional.of(new MessagingConnectionRevision(302L,owner,301L,1,
                new KafkaConnectionSettings(List.of("localhost:9092"),"PLAINTEXT","NONE",Duration.ofSeconds(1)),null,9001L,Instant.EPOCH)));
    }
    @Test void probesTheSelectedDraftRevisionOutsideAnyConfigurationMutation() {
        configured();var result=service().probe(context(true),owner,301L,302L);
        assertThat(result.connected()).isTrue();assertThat(result.checkedAt()).isEqualTo(Instant.EPOCH);
        verify(factory).openProbe(argThat(access -> access.connectionId().equals(301L)&&access.revisionId().equals(302L)
                &&access.withMaterial(java.util.function.Function.identity()).equals(BrokerCredentials.none())));
        verify(handle).check();
        verify(handle).close();
    }
    @Test void failureResultsNeverEchoSdkMessagesOrSecrets() {
        configured();doThrow(new IllegalStateException("secret-from-sdk-and-endpoint")).when(handle).check();
        var result=service().probe(context(true),owner,301L,302L);
        assertThat(result.connected()).isFalse();assertThat(result.errorCode()).isEqualTo("MESSAGING_CONNECTION_PROBE_FAILED");
        assertThat(result.toString()).doesNotContain("secret-from-sdk");
    }
    @Test void probingRequiresAuthorizationAndTheExactOwnerAndParentRevision() {
        var service=service();
        assertThatThrownBy(() -> service.probe(context(false),owner,301L,302L)).isInstanceOf(RuntimeException.class);
        assertThatThrownBy(() -> service.probe(context(true),MetadataOwner.app(22L),301L,302L)).isInstanceOf(RuntimeException.class);
        verifyNoInteractions(connections);
        configured();
        when(connections.findRevision(owner,302L)).thenReturn(Optional.of(new MessagingConnectionRevision(302L,owner,999L,1,
                new KafkaConnectionSettings(List.of("localhost:9092"),"PLAINTEXT","NONE",Duration.ofSeconds(1)),null,9001L,Instant.EPOCH)));
        assertThatThrownBy(() -> service.probe(context(true),owner,301L,302L)).isInstanceOf(RuntimeException.class);
        org.mockito.Mockito.verify(factory,org.mockito.Mockito.never()).openProbe(any());
    }

    @Test void missingRetryOwnerFailsBeforePreparingAnyNativeProbe() {
        configured();
        when(factory.brokerType()).thenReturn(MessageBrokerType.KAFKA);
        var inspection = new MessagingConfigurationInspectionService(connections,List.of(factory),clock,null,null);
        assertThat(inspection.probe(context(true),owner,301L,302L).errorCode()).isEqualTo("MESSAGING_CONNECTION_PROBE_FAILED");
        org.mockito.Mockito.verify(factory,org.mockito.Mockito.never()).openProbe(any(ConnectionAccess.class));
    }
}
