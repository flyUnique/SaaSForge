package io.saasforge.fileparsing.application.toolflow.stage;

import io.saasforge.fileparsing.adapter.toolflow.extract.CollectPagesTool;
import io.saasforge.fileparsing.adapter.toolflow.extract.FileParseExtractionToolSchemas;
import io.saasforge.fileparsing.adapter.toolflow.stage.BusinessStageContract;
import io.saasforge.fileparsing.adapter.toolflow.stage.CandidateStageContract;
import io.saasforge.fileparsing.adapter.toolflow.stage.ExtractionStageContract;
import io.saasforge.fileparsing.adapter.toolflow.stage.InitializationStageContract;
import io.saasforge.fileparsing.adapter.toolflow.stage.InputStageContract;
import io.saasforge.fileparsing.adapter.toolflow.stage.PreparseStageContract;
import io.saasforge.fileparsing.adapter.toolflow.stage.PreprocessStageContract;
import io.saasforge.fileparsing.adapter.toolflow.stage.RoutingStageContract;
import io.saasforge.fileparsing.adapter.toolflow.stage.TransformationStageContract;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowPortSchema;
import io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowStageSchema;
import io.saasforge.fileparsing.core.toolflow.schema.FileParseProjectionFrameSchema;
import io.saasforge.fileparsing.core.toolflow.schema.FileParseToolSchemas;
import io.saasforge.fileparsing.core.transform.FileParseImplementationDigests;
import java.util.Collection;
import java.util.EnumMap;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import tools.jackson.databind.JsonNode;

/** Server-owned lexical Stage ports. Trusted identity comes from the native admission, never an EVAL/constant. */
public final class FileParseFlowStageSchemas {
    private final Map<FileParseStageCode,FileParseFlowStageSchema> schemas;
    public FileParseFlowStageSchemas() {
        var values=new EnumMap<FileParseStageCode,FileParseFlowStageSchema>(FileParseStageCode.class);
        for(var stage:FileParseStageCode.values()) {
            Class<?> contract=switch(stage) {
                case INPUT_VALIDATE -> InputStageContract.class;
                case PREPROCESS -> PreprocessStageContract.class;
                case INITIALIZE -> InitializationStageContract.class;
                case PREPARSE -> PreparseStageContract.class;
                case ROUTE -> RoutingStageContract.class;
                case EXTRACT -> ExtractionStageContract.class;
                case CLEAN,NORMALIZE,MAP,AGGREGATE -> TransformationStageContract.class;
                case BUSINESS_MATCH,BUSINESS_VALIDATE -> BusinessStageContract.class;
                case BUILD_CANDIDATE -> CandidateStageContract.class;
            };
            JsonNode input; JsonNode output;
            if(Set.of(FileParseStageCode.CLEAN,FileParseStageCode.MAP,FileParseStageCode.AGGREGATE,FileParseStageCode.NORMALIZE).contains(stage)) {
                input=FileParseToolSchemas.object(Map.of("projection",FileParseProjectionFrameSchema.projection()),Set.of("projection"));
                output=input;
            } else if(stage==FileParseStageCode.EXTRACT) {
                input=FileParseToolSchemas.object(Map.of("pages",FileParseToolSchemas.array(FileParseExtractionToolSchemas.page(),10000,"PAGE_MANIFEST"),
                        "target",FileParseExtractionToolSchemas.target()),Set.of("pages","target")).put("x-flow-collect-outcomes",true);
                output=new CollectPagesTool().descriptor().outputSchema();
            } else {
                var source=FileParseToolSchemas.object(Map.of("itemKey",FileParseToolSchemas.string(256),"order",FileParseToolSchemas.integer(0,9999),
                        "source",FileParseToolSchemas.artifact(),"contentType",FileParseToolSchemas.string(256),
                        "sizeBytes",FileParseToolSchemas.string(20).put("pattern","^[0-9]{1,20}$"),"width",FileParseToolSchemas.integer(1,Integer.MAX_VALUE),
                        "height",FileParseToolSchemas.integer(1,Integer.MAX_VALUE)),Set.of("itemKey","order","source")).put("x-flow-port","GROUP_REF");
                input=FileParseToolSchemas.object(Map.of("sources",FileParseToolSchemas.array(source,10000,"GROUP_MANIFEST"),
                        "groups",FileParseToolSchemas.array(FileParseProjectionFrameSchema.projection(),10000,"GROUP_MANIFEST"),
                        "candidate",FileParseToolSchemas.jsonObject()),Set.of("sources","groups"));
                // Auxiliary material is ordinary bounded JSON; mandatory contracts do not accept it as authority.
                output=FileParseToolSchemas.jsonObject();
            }
            String digest=FileParseImplementationDigests.of(FileParseFlowStageSchemas.class,contract,FileParseToolSchemas.class,
                    FileParseProjectionFrameSchema.class,FileParseExtractionToolSchemas.class,FileParseFlowPortSchema.class);
            values.put(stage,new FileParseFlowStageSchema("native."+stage.name().toLowerCase(Locale.ROOT).replace('_','-'),"1",digest,stage,
                    new FileParseFlowPortSchema(input),new FileParseFlowPortSchema(output)));
        }
        schemas=Map.copyOf(values);
    }
    public FileParseFlowStageSchema require(FileParseStageCode stage) {return Objects.requireNonNull(schemas.get(Objects.requireNonNull(stage)));}
    public Collection<FileParseFlowStageSchema> all() {return schemas.values();}
}
