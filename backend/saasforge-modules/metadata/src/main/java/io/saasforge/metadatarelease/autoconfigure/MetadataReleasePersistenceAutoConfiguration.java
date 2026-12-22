package io.saasforge.metadatarelease.autoconfigure;

import tools.jackson.databind.ObjectMapper;
import com.baomidou.mybatisplus.autoconfigure.MybatisPlusAutoConfiguration;
import io.saasforge.metadatarelease.adapter.persistence.mybatis.MybatisReleaseInstallationRepository;
import io.saasforge.metadatarelease.adapter.persistence.mybatis.MetadataApplicationMapper;
import io.saasforge.metadatarelease.adapter.persistence.mybatis.MybatisMetadataApplicationRepository;
import io.saasforge.metadatarelease.port.MetadataApplicationRepository;
import io.saasforge.metadatarelease.adapter.persistence.mybatis.EnvironmentBindingMapper;
import io.saasforge.metadatarelease.adapter.persistence.mybatis.MybatisEnvironmentBindingRepository;
import io.saasforge.metadatarelease.adapter.persistence.mybatis.ReleaseInstallationMapper;
import io.saasforge.metadatarelease.adapter.persistence.mybatis.MybatisReleasePromotionRepository;
import io.saasforge.metadatarelease.adapter.persistence.mybatis.ReleasePromotionMapper;
import io.saasforge.metadatarelease.core.EnvironmentBindingService;
import io.saasforge.metadatarelease.core.EnvironmentBindingRegistry;
import io.saasforge.metadatarelease.port.EnvironmentBindingResolver;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.transaction.PlatformTransactionManager;
import io.saasforge.metadatarelease.port.EnvironmentBindingRepository;
import io.saasforge.metadatarelease.port.ReleaseInstallationRepository;
import io.saasforge.metadatarelease.port.ReleasePromotionRepository;
import org.apache.ibatis.session.SqlSessionFactory;
import org.mybatis.spring.mapper.MapperScannerConfigurer;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

import java.time.Clock;

@AutoConfiguration(after = {MybatisPlusAutoConfiguration.class, org.springframework.boot.jdbc.autoconfigure.DataSourceTransactionManagerAutoConfiguration.class},
        afterName = {"io.saasforge.iam.autoconfigure.IamPersistenceAutoConfiguration","io.saasforge.asynctask.autoconfigure.AsyncTaskPersistenceAutoConfiguration"})
@ConditionalOnBean(SqlSessionFactory.class)
public class MetadataReleasePersistenceAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean(io.saasforge.metadata.json.NativeMetadataRevisionJsonModule.class)
    io.saasforge.metadata.json.NativeMetadataRevisionJsonModule nativeMetadataRevisionJsonModule() {
        return new io.saasforge.metadata.json.NativeMetadataRevisionJsonModule();
    }

    @Bean
    @ConditionalOnBean(io.saasforge.asynctask.port.AsyncJobRepository.class)
    @ConditionalOnMissingBean(io.saasforge.metadatarelease.port.PreparationExecutionPort.class)
    io.saasforge.metadatarelease.port.PreparationExecutionPort preparationExecutionPort(
            io.saasforge.asynctask.port.AsyncJobRepository jobs,Clock clock) {
        return new io.saasforge.metadatarelease.adapter.async.AsyncJobPreparationExecutionAdapter(jobs,clock);
    }

    @Bean
    @ConditionalOnMissingBean(io.saasforge.metadatarelease.port.InstallationMaterialRepository.class)
    io.saasforge.metadatarelease.port.InstallationMaterialRepository installationMaterialRepository(
            io.saasforge.metadatarelease.adapter.persistence.mybatis.InstallationMaterialMapper mapper) {
        return new io.saasforge.metadatarelease.adapter.persistence.mybatis.MybatisInstallationMaterialRepository(mapper);
    }

    @Bean
    @ConditionalOnMissingBean(io.saasforge.metadatarelease.port.ReleaseAttachmentRepository.class)
    io.saasforge.metadatarelease.port.ReleaseAttachmentRepository releaseAttachmentRepository(
            io.saasforge.metadatarelease.adapter.persistence.mybatis.ReleaseAttachmentMapper mapper,
            ReleaseInstallationRepository installations, ObjectMapper json) {
        return new io.saasforge.metadatarelease.adapter.persistence.mybatis.MybatisReleaseAttachmentRepository(mapper, installations, json);
    }

    @Bean
    public static MapperScannerConfigurer metadataReleaseMapperScannerConfigurer() {
        MapperScannerConfigurer configurer = new MapperScannerConfigurer();
        configurer.setBasePackage("io.saasforge.metadatarelease.adapter.persistence.mybatis");
        return configurer;
    }

    @Bean
    @ConditionalOnMissingBean(MetadataApplicationRepository.class)
    MetadataApplicationRepository metadataApplicationRepository(MetadataApplicationMapper mapper, ObjectMapper objectMapper) {
        return new MybatisMetadataApplicationRepository(mapper, objectMapper);
    }

    @Bean
    @ConditionalOnMissingBean(ReleaseInstallationRepository.class)
    MybatisReleaseInstallationRepository releaseInstallationRepository(
            ReleaseInstallationMapper mapper,
            Clock clock
    ) {
        return new MybatisReleaseInstallationRepository(mapper, clock);
    }

    @Bean
    @ConditionalOnMissingBean(EnvironmentBindingRepository.class)
    EnvironmentBindingRepository environmentBindingRepository(EnvironmentBindingMapper mapper) {
        return new MybatisEnvironmentBindingRepository(mapper);
    }

    @Bean
    @ConditionalOnMissingBean(ReleasePromotionRepository.class)
    ReleasePromotionRepository releasePromotionRepository(
            ReleasePromotionMapper mapper,
            Clock clock,
            ObjectMapper objectMapper
    ) {
        return new MybatisReleasePromotionRepository(mapper, clock, objectMapper);
    }



    @Bean
    @ConditionalOnBean(io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort.class)
    @ConditionalOnMissingBean(EnvironmentBindingRegistry.class)
    EnvironmentBindingRegistry environmentBindingRegistry(ObjectProvider<EnvironmentBindingResolver> resolvers,
            io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort authorization) {
        return new EnvironmentBindingRegistry(resolvers.orderedStream().toList(), authorization);
    }

    @Bean
    @ConditionalOnBean(io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort.class)
    @ConditionalOnMissingBean(io.saasforge.metadatarelease.core.InstallationOwnerResolver.class)
    io.saasforge.metadatarelease.core.InstallationOwnerResolver installationOwnerResolver(
            io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort authorization,
            EnvironmentBindingRegistry registry) {
        return new io.saasforge.metadatarelease.core.InstallationOwnerResolver(authorization, registry);
    }

    @Bean
    @ConditionalOnBean({io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort.class,
            io.saasforge.metadatarelease.port.LiveReleaseAuthorizationPort.class})
    @ConditionalOnMissingBean(EnvironmentBindingService.class)
    EnvironmentBindingService environmentBindingService(
            EnvironmentBindingRepository repository,
            Clock clock,
            EnvironmentBindingRegistry registry,
            io.saasforge.metadatarelease.core.InstallationOwnerResolver owners,
            PlatformTransactionManager transactionManager,
            io.saasforge.metadatarelease.port.LiveReleaseAuthorizationPort authorization
    ) {
        return new EnvironmentBindingService(repository, clock, registry, owners, transactionManager, authorization);
    }
}
