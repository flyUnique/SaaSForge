package io.saasforge.fileparsing.application.toolflow;

import io.saasforge.common.json.JsonContractSupport;
import io.saasforge.fileparsing.application.toolflow.runtime.FileParseRemoteToolCompletionService;
import io.saasforge.fileparsing.core.crypto.CanonicalJson;
import io.saasforge.fileparsing.core.stage.FileParseOutputUpload;
import io.saasforge.fileparsing.core.stage.CompletedArtifactRef;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.toolflow.nativecall.NativeCallOutcome;
import io.saasforge.fileparsing.core.toolflow.nativecall.NativeCallPlan;
import io.saasforge.fileparsing.core.toolflow.remote.FileParseToolInvocation;
import io.saasforge.fileparsing.core.toolflow.remote.FileParseToolCompletion;
import io.saasforge.fileparsing.core.toolflow.remote.VerifiedRemoteExecution;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowOwner;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowScope;
import io.saasforge.fileparsing.port.toolflow.FileParseRemoteToolSourcePort;
import java.net.URI;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Controlled owned-source metadata. This is not a native executor, HMAC or database integration fixture. */
class FileParseRemoteToolCompletionServiceTest {
    static final String HASH="a".repeat(64);
    final FileParseFlowScope scope=new FileParseFlowScope(7L,10L);
    final FileParseRemoteToolSourcePort sources=mock(FileParseRemoteToolSourcePort.class);
    final FileParseRemoteToolCompletionService service=new FileParseRemoteToolCompletionService(sources);
    final FileParseFlowRuntimeRecords.NativeReference reference=new FileParseFlowRuntimeRecords.NativeReference("MANAGED_FUNCTION_INVOCATION",300L,
            FileParseFlowRuntimeRecords.NativeUse.DISPATCH,"tool:1",HASH);
    final FileParseToolInvocation.Identity identity=new FileParseToolInvocation.Identity("flow-call:original",new FileParseFlowOwner.StageOwner(scope,100L,FileParseStageCode.EXTRACT),
            200L,201L,202L,1,0,1,900L,901L,1,1,500L,null,null,"remote.fixture","1",HASH,HASH,reference,
            Instant.parse("2026-10-31T10:00:00Z"),Instant.parse("2026-10-31T10:01:00Z"));
    final FileParseToolCompletion completion=new FileParseToolCompletion("file-parse-tool/v1",identity,
            new FileParseToolCompletion.Result(JsonContractSupport.strictMapper().readTree("{\"value\":\"actual return\"}"),null),
            List.of(new FileParseToolCompletion.Output("json",new CompletedArtifactRef("reserved-file","EXTRACTED_JSON","application/json",2,HASH))));
    final FileParseOutputUpload slot=new FileParseOutputUpload("reserved-file","EXTRACTED_JSON",URI.create("https://storage.invalid/upload"),"PUT",Map.of(),List.of("application/json"),20,true,"json",identity.deadline());
    final NativeCallPlan plan=new NativeCallPlan(reference.kind(),"function","1",HASH,HASH,"tool",1,identity.deadline());
    final VerifiedRemoteExecution verified=new VerifiedRemoteExecution(VerifiedRemoteExecution.Producer.MANAGED_FUNCTION,scope,300L,digest(completion));
    @Test void acceptsOnlyTheOwningSourcesActualReturnAndDuplicateAcceptanceHasNoNodeOrFileMutation() {
        var returned=new NativeCallOutcome.KnownReturned(reference,JsonContractSupport.strictMapper().valueToTree(completion));
        when(sources.find(verified)).thenReturn(Optional.of(new FileParseRemoteToolSourcePort.Stored(identity,plan,List.of(FileParseRemoteToolSourcePort.Reservation.of(slot)),returned,completion)));
        assertThat(service.accept(verified,completion)).isEqualTo(returned);
        assertThat(service.accept(verified,completion)).isEqualTo(returned);
        verify(sources,times(2)).find(verified);
    }
    @Test void aJavaVerifiedObjectOrEchoedResultCannotTurnAnUnconfirmedNativeEffectIntoSuccess() {
        when(sources.find(verified)).thenReturn(Optional.of(new FileParseRemoteToolSourcePort.Stored(identity,plan,List.of(FileParseRemoteToolSourcePort.Reservation.of(slot)),
                new NativeCallOutcome.Unknown(reference,"NATIVE_OUTCOME_UNCONFIRMED"),null)));
        assertThat(service.accept(verified,completion)).isInstanceOf(NativeCallOutcome.Unknown.class);
        when(sources.find(verified)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.accept(verified,completion)).hasMessage("REMOTE_TOOL_EXECUTION_UNAVAILABLE");
    }
    @Test void wrongScopeAttemptFileRoleOrUnstoredResultCannotBeAccepted() {
        var returned=new NativeCallOutcome.KnownReturned(reference,JsonContractSupport.strictMapper().valueToTree(completion));
        when(sources.find(any())).thenReturn(Optional.of(new FileParseRemoteToolSourcePort.Stored(identity,plan,List.of(FileParseRemoteToolSourcePort.Reservation.of(slot)),returned,completion)));
        var foreign=new VerifiedRemoteExecution(verified.producer(),new FileParseFlowScope(7L,20L),300L,digest(completion));
        assertThatThrownBy(() -> service.accept(foreign,completion)).hasMessage("REMOTE_TOOL_SOURCE_MISMATCH");
        for(String field:List.of("jobAttempt","nodeId","fileCode","artifactRole")) {
            var tree=(tools.jackson.databind.node.ObjectNode)JsonContractSupport.strictMapper().valueToTree(completion);
            if(field.equals("jobAttempt"))((tools.jackson.databind.node.ObjectNode)tree.path("identity")).put(field,2);
            else if(field.equals("nodeId"))((tools.jackson.databind.node.ObjectNode)tree.path("identity")).put(field,999L);
            else ((tools.jackson.databind.node.ObjectNode)tree.path("outputs").get(0).path("artifact")).put(field,field.equals("fileCode")?"another-file":"OCR_RAW");
            var forged=JsonContractSupport.readContract(tree,FileParseToolCompletion.class);
            var forgedVerified=new VerifiedRemoteExecution(verified.producer(),scope,300L,digest(forged));
            assertThatThrownBy(() -> service.accept(forgedVerified,forged)).hasMessage("REMOTE_TOOL_SOURCE_MISMATCH");
        }
    }
    @Test void evenARecordedReturnMustUseOnlyReservedFilesAndRoles() {
        var other=new FileParseOutputUpload("another-file",slot.artifactRole(),slot.uploadUrl(),slot.method(),slot.uploadHeaders(),slot.allowedContentTypes(),20,true,"json",identity.deadline());
        when(sources.find(verified)).thenReturn(Optional.of(new FileParseRemoteToolSourcePort.Stored(identity,plan,List.of(FileParseRemoteToolSourcePort.Reservation.of(other)),
                new NativeCallOutcome.KnownReturned(reference,JsonContractSupport.strictMapper().valueToTree(completion)),completion)));
        assertThatThrownBy(() -> service.accept(verified,completion)).hasMessage("REMOTE_TOOL_OUTPUT_SLOT_MISMATCH");
    }
    @Test void retainedReservationsNeverContainTransportUrlsOrHeaders() {
        var transport=new FileParseOutputUpload(slot.fileCode(),slot.artifactRole(),slot.uploadUrl(),slot.method(),Map.of("Authorization","fixture-only"),
                slot.allowedContentTypes(),slot.maximumBytes(),slot.required(),slot.slotCode(),slot.expiresAt());
        var reservation=FileParseRemoteToolSourcePort.Reservation.of(transport);
        var json=JsonContractSupport.canonicalJson(JsonContractSupport.strictMapper().valueToTree(reservation));
        assertThat(json).doesNotContain("uploadUrl","uploadHeaders","storage.invalid","Authorization","fixture-only");
        assertThat(reservation.fileCode()).isEqualTo(slot.fileCode());assertThat(reservation.maximumBytes()).isEqualTo(20);
    }
    static String digest(Object value){return CanonicalJson.sha256Hex(JsonContractSupport.strictMapper().valueToTree(value));}
    @Test void validatesOriginalHeaderAndReservationsBeforeRecordingAnAuthenticatedPendingReturn() {
        var unknown=new NativeCallOutcome.Unknown(reference,"NATIVE_OUTCOME_UNCONFIRMED");
        when(sources.find(any())).thenReturn(Optional.of(new FileParseRemoteToolSourcePort.Stored(identity,plan,
                List.of(FileParseRemoteToolSourcePort.Reservation.of(slot)),unknown,null)));
        service.validateSource(verified,completion);
        var wrong=new FileParseToolCompletion(completion.contractVersion(),identity,completion.result(),
                List.of(new FileParseToolCompletion.Output("json",new CompletedArtifactRef("not-reserved","EXTRACTED_JSON","application/json",2,HASH))));
        var wrongLocator=new VerifiedRemoteExecution(verified.producer(),scope,300L,digest(wrong));
        assertThatThrownBy(() -> service.validateSource(wrongLocator,wrong)).hasMessage("REMOTE_TOOL_OUTPUT_SLOT_MISMATCH");
        assertThat(service.accept(verified,completion)).isInstanceOf(NativeCallOutcome.Unknown.class);
    }

}
