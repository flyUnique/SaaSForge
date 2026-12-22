package io.saasforge.fileparsing.application.toolflow;

import io.saasforge.fileparsing.application.toolflow.stage.FileParseProductionProjectionTargets;
import io.saasforge.fileparsing.core.flow.FileParseExecutionScope;
import io.saasforge.fileparsing.core.flow.FileParseUnitProfileBinding;
import io.saasforge.fileparsing.core.profile.FileParseProfileDefinition.StageDefinition;
import io.saasforge.fileparsing.core.profile.FileParseProfileVersion;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.workspace.FileParseGroup;
import io.saasforge.fileparsing.core.workspace.FileParseGroupState;
import io.saasforge.fileparsing.port.FileParseGroupRepository;
import io.saasforge.fileparsing.port.FileParseExecutionUnitRepository;
import io.saasforge.fileparsing.port.FileParseProfileRepository;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class FileParseProductionProjectionTargetsTest {
    private final FileParseGroupRepository groups=mock(FileParseGroupRepository.class);
    private final FileParseExecutionUnitRepository units=mock(FileParseExecutionUnitRepository.class);
    private final FileParseProfileRepository profiles=mock(FileParseProfileRepository.class);
    private final StageDefinition rootStage=new StageDefinition(FileParseStageCode.CLEAN,"flow.clean","1","local-only-v1",1,false,Map.of());
    private final StageDefinition override=new StageDefinition(FileParseStageCode.CLEAN,"builtin.clean","1","local-only-v1",1,false,Map.of());
    private FileParseProfileVersion profile(long app,long id,List<StageDefinition> stages) {
        var profile=mock(FileParseProfileVersion.class);when(profile.appId()).thenReturn(app);when(profile.profileVersionId()).thenReturn(id);
        when(profile.status()).thenReturn(FileParseProfileVersion.Status.RETIRED);when(profile.businessHandlerCode()).thenReturn("handler");when(profile.stageConfig()).thenReturn(stages);
        when(profiles.findVersionById(app,id)).thenReturn(Optional.of(profile));return profile;
    }
    private FileParseGroup group(long app,long id) {
        var group=mock(FileParseGroup.class);when(group.groupId()).thenReturn(id);when(group.tenantId()).thenReturn(7L);
        when(group.sourceAppId()).thenReturn(app);when(group.requestId()).thenReturn(10L);when(group.state()).thenReturn(FileParseGroupState.CONFIRMED);return group;
    }
    @Test void exactNativeTargetsSelectTheEffectiveStageAndAllowRetainedVersionsInBothApps() {
        for(long app:List.of(21L,22L)) {
            var scope=new FileParseExecutionScope(7L,app,10L);
            var root=profile(app,500,List.of(rootStage));var target=profile(app,600,List.of(override));
            var first=group(app,31);var second=group(app,32);
            when(groups.findByRequestId(7L,app,10L)).thenReturn(List.of(first,second));
            when(units.findProfileBindings(scope)).thenReturn(List.of(new FileParseUnitProfileBinding(scope,31L,600L,"handler")));
            var actual=new FileParseProductionProjectionTargets(groups,units,profiles).resolve(scope,List.of(31L,32L),500L,FileParseStageCode.CLEAN);
            assertThat(actual.get(31L).target()).isSameAs(target);assertThat(actual.get(31L).definition()).isSameAs(target);assertThat(actual.get(31L).stage()).isEqualTo(override);
            assertThat(actual.get(32L).target()).isSameAs(root);assertThat(actual.get(32L).definition()).isSameAs(root);assertThat(actual.get(32L).stage()).isEqualTo(rootStage);
            when(root.stageConfig()).thenReturn(List.of());
            assertThat(new FileParseProductionProjectionTargets(groups,units,profiles).resolve(scope,List.of(31L),500L,FileParseStageCode.CLEAN).get(31L).stage()).isNull();
        }
    }
    @Test void anotherScopeOrConflictingNativeBindingCannotChooseAProfile() {
        var scope=new FileParseExecutionScope(7L,21L,10L);profile(21,500,List.of(rootStage));profile(21,600,List.of(override));
        var actual=group(21,31);when(groups.findByRequestId(7L,21L,10L)).thenReturn(List.of(actual));
        when(units.findProfileBindings(scope)).thenReturn(List.of(new FileParseUnitProfileBinding(new FileParseExecutionScope(7L,22L,10L),31L,600L,"handler")));
        var resolver=new FileParseProductionProjectionTargets(groups,units,profiles);
        assertThatThrownBy(()->resolver.resolve(scope,List.of(31L),500L,FileParseStageCode.CLEAN)).hasMessage("FLOW_PROJECTION_TARGET_INVALID");
        when(units.findProfileBindings(scope)).thenReturn(List.of(new FileParseUnitProfileBinding(scope,31L,600L,"handler"),new FileParseUnitProfileBinding(scope,31L,500L,"handler")));
        assertThatThrownBy(()->resolver.resolve(scope,List.of(31L),500L,FileParseStageCode.CLEAN)).hasMessage("FLOW_PROJECTION_TARGET_INVALID");
    }
    @Test void missingUnconfirmedOrForeignGroupsCannotBeInventedFromCandidateJson() {
        var scope=new FileParseExecutionScope(7L,21L,10L);profile(21,500,List.of(rootStage));when(units.findProfileBindings(scope)).thenReturn(List.of());
        var foreign=group(22,31);when(groups.findByRequestId(7L,21L,10L)).thenReturn(List.of(foreign));
        assertThatThrownBy(()->new FileParseProductionProjectionTargets(groups,units,profiles).resolve(scope,List.of(31L),500L,FileParseStageCode.CLEAN)).hasMessage("FLOW_PROJECTION_TARGET_INVALID");
        when(groups.findByRequestId(7L,21L,10L)).thenReturn(List.of());
        assertThatThrownBy(()->new FileParseProductionProjectionTargets(groups,units,profiles).resolve(scope,List.of(31L),500L,FileParseStageCode.CLEAN)).hasMessage("FLOW_PROJECTION_TARGET_INVALID");
    }
}
