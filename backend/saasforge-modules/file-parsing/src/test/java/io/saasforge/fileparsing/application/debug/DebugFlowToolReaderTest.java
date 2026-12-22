package io.saasforge.fileparsing.application.debug;

import io.saasforge.common.crypto.Sha256Digests;
import io.saasforge.fileparsing.adapter.toolflow.debug.DebugFlowSourceAccess;
import io.saasforge.fileparsing.adapter.toolflow.debug.DebugFlowToolReader;
import io.saasforge.fileparsing.adapter.toolflow.debug.DebugFlowToolSources;
import io.saasforge.fileparsing.adapter.toolflow.owner.DebugFlowOwnerAdapter;
import io.saasforge.fileparsing.core.debug.FileParseDebugRecords;
import io.saasforge.fileparsing.core.debug.FileParseVerifiedDebugSource;
import io.saasforge.fileparsing.core.workspace.FileParseArtifact;
import io.saasforge.fileparsing.core.workspace.FileParseArtifactRole;
import io.saasforge.fileparsing.port.FileParseDebugOutputFilePort;
import io.saasforge.security.AppContext;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityActor;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import java.net.URI;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import static io.saasforge.fileparsing.application.debug.FileParseDebugCasePlanTest.HASH;
import static io.saasforge.fileparsing.application.debug.FileParseDebugCasePlanTest.NOW;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class DebugFlowToolReaderTest {
    final FileParseDebugFlowFixture fixture=new FileParseDebugFlowFixture();
    final DebugFlowOwnerAdapter owners=mock(DebugFlowOwnerAdapter.class);
    final DebugFlowSourceAccess access=mock(DebugFlowSourceAccess.class);
    final DebugFlowToolSources resolver=mock(DebugFlowToolSources.class);
    final FileParseDebugOutputFilePort files=mock(FileParseDebugOutputFilePort.class);
    final DebugFlowToolReader reader=new DebugFlowToolReader(owners,access,resolver,files);
    final byte[] bytes="native text".getBytes(java.nio.charset.StandardCharsets.UTF_8);
    final Map<String,Object> reference=Map.of("artifactId","401","checksumSha256",Sha256Digests.bytes(bytes));
    @Test void selectedOriginalIsReadWithActualClaimAndBodyIdentityIsChecked() {
        var context=context();
        when(access.read(context.child().lease(),context.preflight(),401L)).thenReturn(bytes);
        assertThat(reader.read(context.child().lease(),context.preflight(),context.selected(),reference,1024).bytes()).isEqualTo(bytes);
        when(access.read(context.child().lease(),context.preflight(),401L)).thenReturn("tampered".getBytes());
        assertThatThrownBy(() -> reader.read(context.child().lease(),context.preflight(),context.selected(),reference,1024))
                .hasMessage("DEBUG_FLOW_SOURCE_CONTENT_CHANGED");
        verifyNoInteractions(files);
    }
    @Test void processingUrlUsesSystemWithActualChildOriginAndRevalidatesBeforeIssuingIt() {
        var context=context();
        when(files.sourceProcessingUrl(any(),eq(context.source().original()))).thenAnswer(invocation -> {
            SecurityContext execution=invocation.getArgument(0);
            assertThat(execution.executionReference()).isEqualTo(context.child().lease().executionRef());
            assertThat(execution.actor().actorType()).isEqualTo(PrincipalType.SYSTEM);
            assertThat(execution.appId()).isEqualTo(10L);
            return URI.create("https://storage.invalid/controlled");
        });
        assertThat(reader.processingUrl(context.child().lease(),context.preflight(),context.selected(),reference)).hasHost("storage.invalid");
        verify(access).verify(context.child().lease(),context.preflight());
    }
    @Test void inheritedFlowFileReadRecordsReuseUnderTheNewAttemptAfterItsBodyIsVerified() {
        var context=context();
        var file=new io.saasforge.fileparsing.core.debug.FileParseDebugTechnicalFile(801L,context.child().debugRun().scope(),50L,51L,
                io.saasforge.fileparsing.core.debug.FileParseDebugPlan.Side.CANDIDATE,context.child().owner().sidePlanDigest(),"root-a","flow:1",HASH,HASH,
                400L,401L,context.source().digest(),context.source().digest(),FileParseDebugOutputFilePort.Role.INPUT_TEXT,null,1801L,"retained-file",context.source().digest(),
                bytes.length,null,"async-job:71/attempt:1",NOW,0,null,700L);
        var source=new DebugFlowToolSources.Source(context.source().original(),file,null,null,null);
        when(resolver.resolve(context.preflight(),context.selected(),reference)).thenReturn(source);
        assertThatThrownBy(() -> reader.read(context.child().lease(),context.preflight(),context.selected(),reference,1024)).hasMessage("DEBUG_REUSE_BINDING_UNAVAILABLE");
        verifyNoInteractions(files);
        var binding=mock(io.saasforge.fileparsing.adapter.toolflow.debug.DebugFlowRetainedFileReuse.class);
        var qualified=new DebugFlowToolReader(owners,access,resolver,files,binding);
        when(files.read(any(),eq(50L),eq(51L),eq(file.role()),eq(file.fileCode()),eq(file.digest()),eq(1024))).thenReturn(bytes);
        assertThat(qualified.read(context.child().lease(),context.preflight(),context.selected(),reference,1024).bytes()).isEqualTo(bytes);
        var order=org.mockito.Mockito.inOrder(files,binding);
        order.verify(files).read(any(),eq(50L),eq(51L),eq(file.role()),eq(file.fileCode()),eq(file.digest()),eq(1024));
        order.verify(binding).bind(context.child().lease(),context.preflight(),source);
        org.mockito.Mockito.clearInvocations(binding);
        when(files.read(any(),eq(50L),eq(51L),eq(file.role()),eq(file.fileCode()),eq(file.digest()),eq(1024))).thenReturn("tampered".getBytes());
        assertThatThrownBy(() -> qualified.read(context.child().lease(),context.preflight(),context.selected(),reference,1024)).hasMessage("DEBUG_FLOW_SOURCE_CONTENT_CHANGED");
        verifyNoInteractions(binding);
    }
    @Test void stalePreclaimCannotReadOrIssueUrlForCurrentChild() {
        var context=context();
        var stale=fixture.child("root-a",HASH,FileParseDebugRecords.Mode.PARSE_COMPARE);
        var wrong=new io.saasforge.fileparsing.core.toolflow.runtime.VerifiedDebugFlowPreclaim(stale.flowRun(),context.preflight().current().node(),
                stale.debugRun(),stale.runCase(),201L,2,"async-job:201/attempt:2");
        var preflight=new DebugFlowSourceAccess.Preflight(wrong,null,context.preflight().source(),List.of(),context.preflight().requester());
        assertThatThrownBy(() -> reader.read(context.child().lease(),preflight,context.selected(),reference,1024))
                .hasMessage("DEBUG_FLOW_TOOL_READ_ORIGIN_INVALID");
        verifyNoInteractions(access,resolver,files);
    }
    private record Context(io.saasforge.fileparsing.core.toolflow.runtime.VerifiedDebugFlowOwner child,
            DebugFlowSourceAccess.Preflight preflight,DebugFlowOwnerAdapter.Selected selected,DebugFlowToolSources.Source source) { }
    private Context context() {
        var child=fixture.child("root-a",HASH,FileParseDebugRecords.Mode.PARSE_COMPARE);
        when(owners.requireFlowChild(child.lease())).thenReturn(child);
        var original=new FileParseArtifact(401L,7L,10L,400L,null,300L,FileParseArtifactRole.PREPROCESS_PAGE,"actual-source","text/plain",bytes.length,
                Sha256Digests.bytes(bytes),0,null,null,null,true,false,Map.of(),"SYSTEM",null,"source-fixture",NOW);
        var frozen=mock(FileParseVerifiedDebugSource.class); when(frozen.artifacts()).thenReturn(List.of(original));
        var requester=new SecurityContext(new TenantContext(7L,"tenant","GENERIC","Tenant",0L),new AppContext(10L,"app","App",0L),
                new SecurityActor(PrincipalType.SYS_USER,9L,"User","INTERNAL"),Set.of(),Set.of(),List.of(),"trace");
        var preflight=new DebugFlowSourceAccess.Preflight(fixture.preclaim(child),null,frozen,List.of(),requester);
        var selected=mock(DebugFlowOwnerAdapter.Selected.class);
        var source=new DebugFlowToolSources.Source(original,null,null,null,null);
        when(resolver.resolve(preflight,selected,reference)).thenReturn(source);
        return new Context(child,preflight,selected,source);
    }
}
