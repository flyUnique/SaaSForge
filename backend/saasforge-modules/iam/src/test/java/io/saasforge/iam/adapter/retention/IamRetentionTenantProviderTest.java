package io.saasforge.iam.adapter.retention;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.saasforge.iam.adapter.persistence.mybatis.tenant.IamTenantMapper;
import io.saasforge.retention.core.RetentionTenantPage;

import org.junit.jupiter.api.Test;

import java.util.List;

class IamRetentionTenantProviderTest {

    private final IamTenantMapper mapper = mock(IamTenantMapper.class);
    private final IamRetentionTenantProvider provider = new IamRetentionTenantProvider(mapper);

    @Test
    void pagesTenantsAfterExclusiveCursor() {
        when(mapper.findRetentionTenantIds(10L, 2)).thenReturn(List.of(11L, 15L));

        RetentionTenantPage page = provider.findTenantPage(10L, 2);

        assertThat(page.tenantIds()).containsExactly(11L, 15L);
        assertThat(page.nextAfterTenantId()).isEqualTo(15L);
        assertThat(page.hasMore()).isTrue();
        verify(mapper).findRetentionTenantIds(10L, 2);
    }

    @Test
    void marksShortPageCompleteAndRejectsUnboundedLimit() {
        when(mapper.findRetentionTenantIds(null, 100)).thenReturn(List.of(1L, 2L));

        RetentionTenantPage page = provider.findTenantPage(null, 100);

        assertThat(page.hasMore()).isFalse();
        assertThat(page.nextAfterTenantId()).isEqualTo(2L);
        assertThatThrownBy(() -> provider.findTenantPage(null, 1_001))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("limit must be between 1 and 1000");
    }
}
