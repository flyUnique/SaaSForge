package io.saasforge.esign.adapter.persistence.mybatis;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.esign.domain.EsignFlow;
import io.saasforge.esign.domain.EsignProvider;
import io.saasforge.esign.domain.EsignSignMode;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class MybatisPlusEsignFlowRepositoryTest {

    private static final Instant NOW = Instant.parse("2026-08-09T08:00:00Z");

    @Test
    void findsOrderedAttemptsByTenantAndBusinessReference() {
        EsignFlowMapper mapper = mock(EsignFlowMapper.class);
        EsignEntityConverter converter = new EsignEntityConverter(new tools.jackson.databind.json.JsonMapper());
        when(mapper.selectList(any())).thenReturn(List.of(
                converter.toEntity(flow(8002L, "attempt-2")),
                converter.toEntity(flow(8001L, "attempt-1"))
        ));
        MybatisPlusEsignFlowRepository repository = new MybatisPlusEsignFlowRepository(mapper, new tools.jackson.databind.json.JsonMapper());

        List<EsignFlow> attempts = repository.findByBizRef(101L, 1L, "CONTRACT_INSTANCE", "5001");

        assertThat(attempts).extracting(EsignFlow::id).containsExactly(8002L, 8001L);
    }

    @Test
    void reportsWhetherAnActiveAttemptExists() {
        EsignFlowMapper mapper = mock(EsignFlowMapper.class);
        when(mapper.selectCount(any())).thenReturn(1L, 0L);
        MybatisPlusEsignFlowRepository repository = new MybatisPlusEsignFlowRepository(mapper, new tools.jackson.databind.json.JsonMapper());

        assertThat(repository.existsActiveByBizRef(101L, 1L, "CONTRACT_INSTANCE", "5001")).isTrue();
        assertThat(repository.existsActiveByBizRef(101L, 1L, "CONTRACT_INSTANCE", "5002")).isFalse();
    }

    @Test
    void everyBusinessReferenceLookupCarriesItsSourceApp() {
        com.baomidou.mybatisplus.core.metadata.TableInfoHelper.initTableInfo(
                new org.apache.ibatis.builder.MapperBuilderAssistant(
                        new org.apache.ibatis.session.Configuration(), "esign-source-app-test"),
                EsignFlowEntity.class);
        EsignFlowMapper mapper = mock(EsignFlowMapper.class);
        java.util.concurrent.atomic.AtomicLong expectedApp = new java.util.concurrent.atomic.AtomicLong();
        org.mockito.stubbing.Answer<List<EsignFlowEntity>> verifyQuery = invocation -> {
            var query = (com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<EsignFlowEntity>)
                    invocation.getArgument(0);
            assertThat(query.getSqlSegment()).contains("tenant_id", "source_app_id", "biz_type");
            assertThat(query.getParamNameValuePairs().values()).contains(101L, expectedApp.get());
            return List.of();
        };
        when(mapper.selectList(any())).thenAnswer(verifyQuery);
        when(mapper.selectCount(any())).thenAnswer(invocation -> {
            verifyQuery.answer(invocation);
            return 0L;
        });
        var repository = new MybatisPlusEsignFlowRepository(mapper, new tools.jackson.databind.json.JsonMapper());
        var memory = new io.saasforge.esign.support.InMemoryEsignFlowRepository();
        var transactional = new io.saasforge.esign.support.TransactionAwareEsignFlowRepository();
        for (long app : List.of(2L, 3L)) {
            var flow = EsignFlow.create(8000L + app, "ES" + app, 101L, app, EsignProvider.ESIGNBAO,
                    "CONTRACT_INSTANCE", "5001", "FILE-1001", EsignSignMode.SEQUENTIAL,
                    NOW.plusSeconds(3600), "app-" + app, NOW);
            memory.save(flow);
            transactional.save(flow);
        }
        for (long sourceAppId : List.of(2L, 3L)) {
            assertThat(memory.findByBizRef(101L, sourceAppId, "CONTRACT_INSTANCE", "5001"))
                    .extracting(EsignFlow::sourceAppId).containsExactly(sourceAppId);
            assertThat(transactional.findByBizRef(101L, sourceAppId, "CONTRACT_INSTANCE", "5001"))
                    .extracting(EsignFlow::sourceAppId).containsExactly(sourceAppId);
            expectedApp.set(sourceAppId);
            assertThat(repository.findByBizRef(101L, sourceAppId, "CONTRACT_INSTANCE", "5001")).isEmpty();
            assertThat(repository.existsActiveByBizRef(101L, sourceAppId, "CONTRACT_INSTANCE", "5001")).isFalse();
            assertThat(repository.findFailedByBizIds(101L, sourceAppId, "CONTRACT_INSTANCE", List.of("5001")))
                    .isEmpty();
        }
    }

    private static EsignFlow flow(Long id, String idempotencyKey) {
        return EsignFlow.create(
                id,
                "ES" + id,
                101L,
                1L,
                EsignProvider.ESIGNBAO,
                "CONTRACT_INSTANCE",
                "5001",
                "FILE-1001",
                EsignSignMode.SEQUENTIAL,
                NOW.plusSeconds(3600),
                idempotencyKey,
                NOW
        );
    }
}
