package io.saasforge.contract.autoconfigure;

import io.saasforge.common.id.MybatisPlusIdGenerator;
import io.saasforge.contract.adapter.persistence.jdbc.JdbcContractInstallationPreviewProofRepository;
import io.saasforge.contract.application.ContractTemplateInstallationService;
import io.saasforge.contract.port.ContractInstallationPreviewProofRepository;
import io.saasforge.contract.port.ContractInstallationPreviewExecutionAccessPort;
import io.saasforge.contract.port.ContractInstallationPreviewRepository;
import io.saasforge.contract.port.ContractTemplateInstallationRepository;
import java.time.Clock;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

@AutoConfiguration(after={ContractInstallationServicesAutoConfiguration.class,ContractInstallationPreviewPersistenceAutoConfiguration.class})
@ConditionalOnBean({JdbcTemplate.class,ContractTemplateInstallationRepository.class,ContractTemplateInstallationService.class,ContractInstallationPreviewRepository.class,PlatformTransactionManager.class,Clock.class,ContractInstallationPreviewExecutionAccessPort.class})
public class ContractInstallationPreviewProofPersistenceAutoConfiguration {
    @Bean @ConditionalOnMissingBean(ContractInstallationPreviewProofRepository.class)
    ContractInstallationPreviewProofRepository contractInstallationPreviewProofRepository(JdbcTemplate jdbc,ContractTemplateInstallationRepository candidates,
            ContractTemplateInstallationService contracts,ContractInstallationPreviewRepository requests,PlatformTransactionManager manager,Clock clock,ContractInstallationPreviewExecutionAccessPort access) {
        return new JdbcContractInstallationPreviewProofRepository(jdbc,candidates,contracts,requests,new TransactionTemplate(manager),MybatisPlusIdGenerator::nextId,clock,access);
    }
}
