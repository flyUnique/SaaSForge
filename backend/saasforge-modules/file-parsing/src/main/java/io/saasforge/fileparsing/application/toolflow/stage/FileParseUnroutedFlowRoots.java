package io.saasforge.fileparsing.application.toolflow.stage;

import io.saasforge.fileparsing.core.flow.FileParseExecutionScope;
import io.saasforge.fileparsing.core.flow.FileParseUnitInputDigest;
import io.saasforge.fileparsing.core.flow.FileParseUnitKind;
import io.saasforge.fileparsing.core.flow.FileParseUnitPlan;
import io.saasforge.fileparsing.core.profile.FileParseProfileVersion;
import io.saasforge.fileparsing.core.stage.FileParseProcessorContext;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.toolflow.FileParseFlowContracts;
import io.saasforge.fileparsing.core.toolflow.definition.FileParseFlowHosts;
import io.saasforge.fileparsing.core.workspace.FileParseArtifact;
import io.saasforge.fileparsing.core.workspace.FileParseArtifactRole;
import io.saasforge.fileparsing.core.workspace.FileParseGroup;
import io.saasforge.fileparsing.core.workspace.FileParseGroupItem;
import io.saasforge.fileparsing.core.workspace.FileParseGroupState;
import io.saasforge.fileparsing.port.FileParseExecutionUnitRepository;
import io.saasforge.fileparsing.port.FileParseProfileRepository;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import tools.jackson.databind.ObjectMapper;

/** Real native groups become real ROOT plans; the existing UNIT service freezes and executes them atomically. */
public final class FileParseUnroutedFlowRoots {
    private final FileParseExecutionUnitRepository units;
    private final FileParseProfileRepository profiles;
    private final ObjectMapper json;
    public FileParseUnroutedFlowRoots(FileParseExecutionUnitRepository units,FileParseProfileRepository profiles,ObjectMapper json) {
        this.units=Objects.requireNonNull(units);this.profiles=Objects.requireNonNull(profiles);this.json=Objects.requireNonNull(json);
    }
    public List<FileParseUnitPlan> plan(FileParseProcessorContext context) {
        require(context.stageCode()==FileParseStageCode.EXTRACT && !context.safeInputs().containsKey("_fileParseUnitId"));
        var scope=new FileParseExecutionScope(context.tenantId(),context.sourceAppId(),context.requestId());var workspace=context.requireWorkspace();var request=workspace.request();
        require(scope.tenantId().equals(request.tenantId()) && scope.sourceAppId().equals(request.sourceAppId()) && scope.requestId().equals(request.requestId()));
        var groups=workspace.groups().stream().sorted(Comparator.comparingInt(FileParseGroup::groupOrder).thenComparing(FileParseGroup::groupId)).toList();
        require(!groups.isEmpty() && groups.size()<=FileParseExecutionUnitRepository.MAXIMUM_FREEZE_BATCH_SIZE);var orders=new HashMap<Long,Integer>();
        for(var group:groups)require(scope.tenantId().equals(group.tenantId()) && scope.sourceAppId().equals(group.sourceAppId()) && scope.requestId().equals(group.requestId())
                && group.state()==FileParseGroupState.CONFIRMED && orders.putIfAbsent(group.groupId(),group.groupOrder())==null);
        var retained=units.findByRequest(scope);
        if(!retained.isEmpty()) {
            require(retained.size()<=FileParseExecutionUnitRepository.MAXIMUM_FREEZE_BATCH_SIZE);
            for(var unit:retained)require(scope.equals(unit.scope()) && unit.plan().kind()==FileParseUnitKind.ROOT && orders.containsKey(unit.plan().groupId()));
            return retained.stream().map(io.saasforge.fileparsing.core.flow.FileParseUnitSnapshot::plan)
                    .sorted(Comparator.comparingInt((FileParseUnitPlan plan)->orders.get(plan.groupId())).thenComparing(FileParseUnitPlan::unitCode)).toList();
        }
        var profile=profiles.findVersionById(scope.sourceAppId(),request.profileVersionId()).orElseThrow(FileParseUnroutedFlowRoots::invalid);
        require(scope.sourceAppId().equals(profile.appId()) && request.profileVersionId().equals(profile.profileVersionId()) && request.businessHandlerCode().equals(profile.businessHandlerCode())
                && Set.of(FileParseProfileVersion.Status.PUBLISHED,FileParseProfileVersion.Status.RETIRED).contains(profile.status()));
        var stages=profile.stageConfig().stream().filter(stage->!stage.skipped() && stage.stageCode()==FileParseStageCode.EXTRACT).toList();
        require(stages.size()==1 && FileParseFlowHosts.isHost(stages.getFirst()) && FileParseFlowContracts.sameValues(stages.getFirst().safeParameters(),context.safeParameters()));var stage=stages.getFirst();
        var artifacts=new HashMap<Long,FileParseArtifact>();
        for(var artifact:workspace.artifacts())require(scope.tenantId().equals(artifact.tenantId()) && scope.sourceAppId().equals(artifact.sourceAppId()) && scope.requestId().equals(artifact.requestId()) && artifacts.putIfAbsent(artifact.artifactId(),artifact)==null);
        var members=new HashMap<Long,List<FileParseGroupItem>>();
        for(var item:workspace.groupItems()) {
            require(scope.tenantId().equals(item.tenantId()) && scope.sourceAppId().equals(item.sourceAppId()) && scope.requestId().equals(item.requestId()) && orders.containsKey(item.groupId()));
            members.computeIfAbsent(item.groupId(),ignored->new ArrayList<>()).add(item);
        }
        var result=new ArrayList<FileParseUnitPlan>();
        for(var group:groups) {
            var items=members.getOrDefault(group.groupId(),List.of()).stream().sorted(Comparator.comparingInt(FileParseGroupItem::itemOrder)).toList();
            require(!items.isEmpty() && items.size()<=10000);var seen=new HashSet<Long>();var itemOrders=new HashSet<Integer>();var sources=new ArrayList<FileParseUnitInputDigest.Source>();
            for(var item:items) {
                var artifact=artifacts.get(item.artifactId());require(artifact!=null && seen.add(item.artifactId()) && itemOrders.add(item.itemOrder())
                        && Set.of(FileParseArtifactRole.PREPROCESS_PAGE,FileParseArtifactRole.NATIVE_TEXT,FileParseArtifactRole.ARCHIVE_MEMBER).contains(artifact.artifactRole()));
                sources.add(new FileParseUnitInputDigest.Source(artifact.artifactId(),artifact.checksumSha256()));
            }
            String digest=FileParseUnitInputDigest.compute(profile.profileVersionId(),profile.contentHash(),stage.processorCode(),stage.processorVersion(),stage.safeParameters(),sources,json);
            result.add(new FileParseUnitPlan("group-"+group.groupId()+"-unit-00000",group.groupId(),sources.stream().map(FileParseUnitInputDigest.Source::artifactId).toList(),
                    profile.profileVersionId(),profile.businessHandlerCode(),stage.processorCode(),stage.processorVersion(),stage.safeParameters(),digest,null,FileParseUnitKind.ROOT,null));
        }
        return List.copyOf(result);
    }
    private static void require(boolean valid) {if(!valid)throw invalid();}
    private static IllegalArgumentException invalid() {return new IllegalArgumentException("FLOW_NATIVE_ROOT_PLAN_INVALID");}
}
