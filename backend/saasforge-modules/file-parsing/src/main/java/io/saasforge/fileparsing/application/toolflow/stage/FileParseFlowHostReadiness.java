package io.saasforge.fileparsing.application.toolflow.stage;

import io.saasforge.fileparsing.application.toolflow.compile.FileParseFlowCompiler;
import io.saasforge.fileparsing.application.toolflow.proof.FileParseFlowProofVerifier;
import io.saasforge.fileparsing.core.stage.FileParseExecutionTarget;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.toolflow.definition.FileParseFlowNodeDefinition.ToolRef;
import io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowPlan;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowOwner;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolRegistry;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowHostAdmission;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowProofMetadataPort;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowToolInvocationPort;
import java.util.List;
import java.util.Objects;
import java.util.function.Predicate;

/** Publication qualification examines the installed execution and independent ownership proof for every branch. */
public final class FileParseFlowHostReadiness implements FileParseFlowHostAdmission {
    private final FileParseStageContractRegistry contracts;
    private final FileParseFlowStageSchemas schemas;
    private final FileParseToolRegistry tools;
    private final FileParseFlowToolInvocationPort invocations;
    private final FileParseFlowProofMetadataPort metadata;
    private final Predicate<FileParseStageCode> sourceInputs;
    public FileParseFlowHostReadiness(FileParseStageContractRegistry contracts, FileParseFlowStageSchemas schemas,
            FileParseToolRegistry tools, FileParseFlowToolInvocationPort invocations, FileParseFlowProofMetadataPort metadata,
            FileParseFlowProofVerifier proofs, Predicate<FileParseStageCode> sourceInputs) {
        this.contracts=Objects.requireNonNull(contracts);this.schemas=Objects.requireNonNull(schemas);this.tools=Objects.requireNonNull(tools);
        this.invocations=Objects.requireNonNull(invocations);this.metadata=Objects.requireNonNull(metadata);Objects.requireNonNull(proofs);
        this.sourceInputs=Objects.requireNonNull(sourceInputs);
    }
    @Override public void requireReady(FileParseStageCode stage, FileParseExecutionTarget target, FileParseFlowPlan plan) {
        if(target!=FileParseExecutionTarget.IN_PROCESS || plan.stageCode()!=stage || !sourceInputs.test(stage)
                || !schemas.require(stage).input().equals(plan.inputSchema()))throw unavailable();
        try { contracts.require(stage); } catch(IllegalArgumentException missing) { throw unavailable(); }
        var owners=stage==FileParseStageCode.EXTRACT?List.of(FileParseFlowOwner.Kind.PRODUCTION_UNIT)
                :List.of(FileParseFlowOwner.Kind.PRODUCTION_STAGE);
        for(var owner:owners)requireOwnerReady(owner,stage,plan);
    }
    public void requireOwnerReady(FileParseFlowOwner.Kind owner, FileParseStageCode stage, FileParseFlowPlan plan) {
        if(!metadata.supports(owner))throw unavailable();
        for(var dependency:plan.tools()) {
            var tool=tools.require(dependency.code(),dependency.version());var descriptor=tool.descriptor();
            if(!descriptor.allowedStages().contains(stage) || !descriptor.supportedTargets().contains(FileParseExecutionTarget.IN_PROCESS)
                    || !descriptor.implementationDigest().equals(dependency.implementationDigest())
                    || !FileParseFlowCompiler.descriptorDigest(descriptor).equals(dependency.descriptorDigest())
                    || !invocations.supports(owner,new ToolRef(dependency.code(),dependency.version())))throw unavailable();
        }
    }
    private static IllegalStateException unavailable() {return new IllegalStateException("FLOW_HOST_NOT_READY");}
}
