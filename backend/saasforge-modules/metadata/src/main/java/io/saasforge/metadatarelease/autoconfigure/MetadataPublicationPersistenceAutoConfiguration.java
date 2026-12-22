package io.saasforge.metadatarelease.autoconfigure;

import com.baomidou.mybatisplus.autoconfigure.MybatisPlusAutoConfiguration;
import io.saasforge.metadatarelease.adapter.publication.mybatis.MetadataPublicationHeadMapper;
import io.saasforge.metadatarelease.adapter.publication.mybatis.MybatisMetadataPublicationHeadRepository;
import io.saasforge.metadatarelease.port.publication.MetadataPublicationHeadRepository;
import org.apache.ibatis.session.SqlSessionFactory;
import org.mybatis.spring.mapper.MapperScannerConfigurer;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

@AutoConfiguration(after = MybatisPlusAutoConfiguration.class)
@ConditionalOnBean(SqlSessionFactory.class)
public class MetadataPublicationPersistenceAutoConfiguration {
    @Bean
    public static MapperScannerConfigurer metadataPublicationMapperScannerConfigurer() {
        var scanner = new MapperScannerConfigurer();
        scanner.setBasePackage("io.saasforge.metadatarelease.adapter.publication.mybatis");
        return scanner;
    }

    @Bean
    @ConditionalOnMissingBean(MetadataPublicationHeadRepository.class)
    MetadataPublicationHeadRepository metadataPublicationHeadRepository(MetadataPublicationHeadMapper mapper) {
        return new MybatisMetadataPublicationHeadRepository(mapper);
    }
}
