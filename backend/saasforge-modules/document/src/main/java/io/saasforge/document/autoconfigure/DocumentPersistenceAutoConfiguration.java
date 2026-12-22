package io.saasforge.document.autoconfigure;

import com.baomidou.mybatisplus.autoconfigure.MybatisPlusAutoConfiguration;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.document.adapter.persistence.mybatis.DocumentTemplateMapper;
import io.saasforge.document.adapter.persistence.mybatis.DocumentTemplateMappingMapper;
import io.saasforge.document.adapter.persistence.mybatis.MybatisPlusDocumentTemplateMappingRepository;
import io.saasforge.document.adapter.persistence.mybatis.MybatisPlusDocumentTemplateRepository;
import io.saasforge.document.port.DocumentTemplateMappingRepository;
import io.saasforge.document.port.DocumentTemplateRepository;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.session.SqlSessionFactory;
import org.mybatis.spring.mapper.MapperScannerConfigurer;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

@AutoConfiguration(after = MybatisPlusAutoConfiguration.class)
@ConditionalOnClass({SqlSessionFactory.class, DocumentTemplateMapper.class, DocumentTemplateMappingMapper.class})
@ConditionalOnBean(SqlSessionFactory.class)
public class DocumentPersistenceAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean(DocumentTemplateMappingMapper.class)
    public static MapperScannerConfigurer documentMapperScannerConfigurer() {
        MapperScannerConfigurer configurer = new MapperScannerConfigurer();
        configurer.setBasePackage(DocumentTemplateMapper.class.getPackageName());
        configurer.setAnnotationClass(Mapper.class);
        return configurer;
    }

    @Bean
    @ConditionalOnMissingBean(io.saasforge.document.port.DocumentTemplateRevisionRepository.class)
    public io.saasforge.document.port.DocumentTemplateRevisionRepository documentTemplateRevisionRepository(
            io.saasforge.document.adapter.persistence.mybatis.DocumentTemplateRevisionMapper mapper,
            org.springframework.beans.factory.ObjectProvider<io.saasforge.cache.adapter.metadata.NativeMetadataContentCache> contentCache) {
        return new io.saasforge.document.adapter.persistence.mybatis.MybatisDocumentTemplateRevisionRepository(mapper, contentCache.getIfAvailable());
    }

    @Bean
    @ConditionalOnMissingBean(DocumentTemplateRepository.class)
    public DocumentTemplateRepository documentTemplateRepository(
            DocumentTemplateMapper mapper,
            ObjectMapper objectMapper
    ) {
        return new MybatisPlusDocumentTemplateRepository(mapper, objectMapper);
    }

    @Bean
    @ConditionalOnMissingBean(DocumentTemplateMappingRepository.class)
    public DocumentTemplateMappingRepository documentTemplateMappingRepository(
            DocumentTemplateMappingMapper mapper,
            ObjectMapper objectMapper
    ) {
        return new MybatisPlusDocumentTemplateMappingRepository(mapper, objectMapper);
    }
}
