package io.saasforge.fileparsing.autoconfigure;

import io.saasforge.fileparsing.application.quality.FileParseFlowUnitProofVerifier;
import io.saasforge.fileparsing.application.toolflow.compile.FileParseFlowPublicationAdmission;
import io.saasforge.fileparsing.application.toolflow.proof.FileParseFlowProofVerifier;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolRegistry;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import tools.jackson.databind.ObjectMapper;

@AutoConfiguration(after={FileParsingToolFlowProofAutoConfiguration.class,FileParsingToolFlowTargetAutoConfiguration.class},
        before=FileParsingToolFlowExtractionRootsAutoConfiguration.class)
@ConditionalOnBean({FileParseFlowPublicationAdmission.class,FileParseFlowProofVerifier.class,FileParseToolRegistry.class})
public class FileParsingToolFlowUnitProofAutoConfiguration {
    @Bean
    @ConditionalOnMissingBean(FileParseFlowUnitProofVerifier.class)
    public FileParseFlowUnitProofVerifier fileParseFlowUnitProofVerifier(FileParseFlowPublicationAdmission admission,FileParseFlowProofVerifier proofs,FileParseToolRegistry tools,ObjectMapper json) {
        return new FileParseFlowUnitProofVerifier(admission,proofs,tools,json);
    }
}
