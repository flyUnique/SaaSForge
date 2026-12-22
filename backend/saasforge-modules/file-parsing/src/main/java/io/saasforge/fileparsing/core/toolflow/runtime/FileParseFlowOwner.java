package io.saasforge.fileparsing.core.toolflow.runtime;

import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.toolflow.FileParseFlowContracts;

import java.util.Objects;

/** Real execution owners; source references are never substituted for ownership. */
@com.fasterxml.jackson.annotation.JsonTypeInfo(use = com.fasterxml.jackson.annotation.JsonTypeInfo.Id.NAME, property = "ownerKind")
@com.fasterxml.jackson.annotation.JsonSubTypes({
        @com.fasterxml.jackson.annotation.JsonSubTypes.Type(value = FileParseFlowOwner.StageOwner.class, name = "PRODUCTION_STAGE"),
        @com.fasterxml.jackson.annotation.JsonSubTypes.Type(value = FileParseFlowOwner.UnitOwner.class, name = "PRODUCTION_UNIT"),
        @com.fasterxml.jackson.annotation.JsonSubTypes.Type(value = FileParseFlowOwner.DebugOwner.class, name = "DEBUG_CASE")})
public sealed interface FileParseFlowOwner permits FileParseFlowOwner.StageOwner, FileParseFlowOwner.UnitOwner, FileParseFlowOwner.DebugOwner {
    enum Kind { PRODUCTION_STAGE, PRODUCTION_UNIT, DEBUG_CASE }
    enum Purpose { STAGE, INITIAL_EXTRACT, REPAIR, RULE_REPLAY }
    enum Side { BASELINE, CANDIDATE }
    FileParseFlowScope scope();
    Long ownerId();
    FileParseStageCode owningStage();
    Kind kind();
    String slot();
    default FileParseStageCode toolStage() { return owningStage(); }
    record StageOwner(FileParseFlowScope scope, Long requestId, FileParseStageCode owningStage,
            @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL) Long projectionGroupId) implements FileParseFlowOwner {
        public StageOwner(FileParseFlowScope scope,Long requestId,FileParseStageCode owningStage) {this(scope,requestId,owningStage,null);}
        public StageOwner {
            Objects.requireNonNull(scope); requestId = FileParseFlowContracts.positiveId(requestId); Objects.requireNonNull(owningStage);
            if(projectionGroupId!=null) {
                FileParseFlowContracts.positiveId(projectionGroupId);
                if(!java.util.Set.of(FileParseStageCode.CLEAN,FileParseStageCode.MAP,FileParseStageCode.AGGREGATE,FileParseStageCode.NORMALIZE).contains(owningStage))
                    throw new IllegalArgumentException("projection group requires a transformation Stage");
            }
        }
        @Override public Long ownerId() { return requestId; }
        @Override public Kind kind() { return Kind.PRODUCTION_STAGE; }
        @Override public String slot() { return "stage/" + owningStage + (projectionGroupId==null?"":"/group/"+projectionGroupId); }
    }
    record UnitOwner(FileParseFlowScope scope, Long requestId, Long unitId, Long originalRootUnitId,
            Purpose purpose, String repairRoundCode, String repairSourceDigest, FileParseStageCode owningStage) implements FileParseFlowOwner {
        public UnitOwner {
            Objects.requireNonNull(scope); requestId = FileParseFlowContracts.positiveId(requestId); unitId = FileParseFlowContracts.positiveId(unitId);
            originalRootUnitId = FileParseFlowContracts.positiveId(originalRootUnitId); Objects.requireNonNull(owningStage);
            if (purpose != Purpose.INITIAL_EXTRACT && purpose != Purpose.REPAIR
                    || purpose == Purpose.REPAIR && (unitId.equals(originalRootUnitId) || owningStage != FileParseStageCode.BUSINESS_MATCH)
                    || purpose == Purpose.INITIAL_EXTRACT && (!unitId.equals(originalRootUnitId) || repairRoundCode != null || repairSourceDigest != null || owningStage != FileParseStageCode.EXTRACT))
                throw new IllegalArgumentException("invalid extraction unit flow owner");
            if (purpose == Purpose.REPAIR) {
                repairRoundCode = FileParseFlowContracts.id(repairRoundCode);
                repairSourceDigest = FileParseFlowContracts.digest(repairSourceDigest);
            }
        }
        @Override public Long ownerId() { return unitId; }
        @Override public Kind kind() { return Kind.PRODUCTION_UNIT; }
        @Override public String slot() { return "unit/" + unitId + "/" + purpose + "/" + (repairRoundCode == null ? "initial" : repairRoundCode); }
        @Override public FileParseStageCode toolStage() { return FileParseStageCode.EXTRACT; }
    }
    record DebugOwner(FileParseFlowScope scope, Long runId, Long runCaseId, Side side, String rootCode,
            FileParseStageCode owningStage, Purpose purpose, String repairRoundCode, String sidePlanDigest, String repairSourceDigest) implements FileParseFlowOwner {
        public DebugOwner {
            Objects.requireNonNull(scope); runId = FileParseFlowContracts.positiveId(runId); runCaseId = FileParseFlowContracts.positiveId(runCaseId);
            Objects.requireNonNull(side); Objects.requireNonNull(owningStage); Objects.requireNonNull(purpose);
            if (rootCode == null || !rootCode.matches("[A-Za-z0-9_.:-]{1,160}")) throw new IllegalArgumentException("invalid debug technical root");
            sidePlanDigest = FileParseFlowContracts.digest(sidePlanDigest);
            if (purpose == Purpose.REPAIR) {
                if (owningStage != FileParseStageCode.BUSINESS_MATCH) throw new IllegalArgumentException("repair belongs to BUSINESS_MATCH");
                repairRoundCode = FileParseFlowContracts.id(repairRoundCode);
                repairSourceDigest = FileParseFlowContracts.digest(repairSourceDigest);
            } else if (repairRoundCode != null || repairSourceDigest != null
                    || purpose == Purpose.INITIAL_EXTRACT && owningStage != FileParseStageCode.EXTRACT
                    || purpose == Purpose.RULE_REPLAY && !java.util.Set.of(FileParseStageCode.CLEAN, FileParseStageCode.MAP, FileParseStageCode.AGGREGATE).contains(owningStage))
                throw new IllegalArgumentException("invalid debug flow purpose or repair source");
        }
        @Override public Long ownerId() { return runCaseId; }
        @Override public Kind kind() { return Kind.DEBUG_CASE; }
        @Override public String slot() { return "side/" + side + "/root/" + rootCode + "/stage/" + owningStage + "/purpose/" + purpose
                + "/round/" + (repairRoundCode == null ? "initial" : repairRoundCode); }
        @Override public FileParseStageCode toolStage() { return purpose == Purpose.REPAIR ? FileParseStageCode.EXTRACT : owningStage; }
    }
}
