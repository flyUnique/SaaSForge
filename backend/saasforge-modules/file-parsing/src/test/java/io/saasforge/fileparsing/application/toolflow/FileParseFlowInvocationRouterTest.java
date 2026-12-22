package io.saasforge.fileparsing.application.toolflow;

import io.saasforge.fileparsing.application.toolflow.runtime.FileParseFlowInvocationRouter;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.toolflow.definition.FileParseFlowNodeDefinition.ToolRef;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowOwner;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowScope;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowToolInvocationPort;
import io.saasforge.fileparsing.support.FileParseToolFlowTestRuntime;
import org.junit.jupiter.api.Test;
import java.util.List;
import java.util.Set;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class FileParseFlowInvocationRouterTest {
    @Test void invocationQualificationIsAnExactOwnerKindAndToolVersionBinding() {
        var production=mock(FileParseFlowToolInvocationPort.class);var debug=mock(FileParseFlowToolInvocationPort.class);
        var ref=new ToolRef("test.inspect","1");
        var router=new FileParseFlowInvocationRouter(List.of(new io.saasforge.fileparsing.port.toolflow.FileParseFlowInvocationFactory.Registration("production",Set.of(FileParseFlowOwner.Kind.PRODUCTION_STAGE),Set.of(ref),production),
                new io.saasforge.fileparsing.port.toolflow.FileParseFlowInvocationFactory.Registration("debug",Set.of(FileParseFlowOwner.Kind.DEBUG_CASE),Set.of(ref),debug)));
        assertThat(router.supports(FileParseFlowOwner.Kind.PRODUCTION_STAGE,ref)).isTrue();
        assertThat(router.supports(FileParseFlowOwner.Kind.PRODUCTION_UNIT,ref)).isFalse();
        assertThat(router.supports(FileParseFlowOwner.Kind.DEBUG_CASE,new ToolRef("test.inspect","2"))).isFalse();
        var run=mock(FileParseFlowRuntimeRecords.FlowRunSnapshot.class);
        when(run.owner()).thenReturn(new FileParseFlowOwner.UnitOwner(new FileParseFlowScope(7L,21L),10L,20L,20L,FileParseFlowOwner.Purpose.INITIAL_EXTRACT,null,null,FileParseStageCode.EXTRACT));
        assertThatThrownBy(()->router.prepare(run,null,FileParseToolFlowTestRuntime.tool("inspect",FileParseToolFlowTestRuntime.EMPTY,FileParseToolFlowTestRuntime.NUMERIC_OUTPUT),null,null,null))
                .isInstanceOf(IllegalStateException.class).hasMessage("FLOW_TOOL_INVOCATION_UNAVAILABLE");
        verifyNoInteractions(production,debug);
        var prepared=mock(FileParseFlowToolInvocationPort.Prepared.class);
        var tool=FileParseToolFlowTestRuntime.tool("inspect",FileParseToolFlowTestRuntime.EMPTY,FileParseToolFlowTestRuntime.NUMERIC_OUTPUT);
        when(run.owner()).thenReturn(new FileParseFlowOwner.StageOwner(new FileParseFlowScope(7L,21L),10L,FileParseStageCode.EXTRACT));
        when(production.prepare(run,null,tool,null,null,null)).thenReturn(prepared);
        assertThat(router.prepare(run,null,tool,null,null,null)).isSameAs(prepared);
        org.mockito.Mockito.verify(production).prepare(run,null,tool,null,null,null);verifyNoInteractions(debug);

    }
    @Test void conflictingNativeFactoriesFailAtAssemblyBeforeAnyWorkCanBeDispatched() {
        var ref=new ToolRef("test.inspect","1");var port=mock(FileParseFlowToolInvocationPort.class);
        var first=new io.saasforge.fileparsing.port.toolflow.FileParseFlowInvocationFactory.Registration("one",Set.of(FileParseFlowOwner.Kind.DEBUG_CASE),Set.of(ref),port);
        var second=new io.saasforge.fileparsing.port.toolflow.FileParseFlowInvocationFactory.Registration("two",Set.of(FileParseFlowOwner.Kind.DEBUG_CASE),Set.of(ref),port);
        assertThatThrownBy(()->new FileParseFlowInvocationRouter(List.of(first,second))).isInstanceOf(IllegalArgumentException.class).hasMessage("FLOW_TOOL_INVOCATION_AMBIGUOUS");
        verifyNoInteractions(port);
    }
}
