package io.saasforge.metadatarelease.core.application;

import io.saasforge.metadata.MetadataScope;

import io.saasforge.metadata.installation.NativeMetadataOwner;
import io.saasforge.metadata.installation.NativeMetadataRevision;
import io.saasforge.metadatarelease.core.json.PortableArtifactJson;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.AbsentHead;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.Action;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.AppliedItem;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.ExistingHead;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.ItemPlan;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.NativeDependency;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.NativeVersion;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.ResourceKey;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.RevertItemPlan;
import io.saasforge.metadatarelease.core.model.ArtifactKey;
import io.saasforge.metadatarelease.core.model.ArtifactRef;
import io.saasforge.metadatarelease.core.model.MetadataTypeDescriptor.PreparationMode;
import io.saasforge.metadatarelease.core.model.PreparedArtifact;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class MetadataRevertPlannerTest {
    private final MetadataRevertPlanner planner = new MetadataRevertPlanner();
    private final NativeMetadataOwner owner = new NativeMetadataOwner(MetadataScope.APP,1L,null);
    private final PortableArtifactJson json = new PortableArtifactJson();
    private final String digest = "a".repeat(64);

    @Test void withdrawsConsumersBeforeProvidersEvenWhenInputHasProviderFirst() {
        var provider = applied("provider",List.of());
        var consumer = applied("consumer",List.of(provider.plan().preparation()));
        var first = new RevertItemPlan(provider,provider.after(),new AbsentHead(provider.plan().key()),List.of(),true,digest,List.of());
        var second = new RevertItemPlan(consumer,consumer.after(),new AbsentHead(consumer.plan().key()),List.of(),true,digest,List.of());
        assertThat(planner.order(List.of(first,second))).containsExactly(second,first);
    }

    @Test void restoresAccordingToTheOldDependencyGraphInsteadOfReversingTheApplicationOrder() {
        var provider = applied("z-provider",List.of());
        var consumer = applied("a-consumer",List.of());
        var restored = new NativeDependency(provider.plan().key(),101L,301L,new NativeMetadataRevision.Counter(1),digest,true);
        var first = new RevertItemPlan(provider,provider.after(),provider.before(),List.of(),false,digest,List.of());
        var second = new RevertItemPlan(consumer,consumer.after(),consumer.before(),List.of(restored),false,digest,List.of());
        assertThat(planner.order(List.of(second,first))).containsExactly(first,second);
    }

    @Test void sharedCurrentAndRestoredProviderDoesNotCreateAnArtificialCycle() {
        var provider = applied("z-provider", List.of());
        var consumer = applied("a-consumer", List.of(provider.plan().preparation()));
        var restored = new NativeDependency(provider.plan().key(), 101L, 301L, new NativeMetadataRevision.Counter(1), digest, true);
        var first = new RevertItemPlan(provider, provider.after(), provider.before(), List.of(), false, digest, List.of());
        var second = new RevertItemPlan(consumer, consumer.after(), consumer.before(), List.of(restored), false, digest, List.of());
        assertThat(planner.order(List.of(second, first))).containsExactly(first, second);
    }

    @Test void missingRequiredCurrentProviderBlocksTheWholeRestorationBeforeAnyWrites() {
        var provider = applied("provider",List.of());
        var consumer = applied("consumer",List.of());
        var required = new NativeDependency(provider.plan().key(),101L,301L,new NativeMetadataRevision.Counter(1),digest,true);
        var first = new RevertItemPlan(provider,provider.after(),new AbsentHead(provider.plan().key()),List.of(),true,digest,List.of());
        var second = new RevertItemPlan(consumer,consumer.after(),consumer.before(),List.of(required),false,digest,List.of());
        assertThatThrownBy(() -> planner.order(List.of(first,second))).hasMessage("METADATA_APPLICATION_REVERT_DEPENDENCY_UNAVAILABLE");
    }

    @Test void withdrawsAConsumerBeforeItsExactPinnedProvider() {
        var provider=pinned("a-provider");
        var consumer=applied("z-consumer",List.of(provider.plan().preparation()));
        var pin=new RevertItemPlan(provider,provider.after(),provider.after(),List.of(),false,digest,List.of());
        var restore=new RevertItemPlan(consumer,consumer.after(),consumer.before(),List.of(),false,digest,List.of());
        assertThat(planner.order(List.of(pin,restore))).containsExactly(restore,pin);
    }

    @Test void cannotRestoreAnExactReferenceToTheVersionBeingWithdrawnEvenIfItDoesNotRequireCurrent() {
        var provider=pinned("a-provider");
        var consumer=applied("z-consumer",List.of());
        var dependency=new NativeDependency(provider.plan().key(),provider.nativeVersion().resourceId(),provider.nativeVersion().versionId(),
                provider.nativeVersion().revision(),provider.nativeVersion().contentDigest(),false);
        var pin=new RevertItemPlan(provider,provider.after(),provider.after(),List.of(),false,digest,List.of());
        var restore=new RevertItemPlan(consumer,consumer.after(),consumer.before(),List.of(dependency),false,digest,List.of());
        assertThatThrownBy(() -> planner.order(List.of(pin,restore))).hasMessage("METADATA_APPLICATION_REVERT_DEPENDENCY_UNAVAILABLE");
    }

    @Test void oldExactActiveVersionDoesNotRequireItsParentHeadToRestoreFirst() {
        var provider = applied("a-provider", List.of());
        var consumer = applied("z-consumer", List.of(provider.plan().preparation()));
        var oldExact = new NativeDependency(provider.plan().key(), 101L, 301L, new NativeMetadataRevision.Counter(1), digest, false);
        var first = new RevertItemPlan(provider, provider.after(), provider.before(), List.of(), false, digest, List.of());
        var second = new RevertItemPlan(consumer, consumer.after(), consumer.before(), List.of(oldExact), false, digest, List.of());
        assertThat(planner.order(List.of(first, second))).containsExactly(second, first);
    }

    private AppliedItem pinned(String code) {
        var original=applied(code,List.of());
        var plan=new ItemPlan(original.plan().preparation(),List.of(),original.before(),Action.PUBLISH_PINNED,digest,digest,null,List.of(),null,List.of());
        return new AppliedItem(plan,original.nativeVersion(),original.before(),original.before());
    }

    private AppliedItem applied(String code,List<PreparedArtifact.Reference> dependencies) {
        var source = new ArtifactRef(new ArtifactKey("TEST","APP","source-app",null,code),"source","1",digest);
        var preparation = new PreparedArtifact.Reference((long)code.hashCode() + Integer.MAX_VALUE + 1,7L,1,source,owner,
                digest,PreparationMode.PORTABLE_MATERIAL,null);
        var key = new ResourceKey("TEST",owner,code);
        String previousState = json.canonicalJson(Map.of("enabled",true,"currentVersionId","301"));
        var before = new ExistingHead(key,101L,new NativeMetadataRevision.Counter(1),previousState,json.digest(previousState));
        var plan = new ItemPlan(preparation,dependencies,before,Action.REPLACE,digest,digest,null,List.of(),null,List.of());
        String currentState = json.canonicalJson(Map.of("enabled",true,"currentVersionId","302"));
        var after = new ExistingHead(key,101L,new NativeMetadataRevision.Counter(2),currentState,json.digest(currentState));
        var version = new NativeVersion(source,key,101L,302L,new NativeMetadataRevision.Counter(1),digest,digest,null);
        return new AppliedItem(plan,version,before,after);
    }
}
