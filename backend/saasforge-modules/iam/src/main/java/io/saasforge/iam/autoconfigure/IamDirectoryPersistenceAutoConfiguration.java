package io.saasforge.iam.autoconfigure;

import io.saasforge.common.id.MybatisPlusIdGenerator;
import io.saasforge.event.publisher.EventPublisher;
import io.saasforge.iam.adapter.event.DefaultExternalIdentityChangePublisher;
import io.saasforge.iam.adapter.persistence.mybatis.directory.IamExternalIdentityMapper;
import io.saasforge.iam.adapter.persistence.mybatis.directory.MybatisExternalIdentityRepository;
import io.saasforge.iam.application.directory.DirectoryUserProvisioningService;
import io.saasforge.iam.core.directory.DirectoryEventDefinitionProvider;
import io.saasforge.iam.port.IamUserRepository;
import io.saasforge.iam.port.directory.ExternalIdentityChangePublisher;
import io.saasforge.iam.port.directory.ExternalIdentityRepository;
import org.apache.ibatis.session.SqlSessionFactory;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

import java.time.Clock;

@AutoConfiguration(after = IamPersistenceAutoConfiguration.class)
@ConditionalOnBean(SqlSessionFactory.class)
public class IamDirectoryPersistenceAutoConfiguration {
    @Bean
    @ConditionalOnMissingBean(ExternalIdentityRepository.class)
    ExternalIdentityRepository externalIdentityRepository(IamExternalIdentityMapper mapper) {
        return new MybatisExternalIdentityRepository(mapper);
    }

    @Bean
    @ConditionalOnMissingBean(ExternalIdentityChangePublisher.class)
    ExternalIdentityChangePublisher externalIdentityChangePublisher(EventPublisher publisher) {
        return new DefaultExternalIdentityChangePublisher(publisher);
    }

    @Bean
    @ConditionalOnMissingBean(DirectoryUserProvisioningService.class)
    DirectoryUserProvisioningService directoryUserProvisioningService(IamUserRepository users,
            ExternalIdentityRepository identities, ExternalIdentityChangePublisher publisher, Clock clock) {
        return new DirectoryUserProvisioningService(users, identities, publisher, MybatisPlusIdGenerator::nextId, clock);
    }

    @Bean
    @ConditionalOnMissingBean(io.saasforge.iam.port.directory.DirectorySyncRunRepository.class)
    io.saasforge.iam.port.directory.DirectorySyncRunRepository directorySyncRunRepository(
            io.saasforge.iam.adapter.persistence.mybatis.directory.DirectorySyncRunMapper runs,
            io.saasforge.iam.adapter.persistence.mybatis.directory.DirectorySyncItemMapper items) {
        return new io.saasforge.iam.adapter.persistence.mybatis.directory.MybatisDirectorySyncRunRepository(runs, items);
    }

    @Bean
    @ConditionalOnMissingBean(io.saasforge.iam.port.directory.DirectoryUserCandidateRepository.class)
    io.saasforge.iam.port.directory.DirectoryUserCandidateRepository directoryUserCandidates(
            io.saasforge.iam.adapter.persistence.mybatis.user.IamUserMapper users) {
        return new io.saasforge.iam.adapter.persistence.mybatis.directory.MybatisDirectoryUserCandidateRepository(users);
    }

    @Bean
    DirectoryEventDefinitionProvider directoryEventDefinitionProvider() {
        return new DirectoryEventDefinitionProvider();
    }
}
