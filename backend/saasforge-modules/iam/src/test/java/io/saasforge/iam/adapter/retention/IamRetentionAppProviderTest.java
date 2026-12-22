package io.saasforge.iam.adapter.retention;

import io.saasforge.iam.adapter.persistence.mybatis.app.IamAppMapper;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class IamRetentionAppProviderTest {

    @Test
    void enumeratesRegisteredAppsIndependentlyOfCurrentTenantGrantsOrActiveStatus() {
        IamAppMapper mapper = mock(IamAppMapper.class);
        when(mapper.findRetentionAppIds()).thenReturn(List.of(11L, 22L));
        IamRetentionAppProvider provider = new IamRetentionAppProvider(mapper);

        assertThat(provider.findAppIds(101L)).containsExactly(11L, 22L);
        assertThat(provider.findAppIds(202L)).containsExactly(11L, 22L);
        verify(mapper, org.mockito.Mockito.times(2)).findRetentionAppIds();
    }

    @Test
    void rejectsInvalidTenantAndMalformedRegisteredIds() {
        IamAppMapper mapper = mock(IamAppMapper.class);
        IamRetentionAppProvider provider = new IamRetentionAppProvider(mapper);
        assertThatThrownBy(() -> provider.findAppIds(null)).isInstanceOf(IllegalArgumentException.class);
        when(mapper.findRetentionAppIds()).thenReturn(List.of(11L, 11L));
        assertThatThrownBy(() -> provider.findAppIds(101L)).isInstanceOf(IllegalStateException.class);
    }
}
