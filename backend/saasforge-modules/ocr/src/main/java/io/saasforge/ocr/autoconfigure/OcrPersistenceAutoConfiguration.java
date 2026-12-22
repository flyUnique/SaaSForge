package io.saasforge.ocr.autoconfigure;

import io.saasforge.event.autoconfigure.EventRuntimeAutoConfiguration;
import io.saasforge.ocr.adapter.persistence.mybatis.MybatisPlusOcrRecognitionRepository;
import io.saasforge.ocr.adapter.persistence.mybatis.OcrRecognitionMapper;
import io.saasforge.ocr.adapter.retention.OcrAsyncJobRetentionGuard;
import io.saasforge.ocr.port.OcrRecognitionRepository;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.session.SqlSessionFactory;
import org.mybatis.spring.mapper.MapperScannerConfigurer;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

@AutoConfiguration(after = EventRuntimeAutoConfiguration.class)
@ConditionalOnClass({SqlSessionFactory.class, OcrRecognitionMapper.class})
@ConditionalOnBean(SqlSessionFactory.class)
public class OcrPersistenceAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean({OcrRecognitionMapper.class})
    public static MapperScannerConfigurer ocrMapperScannerConfigurer() {
        MapperScannerConfigurer configurer = new MapperScannerConfigurer();
        configurer.setBasePackage(OcrRecognitionMapper.class.getPackageName());
        configurer.setAnnotationClass(Mapper.class);
        return configurer;
    }

    @Bean
    @ConditionalOnMissingBean
    OcrRecognitionRepository ocrRecognitionRepository(
            OcrRecognitionMapper mapper
    ) {
        return new MybatisPlusOcrRecognitionRepository(
                mapper
        );
    }

    @Bean
    @ConditionalOnMissingBean
    OcrAsyncJobRetentionGuard ocrAsyncJobRetentionGuard(OcrRecognitionMapper mapper) {
        return new OcrAsyncJobRetentionGuard(mapper);
    }
}
