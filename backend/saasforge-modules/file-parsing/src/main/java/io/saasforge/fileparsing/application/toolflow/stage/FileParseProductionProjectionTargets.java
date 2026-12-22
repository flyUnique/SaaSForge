package io.saasforge.fileparsing.application.toolflow.stage;

import io.saasforge.fileparsing.core.flow.FileParseExecutionScope;
import io.saasforge.fileparsing.core.flow.FileParseUnitProfileBinding;
import io.saasforge.fileparsing.core.profile.FileParseProfileDefinition.StageDefinition;
import io.saasforge.fileparsing.core.profile.FileParseProfileVersion;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.transform.FileParseProjectionTransformRegistry;
import io.saasforge.fileparsing.core.workspace.FileParseGroup;
import io.saasforge.fileparsing.core.workspace.FileParseGroupState;
import io.saasforge.fileparsing.port.FileParseExecutionUnitRepository;
import io.saasforge.fileparsing.port.FileParseGroupRepository;
import io.saasforge.fileparsing.port.FileParseProfileRepository;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/** Batched native metadata only. Retained Profile versions remain readable without today's execution qualification. */
public final class FileParseProductionProjectionTargets {
    public record Target(FileParseGroup group,FileParseProfileVersion root,FileParseProfileVersion target,
            FileParseProfileVersion definition,StageDefinition stage) { }
    private final FileParseGroupRepository groups;
    private final FileParseExecutionUnitRepository units;
    private final FileParseProfileRepository profiles;
    public FileParseProductionProjectionTargets(FileParseGroupRepository groups,FileParseExecutionUnitRepository units,FileParseProfileRepository profiles) {
        this.groups=Objects.requireNonNull(groups);this.units=Objects.requireNonNull(units);this.profiles=Objects.requireNonNull(profiles);
    }
    public Map<Long,Target> resolve(FileParseExecutionScope scope,List<Long> groupIds,Long rootVersion,FileParseStageCode stage) {
        Objects.requireNonNull(scope);groupIds=List.copyOf(groupIds);
        require(!groupIds.isEmpty() && groupIds.size()<=FileParseExecutionUnitRepository.MAXIMUM_FREEZE_BATCH_SIZE
                && groupIds.stream().allMatch(id->id>0) && new HashSet<>(groupIds).size()==groupIds.size()
                && Set.of(FileParseStageCode.CLEAN,FileParseStageCode.MAP,FileParseStageCode.AGGREGATE,FileParseStageCode.NORMALIZE).contains(stage));
        var actualGroups=new HashMap<Long,FileParseGroup>();
        for(var group:groups.findByRequestId(scope.tenantId(),scope.sourceAppId(),scope.requestId())) {
            require(scope.tenantId().equals(group.tenantId()) && scope.sourceAppId().equals(group.sourceAppId()) && scope.requestId().equals(group.requestId())
                    && actualGroups.putIfAbsent(group.groupId(),group)==null);
        }
        var bindings=new HashMap<Long,FileParseUnitProfileBinding>();
        for(var binding:units.findProfileBindings(scope)) {
            require(scope.equals(binding.scope()));var previous=bindings.putIfAbsent(binding.groupId(),binding);
            require(previous==null || previous.equals(binding));
        }
        var loaded=new HashMap<Long,FileParseProfileVersion>();
        var root=profile(scope.sourceAppId(),rootVersion,loaded);var rootStage=FileParseProjectionTransformRegistry.activeStage(root,stage);
        var result=new LinkedHashMap<Long,Target>();
        for(Long id:groupIds) {
            var group=actualGroups.get(id);require(group!=null && group.state()==FileParseGroupState.CONFIRMED);
            var binding=bindings.get(id);var target=binding==null?root:profile(scope.sourceAppId(),binding.profileVersionId(),loaded);
            require(binding==null || target.businessHandlerCode().equals(binding.businessHandlerCode()));
            var override=rootStage==null?null:FileParseProjectionTransformRegistry.activeStage(target,stage);
            result.put(id,new Target(group,root,target,override==null?root:target,rootStage==null?null:override==null?rootStage:override));
        }
        return Collections.unmodifiableMap(result);
    }
    private FileParseProfileVersion profile(Long app,Long id,Map<Long,FileParseProfileVersion> loaded) {
        require(id!=null && id>0);
        return loaded.computeIfAbsent(id,selected->{
            var profile=profiles.findVersionById(app,selected).orElseThrow(FileParseProductionProjectionTargets::invalid);
            require(app.equals(profile.appId()) && selected.equals(profile.profileVersionId())
                    && Set.of(FileParseProfileVersion.Status.PUBLISHED,FileParseProfileVersion.Status.RETIRED).contains(profile.status()));return profile;
        });
    }
    private static void require(boolean valid) {if(!valid)throw invalid();}
    private static IllegalArgumentException invalid() {return new IllegalArgumentException("FLOW_PROJECTION_TARGET_INVALID");}
}
