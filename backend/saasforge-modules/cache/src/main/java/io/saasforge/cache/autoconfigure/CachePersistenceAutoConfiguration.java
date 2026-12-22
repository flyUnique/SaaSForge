package io.saasforge.cache.autoconfigure;

import com.baomidou.mybatisplus.autoconfigure.MybatisPlusAutoConfiguration;
import io.saasforge.cache.adapter.persistence.mybatis.CachePolicyMapper;
import io.saasforge.cache.adapter.persistence.mybatis.CachePolicyScopeRevisionMapper;
import io.saasforge.cache.adapter.persistence.mybatis.MybatisCachePolicyRepository;
import io.saasforge.cache.port.CachePolicyRepository;
import io.saasforge.metadatarelease.autoconfigure.MetadataPublicationPersistenceAutoConfiguration;
import io.saasforge.metadatarelease.port.publication.MetadataPublicationHeadRepository;
import org.apache.ibatis.session.SqlSessionFactory;
import org.mybatis.spring.mapper.MapperScannerConfigurer;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

@AutoConfiguration(after = {MybatisPlusAutoConfiguration.class, MetadataPublicationPersistenceAutoConfiguration.class})
@ConditionalOnBean(SqlSessionFactory.class)
public class CachePersistenceAutoConfiguration {
    @Bean public static MapperScannerConfigurer cacheMapperScannerConfigurer() { var scanner = new MapperScannerConfigurer(); scanner.setBasePackage("io.saasforge.cache.adapter.persistence.mybatis"); return scanner; }
    @Bean @ConditionalOnMissingBean(CachePolicyRepository.class)
    CachePolicyRepository cachePolicyRepository(CachePolicyMapper policies, CachePolicyScopeRevisionMapper revisions, MetadataPublicationHeadRepository publications) {
        return new MybatisCachePolicyRepository(policies, revisions, publications);
    }
}
