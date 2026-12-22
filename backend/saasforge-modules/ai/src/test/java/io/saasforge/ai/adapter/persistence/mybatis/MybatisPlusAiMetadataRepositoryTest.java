package io.saasforge.ai.adapter.persistence.mybatis;

import io.saasforge.ai.port.AiPromptTemplateRepository;
import io.saasforge.ai.port.AiUseCaseRepository;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;

import static org.assertj.core.api.Assertions.assertThat;

class MybatisPlusAiMetadataRepositoryTest {

    @Test
    void repositoryPortsExposeAppAwareEffectiveMetadataLookups() {
        assertThat(signatureNames(AiUseCaseRepository.class))
                .contains(
                        "findEffectiveEnabled(Long,Long,String)",
                        "findByScope(Long,Long,String)",
                        "listVisible(Long,Long)",
                        "delete(AiUseCase)"
                )
                .doesNotContain("findEnabled(Long,String)");
        assertThat(signatureNames(AiPromptTemplateRepository.class))
                .contains(
                        "findEffectiveActive(Long,Long,String,int)",
                        "findByScope(Long,Long,String,int)",
                        "findActiveByScope(Long,Long,String)",
                        "listVisible(Long,Long,String)",
                        "deleteDraftsByScope(Long,Long,String)"
                )
                .doesNotContain("findActive(Long,String,int)");
    }

    @Test
    void mybatisMetadataRepositoriesDoNotUseDefaultAppFallback() throws Exception {
        assertThat(source("MybatisPlusAiUseCaseRepository.java"))
                .doesNotContain("1L")
                .contains("tenant_id is null");
        assertThat(source("MybatisPlusAiPromptTemplateRepository.java"))
                .doesNotContain("1L")
                .contains("tenant_id is null")
                .contains("ORDER BY");
    }

    private static java.util.List<String> signatureNames(Class<?> type) {
        return Arrays.stream(type.getDeclaredMethods())
                .map(MybatisPlusAiMetadataRepositoryTest::signatureName)
                .toList();
    }

    private static String signatureName(Method method) {
        return method.getName() + "("
                + Arrays.stream(method.getParameterTypes())
                .map(Class::getSimpleName)
                .collect(java.util.stream.Collectors.joining(","))
                + ")";
    }

    private static String source(String fileName) throws Exception {
        return Files.readString(Path.of(
                "src/main/java/io/saasforge/ai/adapter/persistence/mybatis/" + fileName
        ));
    }
}
