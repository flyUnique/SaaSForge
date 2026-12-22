package io.saasforge.fileparsing.autoconfigure;

import io.saasforge.fileparsing.core.transform.BuiltinFileParseProjectionTransform;
import io.saasforge.fileparsing.core.transform.FileParseProjectionTransformRegistry;
import io.saasforge.fileparsing.core.transform.FileParseRuleCleaningTransform;
import io.saasforge.fileparsing.port.FileParseProjectionTransform;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import tools.jackson.databind.ObjectMapper;
import java.util.ArrayList;
import java.util.List;

@AutoConfiguration(before = FileParsingRuntimeAutoConfiguration.class)
public class FileParsingProjectionTransformAutoConfiguration {
    @Bean @ConditionalOnMissingBean
    FileParseProjectionTransformRegistry fileParseProjectionTransformRegistry(List<FileParseProjectionTransform> plugins, ObjectMapper mapper) {
        var all = new ArrayList<>(plugins);
        FileParseProjectionTransformRegistry.STAGES.forEach(stage -> all.add(new BuiltinFileParseProjectionTransform(stage, mapper)));
        all.add(new FileParseRuleCleaningTransform(mapper));
        return new FileParseProjectionTransformRegistry(all, mapper);
    }
}
