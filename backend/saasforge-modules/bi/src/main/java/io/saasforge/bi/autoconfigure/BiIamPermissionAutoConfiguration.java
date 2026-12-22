package io.saasforge.bi.autoconfigure;

import io.saasforge.bi.adapter.iam.IamBiPermissionCatalogAdapter;
import io.saasforge.bi.application.port.BiPermissionCatalogPort;
import io.saasforge.iam.application.IamPermissionCatalog;
import io.saasforge.iam.autoconfigure.IamPersistenceAutoConfiguration;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

@AutoConfiguration(
        after = IamPersistenceAutoConfiguration.class,
        before = BiApplicationAutoConfiguration.class
)
@ConditionalOnBean(IamPermissionCatalog.class)
public class BiIamPermissionAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean(BiPermissionCatalogPort.class)
    BiPermissionCatalogPort biPermissionCatalogPort(IamPermissionCatalog catalog) {
        return new IamBiPermissionCatalogAdapter(catalog);
    }
}
