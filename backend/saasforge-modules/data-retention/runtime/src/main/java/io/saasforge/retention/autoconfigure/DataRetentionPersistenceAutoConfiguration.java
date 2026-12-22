package io.saasforge.retention.autoconfigure;

import com.baomidou.mybatisplus.autoconfigure.MybatisPlusAutoConfiguration;
import io.saasforge.retention.adapter.persistence.mybatis.DataRetentionHoldMapper;
import io.saasforge.retention.adapter.persistence.mybatis.MybatisPlusDataRetentionHoldRepository;
import io.saasforge.retention.adapter.persistence.mybatis.PostgresRetentionExecutionLock;
import io.saasforge.retention.application.RetentionExecutionLock;
import io.saasforge.retention.application.RetentionHoldRepository;
import io.saasforge.retention.port.RetentionHoldLookup;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.session.SqlSessionFactory;
import org.mybatis.spring.mapper.MapperScannerConfigurer;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

@AutoConfiguration(after = MybatisPlusAutoConfiguration.class)
@ConditionalOnClass({SqlSessionFactory.class, DataRetentionHoldMapper.class})
@ConditionalOnBean(SqlSessionFactory.class)
public class DataRetentionPersistenceAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean(DataRetentionHoldMapper.class)
    public static MapperScannerConfigurer dataRetentionMapperScannerConfigurer() {
        MapperScannerConfigurer configurer = new MapperScannerConfigurer();
        configurer.setBasePackage(DataRetentionHoldMapper.class.getPackageName());
        configurer.setAnnotationClass(Mapper.class);
        return configurer;
    }

    @Bean
    @ConditionalOnMissingBean(RetentionExecutionLock.class)
    public RetentionExecutionLock retentionExecutionLock(
            DataRetentionHoldMapper mapper) {
        return new PostgresRetentionExecutionLock(mapper);
    }

    @Bean
    @ConditionalOnMissingBean(MybatisPlusDataRetentionHoldRepository.class)
    public MybatisPlusDataRetentionHoldRepository dataRetentionHoldRepository(DataRetentionHoldMapper mapper) {
        return new MybatisPlusDataRetentionHoldRepository(mapper);
    }

    @Bean
    @ConditionalOnMissingBean(RetentionHoldRepository.class)
    public RetentionHoldRepository retentionHoldRepository(MybatisPlusDataRetentionHoldRepository repository) {
        return repository;
    }

    @Bean
    @ConditionalOnMissingBean(RetentionHoldLookup.class)
    public RetentionHoldLookup retentionHoldLookup(MybatisPlusDataRetentionHoldRepository repository) {
        return repository;
    }
}
