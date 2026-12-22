package io.saasforge.fileparsing.autoconfigure;

import io.saasforge.fileparsing.adapter.toolflow.extract.FileParseExtractionTools;
import io.saasforge.fileparsing.adapter.toolflow.preprocess.FileParsePreprocessTools;
import io.saasforge.fileparsing.adapter.toolflow.transform.ProjectionTransformTool;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolRegistry;
import io.saasforge.fileparsing.core.transform.FileParseCleaningRules;
import io.saasforge.fileparsing.core.transform.FileParseProjectionTransformRegistry;
import io.saasforge.fileparsing.port.toolflow.FileParseTool;
import java.util.ArrayList;
import java.util.List;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

@AutoConfiguration(after=FileParsingRuntimeAutoConfiguration.class,before=FileParsingToolFlowAuthoringAutoConfiguration.class)
@ConditionalOnBean(FileParseProjectionTransformRegistry.class)
public class FileParsingToolFlowToolsAutoConfiguration {
    @Bean
    @ConditionalOnMissingBean(FileParseToolRegistry.class)
    public FileParseToolRegistry fileParseToolRegistry(FileParseProjectionTransformRegistry transforms,List<FileParseTool> extensions) {
        var tools=new ArrayList<FileParseTool>();
        tools.addAll(FileParsePreprocessTools.defaults());tools.addAll(FileParseExtractionTools.defaults());
        tools.add(new io.saasforge.fileparsing.adapter.toolflow.expression.ExpressionEvalTool());
        tools.add(new io.saasforge.fileparsing.adapter.toolflow.transform.NormalizeCandidateTool());
        for (var transform : transforms.list()) {
            if (FileParseCleaningRules.isRuleClean(transform.code(), transform.exactVersion())) continue;
            tools.add(new ProjectionTransformTool(transform.code(), transforms, transform.code(), transform.exactVersion()));
        }
        tools.addAll(extensions);
        return new FileParseToolRegistry(tools);
    }
}
