package io.saasforge.fileparsing.application.debug;

import io.saasforge.fileparsing.adapter.toolflow.debug.DebugFlowFilePublication;
import io.saasforge.fileparsing.adapter.toolflow.debug.DebugFlowFileWriter;
import io.saasforge.fileparsing.adapter.toolflow.debug.DebugFlowSourceAccess;
import io.saasforge.fileparsing.adapter.toolflow.debug.DebugFlowToolSources;
import io.saasforge.fileparsing.adapter.toolflow.owner.DebugFlowOwnerAdapter;
import io.saasforge.fileparsing.application.toolflow.runtime.FileParseFlowBudgetService;
import io.saasforge.fileparsing.application.toolflow.runtime.FileParseFlowNativeCallService;
import io.saasforge.fileparsing.core.debug.FileParseDebugPlan;
import io.saasforge.fileparsing.core.debug.FileParseDebugRecords;
import io.saasforge.fileparsing.core.debug.FileParseDebugTechnicalFile;
import io.saasforge.fileparsing.core.debug.FileParseVerifiedDebugSource;
import io.saasforge.fileparsing.core.toolflow.nativecall.NativeCallOutcome;
import io.saasforge.fileparsing.core.toolflow.nativecall.NativeCallPlan;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords.NativeReference;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords.NativeUse;
import io.saasforge.fileparsing.core.workspace.FileParseArtifact;
import io.saasforge.fileparsing.core.workspace.FileParseArtifactRole;
import io.saasforge.fileparsing.port.FileParseDebugOutputFilePort;
import io.saasforge.fileparsing.port.FileParseDebugStagingRepository;
import io.saasforge.fileparsing.port.toolflow.NativeCallOperation;
import io.saasforge.security.AppContext;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityActor;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import static io.saasforge.fileparsing.application.debug.FileParseDebugCasePlanTest.HASH;
import static io.saasforge.fileparsing.application.debug.FileParseDebugCasePlanTest.JSON;
import static io.saasforge.fileparsing.application.debug.FileParseDebugCasePlanTest.NOW;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class DebugFlowFileWriterTest {
    final FileParseDebugFlowFixture fixture=new FileParseDebugFlowFixture();
    final FileParseFlowNativeCallService calls=mock(FileParseFlowNativeCallService.class);
    final DebugFlowFilePublication publication=mock(DebugFlowFilePublication.class);
    final FileParseDebugStagingRepository staging=mock(FileParseDebugStagingRepository.class);
    final FileParseDebugOutputFilePort files=mock(FileParseDebugOutputFilePort.class);
    final FileParseFlowBudgetService budgets=mock(FileParseFlowBudgetService.class);
    final DebugFlowOwnerAdapter owners=mock(DebugFlowOwnerAdapter.class);
    final DebugFlowFileWriter writer=new DebugFlowFileWriter(owners,fixture.authority,staging,files,calls,publication,budgets,
            (deadline,dispatch) -> dispatch.get(),HASH);
    @Test void aKnownNativeFileIsPublishedUnderTheActualChildWithTheFrozenWriterBinding() {
        var context=context();
        var child=context.child();
        when(calls.execute(eq(child.lease()),any(),any(NativeCallOperation.class),any())).thenAnswer(invocation -> {
            var plan=(NativeCallPlan)invocation.getArgument(1);
            assertThat(plan.nativeKind()).isEqualTo("DEBUG_STAGING"); assertThat(plan.targetBindingDigest()).isEqualTo(HASH);
            assertThat(plan.deadline()).isEqualTo(child.lease().authority().leaseUntil());
            return new NativeCallOutcome.KnownReturned(new NativeReference("DEBUG_STAGING",901L,NativeUse.DISPATCH,plan.slot(),HASH),JSON.createObjectNode());
        });
        var published=new FileParseDebugTechnicalFile(902L,child.debugRun().scope(),100L,101L,FileParseDebugPlan.Side.CANDIDATE,
                child.owner().sidePlanDigest(),"root-a","flow:1",HASH,HASH,400L,401L,HASH,HASH,FileParseDebugOutputFilePort.Role.EXTRACTED_JSON,
                null,1902L,"actual-file",io.saasforge.common.crypto.Sha256Digests.bytes("{}".getBytes()),2,null,child.lease().executionRef(),NOW,0,null,child.lease().attemptId());
        when(publication.publish(eq(child.lease()),any())).thenReturn(published);
        var result=writer.store(child.lease(),context.material(),context.source(),FileParseDebugOutputFilePort.Role.EXTRACTED_JSON,
                "extracted","{}".getBytes(),1024,null,0,null,Map.of());
        assertThat(result).isSameAs(published);
        verify(publication).publish(eq(child.lease()),any());
    }
    @Test void unknownNativeFileRemainsUnknownAndCannotBePublishedOrUsedAsFallback() {
        var context=context(); var child=context.child();
        when(calls.execute(eq(child.lease()),any(),any(NativeCallOperation.class),any())).thenAnswer(invocation -> {
            var plan=(NativeCallPlan)invocation.getArgument(1);
            return new NativeCallOutcome.Unknown(new NativeReference("DEBUG_STAGING",901L,NativeUse.DISPATCH,plan.slot(),HASH),"DEBUG_FILE_OUTCOME_UNCONFIRMED");
        });
        assertThatThrownBy(() -> writer.store(child.lease(),context.material(),context.source(),FileParseDebugOutputFilePort.Role.EXTRACTED_JSON,
                "extracted","{}".getBytes(),1024,null,0,null,Map.of()))
                .isInstanceOfSatisfying(io.saasforge.fileparsing.adapter.toolflow.extract.FileParseExtractionNativeFailure.class,
                        failure -> assertThat(failure.failure().kind().name()).isEqualTo("UNKNOWN"));
        verifyNoInteractions(publication);
    }
    @Test void actualImageDimensionsMustMatchFrozenMediaBeforeAnyNativeFileReservation() throws Exception {
        var context=context();var image=new java.awt.image.BufferedImage(2,3,java.awt.image.BufferedImage.TYPE_INT_RGB);
        var bytes=new java.io.ByteArrayOutputStream();javax.imageio.ImageIO.write(image,"png",bytes);
        var media=new io.saasforge.fileparsing.core.debug.FileParseDebugMedia("image/png",3,2,
                new io.saasforge.fileparsing.core.debug.FileParseDebugMedia.Frame(io.saasforge.fileparsing.core.debug.FileParseDebugMedia.FrameKind.SELF_FILE,null,null));
        assertThatThrownBy(() -> writer.store(context.child().lease(),context.material(),context.source(),FileParseDebugOutputFilePort.Role.INPUT_PNG,
                "image",bytes.toByteArray(),1024,null,0,null,Map.of(),media)).hasMessage("DEBUG_FLOW_FILE_MEDIA_DRIFT");
        verifyNoInteractions(calls,staging,files,publication,budgets);
    }
    private record Context(io.saasforge.fileparsing.core.toolflow.runtime.VerifiedDebugFlowOwner child,
            DebugFlowSourceAccess.Preflight material,DebugFlowToolSources.Source source) { }
    private Context context() {
        var child=fixture.child("root-a",HASH,FileParseDebugRecords.Mode.PARSE_COMPARE);
        when(owners.requireFlowChild(child.lease())).thenReturn(child);
        var source=new FileParseArtifact(401L,7L,10L,400L,null,300L,FileParseArtifactRole.PREPROCESS_PAGE,"actual-source","image/png",1,HASH,
                0,null,10,20,true,false,Map.of(),"SYSTEM",null,"source-fixture",NOW);
        var frozen=mock(FileParseVerifiedDebugSource.class); when(frozen.artifacts()).thenReturn(List.of(source));
        var requester=new SecurityContext(new TenantContext(7L,"tenant","GENERIC","Tenant",0L),new AppContext(10L,"app","App",0L),
                new SecurityActor(PrincipalType.SYS_USER,9L,"User","INTERNAL"),Set.of(),Set.of(),List.of(),"trace");
        var preclaim=fixture.preclaim(child);
        return new Context(child,new DebugFlowSourceAccess.Preflight(preclaim,null,frozen,List.of(),requester),
                new DebugFlowToolSources.Source(source,null,10,20,null));
    }
}
