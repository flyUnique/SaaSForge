package io.saasforge.sandbox.autoconfigure;

import com.baomidou.mybatisplus.autoconfigure.MybatisPlusAutoConfiguration;
import io.saasforge.sandbox.adapter.payload.JsonSandboxPortTargetCodec;
import io.saasforge.sandbox.adapter.payload.JsonSandboxProviderBindingStorage;
import io.saasforge.sandbox.adapter.crypto.SandboxCredentialCipher;
import io.saasforge.security.crypto.AesGcmCredentialCipher;
import java.security.SecureRandom;
import io.saasforge.sandbox.adapter.payload.JsonSandboxProviderSessionStorage;
import io.saasforge.sandbox.adapter.persistence.mybatis.metadata.MybatisSandboxProfileRepository;
import io.saasforge.sandbox.adapter.persistence.mybatis.metadata.MybatisSandboxConfigurationRepository;
import io.saasforge.sandbox.adapter.persistence.mybatis.metadata.MybatisSandboxProviderRouteRepository;
import io.saasforge.sandbox.adapter.persistence.mybatis.metadata.MybatisSandboxTemplateRepository;
import io.saasforge.sandbox.adapter.persistence.mybatis.metadata.SandboxProfileEntityConverter;
import io.saasforge.sandbox.adapter.persistence.mybatis.metadata.SandboxProfileMapper;
import io.saasforge.sandbox.adapter.persistence.mybatis.metadata.SandboxProviderRouteEntityConverter;
import io.saasforge.sandbox.adapter.persistence.mybatis.metadata.SandboxProviderRouteMapper;
import io.saasforge.sandbox.adapter.persistence.mybatis.metadata.SandboxTemplateEntityConverter;
import io.saasforge.sandbox.adapter.persistence.mybatis.metadata.SandboxTemplateMapper;
import io.saasforge.sandbox.adapter.persistence.mybatis.runtime.MybatisSandboxEventRepository;
import io.saasforge.sandbox.adapter.persistence.mybatis.runtime.MybatisSandboxInstanceRepository;
import io.saasforge.sandbox.adapter.persistence.mybatis.runtime.MybatisSandboxOperationRepository;
import io.saasforge.sandbox.adapter.persistence.mybatis.runtime.MybatisSandboxOperationResultRepository;
import io.saasforge.sandbox.adapter.persistence.mybatis.runtime.MybatisSandboxPortLeaseRepository;
import io.saasforge.sandbox.adapter.persistence.mybatis.runtime.MybatisSandboxProcessRepository;
import io.saasforge.sandbox.adapter.persistence.mybatis.runtime.MybatisSandboxProviderInboxRepository;
import io.saasforge.sandbox.adapter.persistence.mybatis.runtime.MybatisSandboxRetentionStore;
import io.saasforge.sandbox.adapter.persistence.mybatis.runtime.MybatisSandboxSnapshotRepository;
import io.saasforge.sandbox.adapter.persistence.mybatis.runtime.MybatisSandboxWorkspaceArtifactRepository;
import io.saasforge.sandbox.adapter.persistence.mybatis.runtime.SandboxEventEntityConverter;
import io.saasforge.sandbox.adapter.persistence.mybatis.runtime.SandboxEventMapper;
import io.saasforge.sandbox.adapter.persistence.mybatis.runtime.SandboxInstanceEntityConverter;
import io.saasforge.sandbox.adapter.persistence.mybatis.runtime.SandboxInstanceMapper;
import io.saasforge.sandbox.adapter.persistence.mybatis.runtime.SandboxOperationEntityConverter;
import io.saasforge.sandbox.adapter.persistence.mybatis.runtime.SandboxOperationMapper;
import io.saasforge.sandbox.adapter.persistence.mybatis.runtime.SandboxOperationResultEntityConverter;
import io.saasforge.sandbox.adapter.persistence.mybatis.runtime.SandboxOperationResultMapper;
import io.saasforge.sandbox.adapter.persistence.mybatis.runtime.SandboxPortLeaseEntityConverter;
import io.saasforge.sandbox.adapter.persistence.mybatis.runtime.SandboxPortLeaseMapper;
import io.saasforge.sandbox.adapter.persistence.mybatis.runtime.SandboxProcessEntityConverter;
import io.saasforge.sandbox.adapter.persistence.mybatis.runtime.SandboxProcessMapper;
import io.saasforge.sandbox.adapter.persistence.mybatis.runtime.SandboxProviderInboxMapper;
import io.saasforge.sandbox.adapter.persistence.mybatis.runtime.SandboxSnapshotEntityConverter;
import io.saasforge.sandbox.adapter.persistence.mybatis.runtime.SandboxSnapshotMapper;
import io.saasforge.sandbox.adapter.persistence.mybatis.runtime.SandboxWorkspaceArtifactEntityConverter;
import io.saasforge.sandbox.adapter.persistence.mybatis.runtime.SandboxWorkspaceArtifactMapper;
import io.saasforge.sandbox.adapter.retention.SandboxRetentionContributor;
import io.saasforge.sandbox.config.SandboxRuntimeProperties;
import io.saasforge.sandbox.port.SandboxEventRepository;
import io.saasforge.sandbox.port.SandboxConfigurationRepository;
import io.saasforge.sandbox.port.SandboxInstanceRepository;
import io.saasforge.sandbox.port.SandboxOperationResultRepository;
import io.saasforge.sandbox.port.SandboxOperationRepository;
import io.saasforge.sandbox.port.SandboxPortLeaseRepository;
import io.saasforge.sandbox.port.SandboxPortTargetCodec;
import io.saasforge.sandbox.port.SandboxProcessRepository;
import io.saasforge.sandbox.port.SandboxProfileRepository;
import io.saasforge.sandbox.port.SandboxProviderBindingProtector;
import io.saasforge.sandbox.port.SandboxProviderInboxRepository;
import io.saasforge.sandbox.port.SandboxProviderRouteRepository;
import io.saasforge.sandbox.port.SandboxProviderSessionProtector;
import io.saasforge.sandbox.port.SandboxSnapshotRepository;
import io.saasforge.sandbox.port.SandboxTemplateRepository;
import io.saasforge.sandbox.port.SandboxWorkspaceArtifactRepository;
import io.saasforge.sandbox.provider.SandboxProviderCredentialDeriver;
import io.saasforge.usage.port.UsageRetentionPort;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.session.SqlSessionFactory;
import org.mybatis.spring.mapper.MapperScannerConfigurer;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.jdbc.autoconfigure.DataSourceTransactionManagerAutoConfiguration;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.transaction.PlatformTransactionManager;

