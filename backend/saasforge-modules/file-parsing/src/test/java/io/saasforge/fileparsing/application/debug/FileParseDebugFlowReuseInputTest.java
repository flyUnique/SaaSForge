package io.saasforge.fileparsing.application.debug;

import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowOwner;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowScope;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolInput;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class FileParseDebugFlowReuseInputTest {
    static final String HASH="a".repeat(64);
    final FileParseFlowOwner.DebugOwner old=owner(50L,51L,"root");
    final FileParseFlowOwner.DebugOwner current=owner(100L,101L,"root");
    @Test void onlyTheTwoTypedRuntimeOwnerFieldsCanBeRebound() {
        var oldInput=input("50","51","literal owner 50",HASH);
        var next=input("100","101","literal owner 50",HASH);
        assertThatCode(() -> check(oldInput,next)).doesNotThrowAnyException();
        assertThatThrownBy(() -> check(oldInput,input("100","101","literal owner 100",HASH))).hasMessage("DEBUG_FLOW_REUSE_INPUT_CHANGED");
        assertThatThrownBy(() -> check(oldInput,input("100","101","literal owner 50","b".repeat(64)))).hasMessage("DEBUG_FLOW_REUSE_INPUT_CHANGED");
        assertThatThrownBy(() -> check(input("100","101","literal owner 50",HASH),next)).hasMessage("DEBUG_FLOW_REUSE_INPUT_CHANGED");
        assertThatThrownBy(() -> check(input(50L,51L,"literal owner 50",HASH),next)).hasMessage("DEBUG_FLOW_REUSE_INPUT_CHANGED");
    }
    @Test void matchingBytesCannotCrossSideRootInstanceOrApplication() {
        var input=input("50","51","same",HASH);var next=input("100","101","same",HASH);
        assertThatThrownBy(() -> FileParseDebugFlowReuseInput.requireEquivalent(old,owner(100L,101L,"other"),node(60L,HASH),node(110L,HASH),input,next))
                .hasMessage("DEBUG_FLOW_REUSE_INPUT_CHANGED");
        assertThatThrownBy(() -> FileParseDebugFlowReuseInput.requireEquivalent(old,current,node(60L,HASH),node(110L,"b".repeat(64)),input,next))
                .hasMessage("DEBUG_FLOW_REUSE_INPUT_CHANGED");
        var baseline=new FileParseFlowOwner.DebugOwner(current.scope(),100L,101L,FileParseFlowOwner.Side.BASELINE,"root",current.owningStage(),current.purpose(),null,HASH,null);
        assertThatThrownBy(() -> FileParseDebugFlowReuseInput.requireEquivalent(old,baseline,node(60L,HASH),node(110L,HASH),input,next))
                .hasMessage("DEBUG_FLOW_REUSE_INPUT_CHANGED");
        var another=new FileParseFlowOwner.DebugOwner(new FileParseFlowScope(7L,20L),100L,101L,current.side(),"root",current.owningStage(),current.purpose(),null,HASH,null);
        assertThatThrownBy(() -> FileParseDebugFlowReuseInput.requireEquivalent(old,another,node(60L,HASH),node(110L,HASH),input,next))
                .hasMessage("DEBUG_FLOW_REUSE_INPUT_CHANGED");
    }
    private void check(FileParseToolInput original,FileParseToolInput next) {
        FileParseDebugFlowReuseInput.requireEquivalent(old,current,node(60L,HASH),node(110L,HASH),original,next);
    }
    private static FileParseFlowOwner.DebugOwner owner(Long run,Long item,String root) {
        return new FileParseFlowOwner.DebugOwner(new FileParseFlowScope(7L,10L),run,item,FileParseFlowOwner.Side.CANDIDATE,root,
                FileParseStageCode.EXTRACT,FileParseFlowOwner.Purpose.INITIAL_EXTRACT,null,HASH,null);
    }
    private static FileParseFlowRuntimeRecords.NodeSnapshot node(Long flow,String instance) {
        var node=mock(FileParseFlowRuntimeRecords.NodeSnapshot.class);when(node.scope()).thenReturn(new FileParseFlowScope(7L,10L));
        when(node.flowRunId()).thenReturn(flow);when(node.nodePath()).thenReturn("body/steps/ocr");when(node.instanceKey()).thenReturn(instance);
        when(node.kind()).thenReturn(io.saasforge.fileparsing.core.toolflow.definition.FileParseFlowNodeDefinition.Kind.TOOL);return node;
    }
    private static FileParseToolInput input(Object run,Object item,String text,String digest) {
        return new FileParseToolInput(Map.of("page",Map.of("source",Map.of("debugTechnicalFileId","21","checksumSha256",digest),
                "target",Map.of("debugRunId",run,"runCaseId",item,"side","CANDIDATE","rootCode","root","targetDigest",HASH)),"text",text),Map.of(),List.of());
    }
}
