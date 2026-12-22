package io.saasforge.externalautomation.adapter.persistence.mybatis;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import io.saasforge.externalautomation.port.ExternalSiteAccountFilter;
import io.saasforge.externalautomation.core.ExternalAuthMode;
import io.saasforge.externalautomation.core.ExternalSiteAccount;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.apache.ibatis.session.Configuration;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class MybatisPlusExternalSiteAccountRepositoryTest {

    @BeforeAll
    static void initializeTableMetadata() {
        TableInfoHelper.initTableInfo(
                new MapperBuilderAssistant(new Configuration(), "external-site-account-repository-test"),
                ExternalSiteAccountEntity.class
        );
    }

    @Test
    void findsAccountOnlyThroughTenantScopedMapperQuery() {
        ExternalSiteAccountMapper mapper = mock(ExternalSiteAccountMapper.class);
        ExternalAutomationEntityConverter converter = new ExternalAutomationEntityConverter(new tools.jackson.databind.json.JsonMapper());
        ExternalSiteAccount account = ExternalSiteAccount.create(1L, 1L, 2001L, new io.saasforge.externalautomation.core.ExternalAccountOwner("CUSTOMER", 5001L), "mock", "主账号", "a***", "fingerprint", ExternalAuthMode.PASSWORD, "{}", new io.saasforge.security.SecurityActor(io.saasforge.security.PrincipalType.SYS_USER, 1001L, "Account Manager", "INTERNAL"), null, Instant.parse("2026-07-12T00:00:00Z")).associate(io.saasforge.externalautomation.testsupport.TestManagedCredentials.association(null), new io.saasforge.security.SecurityActor(io.saasforge.security.PrincipalType.SYS_USER, 1001L, "Account Manager", "INTERNAL"), null, Instant.parse("2026-07-12T00:00:00Z"));
        when(mapper.selectOne(any())).thenReturn(converter.toEntity(account));

        MybatisPlusExternalSiteAccountRepository repository = new MybatisPlusExternalSiteAccountRepository(mapper, converter);

        assertThat(repository.findById(1L, 1L, 2001L)).contains(account);
        verify(mapper).selectOne(any());
    }

    @Test
    @DisplayName("findPage applies explicit site code filter in tenant scope")
    @SuppressWarnings({"rawtypes", "unchecked"})
    void findPageAppliesSiteCodeFilter() {
        ExternalSiteAccountMapper mapper = mock(ExternalSiteAccountMapper.class);
        ExternalAutomationEntityConverter converter = new ExternalAutomationEntityConverter(new tools.jackson.databind.json.JsonMapper());
        when(mapper.selectPage(any(), any())).thenReturn(new Page<ExternalSiteAccountEntity>(1, 20));
        MybatisPlusExternalSiteAccountRepository repository = new MybatisPlusExternalSiteAccountRepository(mapper, converter);

        repository.findPage(1L, 1L, new ExternalSiteAccountFilter(new io.saasforge.externalautomation.core.ExternalAccountOwner("SYS_USER", 1001L), "hk-cr"), 0, 20);

        ArgumentCaptor<LambdaQueryWrapper> queryCaptor = ArgumentCaptor.forClass(LambdaQueryWrapper.class);
        verify(mapper).selectPage(any(Page.class), queryCaptor.capture());
        assertThat(queryCaptor.getValue().getSqlSegment()).contains("site_code");
    }
}
