package io.saasforge.fileparsing.application.preprocess;

import io.saasforge.fileparsing.core.flow.FileParseExecutionScope;
import io.saasforge.fileparsing.core.preprocess.FileParsePreprocessContext;
import io.saasforge.fileparsing.core.preprocess.FileParsePreprocessPlan;
import io.saasforge.fileparsing.core.preprocess.FileParsePreprocessRecipe;
import io.saasforge.fileparsing.core.preprocess.FileParsePreprocessUnit;
import io.saasforge.fileparsing.core.stage.FileParseArtifactWrite;
import io.saasforge.fileparsing.core.stage.FileParseWorkspaceWriter;
import io.saasforge.fileparsing.core.toolflow.proof.FileParseFlowPublicationContext;
import io.saasforge.fileparsing.core.workspace.FileParseArtifact;
import io.saasforge.fileparsing.core.workspace.FileParseArtifactRole;
import io.saasforge.fileparsing.port.StoredFileParseArtifact;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.ArgumentCaptor;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class FileParsePreprocessPublicationTest {
    @ParameterizedTest
    @CsvSource({"true,false,true", "false,false,false", "false,true,true"})
    void nativeTextGroupingRequiresFlowOrExplicitOrdinaryOperationMetadata(boolean flow,boolean groupable,boolean expected) {
        var scope = new FileParseExecutionScope(7L, 20L, 9L);
        var writer = mock(FileParseWorkspaceWriter.class);
        var source = mock(FileParseArtifact.class);
        when(source.tenantId()).thenReturn(7L); when(source.sourceAppId()).thenReturn(20L); when(source.requestId()).thenReturn(9L);
        when(source.artifactId()).thenReturn(11L); when(source.checksumSha256()).thenReturn("a".repeat(64));
        when(source.inputItemId()).thenReturn(21L);
        var plan = mock(FileParsePreprocessPlan.class);
        var recipe = mock(FileParsePreprocessRecipe.class);
        when(recipe.digest()).thenReturn("b".repeat(64)); when(recipe.code()).thenReturn("flow.pdf.native-text"); when(recipe.version()).thenReturn("1");
        when(plan.sourceArtifactId()).thenReturn(11L); when(plan.inputDigest()).thenReturn("a".repeat(64));
        when(plan.digest()).thenReturn("c".repeat(64)); when(plan.recipe()).thenReturn(recipe);
        when(plan.outputRole()).thenReturn(FileParseArtifactRole.NATIVE_TEXT);
        when(plan.relationType()).thenReturn(io.saasforge.fileparsing.core.workspace.FileParseArtifactRelationType.EVIDENCE_OF);
        var unit = mock(FileParsePreprocessUnit.class);
        when(unit.context()).thenReturn(new FileParsePreprocessContext(scope, 51L, 1)); when(unit.plan()).thenReturn(plan);
        when(unit.id()).thenReturn(61L); when(unit.attempt()).thenReturn(1);
        var published = mock(FileParseArtifact.class);
        when(published.contentType()).thenReturn("text/plain"); when(published.artifactRole()).thenReturn(FileParseArtifactRole.NATIVE_TEXT);
        when(published.artifactId()).thenReturn(81L);
        when(writer.addArtifact(any())).thenReturn(published);
        var authority=new FileParseFlowPublicationContext(scope, 51L, 1, "native:actual-producer");
        var stored=new StoredFileParseArtifact("stored-text", "text.txt", "text/plain", 12, "d".repeat(64));
        var metadata=groupable?Map.<String,Object>of("groupable",true):Map.<String,Object>of();
        if (flow) FileParsePreprocessPublication.publishFlow(writer,authority,unit,source,stored,null,metadata);
        else FileParsePreprocessPublication.publish(writer,authority,unit,source,stored,null,metadata);
        var command = ArgumentCaptor.forClass(FileParseArtifactWrite.class); verify(writer).addArtifact(command.capture());
        assertThat(command.getValue().groupable()).isEqualTo(expected);
        assertThat(command.getValue().sourceAppId()).isEqualTo(20L);
    }
}
