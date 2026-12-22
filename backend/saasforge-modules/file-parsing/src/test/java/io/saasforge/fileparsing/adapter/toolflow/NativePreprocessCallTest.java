package io.saasforge.fileparsing.adapter.toolflow;

import io.saasforge.common.crypto.Sha256Digests;
import io.saasforge.fileparsing.adapter.toolflow.preprocess.NativePreprocessCall;
import io.saasforge.fileparsing.core.flow.FileParseExecutionScope;
import io.saasforge.fileparsing.core.preprocess.FileParsePreprocessContext;
import io.saasforge.fileparsing.core.preprocess.FileParsePreprocessIdentity;
import io.saasforge.fileparsing.core.preprocess.FileParsePreprocessPlan;
import io.saasforge.fileparsing.core.preprocess.FileParsePreprocessRecipe;
import io.saasforge.fileparsing.core.preprocess.FileParsePreprocessUnit;
import io.saasforge.fileparsing.core.toolflow.nativecall.NativeCallOutcome;
import io.saasforge.fileparsing.core.toolflow.nativecall.NativeCallPlan;
import io.saasforge.fileparsing.core.toolflow.proof.FileParseFlowPreprocessBudget;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowNodeLease;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRunRef;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords.NativeReference;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords.NativeUse;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowScope;
import io.saasforge.fileparsing.core.toolflow.runtime.FlowExecutionAuthority;
import io.saasforge.fileparsing.core.toolflow.runtime.FlowNodeRef;
import io.saasforge.fileparsing.core.workspace.FileParseArtifact;
import io.saasforge.fileparsing.core.workspace.FileParseArtifactRelationType;
import io.saasforge.fileparsing.core.workspace.FileParseArtifactRole;
import io.saasforge.fileparsing.port.FileParseArtifactContent;
import io.saasforge.fileparsing.port.FileParseArtifactPort;
import io.saasforge.fileparsing.port.FileParsePreprocessOperation;
import io.saasforge.fileparsing.port.StoredFileParseArtifact;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowArtifactAuthorityPort;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowPreprocessRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class NativePreprocessCallTest {
    private static final String HASH="a".repeat(64);
    private static final byte[] SOURCE="controlled PDF source".getBytes(java.nio.charset.StandardCharsets.UTF_8);
    private final FileParseFlowPreprocessRepository repository=mock(FileParseFlowPreprocessRepository.class);
    private final FileParseFlowArtifactAuthorityPort authority=mock(FileParseFlowArtifactAuthorityPort.class);
    private final FileParseArtifactPort files=mock(FileParseArtifactPort.class);
    private final FileParsePreprocessOperation operation=mock(FileParsePreprocessOperation.class);
    private final FileParseArtifact source=mock(FileParseArtifact.class);
    private final FileParseExecutionScope scope=new FileParseExecutionScope(7L,10L,100L);
    private final Instant deadline=Instant.parse("2026-10-31T00:10:00Z");
    private final FileParseFlowNodeLease lease=new FileParseFlowNodeLease(new FlowNodeRef(new FileParseFlowRunRef(new FileParseFlowScope(7L,10L),11L),12L),13L,1,
            new FlowExecutionAuthority(7,1,900L,1,deadline,901L,1,null,null,HASH,HASH,deadline),"token","async-job:901/attempt:1");
    private final FileParsePreprocessIdentity identity=new FileParsePreprocessIdentity("pdfbox.inspect","1",HASH);
    private final FileParsePreprocessPlan plan=new FileParsePreprocessPlan("page:0",31L,Sha256Digests.bytes(SOURCE),0,0,
            new FileParsePreprocessRecipe("flow-inspect","1",List.of(new FileParsePreprocessRecipe.Step(identity,Map.of()))),FileParseArtifactRole.EVIDENCE,FileParseArtifactRelationType.EVIDENCE_OF);
    private final NativeCallPlan call=new NativeCallPlan("PREPROCESS_UNIT",identity.code(),identity.version(),identity.digest(),HASH,"preprocess",1,deadline);
    private final NativeReference reference=new NativeReference("PREPROCESS_UNIT",21L,NativeUse.DISPATCH,call.slot(),HASH);
    private final FileParseFlowPreprocessBudget budget=new FileParseFlowPreprocessBudget(1000,1000);
    private final AtomicReference<FileParseFlowPreprocessRepository.NativeFact> fact=new AtomicReference<>();
    private NativePreprocessCall adapter;
    @BeforeEach void setup() {
        var unit=new FileParsePreprocessUnit(21L,new FileParsePreprocessContext(scope,400L,7),plan,FileParsePreprocessUnit.State.RUNNING,1,"native-token",deadline,lease.executionRef(),null,null,false);
        fact.set(new FileParseFlowPreprocessRepository.NativeFact(unit,lease.node(),lease.attemptId(),"flow-call:test",call,budget,null,null,null));
        when(operation.identity()).thenReturn(identity);
        when(source.tenantId()).thenReturn(7L);when(source.sourceAppId()).thenReturn(10L);when(source.requestId()).thenReturn(100L);
        when(source.artifactId()).thenReturn(31L);when(source.fileCode()).thenReturn("source");when(source.contentType()).thenReturn("application/pdf");
        when(source.checksumSha256()).thenReturn(Sha256Digests.bytes(SOURCE));when(source.sizeBytes()).thenReturn((long)SOURCE.length);when(source.artifactRole()).thenReturn(FileParseArtifactRole.INPUT);
        when(repository.find(scope,21L)).thenAnswer(ignored -> Optional.of(fact.get()));
        when(repository.prepare(lease,"flow-call:test",call,plan,budget)).thenAnswer(ignored -> new FileParseFlowPreprocessRepository.Preparation(fact.get(),true));
        when(files.readContent(any())).thenReturn(new FileParseArtifactContent("source","source.pdf","application/pdf",SOURCE.length,Sha256Digests.bytes(SOURCE),SOURCE));
        when(operation.executeAdmitted(any(),any())).thenReturn(new FileParsePreprocessOperation.Output("{}".getBytes(java.nio.charset.StandardCharsets.UTF_8),"application/json",null,Map.of("pageCount",1)));
        when(files.storeArtifact(any())).thenAnswer(invocation -> {
            assertThat(fact.get().reservedOutput()).isNotNull();
            return new StoredFileParseArtifact("stored","inspection.json","application/json",2,Sha256Digests.bytes("{}".getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        });
        doAnswer(invocation -> {var old=fact.get();fact.set(new FileParseFlowPreprocessRepository.NativeFact(old.unit(),old.producer(),old.producerAttemptId(),old.callIdentity(),old.callPlan(),old.budget(),invocation.getArgument(2),null,null));return null;})
                .when(repository).reserveOutput(eq(lease),eq(21L),any());
        doAnswer(invocation -> {var old=fact.get();fact.set(new FileParseFlowPreprocessRepository.NativeFact(old.unit(),old.producer(),old.producerAttemptId(),old.callIdentity(),old.callPlan(),old.budget(),old.reservedOutput(),invocation.getArgument(1),null));return null;})
                .when(repository).recordReturned(any(),any());
        adapter=new NativePreprocessCall(lease,scope,source,plan,budget,operation,repository,authority,files);
    }
    @Test void reservesBeforeStorageAndPersistsTheNativeReturnWithoutPublishingWorkspace() {
        assertThat(adapter.prepare("flow-call:test",call).dispatchGranted()).isTrue();
        assertThat(adapter.dispatch(reference,call)).isInstanceOf(NativeCallOutcome.KnownReturned.class);
        assertThat(fact.get().returnedArtifact().sourceDigest()).isEqualTo(plan.inputDigest());
        assertThat(fact.get().returnedArtifact().nativePlanDigest()).isEqualTo(plan.digest());
        verify(operation).executeAdmitted(any(),eq(Map.of()));verify(repository,never()).publish(any(),any(),any());
    }
    @Test void aNewAdapterReadsTheStoredNativeReturnWithoutRenderingOrFileIo() {
        adapter.dispatch(reference,call);
        var restarted=new NativePreprocessCall(lease,scope,source,plan,budget,operation,repository,authority,files);
        assertThat(restarted.lookup(reference,call)).isInstanceOf(NativeCallOutcome.KnownReturned.class);
        verify(operation).executeAdmitted(any(),any());verify(files).storeArtifact(any());
    }
    @Test void aReservedButUnconfirmedFileNeverAuthorizesAnotherRender() {
        doThrow(new IllegalStateException("controlled store response loss")).when(files).storeArtifact(any());
        assertThat(adapter.dispatch(reference,call)).isInstanceOf(NativeCallOutcome.Unknown.class);
        assertThat(adapter.dispatch(reference,call)).isInstanceOf(NativeCallOutcome.Unknown.class);
        verify(operation).executeAdmitted(any(),any());verify(repository,never()).failBeforeStore(any(),any());
    }
    @Test void changedSourceBytesFailBeforeRenderingOrStoring() {
        when(files.readContent(any())).thenReturn(new FileParseArtifactContent("source","source.pdf","application/pdf",3,HASH,new byte[]{1,2,3}));
        when(repository.failBeforeStore(any(),any())).thenReturn(true);
        adapter.dispatch(reference,call);
        verify(operation,never()).executeAdmitted(any(),any());verify(files,never()).storeArtifact(any());verify(repository).failBeforeStore(any(),any());
    }
    @Test void nativeInspectionRejectsAnotherInputOrCallIdentity() {
        assertThatThrownBy(() -> adapter.verify(reference,"another-call",call)).isInstanceOf(IllegalArgumentException.class);
        var changed=new NativeCallPlan("PREPROCESS_UNIT",identity.code(),identity.version(),HASH,"b".repeat(64),"preprocess",1,deadline);
        assertThatThrownBy(() -> adapter.lookup(reference,changed)).isInstanceOf(IllegalArgumentException.class);
    }
    @Test void canonicalPersistedNumericParametersKeepTheirExactPlanIdentityAcrossRestart() {
        var configured=new FileParsePreprocessPlan(plan.unitCode(),plan.sourceArtifactId(),plan.inputDigest(),plan.pageIndex(),plan.order(),
                new FileParsePreprocessRecipe(plan.recipe().code(),"1",List.of(new FileParsePreprocessRecipe.Step(identity,Map.of("threshold",0.0,"scale",1.0)))),plan.outputRole(),plan.relationType());
        var json=new tools.jackson.databind.json.JsonMapper();
        var persisted=json.readValue(io.saasforge.fileparsing.core.crypto.CanonicalJson.toCanonicalString(json.valueToTree(configured)),FileParsePreprocessPlan.class);
        assertThat(persisted.digest()).isEqualTo(configured.digest());assertThat(persisted).isNotEqualTo(configured);
        var unit=new FileParsePreprocessUnit(21L,new FileParsePreprocessContext(scope,400L,7),persisted,FileParsePreprocessUnit.State.RUNNING,1,"native-token",deadline,lease.executionRef(),null,null,false);
        fact.set(new FileParseFlowPreprocessRepository.NativeFact(unit,lease.node(),lease.attemptId(),"flow-call:test",call,budget,null,null,null));
        var restarted=new NativePreprocessCall(lease,scope,source,configured,budget,operation,repository,authority,files);
        restarted.verify(reference,"flow-call:test",call);
        org.mockito.Mockito.verifyNoInteractions(files,authority);
        var changed=new FileParsePreprocessPlan(plan.unitCode(),plan.sourceArtifactId(),plan.inputDigest(),plan.pageIndex(),plan.order(),
                new FileParsePreprocessRecipe(plan.recipe().code(),"1",List.of(new FileParsePreprocessRecipe.Step(identity,Map.of("threshold",0.1,"scale",1.0)))),plan.outputRole(),plan.relationType());
        var drift=new NativePreprocessCall(lease,scope,source,changed,budget,operation,repository,authority,files);
        assertThatThrownBy(()->drift.verify(reference,"flow-call:test",call)).isInstanceOf(IllegalArgumentException.class);
    }
    @Test void cropCannotUseGeometryOwnedByAnotherSourceArtifact() {
        var geometry=new io.saasforge.fileparsing.core.region.FileParseRegionGeometry(31L,999L,0,100,100,"part","configured",
                new io.saasforge.fileparsing.core.region.FileParseNormalizedRectangle(0,0,0.5,0.5),new io.saasforge.fileparsing.core.region.FileParsePixelRectangle(0,0,50,50));
        var crop=new io.saasforge.fileparsing.adapter.preprocess.LocalCropPreprocessOperation();
        var cropPlan=new FileParsePreprocessPlan("crop",31L,source.checksumSha256(),0,0,new FileParsePreprocessRecipe("crop","1",
                List.of(new FileParsePreprocessRecipe.Step(crop.identity(),Map.of("geometry",geometry.toSummary())))),FileParseArtifactRole.PREPROCESS_PAGE,FileParseArtifactRelationType.IMAGE_DERIVED_TO);
        when(source.artifactRole()).thenReturn(FileParseArtifactRole.PREPROCESS_PAGE);when(source.pageIndex()).thenReturn(0);when(source.width()).thenReturn(100);when(source.height()).thenReturn(100);
        assertThatThrownBy(() -> new NativePreprocessCall(lease,scope,source,cropPlan,budget,crop,repository,authority,files))
                .isInstanceOf(IllegalArgumentException.class).hasMessage("FLOW_CROP_GEOMETRY_SOURCE_DRIFT");
        verify(files,never()).storeArtifact(any());
    }
}
