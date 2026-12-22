package io.saasforge.dataexchange.adapter.datasource.jdbc;

import io.saasforge.dataexchange.config.DataExchangeProperties;
import io.saasforge.dataexchange.domain.datasource.ExchangeDatabaseType;
import io.saasforge.dataexchange.domain.datasource.TenantIsolationMode;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class JdbcDatabaseStrategiesTest {
    @Test
    void namedSourcesDefaultToTheirOwnProtocolPort() {
        var source = new DataExchangeProperties.Source();
        source.setDatabaseType("MYSQL");
        assertThat(source.getPort()).isEqualTo(3306);
        source.setDatabaseType("CLICKHOUSE");
        assertThat(source.getPort()).isEqualTo(8443);
        source.setPort(8124);
        assertThat(source.getPort()).isEqualTo(8124);
    }

    @Test
    void onlyPostgresCanOwnTheCurrentApplicationReference() {
        var properties = new DataExchangeProperties();
        var source = new DataExchangeProperties.Source();
        source.setDatabaseType("MYSQL"); source.setHost("localhost"); source.setDatabase("reporting");
        source.setUsername("reader"); properties.getSources().put("current", source);
        assertThatThrownBy(properties::validate).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void unsupportedModesFailAndDriverPropertiesKeepSecurityControls() {
        for (String type : new String[]{"MYSQL", "CLICKHOUSE"}) {
            assertThatThrownBy(() -> ExchangeDatabaseType.require(type).validateIsolation(TenantIsolationMode.DATABASE_POLICY))
                    .isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> JdbcDatabaseStrategies.require(type).jdbcUrl("localhost", 1234, "reporting", "PREFER"))
                    .isInstanceOf(IllegalArgumentException.class);
        }
        var limits = new ResolvedResourceLimits(2, 1000, 2000, 1000, 10);
        assertThat(JdbcDatabaseStrategies.require("CLICKHOUSE").driverProperties(limits))
                .containsEntry("clickhouse_setting_readonly", "1")
                .containsEntry("clickhouse_setting_timeout_overflow_mode", "throw")
                .containsEntry("clickhouse_setting_lock_acquire_timeout", "1")
                .containsEntry("jdbc_ignore_unsupported_values", "false");
        assertThat(JdbcDatabaseStrategies.require("MYSQL").driverProperties(limits))
                .containsEntry("allowMultiQueries", "false").containsEntry("allowLoadLocalInfile", "false");
        assertThatThrownBy(() -> JdbcDatabaseStrategies.require("ORACLE")).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void subsecondLockBudgetIsRejectedAndFractionalSecondsNeverRoundUp() {
        for (String type : new String[]{"MYSQL", "CLICKHOUSE"}) {
            assertThatThrownBy(() -> JdbcDatabaseStrategies.require(type).driverProperties(
                    new ResolvedResourceLimits(2, 1000, 2000, 750, 10)))
                    .isInstanceOf(IllegalArgumentException.class);
        }
        assertThat(JdbcDatabaseStrategies.require("CLICKHOUSE").driverProperties(
                new ResolvedResourceLimits(2, 1000, 2000, 1750, 10)))
                .containsEntry("clickhouse_setting_lock_acquire_timeout", "1");
    }
}
