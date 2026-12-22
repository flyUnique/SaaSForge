package io.saasforge.fileparsing.application.preprocess;

import io.saasforge.fileparsing.core.preprocess.FileParseAffineGeometry;
import io.saasforge.fileparsing.core.preprocess.FileParsePreprocessResult;
import io.saasforge.fileparsing.core.preprocess.FileParsePreprocessUnit;
import io.saasforge.fileparsing.core.stage.FileParseArtifactRelationWrite;
import io.saasforge.fileparsing.core.stage.FileParseArtifactWrite;
import io.saasforge.fileparsing.core.stage.FileParseInputItemWrite;
import io.saasforge.fileparsing.core.stage.FileParseWorkspaceWriter;
import io.saasforge.fileparsing.core.toolflow.proof.FileParseFlowPublicationContext;
import io.saasforge.fileparsing.core.workspace.FileParseArtifact;
import io.saasforge.fileparsing.core.workspace.FileParseArtifactRole;
import io.saasforge.fileparsing.core.workspace.FileParseInputItem;
import io.saasforge.fileparsing.core.workspace.FileParseInputItemState;
import io.saasforge.fileparsing.core.workspace.FileParseInputSourceKind;
import io.saasforge.fileparsing.port.StoredFileParseArtifact;
import tools.jackson.databind.json.JsonMapper;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/** Shared metadata-only publication inside the caller's verified native completion transaction. */
public final class FileParsePreprocessPublication {
    private FileParsePreprocessPublication() { }
    public static FileParsePreprocessResult publish(FileParseWorkspaceWriter publisher,FileParseFlowPublicationContext context,
            FileParsePreprocessUnit nativeUnit,FileParseArtifact source,StoredFileParseArtifact stored,
            FileParseAffineGeometry geometry,Map<String,Object> metadata) {
        return publish(publisher,context,nativeUnit,source,stored,geometry,metadata,false);
    }
    public static FileParsePreprocessResult publishFlow(FileParseWorkspaceWriter publisher,FileParseFlowPublicationContext context,
            FileParsePreprocessUnit nativeUnit,FileParseArtifact source,StoredFileParseArtifact stored,
            FileParseAffineGeometry geometry,Map<String,Object> metadata) {
        return publish(publisher,context,nativeUnit,source,stored,geometry,metadata,true);
    }
    private static FileParsePreprocessResult publish(FileParseWorkspaceWriter publisher,FileParseFlowPublicationContext context,
            FileParsePreprocessUnit nativeUnit,FileParseArtifact source,StoredFileParseArtifact stored,
            FileParseAffineGeometry geometry,Map<String,Object> metadata,boolean flow) {
        var scope=context.scope();var plan=nativeUnit.plan();
        if(!scope.equals(nativeUnit.context().scope()) || !scope.tenantId().equals(source.tenantId()) || !scope.sourceAppId().equals(source.sourceAppId())
                || !scope.requestId().equals(source.requestId()) || !plan.sourceArtifactId().equals(source.artifactId()) || !plan.inputDigest().equals(source.checksumSha256()))
            throw new IllegalArgumentException("native publication source scope or digest changed");
        FileParseInputItem derived=null;Long inputItemId=source.inputItemId();
        if(plan.outputRole()==FileParseArtifactRole.ARCHIVE_MEMBER) {
            derived=publisher.addInputItem(new FileParseInputItemWrite(scope.tenantId(),scope.sourceAppId(),scope.requestId(),source.inputItemId(),
                    FileParseInputSourceKind.ARCHIVE_MEMBER,stored.fileCode(),null,(String)metadata.get("safeFilename"),stored.contentType(),stored.sizeBytes(),stored.checksumSha256(),
                    (String)metadata.get("memberPath"),plan.order(),FileParseInputItemState.INSPECTED,metadata,"SYSTEM",null));inputItemId=derived.inputItemId();
        }
        var summary=new LinkedHashMap<>(metadata);var binding=new LinkedHashMap<String,Object>();
        binding.put("unitId",nativeUnit.id().toString());binding.put("planDigest",plan.digest());binding.put("recipeDigest",plan.recipe().digest());
        binding.put("sourceArtifactId",source.artifactId().toString());binding.put("inputDigest",source.checksumSha256());binding.put("outputDigest",stored.checksumSha256());
        binding.put("recipeCode",plan.recipe().code());binding.put("recipeVersion",plan.recipe().version());
        if(geometry!=null)binding.put("affine",JsonMapper.builder().build().convertValue(geometry,Map.class));summary.put("preprocessBinding",Map.copyOf(binding));
        Integer width=geometry==null?null:geometry.outputWidth();Integer height=geometry==null?null:geometry.outputHeight();
        if(plan.pageIndex()!=null)summary.put("pageIndex",plan.pageIndex());if(width!=null) {summary.put("width",width);summary.put("height",height);}
        summary.put("contentType",stored.contentType());summary.put("sizeBytes",stored.sizeBytes());
        var artifact=publisher.addArtifact(new FileParseArtifactWrite(scope.tenantId(),scope.sourceAppId(),scope.requestId(),inputItemId,context.receiptId(),
                plan.outputRole(),stored.fileCode(),stored.contentType(),stored.sizeBytes(),stored.checksumSha256(),plan.pageIndex(),plan.pageIndex()==null?null:"page-"+(plan.pageIndex()+1),
                width,height,Set.of(FileParseArtifactRole.PREPROCESS_PAGE,FileParseArtifactRole.ARCHIVE_MEMBER).contains(plan.outputRole())
                        || plan.outputRole()==FileParseArtifactRole.NATIVE_TEXT && (flow || Boolean.TRUE.equals(metadata.get("groupable"))),true,summary,"SYSTEM",null,context.executionRef()));
        publisher.addArtifactRelation(new FileParseArtifactRelationWrite(scope.tenantId(),scope.sourceAppId(),scope.requestId(),source.artifactId(),artifact.artifactId(),
                plan.relationType(),plan.order(),"SYSTEM",null,context.executionRef()));
        return new FileParsePreprocessResult(nativeUnit.id(),plan.digest(),nativeUnit.context().generation(),nativeUnit.attempt(),artifact,geometry,derived);
    }
}
