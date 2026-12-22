package io.saasforge.fileparsing.autoconfigure;

import io.saasforge.fileparsing.core.profile.FileParseProfileDefinition.StageDefinition;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.transform.FileParseProjectionTransformRegistry;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import tools.jackson.databind.ObjectMapper;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class FileParsingProjectionTransformAutoConfigurationTest {
    @Test
    void publishesTextReplacementWithoutEmbeddingBusinessRulesInTheProfile() {
        new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(FileParsingProjectionTransformAutoConfiguration.class))
                .withBean(ObjectMapper.class, ObjectMapper::new)
                .run(context -> {
                    var registry = context.getBean(FileParseProjectionTransformRegistry.class);
                    var stage = stage(Map.of());
                    assertThat(registry.freeze(stage).frozenTransform()).isNotNull();
                    assertThatThrownBy(() -> registry.freeze(stage(Map.of("rules", List.of("untrusted")))))
                            .isInstanceOf(IllegalArgumentException.class);
                });
    }

    private static StageDefinition stage(Map<String, Object> parameters) {
        return new StageDefinition(FileParseStageCode.CLEAN, "document.rule-clean", "1", "local", 10, false, parameters);
    }
}
