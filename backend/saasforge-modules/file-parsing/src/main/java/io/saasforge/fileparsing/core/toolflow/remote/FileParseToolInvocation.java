package io.saasforge.fileparsing.core.toolflow.remote;

import io.saasforge.common.json.JsonContractSupport;
import io.saasforge.fileparsing.core.crypto.CanonicalJson;
import io.saasforge.fileparsing.core.stage.FileParseOutputUpload;
import io.saasforge.fileparsing.core.stage.FileParseResourceProfile;
import io.saasforge.fileparsing.core.stage.StageInputArtifactRef;
import io.saasforge.fileparsing.core.toolflow.FileParseFlowContracts;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowOwner;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolInput;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/** Transient transport envelope. Signed URLs/headers must never be copied into persisted Flow facts or logs. */
public record FileParseToolInvocation(String contractVersion,Identity identity,FileParseToolInput input,
        FileParseResourceProfile limits,List<StageInputArtifactRef> inputs,List<FileParseOutputUpload> outputs) {
    public static final String VERSION="file-parse-tool/v1";
    public record Identity(String invocationCode,FileParseFlowOwner owner,Long flowRunId,Long nodeId,Long attemptId,int nodeAttempt,
            long ownerGeneration,long flowGeneration,Long parentJobId,Long jobId,int jobAttempt,int executionWindowNo,
            Long stageReceiptId,Long rootSupervisionGeneration,Integer rootSupervisionAttempt,String toolCode,String toolVersion,
            String toolDigest,String inputDigest,FileParseFlowRuntimeRecords.NativeReference nativeReference,Instant issuedAt,Instant deadline) {
        public Identity {
            invocationCode=FileParseFlowContracts.text(invocationCode,"remote invocation");
            if(!invocationCode.matches("[A-Za-z0-9:._-]{1,200}"))throw new IllegalArgumentException("invalid remote invocation identity");
            Objects.requireNonNull(owner);Objects.requireNonNull(nativeReference);Objects.requireNonNull(issuedAt);Objects.requireNonNull(deadline);
            for(Long id:new Long[]{flowRunId,nodeId,attemptId,parentJobId,jobId})FileParseFlowContracts.positiveId(id);
            toolCode=FileParseFlowContracts.code(toolCode);toolVersion=FileParseFlowContracts.version(toolVersion);
            toolDigest=FileParseFlowContracts.digest(toolDigest);inputDigest=FileParseFlowContracts.digest(inputDigest);
            if(nodeAttempt<1 || nodeAttempt>3 || ownerGeneration<0 || flowGeneration<1 || jobAttempt<1 || executionWindowNo<1
                    || !deadline.isAfter(issuedAt) || !Set.of("MANAGED_FUNCTION_INVOCATION","SANDBOX_EXECUTION").contains(nativeReference.kind()))
                throw new IllegalArgumentException("invalid remote execution fence");
            if(owner.kind()==FileParseFlowOwner.Kind.DEBUG_CASE) {
                if(stageReceiptId!=null || rootSupervisionGeneration!=null || rootSupervisionAttempt!=null)throw new IllegalArgumentException("Debug Tool has no production receipt");
            } else {
                FileParseFlowContracts.positiveId(stageReceiptId);
                if(owner.kind()==FileParseFlowOwner.Kind.PRODUCTION_UNIT) {
                    if(rootSupervisionGeneration==null || rootSupervisionGeneration<0 || rootSupervisionAttempt==null || rootSupervisionAttempt<1)
                        throw new IllegalArgumentException("remote unit requires original root supervision");
                } else if(rootSupervisionGeneration!=null || rootSupervisionAttempt!=null)throw new IllegalArgumentException("stage Tool has no root supervision");
            }
        }
    }
    public FileParseToolInvocation {
        if(!VERSION.equals(contractVersion))throw new IllegalArgumentException("unsupported remote Tool contract");
        Objects.requireNonNull(identity);Objects.requireNonNull(input);Objects.requireNonNull(limits);inputs=List.copyOf(inputs);outputs=List.copyOf(outputs);
        if(java.time.Duration.between(identity.issuedAt(),identity.deadline()).compareTo(java.time.Duration.ofSeconds(limits.timeoutSeconds()))<0
                || !input.artifacts().isEmpty() || !CanonicalJson.sha256Hex(JsonContractSupport.strictMapper().valueToTree(input)).equals(identity.inputDigest())
                || inputs.size()>10000 || outputs.size()>limits.maximumArtifacts())throw new IllegalArgumentException("remote Tool input or budget differs");
        var codes=new HashSet<String>();var slots=new HashSet<String>();long reserved=0;
        for(var output:outputs) {
            reserved=Math.addExact(reserved,output.maximumBytes());
            if(!codes.add(output.fileCode()) || !slots.add(output.slotCode()) || output.expiresAt().isAfter(identity.deadline()) || !output.expiresAt().isAfter(identity.issuedAt()) || reserved>limits.maximumBytes())
                throw new IllegalArgumentException("invalid reserved remote output slots");
        }
        for(var source:inputs)if(source.expiresAt().isAfter(identity.deadline()) || !source.expiresAt().isAfter(identity.issuedAt()))throw new IllegalArgumentException("remote input URL outlives invocation");
    }
}
