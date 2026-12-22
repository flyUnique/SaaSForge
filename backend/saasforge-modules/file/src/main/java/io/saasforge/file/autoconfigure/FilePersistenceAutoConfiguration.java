package io.saasforge.file.autoconfigure;

import com.baomidou.mybatisplus.autoconfigure.MybatisPlusAutoConfiguration;
import io.saasforge.file.adapter.persistence.mybatis.FileAssetMapper;
import io.saasforge.file.adapter.persistence.mybatis.FileBindingMapper;
import io.saasforge.file.adapter.persistence.mybatis.MybatisPlusFileRepository;
import io.saasforge.file.adapter.retention.AsyncJobFileBindingRetentionGuard;
import io.saasforge.file.port.FileRepository;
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
        FileAssetMapper.class,
        FileBindingMapper.class
})
@ConditionalOnBean(SqlSessionFactory.class)
public class FilePersistenceAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean({
            FileAssetMapper.class,
            FileBindingMapper.class
    })
    public static MapperScannerConfigurer fileMapperScannerConfigurer() {
        MapperScannerConfigurer configurer = new MapperScannerConfigurer();
        configurer.setBasePackage("io.saasforge.file.adapter.persistence.mybatis");
        configurer.setAnnotationClass(Mapper.class);
        return configurer;
    }

    @Bean
    @ConditionalOnMissingBean(FileRepository.class)
    public FileRepository fileRepository(FileAssetMapper assetMapper, FileBindingMapper bindingMapper) {
        return new MybatisPlusFileRepository(assetMapper, bindingMapper);
    }

    @Bean
    @ConditionalOnMissingBean(io.saasforge.file.port.InternalFileUploadCleanupRepository.class)
    public io.saasforge.file.port.InternalFileUploadCleanupRepository internalFileUploadCleanupRepository(FileAssetMapper mapper) {
        return new io.saasforge.file.adapter.persistence.mybatis.MybatisInternalFileUploadCleanupRepository(mapper);
    }

    @Bean
    @ConditionalOnMissingBean(io.saasforge.file.port.FileObjectDeletionRepository.class)
    public io.saasforge.file.port.FileObjectDeletionRepository fileObjectDeletionRepository(
            io.saasforge.file.adapter.persistence.mybatis.FileObjectDeletionMapper mapper) {
        return new io.saasforge.file.adapter.persistence.mybatis.MybatisFileObjectDeletionRepository(mapper);
    }

    @Bean
    @ConditionalOnMissingBean(AsyncJobFileBindingRetentionGuard.class)
    public AsyncJobFileBindingRetentionGuard asyncJobFileBindingRetentionGuard(FileBindingMapper bindingMapper) {
        return new AsyncJobFileBindingRetentionGuard(bindingMapper);
    }
}
