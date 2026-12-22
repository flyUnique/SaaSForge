package io.saasforge.metadatachange.autoconfigure;

import com.baomidou.mybatisplus.autoconfigure.MybatisPlusAutoConfiguration;
import io.saasforge.metadatachange.adapter.persistence.mybatis.MetadataResourceHeadMapper;
import io.saasforge.metadatachange.adapter.persistence.mybatis.MetadataRevisionMapper;
import io.saasforge.metadatachange.adapter.persistence.mybatis.MybatisMetadataRevisionRepository;
import io.saasforge.metadatachange.port.MetadataRevisionRepository;
import io.saasforge.metadatachange.port.MetadataSnapshotCache;
import org.springframework.beans.factory.ObjectProvider;
import org.apache.ibatis.session.SqlSessionFactory;
import org.mybatis.spring.mapper.MapperScannerConfigurer;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

@AutoConfiguration(after = MybatisPlusAutoConfiguration.class)
@ConditionalOnBean(SqlSessionFactory.class)
public class MetadataChangePersistenceAutoConfiguration {
    @Bean public static MapperScannerConfigurer metadataChangeMapperScannerConfigurer() {
        var scanner = new MapperScannerConfigurer();
        scanner.setBasePackage("io.saasforge.metadatachange.adapter.persistence.mybatis");
        return scanner;
    }
    @Bean @ConditionalOnMissingBean(MetadataRevisionRepository.class)
    MetadataRevisionRepository metadataRevisionRepository(MetadataResourceHeadMapper heads, MetadataRevisionMapper revisions,
            ObjectProvider<MetadataSnapshotCache> caches) {
        return new MybatisMetadataRevisionRepository(heads, revisions, caches.getIfAvailable(MetadataSnapshotCache::direct));
    }
}
