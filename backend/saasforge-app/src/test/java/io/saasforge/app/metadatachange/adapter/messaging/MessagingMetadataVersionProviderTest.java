package io.saasforge.app.metadatachange.adapter.messaging;

import io.saasforge.metadata.MetadataOwner;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.metadatachange.core.MetadataIdentity;
import io.saasforge.metadatachange.core.MetadataSnapshotCodec;
import io.saasforge.messaging.core.MessageBrokerType;
import io.saasforge.messaging.core.config.KafkaConnectionSettings;
import io.saasforge.messaging.core.config.MessagingConfigurationStatus;
import io.saasforge.messaging.core.config.MessagingConnection;
import io.saasforge.messaging.core.config.MessagingConnectionRevision;
import io.saasforge.messaging.core.config.MessagingPage;
import io.saasforge.messaging.core.config.MessagingResourceKind;
import io.saasforge.messaging.port.config.MessagingBindingRepository;
import io.saasforge.messaging.port.config.MessagingConnectionRepository;
import io.saasforge.messaging.port.config.MessagingSubscriptionRepository;
import io.saasforge.security.AppContext;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityActor;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.SecurityRoles;
import io.saasforge.security.TenantContext;
import io.saasforge.security.crypto.EncryptedCredential;
import org.junit.jupiter.api.Test;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class MessagingMetadataVersionProviderTest {
    private final MessagingConnectionRepository connections=mock(MessagingConnectionRepository.class);
    private final MessagingBindingRepository bindings=mock(MessagingBindingRepository.class);
    private final MessagingSubscriptionRepository subscriptions=mock(MessagingSubscriptionRepository.class);
    private final io.saasforge.cache.core.CacheLoadCoordinator loads=new io.saasforge.cache.core.CacheLoadCoordinator(4,Duration.ofSeconds(2));
    private MessagingMetadataProjectionCache projections() {
        var clock=java.time.Clock.systemUTC();
        var gateway=new io.saasforge.cache.core.DefaultCacheGateway("provider-test",(scene,scope) -> new io.saasforge.cache.core.ResolvedCachePolicy(
                new io.saasforge.cache.core.CachePolicy(io.saasforge.cache.core.CacheMode.LOCAL,Duration.ofSeconds(30),Duration.ofSeconds(60),Duration.ZERO,100,1048576,262144,true),"local"),
                new io.saasforge.cache.adapter.caffeine.CaffeineCacheLayer(clock,1048576),null,loads,new io.saasforge.cache.adapter.transaction.SpringCacheReadGuard(),clock);
        return new MessagingMetadataProjectionCache(new io.saasforge.cache.adapter.metadata.NativeMetadataContentCache(gateway));
    }
    @org.junit.jupiter.api.AfterEach void closeLoads() { loads.close(); }
    private final MessagingMetadataVersionProvider provider=new MessagingMetadataVersionProvider(MessagingResourceKind.CONNECTION,connections,bindings,subscriptions,
            new MetadataSnapshotCodec(),projections());
    private SecurityContext context(Long app,boolean allowed) {
        return new SecurityContext(new TenantContext(1L,"admin","ADMIN","Admin",1L),new AppContext(app,"app-"+app,"App",1L),
                new SecurityActor(PrincipalType.SYS_USER,9001L,"Maintainer","INTERNAL"),allowed?Set.of(SecurityRoles.SUPER_ADMIN):Set.of(),Set.of(),List.of(),"history");
    }
    private MetadataIdentity identity(MetadataOwner owner) { return new MetadataIdentity(owner.scope(),owner.appId(),"MESSAGING_CONNECTION","primary"); }
    private void configure(MetadataOwner owner,Long id,Long revision,String endpoint,MessagingConfigurationStatus status) {
        var root=new MessagingConnection(id,owner,"primary","Current name",MessageBrokerType.KAFKA,status,revision,1,1,9001L,Instant.EPOCH,9001L,Instant.EPOCH);
        var row=new MessagingConnectionRevision(revision,owner,id,1,new KafkaConnectionSettings(List.of(endpoint),"SASL_SSL","PLAIN",Duration.ofSeconds(3)),
                new EncryptedCredential("private-ciphertext","private-nonce","v1"),9001L,Instant.EPOCH);
        when(connections.findByCode(owner,"primary")).thenReturn(Optional.of(root));
        when(connections.findRevision(owner,revision)).thenReturn(Optional.of(row));
        when(connections.revisions(owner,id,1,20)).thenReturn(new MessagingPage<>(List.of(row),1,1,20));
    }
    @Test void nativeHistoryUsesTheOwnedImmutableRevisionAndNeverIncludesCredentialMaterialOrCurrentNames() {
        var owner=MetadataOwner.app(11L);configure(owner,301L,302L,"cluster-a:9092",MessagingConfigurationStatus.ACTIVE);
        var result=provider.get(context(11L,true),identity(owner),302L);
        assertThat(result.id()).isEqualTo(302L);assertThat(result.changedBy()).isEqualTo(9001L);assertThat(result.effective()).isTrue();
        assertThat(result.snapshot().canonicalJson()).contains("cluster-a:9092","credentialConfigured").doesNotContain("private-ciphertext","private-nonce","Current name");
        assertThat(provider.list(context(11L,true),identity(owner),1,20).items()).containsExactly(result);
        assertThat(provider.canRestore(result)).isFalse();
        configure(owner,301L,302L,"cluster-a:9092",MessagingConfigurationStatus.DISABLED);
        assertThat(provider.get(context(11L,true),identity(owner),302L).effective()).isFalse();
        assertThatThrownBy(() -> provider.get(context(11L,false),identity(owner),302L)).isInstanceOf(RuntimeException.class);
    }
    @Test void twoAppAndExplicitGlobalNamespacesCannotReadOneAnothersRevision() {
        configure(MetadataOwner.app(11L),301L,302L,"cluster-a:9092",MessagingConfigurationStatus.ACTIVE);
        configure(MetadataOwner.app(22L),401L,402L,"cluster-b:9092",MessagingConfigurationStatus.ACTIVE);
        configure(MetadataOwner.global(),501L,502L,"cluster-global:9092",MessagingConfigurationStatus.ACTIVE);
        assertThat(provider.get(context(22L,true),identity(MetadataOwner.app(22L)),402L).snapshot().canonicalJson()).contains("cluster-b:9092").doesNotContain("cluster-a:9092");
        assertThat(provider.get(context(11L,true),identity(MetadataOwner.global()),502L).snapshot().canonicalJson()).contains("cluster-global:9092");
        assertThatThrownBy(() -> provider.get(context(11L,true),identity(MetadataOwner.app(22L)),402L)).isInstanceOf(RuntimeException.class);
        assertThatThrownBy(() -> provider.get(context(11L,true),identity(MetadataOwner.app(11L)),402L)).isInstanceOf(RuntimeException.class);
        assertThat(provider.runtimeSupport().scopes()).containsExactlyInAnyOrder(MetadataScope.APP,MetadataScope.GLOBAL);
    }
}
