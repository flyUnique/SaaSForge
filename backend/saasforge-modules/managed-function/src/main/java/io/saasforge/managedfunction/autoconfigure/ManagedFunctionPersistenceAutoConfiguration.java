package io.saasforge.managedfunction.autoconfigure;

import com.baomidou.mybatisplus.autoconfigure.MybatisPlusAutoConfiguration;
import io.saasforge.managedfunction.adapter.persistence.mybatis.ManagedFunctionRouteMapper;
import io.saasforge.managedfunction.adapter.persistence.mybatis.ManagedFunctionRouteTargetMapper;
import io.saasforge.managedfunction.adapter.persistence.mybatis.MybatisManagedFunctionRouteRepository;
import io.saasforge.managedfunction.port.ManagedFunctionRouteRepository;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.session.SqlSessionFactory;
import org.mybatis.spring.mapper.MapperScannerConfigurer;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.jdbc.autoconfigure.DataSourceTransactionManagerAutoConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import javax.sql.DataSource;
import java.time.Clock;

@AutoConfiguration(after = {
        MybatisPlusAutoConfiguration.class,
        DataSourceTransactionManagerAutoConfiguration.class
})
@ConditionalOnClass({SqlSessionFactory.class, ManagedFunctionRouteMapper.class})
@ConditionalOnBean({
        DataSource.class,
        SqlSessionFactory.class,
        PlatformTransactionManager.class
})
public class ManagedFunctionPersistenceAutoConfiguration {

    @Bean
    public static MapperScannerConfigurer managedFunctionMapperScannerConfigurer() {
        MapperScannerConfigurer scanner = new MapperScannerConfigurer();
        scanner.setBasePackage("io.saasforge.managedfunction.adapter.persistence.mybatis");
        scanner.setAnnotationClass(Mapper.class);
        return scanner;
    }

    @Bean
    @ConditionalOnMissingBean(ManagedFunctionRouteRepository.class)
    public ManagedFunctionRouteRepository mybatisManagedFunctionRouteRepository(
            ManagedFunctionRouteMapper routeMapper,
            ManagedFunctionRouteTargetMapper targetMapper,
            PlatformTransactionManager transactionManager,
            ObjectProvider<Clock> clockProvider
    ) {
        return new MybatisManagedFunctionRouteRepository(
                routeMapper,
                targetMapper,
                new TransactionTemplate(transactionManager),
                clockProvider.getIfAvailable(Clock::systemUTC)
        );
    }
}
