package io.saasforge.dataexchange.adapter.datasource.jdbc;

import io.saasforge.dataexchange.application.port.DataSourceConfigurationRevision;
import io.saasforge.dataexchange.domain.datasource.ExchangeDataSource;
import io.saasforge.dataexchange.domain.datasource.ExchangeDataSourceVersion;
import io.saasforge.metadata.MetadataScope;
import org.junit.jupiter.api.Test;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class PostgresConnectionOwnerTest {
    @Test
    void wrongEntryAppIsRejectedBeforeSecretResolutionOrConnection() {
        var resolver = mock(JdbcConnectionPropertiesResolver.class);
        var tester = new JdbcDataSourceConnectionTester(resolver);
        var source = ExchangeDataSource.create(101L, 11L, "same_source", MetadataScope.APP, null, Instant.EPOCH);
        var version = mock(ExchangeDataSourceVersion.class);
        var revision = mock(DataSourceConfigurationRevision.class);
        assertThatThrownBy(() -> tester.test(12L, source, version)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> tester.testBound(12L, source, version, revision)).isInstanceOf(IllegalArgumentException.class);
        verifyNoInteractions(resolver, version, revision);
    }

    @Test
    void frozenRevisionAppMustMatchTrustedEntryAndPersistentOwner() {
        var source = ExchangeDataSource.create(101L, 11L, "same_source", MetadataScope.APP, null, Instant.EPOCH);
        var version = mock(ExchangeDataSourceVersion.class);
        var revision = mock(DataSourceConfigurationRevision.class);
        when(revision.appId()).thenReturn(12L);
        assertThatThrownBy(() -> JdbcConnectionOpener.boundContext(11L, source, version, revision))
                .isInstanceOf(IllegalArgumentException.class);
        verifyNoInteractions(version);
    }
}
