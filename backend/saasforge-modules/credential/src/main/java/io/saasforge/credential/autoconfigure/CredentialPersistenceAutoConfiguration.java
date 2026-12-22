package io.saasforge.credential.autoconfigure;

import io.saasforge.credential.adapter.persistence.mybatis.credential.CredentialActionMapper;
import io.saasforge.credential.adapter.persistence.mybatis.credential.CredentialBindingMapper;
import io.saasforge.credential.adapter.persistence.mybatis.credential.CredentialUseLogMapper;
import io.saasforge.credential.adapter.persistence.mybatis.credential.MybatisCredentialBindingRepository;
import io.saasforge.credential.adapter.persistence.mybatis.credential.CredentialRecordMapper;
import io.saasforge.credential.adapter.persistence.mybatis.credential.CredentialSecretMapper;
import io.saasforge.credential.adapter.persistence.mybatis.credential.CredentialVersionMapper;
import io.saasforge.credential.adapter.persistence.mybatis.credential.MybatisCredentialRepository;
import io.saasforge.credential.adapter.transaction.SpringCredentialUnitOfWork;
import io.saasforge.credential.port.CredentialRepository;
import io.saasforge.credential.port.CredentialBindingRepository;
import io.saasforge.credential.port.CredentialUnitOfWork;
import io.saasforge.credential.port.oauth.OAuthRepository;
import io.saasforge.credential.adapter.persistence.mybatis.oauth.MybatisOAuthRepository;
import io.saasforge.credential.adapter.persistence.mybatis.oauth.OAuthClientRegistrationMapper;
import io.saasforge.credential.adapter.persistence.mybatis.oauth.OAuthConnectionMapper;
import io.saasforge.credential.adapter.persistence.mybatis.oauth.OAuthRefreshGrantMapper;
import io.saasforge.credential.adapter.persistence.mybatis.oauth.OAuthTokenSetMapper;
import io.saasforge.credential.adapter.persistence.mybatis.oauth.OAuthTokenOperationMapper;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.session.SqlSessionFactory;
import org.mybatis.spring.mapper.MapperScannerConfigurer;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.transaction.PlatformTransactionManager;
import tools.jackson.databind.ObjectMapper;

@AutoConfiguration(afterName = {"com.baomidou.mybatisplus.autoconfigure.MybatisPlusAutoConfiguration",
        "org.springframework.boot.jdbc.autoconfigure.DataSourceTransactionManagerAutoConfiguration"})
@ConditionalOnBean({SqlSessionFactory.class, PlatformTransactionManager.class})
public class CredentialPersistenceAutoConfiguration {
    @Bean
    public static MapperScannerConfigurer credentialMapperScannerConfigurer() {
        var scanner = new MapperScannerConfigurer();
        scanner.setBasePackage("io.saasforge.credential.adapter.persistence.mybatis");
        scanner.setAnnotationClass(Mapper.class);
        return scanner;
    }

    @Bean
    @ConditionalOnMissingBean(io.saasforge.credential.port.CredentialEnvelopeStore.class)
    public io.saasforge.credential.port.CredentialEnvelopeStore credentialEnvelopeStore(SqlSessionFactory sessions,
            org.springframework.beans.factory.ObjectProvider<io.saasforge.credential.port.CredentialKeyReferencePort> references) {
        return new io.saasforge.credential.adapter.maintenance.JdbcCredentialEnvelopeStore(
                new org.springframework.jdbc.core.JdbcTemplate(sessions.getConfiguration().getEnvironment().getDataSource()),
                () -> references.orderedStream().toList());
    }

    @Bean
    @ConditionalOnMissingBean(io.saasforge.credential.port.CredentialRetentionScanPort.class)
    public io.saasforge.credential.port.CredentialRetentionScanPort credentialRetentionScan(SqlSessionFactory sessions) {
        return new io.saasforge.credential.adapter.maintenance.JdbcCredentialRetentionScan(new org.springframework.jdbc.core.JdbcTemplate(sessions.getConfiguration().getEnvironment().getDataSource()));
    }

    @Bean
    @ConditionalOnMissingBean(CredentialRepository.class)
    public CredentialRepository credentialRepository(CredentialRecordMapper records, CredentialVersionMapper versions,
            CredentialSecretMapper secrets, CredentialActionMapper actions, io.saasforge.credential.port.CredentialEnvelopeStore envelopes) {
        return new MybatisCredentialRepository(records, versions, secrets, actions, envelopes);
    }

    @Bean
    @ConditionalOnMissingBean(CredentialBindingRepository.class)
    public CredentialBindingRepository credentialBindingRepository(CredentialBindingMapper bindings,
            CredentialUseLogMapper logs, ObjectMapper json) {
        return new MybatisCredentialBindingRepository(bindings, logs, json);
    }

    @Bean
    @ConditionalOnMissingBean(OAuthRepository.class)
    public OAuthRepository oauthRepository(OAuthClientRegistrationMapper registrations, OAuthConnectionMapper connections,
            OAuthRefreshGrantMapper grants, OAuthTokenSetMapper tokens, OAuthTokenOperationMapper operations, ObjectMapper json, io.saasforge.credential.port.CredentialEnvelopeStore envelopes) {
        return new MybatisOAuthRepository(registrations, connections, grants, tokens, operations, json, envelopes);
    }

    @Bean
    @ConditionalOnMissingBean(io.saasforge.credential.port.oauth.OAuthAttemptRepository.class)
    public io.saasforge.credential.port.oauth.OAuthAttemptRepository oauthAttemptRepository(
            io.saasforge.credential.adapter.persistence.mybatis.oauth.OAuthAuthorizationAttemptMapper attempts, ObjectMapper json, io.saasforge.credential.port.CredentialEnvelopeStore envelopes) {
        return new io.saasforge.credential.adapter.persistence.mybatis.oauth.MybatisOAuthAttemptRepository(attempts, json, envelopes);
    }

    @Bean
    @ConditionalOnMissingBean(io.saasforge.credential.port.oauth.OAuthPlatformRecoveryScanPort.class)
    public io.saasforge.credential.port.oauth.OAuthPlatformRecoveryScanPort oauthPlatformRecoveryScan(OAuthTokenOperationMapper operations) {
        return new io.saasforge.credential.adapter.persistence.mybatis.oauth.MybatisOAuthPlatformRecoveryScan(operations);
    }

    @Bean
    @ConditionalOnMissingBean(CredentialUnitOfWork.class)
    public CredentialUnitOfWork credentialUnitOfWork(PlatformTransactionManager transactions) {
        return new SpringCredentialUnitOfWork(transactions);
    }
}
