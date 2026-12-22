package io.saasforge.app.metadatarelease.adapter.binding;

import io.saasforge.metadata.MetadataOwner;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort;
import io.saasforge.metadata.installation.NativeMetadataOwner;
import io.saasforge.metadatarelease.core.json.PortableArtifactJson;
import io.saasforge.metadatarelease.core.model.BindingScope;
import io.saasforge.metadatarelease.core.model.EnvironmentRequirement;
import io.saasforge.metadatarelease.core.model.ReleaseAccess;
import io.saasforge.messaging.core.MessageBrokerType;
import io.saasforge.messaging.core.MessageChannel;
import io.saasforge.messaging.core.MessageDestination;
import io.saasforge.messaging.core.MessagePublishMode;
import io.saasforge.messaging.core.MessageTargetReference;
import io.saasforge.messaging.core.MessagingTargetResolver;
import io.saasforge.messaging.core.ResolvedMessageTarget;
import io.saasforge.messaging.core.config.KafkaConnectionSettings;
import io.saasforge.messaging.port.config.MessagingBindingUseCatalog;
import io.saasforge.security.AppContext;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityActor;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.Test;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class MqRuleReferenceBindingProviderTest {
    private final MessagingBindingUseCatalog catalog = mock(MessagingBindingUseCatalog.class);
    private final MessagingTargetResolver targets = mock(MessagingTargetResolver.class);
    private final MetadataOwnerAuthorizationPort owners = mock(MetadataOwnerAuthorizationPort.class);
    private final PortableArtifactJson json = new PortableArtifactJson();
    private final MqRuleReferenceBindingProvider provider = new MqRuleReferenceBindingProvider(catalog,targets,owners,json);
    private final SecurityContext context = new SecurityContext(new TenantContext(1L,"fixture","ORGANIZATION","Fixture",1),new AppContext(11L,"fixture","Fixture",1),
            new SecurityActor(PrincipalType.SYS_USER,7L,"Operator","INTERNAL"),Set.of(),Set.of("messaging:binding:use"),List.of(),"binding");
    private BindingScope scope() {
        var access = mock(ReleaseAccess.class); when(access.appId()).thenReturn(11L); when(access.securityContext()).thenReturn(context);
        var owner = new NativeMetadataOwner(MetadataScope.APP,11L,null);
        when(owners.requireAllowed(any(),any(),any())).thenAnswer(call -> new MetadataOwnerAuthorizationPort.Authorization(call.getArgument(1),null,false));
        return new BindingScope(access,owner,"metadata-release:binding:read");
    }
    private String contract() { return json.canonicalJson(Map.of("channel","async-job","publishMode","RELIABLE_OUTBOX")); }
    private EnvironmentRequirement requirement() {
        String value = json.canonicalJson(Map.of("schemaVersion",1,"namespace",provider.namespace(),"schemaDigest",json.digest(contract())));
        return new EnvironmentRequirement("mq-target","BUSINESS_REFERENCE",value,json.digest(value));
    }
    @Test void anAuthorizedTargetCanBeInstalledWithoutAnEnvironmentModeSwitch() {
        var scope = scope();
        when(catalog.find(context,"async-job","target-jobs")).thenReturn(Optional.of(new MessagingBindingUseCatalog.Target("target-jobs","Target jobs","KAFKA","jobs")));
        var reference = new MessageTargetReference(MetadataOwner.app(11L),31L,21L,22L);
        when(targets.inspectNamed(any(),any(),any())).thenReturn(new ResolvedMessageTarget(reference,new MessageChannel("async-job",MessageBrokerType.KAFKA,MessagePublishMode.RELIABLE_OUTBOX,new MessageDestination(Map.of("topic","jobs"))),MetadataOwner.app(11L),
                new KafkaConnectionSettings(List.of("fixture:9092"),"PLAINTEXT","NONE",Duration.ofSeconds(3))));

        assertThat(provider.nativeValue(scope,requirement(),"target-jobs",contract()).textValue()).isEqualTo("target-jobs");
    }
    @Test void onlyAnAuthorizedTargetEnvironmentCodeCanBeAttachedAndItsExactCurrentReferenceIsEvidence() {
        var scope = scope();
        when(catalog.find(context,"async-job","target-jobs")).thenReturn(Optional.of(new MessagingBindingUseCatalog.Target("target-jobs","Target jobs","KAFKA","jobs")));
        var reference = new MessageTargetReference(MetadataOwner.app(11L),31L,21L,22L);
        when(targets.inspectNamed(any(),any(),any())).thenReturn(new ResolvedMessageTarget(reference,new MessageChannel("async-job",MessageBrokerType.KAFKA,MessagePublishMode.RELIABLE_OUTBOX,new MessageDestination(Map.of("topic","jobs"))),MetadataOwner.app(11L),
                new KafkaConnectionSettings(List.of("fixture:9092"),"PLAINTEXT","NONE",Duration.ofSeconds(3))));
        assertThat(provider.nativeValue(scope,requirement(),"target-jobs",contract()).textValue()).isEqualTo("target-jobs");
        assertThat(provider.resolve(scope,requirement(),"target-jobs").orElseThrow().targetConfigRevision()).hasSize(64);
        assertThat(provider.resolve(scope,requirement(),"missing-source-code")).isEmpty();
        assertThatThrownBy(() -> provider.nativeValue(scope,requirement(),"missing-source-code",contract())).isInstanceOf(IllegalArgumentException.class);
        when(catalog.find(context,"async-job","target-jobs")).thenThrow(new IllegalArgumentException("MQ_CONFIGURATION_FORBIDDEN"));
        assertThatThrownBy(() -> provider.resolve(scope,requirement(),"target-jobs")).hasMessageContaining("FORBIDDEN");
    }
}
