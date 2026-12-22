package io.saasforge.sharelink.autoconfigure;

import com.baomidou.mybatisplus.autoconfigure.MybatisPlusAutoConfiguration;
import io.saasforge.sharelink.adapter.persistence.mybatis.MybatisResourceShareLinkRepository;
import io.saasforge.sharelink.adapter.persistence.mybatis.ResourceShareLinkMapper;
import io.saasforge.sharelink.application.ResourceShareLinkRepository;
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
        ResourceShareLinkMapper.class
})
@ConditionalOnBean(SqlSessionFactory.class)
public class ResourceShareLinkAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean(ResourceShareLinkMapper.class)
    public static MapperScannerConfigurer resourceShareLinkMapperScannerConfigurer() {
        MapperScannerConfigurer configurer = new MapperScannerConfigurer();
        configurer.setBasePackage("io.saasforge.sharelink.adapter.persistence.mybatis");
        configurer.setAnnotationClass(Mapper.class);
        return configurer;
    }

    @Bean
    @ConditionalOnMissingBean(ResourceShareLinkRepository.class)
    public ResourceShareLinkRepository resourceShareLinkRepository(
            ResourceShareLinkMapper mapper
    ) {
        return new MybatisResourceShareLinkRepository(mapper);
    }
}
