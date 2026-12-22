package io.saasforge.metadatarelease.core.application;

import io.saasforge.metadata.MetadataScope;

import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.Action;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.AppliedItem;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.Confirm;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.ExistingHead;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.TargetHead;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.RevertItemPlan;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.ItemPlan;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.NativeVersion;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.ResourceKey;
import io.saasforge.metadatarelease.core.model.ArtifactKey;
import io.saasforge.metadatarelease.core.model.ArtifactRef;
import io.saasforge.metadatarelease.core.model.InstallationState;
import io.saasforge.metadatarelease.core.model.InstalledArtifact;
import io.saasforge.metadatarelease.core.model.PortableArtifact;
import io.saasforge.metadatarelease.core.model.ReleaseAccess;
import io.saasforge.metadatarelease.core.model.ReleaseActor;
import io.saasforge.metadatarelease.core.model.ReleaseBundle;
import io.saasforge.metadatarelease.port.MetadataApplicationContributor;
import io.saasforge.metadatarelease.port.InstallationMaterialRepository;
import io.saasforge.metadatarelease.core.model.InstallationMaterial;
import io.saasforge.metadatarelease.core.model.PreparedArtifact;
import io.saasforge.metadatarelease.core.model.NativeCandidateRef;
import io.saasforge.metadatarelease.core.model.MetadataTypeDescriptor.PreparationMode;
import io.saasforge.metadatarelease.core.model.GateEvidence;
import io.saasforge.metadatarelease.core.model.ValidationReport;
import io.saasforge.metadata.installation.NativeMetadataOwner;
import io.saasforge.metadata.installation.NativeMetadataRevision;
import io.saasforge.metadatarelease.core.json.PortableArtifactJson;
import io.saasforge.metadatarelease.port.MetadataApplicationRepository;
import io.saasforge.metadatarelease.port.MetadataApplicationRoutePort;
import io.saasforge.metadatarelease.port.MetadataApplicationUsagePort;
import io.saasforge.metadatarelease.port.ReleaseInstallationRepository;
import io.saasforge.security.AppContext;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class MetadataApplicationServiceTest {
    private static final String DIGEST = "a".repeat(64);
    private static final Instant NOW = Instant.parse("2026-09-28T00:00:00Z");
    private final ReleaseInstallationRepository installations = mock(ReleaseInstallationRepository.class);
    private final InstallationMaterialRepository materials = mock(InstallationMaterialRepository.class);
    private final Map<ResourceKey,TargetHead> heads = new java.util.HashMap<>();
    private final MetadataApplicationRepository repository = mock(MetadataApplicationRepository.class);
    private final MetadataApplicationRoutePort routes = mock(MetadataApplicationRoutePort.class);
    private final MetadataApplicationUsagePort usage = mock(MetadataApplicationUsagePort.class);
    private final PlatformTransactionManager transactionManager = mock(PlatformTransactionManager.class);
    private final List<String> order = new ArrayList<>();
    private final List<MetadataApplicationContributor> contributors = new ArrayList<>();
    private final Map<Long, MetadataApplicationRepository.StoredPreview> previews = new java.util.HashMap<>();
    private final Map<String, MetadataApplicationRepository.StoredReceipt> receipts = new java.util.HashMap<>();
    private final List<ItemPlan> plans = new ArrayList<>();
    private MetadataApplicationService service;
    private final java.util.concurrent.atomic.AtomicBoolean currentSession = new java.util.concurrent.atomic.AtomicBoolean(true);
    private final java.util.concurrent.atomic.AtomicBoolean currentApplyPermission = new java.util.concurrent.atomic.AtomicBoolean(true);

    @BeforeEach
    void setup() {
        when(transactionManager.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
        when(routes.versions(any(), any())).thenReturn(List.of(new MetadataApplicationRoutePort.RootVersion(new io.saasforge.metadatachange.core.MetadataIdentity(io.saasforge.metadata.MetadataScope.APP,9L,"TEST","root"),3L)));
        doAnswer(call -> { var stored = call.getArgument(1, MetadataApplicationRepository.StoredPreview.class);
            previews.put(stored.preview().id(), stored); return null;
        }).when(repository).insertPreview(any(), any());
        when(repository.findPreview(any(), anyLong())).thenAnswer(call -> Optional.ofNullable(previews.get(call.getArgument(1))));
        when(repository.findByKey(any(), anyString())).thenAnswer(call -> Optional.ofNullable(receipts.get(call.getArgument(1))));
        doAnswer(call -> { var stored = call.getArgument(1, MetadataApplicationRepository.StoredReceipt.class);
            receipts.put(stored.idempotencyKey(), stored); return null;
        }).when(repository).insertReceipt(any(), any());
        List<PortableArtifact> artifacts = new ArrayList<>();
        List<InstalledArtifact> installed = new ArrayList<>();
        var preparedBySource = new java.util.LinkedHashMap<ArtifactRef,PreparedArtifact.Reference>();
        ArtifactRef dependency = null;
        var json = new PortableArtifactJson();
        String[] types = {"EXCHANGE_QUERY_VERSION", "BI_DATASET_VERSION", "BI_METRIC_VERSION", "REPORT_VERSION"};
        for (int i = 0; i < types.length; i++) {
            var sourceKey = new ArtifactKey(types[i], "APP", "app-1", null, "r" + i);
            var dependencies = dependency == null ? List.<ArtifactRef>of() : List.of(dependency);
            var ref = new ArtifactRef(sourceKey,"reporting","1",json.artifactDigest(sourceKey,"reporting","1",1,"{}",dependencies,List.of(),List.of(),List.of()));
            var artifact = new PortableArtifact(ref,1,"{}",dependencies,List.of(),List.of(),List.of());
            artifacts.add(artifact);
            var deps = dependency == null ? Map.<ArtifactRef,PreparedArtifact.Reference>of() : Map.of(dependency,preparedBySource.get(dependency));
            var actor = access(1L,91L).actor();
            var material = InstallationMaterial.create(90000L+i,1L,9L,7L,1,artifact,new NativeMetadataOwner(MetadataScope.APP,1L,null),
                    deps,Map.of(),Map.of(),actor,actor,NOW);
            var candidate = new NativeCandidateRef(material.id(),7L,1,ref,material.owner(),material.materialDigest(),100L+i,200L+i,
                    new NativeMetadataRevision.Counter(1),DIGEST);
            var base = new PreparedArtifact(material,PreparationMode.NATIVE_CANDIDATE,candidate,Set.of(GateEvidence.Kind.VALIDATION),
                    List.of(),new ValidationReport(List.of(),DIGEST));
            var prepared = new PreparedArtifact(material,base.mode(),candidate,base.requiredGates(),List.of(new GateEvidence(99000L+i,
                    GateEvidence.Kind.VALIDATION,base.subject(),GateEvidence.Outcome.PASSED,"unit-native-validation-v2",actor,NOW,NOW.plusSeconds(3600),DIGEST)),base.validation());
            preparedBySource.put(ref,prepared.reference());
            when(materials.prepared(any(),eq(material.id()))).thenReturn(Optional.of(prepared));
            var mapping = new InstalledArtifact(prepared.reference()); installed.add(mapping);
            var key = new ResourceKey(types[i],material.owner(),"r"+i);
            var expected = head(key,100L+i,null,0,false);
            var plan = new ItemPlan(prepared.reference(),List.copyOf(deps.values()),expected,Action.PUBLISH,DIGEST,
                    material.dependenciesDigest(),null,dependencies,null,List.of());
            plans.add(plan); heads.put(key,expected);
            var contributor = mock(MetadataApplicationContributor.class);
            when(contributor.runtimeImpact(any(), any())).thenReturn(io.saasforge.metadatarelease.core.application.RuntimeImpact.notApplicable());
            when(contributor.restoreRuntimeImpact(any(), any(), any())).thenReturn(io.saasforge.metadatarelease.core.application.RuntimeImpact.notApplicable());
            when(contributor.resourceType()).thenReturn(types[i]); when(contributor.contractVersion()).thenReturn("2"); when(contributor.lockOrder()).thenReturn(i);
            when(contributor.preview(any(),eq(7L),eq(prepared),any())).thenAnswer(call -> {
                Map<ArtifactRef,ItemPlan> preceding = call.getArgument(3);
                assertThat(preceding).hasSize((int)(mapping.localResourceId()-100)); return plan;
            });
            when(contributor.inspectHead(any(),any())).thenAnswer(call -> heads.get(call.<ItemPlan>getArgument(1).key()));
            when(contributor.lockHead(any(),eq(plan))).thenAnswer(call -> heads.get(plan.key()));
            when(contributor.validateFinalState(any(),any())).thenReturn(new ValidationReport(List.of(),DIGEST));
            when(contributor.apply(any(),eq(7L),eq(plan),any(),any())).thenAnswer(call -> {
                Map<ArtifactRef,NativeVersion> nativeDependencies = call.getArgument(4); order.add(plan.key().resourceType());
                assertThat(nativeDependencies).hasSize(order.size()-1);
                var after = head(key,mapping.localResourceId(),mapping.localVersionId()+100,1,true); heads.put(key,after);
                return new AppliedItem(plan,nativeVersion(plan,mapping.localResourceId(),mapping.localVersionId()+100,null),expected,after);
            });
            contributors.add(contributor); dependency = ref;
        }
        var installation = new ReleaseInstallationRepository.InstallationRecord(7L, 1L, 8L, InstallationState.READY, 1, DIGEST, DIGEST, DIGEST, 2, 9L);
        when(installations.findInstallation(1L, 7L)).thenReturn(Optional.of(installation));
        when(installations.loadBundle(1L, 8L)).thenReturn(new ReleaseBundle(2, "bundle", List.of(dependency), artifacts, DIGEST));
        when(installations.findInstalled(1L, 7L)).thenReturn(installed);
        service = service(Clock.fixed(NOW, ZoneOffset.UTC));
    }

    @Test
    void previewSealsOwnedRuntimeFactsAndDriftRejectsBeforeAnyPublicationWrite() {
        var impact = RuntimeImpact.known(RuntimeImpact.enabled(false, true));
        when(contributors.getFirst().runtimeImpact(any(), any())).thenReturn(impact);
        var preview = service.previewApply(access(1L, 91L), 7L);
        assertThat(MetadataApplicationModels.runtimeImpact(preview, plans.getFirst().source())).isEqualTo(impact);
        when(contributors.getFirst().runtimeImpact(any(), any())).thenReturn(RuntimeImpact.known(RuntimeImpact.enabled(true, true)));
        assertThatThrownBy(() -> service.apply(access(1L, 91L), 7L, confirm(preview.id(), preview.digest(), "runtime-drift")))
                .hasMessageContaining("RUNTIME_IMPACT_CHANGED");
        assertThat(order).isEmpty(); assertThat(receipts).isEmpty();
    }

    @Test
    void unavailableRuntimeEffectsAreVisibleButCannotBeConfirmed() {
        when(contributors.getFirst().runtimeImpact(any(), any())).thenReturn(RuntimeImpact.unavailable());
        var preview = service.previewApply(access(1L, 91L), 7L);
        assertThat(MetadataApplicationModels.runtimeImpact(preview, plans.getFirst().source()).status()).isEqualTo(RuntimeImpact.Status.UNAVAILABLE);
        assertThatThrownBy(() -> service.apply(access(1L, 91L), 7L, confirm(preview.id(), preview.digest(), "unknown-runtime")))
                .hasMessageContaining("RUNTIME_IMPACT_UNAVAILABLE");
        assertThat(order).isEmpty(); assertThat(receipts).isEmpty();
    }

    @Test
    void partialUnknownSwitchFactsAreShownAsUnavailableAndCannotPublish() {
        var partial = RuntimeImpact.known(new RuntimeImpact.Effect(RuntimeImpact.Field.ENABLED,
                new RuntimeImpact.UnavailableValue(), new RuntimeImpact.BooleanValue(true)),
                new RuntimeImpact.Effect(RuntimeImpact.Field.AGENT_ALIASES,
                        new RuntimeImpact.UnavailableValue(), new RuntimeImpact.UnchangedValue()));
        when(contributors.getFirst().runtimeImpact(any(), any())).thenReturn(partial);
        var preview = service.previewApply(access(1L, 91L), 7L);
        assertThat(MetadataApplicationModels.runtimeImpact(preview, plans.getFirst().source()))
                .isEqualTo(RuntimeImpact.unavailable());
        assertThatThrownBy(() -> service.apply(access(1L, 91L), 7L, confirm(preview.id(), preview.digest(), "partial-unknown-runtime")))
                .hasMessageContaining("RUNTIME_IMPACT_UNAVAILABLE");
        assertThat(order).isEmpty(); assertThat(receipts).isEmpty();
    }

    @Test
    void unchangedAliasesDoNotBlockKnownSwitchFacts() {
        var impact = RuntimeImpact.known(RuntimeImpact.enabled(false, true),
                new RuntimeImpact.Effect(RuntimeImpact.Field.AGENT_ALIASES,
                        new RuntimeImpact.UnavailableValue(), new RuntimeImpact.UnchangedValue()));
        when(contributors.getFirst().runtimeImpact(any(), any())).thenReturn(impact);
        var preview = service.previewApply(access(1L, 91L), 7L);
        assertThat(MetadataApplicationModels.runtimeImpact(preview, plans.getFirst().source())).isEqualTo(impact);
        assertThat(service.apply(access(1L, 91L), 7L, confirm(preview.id(), preview.digest(), "unchanged-alias-runtime")).items()).hasSize(4);
        assertThat(receipts).hasSize(1);
    }

    @Test
    void revokedSessionDuringFirstProbeStopsLaterProbesAndAllPublicationWrites() {
        var preview = service.previewApply(access(1L, 91L), 7L);
        var before = Map.copyOf(heads);
        doAnswer(call -> { currentSession.set(false); return null; }).when(contributors.getFirst()).revalidate(any(), eq(7L), any());
        assertThatThrownBy(() -> service.apply(access(1L, 91L), 7L, confirm(preview.id(), preview.digest(), "revoked-during-probe")))
                .hasMessageContaining("LIVE_APPLICATION_ACCESS_REVOKED");
        assertThat(heads).isEqualTo(before);
        assertThat(order).isEmpty();
        assertThat(receipts).isEmpty();
        org.mockito.Mockito.verify(contributors.get(1), org.mockito.Mockito.never()).revalidate(any(), anyLong(), any());
    }

    @Test
    void revokedControlPlanePermissionDuringProbeCannotUseRemainingNativePermissions() {
        var preview = service.previewApply(access(1L, 91L), 7L);
        var before = Map.copyOf(heads);
        doAnswer(call -> { currentApplyPermission.set(false); return null; }).when(contributors.getFirst()).revalidate(any(), eq(7L), any());
        assertThatThrownBy(() -> service.apply(access(1L, 91L), 7L, confirm(preview.id(), preview.digest(), "apply-permission-revoked")))
                .hasMessageContaining("LIVE_APPLICATION_ACCESS_REVOKED");
        assertThat(heads).isEqualTo(before);
        assertThat(order).isEmpty();
        assertThat(receipts).isEmpty();
    }

    @Test
    void preservesTwoExactVersionsOfOneResourceAcrossCurrentThenPinnedPublication() {
        var key = prepareTwoExactVersions(false);
        var preview = service.previewApply(access(1L,91L),7L);
        var receipt = service.apply(access(1L,91L),7L,confirm(preview.id(),preview.digest(),"two-versions"));
        assertThat(receipt.items()).hasSize(2);
        assertThat(receipt.items().get(1).before()).isEqualTo(receipt.items().getFirst().after());
        assertThat(receipt.items()).extracting(item -> item.nativeVersion().versionId()).containsExactly(301L,302L);
        assertThat(heads.get(key)).isEqualTo(head(key,100L,301L,1,true));
    }

    @Test
    void sameParentPinnedImpactPreservesThePrecedingCurrentSelection() {
        prepareTwoExactVersions(false);
        when(contributors.getFirst().runtimeImpact(any(), any())).thenAnswer(call -> {
            var plan = call.getArgument(1, ItemPlan.class);
            return RuntimeImpact.known(RuntimeImpact.enabled(false, !plan.action().pinned()));
        });
        var preview = service.previewApply(access(1L, 91L), 7L);
        assertThat(preview.runtimeImpacts()).hasSize(2);
        assertThat(preview.runtimeImpacts().getFirst().impact()).isEqualTo(RuntimeImpact.known(RuntimeImpact.enabled(false, true)));
        assertThat(preview.runtimeImpacts().get(1).impact()).isEqualTo(RuntimeImpact.known(RuntimeImpact.enabled(true, true)));
        var receipt = service.apply(access(1L, 91L), 7L, confirm(preview.id(), preview.digest(), "pinned-impact"));
        assertThat(receipt.items().get(1).before()).isEqualTo(receipt.items().get(1).after());
    }

    @Test
    void pinnedPublicationCannotChangeTheCurrentHead() {
        prepareTwoExactVersions(true);
        var preview = service.previewApply(access(1L,91L),7L);
        assertThatThrownBy(() -> service.apply(access(1L,91L),7L,
                confirm(preview.id(),preview.digest(),"malicious-pinned")))
                .hasMessageContaining("RESULT_MISMATCH");
        assertThat(receipts).isEmpty();
    }

    @Test
    void pinnedReuseRetainsActualRevisionAfterAnEarlierAuthorizedPublicationArchivesIt() {
        var key = preparePinnedReuse(true, false);
        var preview = service.previewApply(access(1L,91L),7L);
        var receipt = service.apply(access(1L,91L),7L,new Confirm(preview.id(),preview.digest(),"reuse-archived","test",Set.of(key)));
        assertThat(receipt.items().get(1).nativeVersion().revision()).isEqualTo(new NativeMetadataRevision.Counter(2));
        assertThat(receipt.items().get(1).nativeVersion().versionId()).isEqualTo(299L);
        assertThat(heads.get(key)).isEqualTo(receipt.items().getFirst().after());
    }

    @Test
    void pinnedReuseRejectsChangedImmutableContentDespiteAnAuthorizedHeadChange() {
        var key = preparePinnedReuse(true, true);
        var preview = service.previewApply(access(1L,91L),7L);
        assertThatThrownBy(() -> service.apply(access(1L,91L),7L,new Confirm(preview.id(),preview.digest(),"reuse-corrupt","test",Set.of(key))))
                .hasMessageContaining("RESULT_MISMATCH");
        assertThat(receipts).isEmpty();
    }

    @Test
    void pinnedReuseRejectsRevisionDriftWithoutAnEarlierAuthorizedHeadChange() {
        preparePinnedReuse(false, false);
        var preview = service.previewApply(access(1L,91L),7L);
        assertThatThrownBy(() -> service.apply(access(1L,91L),7L,confirm(preview.id(),preview.digest(),"reuse-drift")))
                .hasMessageContaining("RESULT_MISMATCH");
        assertThat(receipts).isEmpty();
    }

    private ResourceKey preparePinnedReuse(boolean publishPreceding, boolean corruptContent) {
        var key = prepareTwoExactVersions(false);
        var before = head(key,100L,299L,9,true);
        heads.put(key,before);
        var contributor = contributors.getFirst();
        when(contributor.preview(any(),eq(7L),any(),any())).thenAnswer(call -> {
            var prepared = call.getArgument(2,PreparedArtifact.class);
            boolean first = prepared.reference().source().version().equals("1");
            var action = first ? publishPreceding ? Action.REPLACE : Action.REUSE : Action.REUSE_PINNED;
            var reused = action.reusesVersion() ? new NativeVersion(prepared.reference().source(),key,100L,299L,
                    new NativeMetadataRevision.Counter(1),DIGEST,prepared.material().dependenciesDigest(),null) : null;
            return new ItemPlan(prepared.reference(),List.of(),before,action,DIGEST,prepared.material().dependenciesDigest(),null,List.of(),reused,List.of());
        });
        when(contributor.lockHead(any(),any())).thenReturn(before);
        when(contributor.apply(any(),eq(7L),any(),any(),any())).thenAnswer(call -> {
            var plan = call.getArgument(2,ItemPlan.class);
            var observed = call.getArgument(3,TargetHead.class);
            var after = plan.action() == Action.REPLACE ? head(key,100L,301L,10,true) : observed;
            var version = plan.action() == Action.REPLACE ? nativeVersion(plan,100L,301L,null)
                    : plan.action() == Action.REUSE ? plan.reusedVersion()
                    : new NativeVersion(plan.source(),key,100L,299L,new NativeMetadataRevision.Counter(2),
                            corruptContent ? "b".repeat(64) : DIGEST,plan.dependenciesDigest(),null);
            heads.put(key,after);
            return new AppliedItem(plan,version,observed,after);
        });
        return key;
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(booleans = {false, true})
    void revertChecksTheFinalReceiptHeadAndKeepsObservedHeadDuringPinnedWithdrawal(boolean pinnedFirst) {
        var key = prepareTwoExactVersions(false, pinnedFirst);
        var preview = service.previewApply(access(1L,91L),7L);
        var original = service.apply(access(1L,91L),7L,confirm(preview.id(),preview.digest(),"two-versions"));
        when(repository.findReceipt(access(1L,91L),original.id())).thenReturn(Optional.of(receipts.get("two-versions")));
        var finalHead = heads.get(key);
        var contributor = contributors.getFirst();
        when(contributor.previewRevert(any(),any(),eq(finalHead),any(), any())).thenAnswer(call -> {
            Map<ArtifactRef, AppliedItem> packageItems = call.getArgument(4);
            assertThat(packageItems.values()).containsExactlyInAnyOrderElementsOf(original.items());
            var item = call.getArgument(1,AppliedItem.class);
            boolean pinned = item.plan().action() == Action.PUBLISH_PINNED;
            return new RevertItemPlan(item,finalHead,pinned?finalHead:item.before(),List.of(),!pinned,DIGEST,List.of());
        });
        when(contributor.lockRevertHead(any(),any())).thenReturn(finalHead);
        when(contributor.restoreRuntimeImpact(any(), any(), any())).thenAnswer(call -> {
            var plan = call.getArgument(1, RevertItemPlan.class);
            return RuntimeImpact.known(RuntimeImpact.enabled(true, plan.applied().plan().action().preservesHead()));
        });
        when(contributor.revert(any(),eq(7L),any(),any(),any())).thenAnswer(call -> {
            var plan = call.getArgument(2,RevertItemPlan.class);
            var observed = call.getArgument(3,TargetHead.class);
            assertThat(observed).isEqualTo(heads.get(key));
            var after = plan.applied().plan().action() == Action.PUBLISH_PINNED ? observed : head(key,100L,null,2,false);
            heads.put(key,after);
            return new AppliedItem(plan.applied().plan(),plan.applied().nativeVersion(),observed,after);
        });
        var revertPreview = service.previewRevert(access(1L,91L),original.id());
        assertThat(revertPreview.reverts().getFirst().applied().plan().action().preservesHead()).isEqualTo(pinnedFirst);
        assertThat(revertPreview.runtimeImpacts().getFirst().impact()).isEqualTo(
                RuntimeImpact.known(RuntimeImpact.enabled(true, pinnedFirst)));
        assertThat(revertPreview.runtimeImpacts().get(1).impact()).isEqualTo(
                RuntimeImpact.known(RuntimeImpact.enabled(pinnedFirst, false)));
        var reverted = service.revert(access(1L,91L),original.id(),confirm(revertPreview.id(),revertPreview.digest(),"revert-two"));
        verify(contributor, org.mockito.Mockito.times(2)).revalidateRevert(eq(access(1L,91L)), eq(7L), any(), org.mockito.ArgumentMatchers.argThat(packagePlans ->
                packagePlans.size() == 2 && packagePlans.values().containsAll(revertPreview.reverts())));
        assertThat(reverted.items()).hasSize(2);
        assertThat(heads.get(key)).isEqualTo(head(key,100L,null,2,false));
    }

    private ResourceKey prepareTwoExactVersions(boolean changePinnedHead) {
        return prepareTwoExactVersions(changePinnedHead, false);
    }

    private ResourceKey prepareTwoExactVersions(boolean changePinnedHead, boolean pinnedFirst) {
        var json = new PortableArtifactJson();
        var owner = new NativeMetadataOwner(MetadataScope.APP,1L,null);
        var key = new ResourceKey("EXCHANGE_QUERY_VERSION",owner,"same_resource");
        var before = head(key,100L,null,0,false);
        var artifacts = new ArrayList<PortableArtifact>();
        var mappings = new ArrayList<InstalledArtifact>();
        var exactPlans = new java.util.LinkedHashMap<ArtifactRef,ItemPlan>();
        heads.put(key,before);
        for (int i=1;i<=2;i++) {
            var sourceKey = new ArtifactKey(key.resourceType(),"APP","app-1",null,key.resourceCode());
            String origin = pinnedFirst && i == 2 ? "aaa-pinned" : "fixture";
            var ref = new ArtifactRef(sourceKey,origin,Integer.toString(i),
                    json.artifactDigest(sourceKey,origin,Integer.toString(i),1,"{}",List.of(),List.of(),List.of(),List.of()));
            var artifact = new PortableArtifact(ref,1,"{}",List.of(),List.of(),List.of(),List.of());
            artifacts.add(artifact);
            var actor=access(1L,91L).actor();
            var material=InstallationMaterial.create(91000L+i,1L,9L,7L,1,artifact,owner,Map.of(),Map.of(),Map.of(),actor,actor,NOW);
            var candidate=new NativeCandidateRef(material.id(),7L,1,ref,owner,material.materialDigest(),100L,200L+i,
                    new NativeMetadataRevision.Counter(1),DIGEST);
            var base=new PreparedArtifact(material,PreparationMode.NATIVE_CANDIDATE,candidate,Set.of(GateEvidence.Kind.VALIDATION),List.of(),new ValidationReport(List.of(),DIGEST));
            var prepared=new PreparedArtifact(material,base.mode(),candidate,base.requiredGates(),List.of(new GateEvidence(99100L+i,
                    GateEvidence.Kind.VALIDATION,base.subject(),GateEvidence.Outcome.PASSED,"fixture",actor,NOW,NOW.plusSeconds(600),DIGEST)),base.validation());
            when(materials.prepared(any(),eq(material.id()))).thenReturn(Optional.of(prepared));
            mappings.add(new InstalledArtifact(prepared.reference()));
            exactPlans.put(ref,new ItemPlan(prepared.reference(),List.of(),before,i==1?Action.PUBLISH:Action.PUBLISH_PINNED,DIGEST,
                    material.dependenciesDigest(),null,List.of(),null,List.of()));
        }
        when(installations.loadBundle(1L,8L)).thenReturn(new ReleaseBundle(2,"two_versions",List.copyOf(exactPlans.keySet()),artifacts,DIGEST));
        when(installations.findInstalled(1L,7L)).thenReturn(mappings);
        var contributor=contributors.getFirst();
        when(contributor.preview(any(),eq(7L),any(),any())).thenAnswer(call -> exactPlans.get(call.<PreparedArtifact>getArgument(2).material().artifact().ref()));
        when(contributor.lockHead(any(),any())).thenReturn(before);
        when(contributor.apply(any(),eq(7L),any(),any(),any())).thenAnswer(call -> {
            var plan=call.getArgument(2,ItemPlan.class);
            var observed=call.getArgument(3,TargetHead.class);
            assertThat(observed).isEqualTo(heads.get(key));
            var next=plan.action()==Action.PUBLISH_PINNED && !changePinnedHead?observed:head(key,100L,plan.installedVersionId()+100,1,true);
            heads.put(key,next);
            return new AppliedItem(plan,nativeVersion(plan,100L,plan.installedVersionId()+100,null),observed,next);
        });
        return key;
    }

    @Test
    void anotherOperationTenantCannotPreviewApplyEvenWithTheSameApp() {
        var otherTenant = new ReleaseInstallationRepository.InstallationRecord(7L, 1L, 8L,
                InstallationState.READY, 1, DIGEST, DIGEST, DIGEST, 2, 10L);
        when(installations.findInstallation(1L, 7L)).thenReturn(Optional.of(otherTenant));
        assertThatThrownBy(() -> service.previewApply(access(1L, 91L), 7L))
                .hasMessage("METADATA_RELEASE_INSTALLATION_SCOPE_DENIED");
        verify(installations, org.mockito.Mockito.never()).loadBundle(anyLong(), anyLong());
    }

    @Test
    void previewPassesPreviouslyPlannedDependenciesBeforeDecidingReuse() {
        service.previewApply(access(1L, 91L), 7L);
        for (var contributor : contributors) verify(contributor).preview(any(), eq(7L), any(), any());
    }

    @Test
    void publishesDependencyFirstWithTenMinutePreviewAndAtomicFinalization() {
        var preview = service.previewApply(access(1L, 91L), 7L);
        assertThat(preview.expiresAt()).isEqualTo(NOW.plusSeconds(600));
        var receipt = service.apply(access(1L, 91L), 7L, confirm(preview.id(), preview.digest(), "request"));
        assertThat(order).containsExactly("EXCHANGE_QUERY_VERSION", "BI_DATASET_VERSION", "BI_METRIC_VERSION", "REPORT_VERSION");
        assertThat(receipt.items()).hasSize(4);
        verify(routes).nativeCurrent(any(), eq(List.of(new MetadataApplicationRoutePort.RootVersion(new io.saasforge.metadatachange.core.MetadataIdentity(io.saasforge.metadata.MetadataScope.APP,9L,"TEST","root"),3L))), eq(receipt.id()));
        verify(transactionManager, org.mockito.Mockito.times(2)).commit(any());
    }

    @Test
    void retriesCommittedReceiptEvenAfterPreviewExpiryButRejectsOtherActorOrIntent() {
        var preview = service.previewApply(access(1L, 91L), 7L);
        var command = confirm(preview.id(), preview.digest(), "request");
        var receipt = service.apply(access(1L, 91L), 7L, command);
        var later = service(Clock.fixed(NOW.plusSeconds(1000), ZoneOffset.UTC));
        assertThat(later.apply(access(1L, 91L), 7L, command)).isEqualTo(receipt);
        assertThat(order).hasSize(4);
        assertThatThrownBy(() -> later.apply(access(1L, 92L), 7L, command)).hasMessageContaining("IDEMPOTENCY_CONFLICT");
        assertThatThrownBy(() -> later.apply(access(1L, 91L), 7L, confirm(preview.id(), "b".repeat(64), "request")))
                .hasMessageContaining("IDEMPOTENCY_CONFLICT");
    }

    @Test
    void staleDraftOrContributorFailureRollsBackAndNeverStoresReceipt() {
        var preview = service.previewApply(access(1L, 91L), 7L);
        var plan = plans.getFirst();
        when(contributors.getFirst().lockHead(any(), eq(plan))).thenReturn(head(plan.key(),100L,null,1,false));
        assertThatThrownBy(() -> service.apply(access(1L, 91L), 7L, confirm(preview.id(), preview.digest(), "stale")))
                .hasMessageContaining("HEAD_CHANGED");
        assertThat(receipts).isEmpty();
        assertThat(order).isEmpty();
        verify(transactionManager).rollback(any());
    }

    @Test
    void expiredPreviewAndDifferentAppFailClosedAndPaginationIsBounded() {
        var preview = service.previewApply(access(1L, 91L), 7L);
        assertThatThrownBy(() -> service(Clock.fixed(NOW.plusSeconds(601), ZoneOffset.UTC))
                .apply(access(1L, 91L), 7L, confirm(preview.id(), preview.digest(), "expired"))).hasMessageContaining("PREVIEW_EXPIRED");
        assertThatThrownBy(() -> service.previewApply(access(2L, 91L), 7L)).hasMessageContaining("INSTALLATION_NOT_FOUND");
        service.history(access(1L, 91L), 7L, 1, 0, null);
        verify(repository).history(access(1L,91L), 7L, 0L, 20, null);
        assertThatThrownBy(() -> service.history(access(1L, 91L), 7L, 1, 101, null)).hasMessageContaining("PAGE");
    }

    @Test
    void registryRejectsDuplicateOrUnknownTypes() {
        assertThatThrownBy(() -> new MetadataApplicationRegistry(List.of(contributors.getFirst(), contributors.getFirst())))
                .hasMessageContaining("DUPLICATE");
        assertThatThrownBy(() -> new MetadataApplicationRegistry(contributors).require("UNKNOWN"))
                .hasMessageContaining("UNSUPPORTED");
    }

    @Test
    void lastContributorFailureRollsBackTheNativeApplication() {
        var preview = service.previewApply(access(1L, 91L), 7L);
        when(contributors.getLast().apply(any(), any(), any(), any(), any())).thenThrow(new IllegalStateException("TEST_COMPILE_FAILED"));
        assertThatThrownBy(() -> service.apply(access(1L, 91L), 7L, confirm(preview.id(), preview.digest(), "failed")))
                .hasMessage("TEST_COMPILE_FAILED");
        assertThat(receipts).isEmpty();
        verify(transactionManager).rollback(any());
    }

    @Test
    void blocksUnconfirmedReplacementAndBlockedItems() {
        var original = plans.getFirst();
        var replacement = new ItemPlan(original.preparation(),original.dependencies(),original.expectedHead(),Action.REPLACE,DIGEST,original.dependenciesDigest(),null,original.currentHeadDependencies(),null,List.of());
        when(contributors.getFirst().preview(any(), any(), any(), any())).thenReturn(replacement);
        var preview = service.previewApply(access(1L, 91L), 7L);
        assertThatThrownBy(() -> service.apply(access(1L, 91L), 7L, confirm(preview.id(), preview.digest(), "replace")))
                .hasMessageContaining("REPLACEMENT_CONFIRMATION_REQUIRED");
        var blocked = new ItemPlan(original.preparation(),original.dependencies(),original.expectedHead(),Action.BLOCKED,DIGEST,original.dependenciesDigest(),null,original.currentHeadDependencies(),null,List.of(new io.saasforge.metadatarelease.core.model.ValidationIssue("TEST_BLOCKED", "query", "$.binding")));
        when(contributors.getFirst().preview(any(), any(), any(), any())).thenReturn(blocked);
        var blockedPreview = service.previewApply(access(1L, 91L), 7L);
        assertThatThrownBy(() -> service.apply(access(1L, 91L), 7L, confirm(blockedPreview.id(), blockedPreview.digest(), "blocked")))
                .hasMessageContaining("BLOCKED");
        assertThat(order).isEmpty();
    }

    @Test
    void refusesResultWithDifferentFixedConfiguration() {
        var plan = plans.getFirst();
        var preview = service.previewApply(access(1L, 91L), 7L);
        when(contributors.getFirst().apply(any(), any(), any(), any(), any())).thenReturn(new AppliedItem(plan,
                nativeVersion(plan,100L,300L,"b".repeat(64)), plan.expectedHead(),
                head(plan.key(),100L,300L,1,true)));
        assertThatThrownBy(() -> service.apply(access(1L, 91L), 7L, confirm(preview.id(), preview.digest(), "binding")))
                .hasMessageContaining("RESULT_MISMATCH");
        assertThat(receipts).isEmpty();
    }

    @Test
    void reuseCannotChangeCurrentHead() {
        var original = plans.getFirst();
        var before = head(original.key(),100L,299L,4,true);
        var reuse = new ItemPlan(original.preparation(),original.dependencies(),before,Action.REUSE,DIGEST,original.dependenciesDigest(),null,original.currentHeadDependencies(),nativeVersion(original,100L,299L,null),List.of());
        when(contributors.getFirst().preview(any(), any(), any(), any())).thenReturn(reuse);
        when(contributors.getFirst().lockHead(any(), any())).thenReturn(before);
        when(contributors.getFirst().apply(any(), any(), any(), any(), any())).thenAnswer(call -> {
            order.add(reuse.key().resourceType());
            return new AppliedItem(reuse, nativeVersion(reuse,100L,300L,null), before,
                    head(reuse.key(),100L,300L,5,true));
        });
        var preview = service.previewApply(access(1L, 91L), 7L);
        assertThatThrownBy(() -> service.apply(access(1L, 91L), 7L, confirm(preview.id(), preview.digest(), "reuse")))
                .hasMessageContaining("RESULT_MISMATCH");
        assertThat(receipts).isEmpty();
    }

    @Test
    void blockedRestorationPreviewKeepsResourceReasonsAndCannotWrite() {
        var preview = service.previewApply(access(1L, 91L), 7L);
        var original = service.apply(access(1L, 91L), 7L, confirm(preview.id(), preview.digest(), "blocked-revert-original"));
        when(repository.findReceipt(access(1L, 91L), original.id())).thenReturn(Optional.of(receipts.get("blocked-revert-original")));
        var issue = new io.saasforge.metadatarelease.core.model.ValidationIssue("AGENT_NATIVE_RESTORATION_REFERENCED", "capability", "$.restore");
        for (int i = 0; i < original.items().size(); i++) {
            var item = original.items().get(i);
            var findings = i == 0 ? List.of(issue) : List.<io.saasforge.metadatarelease.core.model.ValidationIssue>of();
            var plan = new RevertItemPlan(item, item.after(), item.before(), List.of(), true, DIGEST, findings);
            when(contributors.get(i).previewRevert(any(), eq(item), eq(item.after()), any(), any())).thenReturn(plan);
        }
        var blocked = service.previewRevert(access(1L, 91L), original.id());
        assertThat(blocked.reverts()).hasSize(original.items().size());
        assertThat(blocked.reverts().stream().flatMap(item -> item.findings().stream())).containsExactly(issue);
        assertThatThrownBy(() -> service.revert(access(1L, 91L), original.id(), confirm(blocked.id(), blocked.digest(), "blocked-revert")))
                .hasMessage("METADATA_APPLICATION_BLOCKED");
        for (var contributor : contributors) {
            verify(contributor, org.mockito.Mockito.never()).revalidateRevert(any(), any(), any(), any());
            verify(contributor, org.mockito.Mockito.never()).revert(any(), any(), any(), any(), any());
        }
        assertThat(receipts).containsOnlyKeys("blocked-revert-original");
    }

    @Test
    void namespaceRestorePreservesNewNativeRevisionWhileRestoringTheExactSemanticState() {
        namespaceRestore(false);
    }

    @Test
    void namespaceRestoreRejectsAChangedSemanticProjection() {
        namespaceRestore(true);
    }

    private void namespaceRestore(boolean changedProjection) {
        var preview = service.previewApply(access(1L, 91L), 7L);
        var original = service.apply(access(1L, 91L), 7L, confirm(preview.id(), preview.digest(), "namespace-original"));
        when(repository.findReceipt(access(1L, 91L), original.id())).thenReturn(Optional.of(receipts.get("namespace-original")));
        for (int index = 0; index < original.items().size(); index++) {
            var item = original.items().get(index);
            boolean namespace = index == 0;
            TargetHead desired = namespace ? namespaceHead(item.plan().key(), "a", "{\"selected\":null}") : item.before();
            var revertPlan = new RevertItemPlan(item, item.after(), desired, List.of(), true, DIGEST, List.of());
            var contributor = contributors.get(index);
            when(contributor.lockHead(any(), any())).thenReturn(item.after());
            when(contributor.previewRevert(any(), eq(item), eq(item.after()), any(), any())).thenReturn(revertPlan);
            when(contributor.lockRevertHead(any(), eq(revertPlan))).thenReturn(item.after());
            when(contributor.revert(any(), eq(7L), eq(revertPlan), any(), any())).thenAnswer(call -> {
                TargetHead after = namespace ? namespaceHead(item.plan().key(), "b", changedProjection
                        ? "{\"selected\":99}" : "{\"selected\":null}") : desired;
                heads.put(item.plan().key(), after);
                return new AppliedItem(item.plan(), item.nativeVersion(), item.after(), after);
            });
        }
        var revertedPreview = service.previewRevert(access(1L, 91L), original.id());
        var command = confirm(revertedPreview.id(), revertedPreview.digest(), "namespace-revert");
        if (changedProjection) {
            assertThatThrownBy(() -> service.revert(access(1L, 91L), original.id(), command))
                    .hasMessageContaining("METADATA_APPLICATION_RESTORE_MISMATCH");
        } else {
            var receipt = service.revert(access(1L, 91L), original.id(), command);
            assertThat(receipt.items()).anySatisfy(item -> {
                assertThat(item.after()).isInstanceOf(MetadataApplicationModels.NamespaceHead.class);
                assertThat(((MetadataApplicationModels.NamespaceHead) item.after()).revision().value()).isEqualTo("b".repeat(64));
            });
        }
    }

    private static TargetHead namespaceHead(ResourceKey key, String revision, String projection) {
        var json = new PortableArtifactJson();
        return new MetadataApplicationModels.NamespaceHead(key, new NativeMetadataRevision.StateDigest(revision.repeat(64)),
                projection, json.digest(projection));
    }

    @Test
    void recordsIndependentRevertReceiptAndRestoresNativeCurrent() {
        var preview = service.previewApply(access(1L, 91L), 7L);
        var original = service.apply(access(1L, 91L), 7L, confirm(preview.id(), preview.digest(), "original"));
        when(repository.findReceipt(access(1L,91L), original.id())).thenReturn(Optional.of(receipts.get("original")));
        for (int i = 0; i < original.items().size(); i++) {
            var item = original.items().get(i);
            when(contributors.get(i).lockHead(any(), any())).thenReturn(item.after());
            var revertPlan = new RevertItemPlan(item,item.after(),item.before(),List.of(),true,DIGEST,List.of());
            when(contributors.get(i).previewRevert(any(),eq(item),eq(item.after()),any(), any())).thenReturn(revertPlan);
            when(contributors.get(i).lockRevertHead(any(),eq(revertPlan))).thenReturn(item.after());
            when(contributors.get(i).revert(any(),eq(7L),eq(revertPlan),any(),any())).thenAnswer(call -> {
                var after = head(item.plan().key(),((ExistingHead)item.before()).resourceId(),null,2,false); heads.put(item.plan().key(),after);
                return new AppliedItem(item.plan(),item.nativeVersion(),item.after(),after);
            });
        }
        var revertPreview = service.previewRevert(access(1L, 91L), original.id());
        var reverted = service.revert(access(1L, 91L), original.id(), confirm(revertPreview.id(), revertPreview.digest(), "revert"));
        assertThat(reverted.revertsApplicationId()).isEqualTo(original.id());
        assertThat(reverted.items()).allSatisfy(item -> {
            assertThat(((ExistingHead)item.before()).stateJson()).contains("true"); assertThat(((ExistingHead)item.after()).stateJson()).contains("false");
        });
        assertThat(receipts.get("original").receipt()).isEqualTo(original);
        verify(routes).nativeCurrent(any(), any(), eq(reverted.id()));
    }

    @Test
    void rejectsLaterApplicationEvenIfItReusedTheSameHeads() {
        var preview = service.previewApply(access(1L, 91L), 7L);
        var original = service.apply(access(1L, 91L), 7L, confirm(preview.id(), preview.digest(), "original"));
        when(repository.findReceipt(access(1L,91L), original.id())).thenReturn(Optional.of(receipts.get("original")));
        when(repository.hasLaterApplication(access(1L,91L), original.id())).thenReturn(true);
        assertThatThrownBy(() -> service.previewRevert(access(1L, 91L), original.id())).hasMessageContaining("SUPERSEDED");
    }

    private MetadataApplicationService service(Clock clock) {
        return new MetadataApplicationService(new MetadataApplicationRegistry(contributors), installations, materials, repository,
                routes, usage, new MetadataApplicationDigest(), transactionManager, clock, new AtomicLong(1000)::incrementAndGet,
                (access, permission) -> {
                    MetadataApplicationPermissions.require(access, permission);
                    if (!currentSession.get() || permission.equals(MetadataApplicationPermissions.APPLY) && !currentApplyPermission.get())
                        throw new IllegalStateException("LIVE_APPLICATION_ACCESS_REVOKED");
                });
    }

    private static ExistingHead head(ResourceKey key,Long id,Long published,long revision,boolean enabled) {
        var facts = new java.util.LinkedHashMap<String,Object>(); facts.put("enabled",enabled); facts.put("publishedVersionId",published);
        facts.put("draftDigest",DIGEST); var json = new PortableArtifactJson(); String state = json.canonicalJson(facts);
        return new ExistingHead(key,id,new NativeMetadataRevision.Counter(revision),state,json.digest(state));
    }
    private static NativeVersion nativeVersion(ItemPlan plan,Long resource,Long version,String binding) {
        return new NativeVersion(plan.source(),plan.key(),resource,version,new NativeMetadataRevision.Counter(1),DIGEST,plan.dependenciesDigest(),binding);
    }

    private Confirm confirm(Long id, String digest, String key) {
        return new Confirm(id, digest, key, "test", Set.of());
    }

    static ReleaseAccess access(Long appId, Long actorId) {
        var context = new SecurityContext(new TenantContext(9L, "tenant", "INTERNAL", "Tenant", 0), new AppContext(appId, "app-" + appId, "App", 1),
                Set.of(9L), new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, actorId, "Admin", "INTERNAL"), Set.of("SUPER_ADMIN"),
                Set.of(MetadataApplicationPermissions.READ, MetadataApplicationPermissions.APPLY, MetadataApplicationPermissions.REVERT),
                List.of(), null, Set.of(), Set.of(), "application-test", AuthenticationMethod.BEARER, 99L);
        return new ReleaseAccess(appId, "app-" + appId, 9L, new ReleaseActor(PrincipalType.SYS_USER, actorId, null), context);
    }
}
