package io.saasforge.im.autoconfigure;

import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import com.baomidou.mybatisplus.autoconfigure.MybatisPlusAutoConfiguration;
import org.springframework.boot.jdbc.autoconfigure.DataSourceTransactionManagerAutoConfiguration;
import javax.sql.DataSource;
import org.apache.ibatis.session.SqlSessionFactory;
import org.apache.ibatis.annotations.Mapper;
import org.mybatis.spring.mapper.MapperScannerConfigurer;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

@AutoConfiguration(after = {MybatisPlusAutoConfiguration.class, DataSourceTransactionManagerAutoConfiguration.class})
@ConditionalOnBean({DataSource.class, SqlSessionFactory.class, PlatformTransactionManager.class})
public class ImPersistenceAutoConfiguration {
    @Bean("imTransactions")
    @ConditionalOnMissingBean(name = "imTransactions")
    public ImTransactions imTransactions(PlatformTransactionManager manager) {
        return new ImTransactions(new TransactionTemplate(manager));
    }
    @Bean
    public static MapperScannerConfigurer imMapperScannerConfigurer() {
        MapperScannerConfigurer scanner = new MapperScannerConfigurer();
        scanner.setBasePackage("io.saasforge.im.adapter.persistence"); scanner.setAnnotationClass(Mapper.class);
        return scanner;
    }
}
