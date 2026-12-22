package io.saasforge.ai.adapter.persistence.mybatis;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.ai.core.AiExecutionMode;
import io.saasforge.ai.core.AiInvocation;
import io.saasforge.ai.core.AiInvocationStatus;
import io.saasforge.ai.core.AiInvocationType;
import io.saasforge.ai.core.AiPayloadDigest;
import io.saasforge.ai.core.AiPromptTemplate;
import io.saasforge.ai.core.AiStoredPayload;
import io.saasforge.ai.core.AiUseCase;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.Arrays;
import java.util.Set;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

class AiEntityConverterTest {

    private static final Instant NOW = Instant.parse("2026-07-11T00:00:00Z");

    @Test
    void convertsUseCaseTemplateAndInvocationWithoutLosingLongIdsOrJsonPayloads() {
        AiUseCase useCase = new AiUseCase(io.saasforge.common.id.MybatisPlusIdGenerator.nextId(), 2L,
                11L,
                "document-summary",
                AiExecutionMode.SYNC,
                true,
                "ai:use-case:invoke-sensitive",
                "structured-default",
                3,
                true,
                1L,
                1L,
                NOW,
                NOW,
                4L);
        AiPromptTemplate template = new AiPromptTemplate(io.saasforge.common.id.MybatisPlusIdGenerator.nextId(),
                2L, 11L, "document-summary", 3, "system", "user",
                "{\"type\":\"object\"}", "{\"type\":\"object\"}", new BigDecimal("0.2"),
                500, AiPromptTemplate.Status.ACTIVE, 1L, 1L, NOW, NOW, 5L
        );
        AiInvocation invocation = new AiInvocation(9001L, 2L, 11L, 9002L, AiInvocationType.STRUCTURED_USE_CASE, "document-summary", "kyc", "100", 3, "openai-compatible", "gpt-test", "idem-1", AiInvocationStatus.SUCCEEDED, 1, null, null, NOW, storedPayload("request"), null, storedPayload("response"), null, "{\"outputFieldCount\":1}", "req-1", null, NOW.plusSeconds(86_400), NOW, NOW, NOW, 6L, true);

        AiUseCaseEntityConverter useCaseConverter = new AiUseCaseEntityConverter();
        AiPromptTemplateEntityConverter templateConverter = new AiPromptTemplateEntityConverter();
        AiInvocationEntityConverter invocationConverter = new AiInvocationEntityConverter(new tools.jackson.databind.json.JsonMapper());

        AiUseCaseEntity useCaseEntity = useCaseConverter.toEntity(useCase);
        AiPromptTemplateEntity templateEntity = templateConverter.toEntity(template);
        AiInvocationEntity invocationEntity = invocationConverter.toEntity(invocation);

        assertThat(useCaseConverter.toDomain(useCaseEntity)).isEqualTo(useCase);
        assertThat(templateConverter.toDomain(templateEntity)).isEqualTo(template);
        assertThat(invocationConverter.toDomain(invocationEntity)).isEqualTo(invocation);
        assertThat(invocationEntity.getId()).isEqualTo(9001L);
        assertThat(invocationEntity.getResultSummaryPayload()).contains("outputFieldCount");
    }

    @Test
    void convertersDoNotDefaultAppScopeAndEntitiesExposeStoredPayloadColumns() throws Exception {
        assertThat(Files.readString(Path.of(
                "src/main/java/io/saasforge/ai/adapter/persistence/mybatis/AiUseCaseEntityConverter.java"
        ))).doesNotContain("1L");
        assertThat(Files.readString(Path.of(
                "src/main/java/io/saasforge/ai/adapter/persistence/mybatis/AiPromptTemplateEntityConverter.java"
        ))).doesNotContain("1L");

        assertThat(fieldNames(AiInvocationEntity.class)).contains(
                "sourceAppId", "invocationType", "status", "attemptCount",
                "requestPayload", "requestDigest", "requestRedactedAt",
                "responsePayload", "responseDigest", "responseRedactedAt"
        );
        assertThat(fieldNames(AiInvocationEntity.class))
                .doesNotContain("inputPayload", "resultPayload", "templateSnapshotPayload");
    }

    private static Set<String> fieldNames(Class<?> type) {
        return Arrays.stream(type.getDeclaredFields())
                .map(java.lang.reflect.Field::getName)
                .collect(Collectors.toUnmodifiableSet());
    }

    private static AiStoredPayload storedPayload(String seed) {
        return new AiStoredPayload(seed + "-payload", new AiPayloadDigest("a".repeat(64))
        );
    }
}
