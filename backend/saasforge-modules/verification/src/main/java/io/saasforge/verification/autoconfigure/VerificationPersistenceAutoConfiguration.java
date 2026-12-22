package io.saasforge.verification.autoconfigure;

import com.baomidou.mybatisplus.autoconfigure.MybatisPlusAutoConfiguration;
import io.saasforge.verification.adapter.persistence.mybatis.MybatisPlusVerificationRepository;
import io.saasforge.verification.adapter.persistence.mybatis.VerificationChallengeMapper;
import io.saasforge.verification.adapter.persistence.mybatis.VerificationGrantMapper;
import io.saasforge.verification.application.VerificationSecretCleanupService;
import io.saasforge.verification.port.VerificationRepository;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.session.SqlSessionFactory;
import org.mybatis.spring.mapper.MapperScannerConfigurer;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

@AutoConfiguration(after = MybatisPlusAutoConfiguration.class)
@ConditionalOnClass({
        SqlSessionFactory.class,
        VerificationGrantMapper.class,
        VerificationChallengeMapper.class
})
@ConditionalOnBean(SqlSessionFactory.class)
public class VerificationPersistenceAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean({
            VerificationGrantMapper.class,
            VerificationChallengeMapper.class
    })
    public static MapperScannerConfigurer verificationMapperScannerConfigurer() {
        MapperScannerConfigurer configurer = new MapperScannerConfigurer();
        configurer.setBasePackage("io.saasforge.verification.adapter.persistence.mybatis");
        configurer.setAnnotationClass(Mapper.class);
        return configurer;
    }

    @Bean
    @ConditionalOnMissingBean(VerificationRepository.class)
    public VerificationRepository verificationRepository(
            VerificationGrantMapper grantMapper,
            VerificationChallengeMapper challengeMapper
    ) {
        return new MybatisPlusVerificationRepository(grantMapper, challengeMapper);
    }

    @Bean
    @ConditionalOnMissingBean(VerificationSecretCleanupService.class)
    public VerificationSecretCleanupService verificationSecretCleanupService(
            VerificationGrantMapper grantMapper,
            VerificationChallengeMapper challengeMapper
    ) {
        return new VerificationSecretCleanupService(grantMapper, challengeMapper);
    }

}