import javax.sql.DataSource;

@AutoConfiguration(afterName = "io.saasforge.usage.autoconfigure.UsageAutoConfiguration", after = {
        MybatisPlusAutoConfiguration.class,
        DataSourceTransactionManagerAutoConfiguration.class
})
@ConditionalOnClass({SqlSessionFactory.class, SandboxTemplateMapper.class})
@ConditionalOnBean({
        DataSource.class,
        SqlSessionFactory.class,
        PlatformTransactionManager.class
})
@EnableConfigurationProperties(SandboxRuntimeProperties.class)
public class SandboxPersistenceAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean
    @ConditionalOnProperty(prefix = "saasforge.sandbox", name = "enabled", havingValue = "true")
    public SandboxProviderCredentialDeriver sandboxProviderCredentialDeriver(
            SandboxRuntimeProperties properties
    ) {
        properties.validate();
        return new SandboxProviderCredentialDeriver(
                properties.getCredentials().decodedKeysByVersion(),
                properties.getCredentials().getActiveKeyVersion());
    }

    @Bean
    public static MapperScannerConfigurer sandboxMapperScannerConfigurer() {
        MapperScannerConfigurer scanner = new MapperScannerConfigurer();
        scanner.setBasePackage("io.saasforge.sandbox.adapter.persistence.mybatis");
        scanner.setAnnotationClass(Mapper.class);
        return scanner;
    }

    @Bean
    @ConditionalOnMissingBean
    @ConditionalOnProperty(prefix = "saasforge.sandbox", name = "enabled", havingValue = "true")
    public SandboxCredentialCipher sandboxCredentialCipher(SandboxRuntimeProperties properties) {
        properties.validate();
        return new SandboxCredentialCipher(new AesGcmCredentialCipher(
                properties.getCredentials().decodedKeysByVersion(),
                properties.getCredentials().getActiveKeyVersion(), new SecureRandom()));
    }

    @Bean
    @ConditionalOnMissingBean
    @ConditionalOnProperty(prefix = "saasforge.sandbox", name = "enabled", havingValue = "true")
    public SandboxProviderBindingProtector sandboxProviderBindingProtector(SandboxCredentialCipher cipher) {
        return new JsonSandboxProviderBindingStorage(cipher);
    }

    @Bean
    @ConditionalOnMissingBean
    @ConditionalOnProperty(prefix = "saasforge.sandbox", name = "enabled", havingValue = "true")
    public SandboxProviderSessionProtector sandboxProviderSessionProtector(SandboxCredentialCipher cipher) {
        return new JsonSandboxProviderSessionStorage(cipher);
    }

    @Bean
    @ConditionalOnMissingBean
    @ConditionalOnProperty(prefix = "saasforge.sandbox", name = "enabled", havingValue = "true")
    public SandboxPortTargetCodec sandboxPortTargetCodec() {
        return new JsonSandboxPortTargetCodec();
    }

    @Bean
    @ConditionalOnMissingBean
    public SandboxTemplateEntityConverter sandboxTemplateEntityConverter() {
        return new SandboxTemplateEntityConverter();
    }

    @Bean
    @ConditionalOnMissingBean
    public SandboxTemplateRepository sandboxTemplateRepository(
            SandboxTemplateMapper mapper,
            SandboxTemplateEntityConverter converter,
            org.springframework.beans.factory.ObjectProvider<io.saasforge.cache.adapter.metadata.NativeMetadataContentCache> cache
    ) {
        return new MybatisSandboxTemplateRepository(mapper, converter, cache.getIfAvailable());
    }

    @Bean
    @ConditionalOnMissingBean
    public SandboxProfileEntityConverter sandboxProfileEntityConverter() {
        return new SandboxProfileEntityConverter();
    }

    @Bean
    @ConditionalOnMissingBean
    public SandboxProfileRepository sandboxProfileRepository(
            SandboxProfileMapper mapper,
            SandboxProfileEntityConverter converter,
            org.springframework.beans.factory.ObjectProvider<io.saasforge.cache.adapter.metadata.NativeMetadataContentCache> cache
    ) {
        return new MybatisSandboxProfileRepository(mapper, converter, cache.getIfAvailable());
    }

    @Bean
    @ConditionalOnMissingBean
    public SandboxProviderRouteEntityConverter sandboxProviderRouteEntityConverter() {
        return new SandboxProviderRouteEntityConverter();
    }

    @Bean
    @ConditionalOnMissingBean
    public SandboxProviderRouteRepository sandboxProviderRouteRepository(
            SandboxProviderRouteMapper mapper,
            SandboxProviderRouteEntityConverter converter,
            org.springframework.beans.factory.ObjectProvider<io.saasforge.cache.adapter.metadata.NativeMetadataContentCache> cache
    ) {
        return new MybatisSandboxProviderRouteRepository(mapper, converter, cache.getIfAvailable());
    }

    @Bean
    @ConditionalOnMissingBean
    public SandboxConfigurationRepository sandboxConfigurationRepository(
            SandboxTemplateMapper templateMapper,
            SandboxProfileMapper profileMapper,
            SandboxProviderRouteMapper providerRouteMapper
    ) {
        return new MybatisSandboxConfigurationRepository(templateMapper, profileMapper, providerRouteMapper);
    }

    @Bean
    @ConditionalOnMissingBean
    public SandboxInstanceEntityConverter sandboxInstanceEntityConverter() {
        return new SandboxInstanceEntityConverter();
    }

    @Bean
    @ConditionalOnMissingBean
    public SandboxInstanceRepository sandboxInstanceRepository(
            SandboxInstanceMapper mapper,
            SandboxInstanceEntityConverter converter
    ) {
        return new MybatisSandboxInstanceRepository(mapper, converter);
    }

    @Bean
    @ConditionalOnMissingBean
    public SandboxProcessEntityConverter sandboxProcessEntityConverter() {
        return new SandboxProcessEntityConverter();
    }

    @Bean
    @ConditionalOnMissingBean
    public SandboxProcessRepository sandboxProcessRepository(
            SandboxProcessMapper mapper,
            SandboxProcessEntityConverter converter
    ) {
        return new MybatisSandboxProcessRepository(mapper, converter);
    }

    @Bean
    @ConditionalOnMissingBean
    public SandboxOperationEntityConverter sandboxOperationEntityConverter() {
        return new SandboxOperationEntityConverter();
    }

    @Bean
    @ConditionalOnMissingBean
    public SandboxOperationRepository sandboxOperationRepository(
            SandboxOperationMapper mapper,
            SandboxOperationEntityConverter converter
    ) {
        return new MybatisSandboxOperationRepository(mapper, converter);
    }

    @Bean
    @ConditionalOnMissingBean
    public SandboxOperationResultEntityConverter sandboxOperationResultEntityConverter() {
        return new SandboxOperationResultEntityConverter();
    }

    @Bean
    @ConditionalOnMissingBean
    public SandboxOperationResultRepository sandboxOperationResultRepository(
            SandboxOperationResultMapper mapper,
            SandboxOperationResultEntityConverter converter
    ) {
        return new MybatisSandboxOperationResultRepository(mapper, converter);
    }

    @Bean
    @ConditionalOnMissingBean
    public SandboxEventEntityConverter sandboxEventEntityConverter() {
        return new SandboxEventEntityConverter();
    }

    @Bean
    @ConditionalOnMissingBean
    public SandboxEventRepository sandboxEventRepository(
            SandboxEventMapper mapper,
            SandboxEventEntityConverter converter
    ) {
        return new MybatisSandboxEventRepository(mapper, converter);
    }

    @Bean
    @ConditionalOnMissingBean
    public SandboxProviderInboxRepository sandboxProviderInboxRepository(SandboxProviderInboxMapper mapper) {
        return new MybatisSandboxProviderInboxRepository(mapper);
    }

    @Bean
    @ConditionalOnMissingBean
    public SandboxWorkspaceArtifactEntityConverter sandboxWorkspaceArtifactEntityConverter() {
        return new SandboxWorkspaceArtifactEntityConverter();
    }

    @Bean
    @ConditionalOnMissingBean
    public SandboxWorkspaceArtifactRepository sandboxWorkspaceArtifactRepository(
            SandboxWorkspaceArtifactMapper mapper,
            SandboxWorkspaceArtifactEntityConverter converter
    ) {
        return new MybatisSandboxWorkspaceArtifactRepository(mapper, converter);
    }

    @Bean
    @ConditionalOnMissingBean
    public SandboxPortLeaseEntityConverter sandboxPortLeaseEntityConverter() {
        return new SandboxPortLeaseEntityConverter();
    }

    @Bean
    @ConditionalOnMissingBean
    public SandboxPortLeaseRepository sandboxPortLeaseRepository(
            SandboxPortLeaseMapper mapper,
            SandboxPortLeaseEntityConverter converter
    ) {
        return new MybatisSandboxPortLeaseRepository(mapper, converter);
    }

    @Bean
    @ConditionalOnMissingBean
    public SandboxSnapshotEntityConverter sandboxSnapshotEntityConverter() {
        return new SandboxSnapshotEntityConverter();
    }

    @Bean
    @ConditionalOnMissingBean
    public SandboxSnapshotRepository sandboxSnapshotRepository(
            SandboxSnapshotMapper mapper,
            SandboxSnapshotEntityConverter converter
    ) {
        return new MybatisSandboxSnapshotRepository(mapper, converter);
    }

    @Bean
    @ConditionalOnMissingBean
    public MybatisSandboxRetentionStore sandboxRetentionStore(
            SandboxInstanceMapper instances,
            SandboxProcessMapper processes,
            SandboxOperationMapper operations,
            SandboxOperationResultMapper operationResults,
            SandboxEventMapper events,
            SandboxProviderInboxMapper inbox,
            SandboxWorkspaceArtifactMapper artifacts,
            SandboxPortLeaseMapper portLeases,
            SandboxSnapshotMapper snapshots,
            UsageRetentionPort usage,
            PlatformTransactionManager manager
    ) {
        return new MybatisSandboxRetentionStore(
                instances,
                processes,
                operations,
                operationResults,
                events,
                inbox,
                artifacts,
                portLeases,
                snapshots,
                usage,
                manager
        );
    }

    @Bean
    @ConditionalOnMissingBean
    public SandboxRetentionContributor sandboxRetentionContributor(
            SandboxRetentionContributor.Store store
    ) {
        return new SandboxRetentionContributor(store);
    }
}
