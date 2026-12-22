package io.saasforge.bi.adapter.persistence.mybatis;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.bi.adapter.persistence.mybatis.chart.BiChartEntityConverter;
import io.saasforge.bi.adapter.persistence.mybatis.dashboard.BiDashboardEntityConverter;
import io.saasforge.bi.adapter.persistence.mybatis.dataset.BiDatasetEntityConverter;
import io.saasforge.bi.adapter.persistence.mybatis.semantic.BiSemanticEntityConverter;
import io.saasforge.bi.domain.BiMaintenanceAuditFixtures.Kind;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.util.List;

import static io.saasforge.bi.domain.BiMaintenanceAuditFixtures.audit;
import static io.saasforge.bi.domain.BiMaintenanceAuditFixtures.invoke;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class BiVersionMaintenanceAuditEntityTest {
    @ParameterizedTest
    @EnumSource(Kind.class)
    void nativeEntitiesRoundTripIndependentMaintainer(Kind kind) {
        Object version = kind.edited();
        Object converter = switch (kind) {
            case DATASET -> new BiDatasetEntityConverter(new tools.jackson.databind.json.JsonMapper());
            case DIMENSION, METRIC -> new BiSemanticEntityConverter(new tools.jackson.databind.json.JsonMapper());
            case CHART -> new BiChartEntityConverter(new tools.jackson.databind.json.JsonMapper());
            case DASHBOARD -> new BiDashboardEntityConverter(new tools.jackson.databind.json.JsonMapper());
        };
        Object entity = invoke(converter, "toEntity", new Class<?>[]{version.getClass()}, version);
        assertThat(invoke(entity, "getUpdatedBy", new Class<?>[0])).isEqualTo(702L);
        assertThat(invoke(entity, "getUpdatedByType", new Class<?>[0])).isEqualTo("SYS_USER");
        Object restored = read(converter, entity, kind);
        assertThat(restored).isEqualTo(version);
        assertThat(audit(restored).createdBy()).isEqualTo(701L);
    }

    @ParameterizedTest
    @EnumSource(Kind.class)
    void nativeEntitiesRejectUnknownHistoricalMaintainer(Kind kind) {
        Object version = kind.edited();
        Object converter = switch (kind) {
            case DATASET -> new BiDatasetEntityConverter(new tools.jackson.databind.json.JsonMapper());
            case DIMENSION, METRIC -> new BiSemanticEntityConverter(new tools.jackson.databind.json.JsonMapper());
            case CHART -> new BiChartEntityConverter(new tools.jackson.databind.json.JsonMapper());
            case DASHBOARD -> new BiDashboardEntityConverter(new tools.jackson.databind.json.JsonMapper());
        };
        Object entity = invoke(converter, "toEntity", new Class<?>[]{version.getClass()}, version);
        invoke(entity, "setUpdatedByType", new Class<?>[]{String.class}, "UNKNOWN_HISTORY");
        invoke(entity, "setUpdatedBy", new Class<?>[]{Long.class}, (Object) null);

        assertThatThrownBy(() -> read(converter, entity, kind))
                .isInstanceOf(IllegalArgumentException.class);
    }

    private static Object read(Object converter, Object entity, Kind kind) {
        return switch (kind) {
            case DATASET, DIMENSION, METRIC -> invoke(converter, "toDomain", new Class<?>[]{entity.getClass()}, entity);
            case CHART -> invoke(converter, "toDomain", new Class<?>[]{entity.getClass(), List.class, List.class},
                    entity, List.of(), List.of());
            case DASHBOARD -> invoke(converter, "toDomain", new Class<?>[]{entity.getClass(), List.class, List.class, List.class},
                    entity, List.of(), List.of(), List.of());
        };
    }
}
