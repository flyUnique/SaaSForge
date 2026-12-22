package io.saasforge.payment.config;

import com.baomidou.mybatisplus.autoconfigure.MybatisPlusAutoConfiguration;
import io.saasforge.payment.adapter.persistence.mybatis.MybatisPlusPaymentAttemptRepository;
import io.saasforge.payment.adapter.persistence.mybatis.MybatisPlusPaymentCallbackRecordRepository;
import io.saasforge.payment.adapter.persistence.mybatis.MybatisPlusPaymentRepository;
import io.saasforge.payment.adapter.persistence.mybatis.PaymentAttemptMapper;
import io.saasforge.payment.adapter.persistence.mybatis.PaymentCallbackRecordMapper;
import io.saasforge.payment.adapter.persistence.mybatis.PaymentMapper;
import io.saasforge.payment.port.PaymentAttemptRepository;
import io.saasforge.payment.port.PaymentCallbackRecordRepository;
import io.saasforge.payment.port.PaymentRepository;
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
        PaymentMapper.class,
        PaymentAttemptMapper.class,
        PaymentCallbackRecordMapper.class
})
@ConditionalOnBean(SqlSessionFactory.class)
public class PaymentPersistenceAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean({PaymentMapper.class, PaymentAttemptMapper.class, PaymentCallbackRecordMapper.class})
    public static MapperScannerConfigurer paymentMapperScannerConfigurer() {
        MapperScannerConfigurer configurer = new MapperScannerConfigurer();
        configurer.setBasePackage(PaymentMapper.class.getPackageName());
        configurer.setAnnotationClass(Mapper.class);
        return configurer;
    }

    @Bean
    @ConditionalOnMissingBean(PaymentRepository.class)
    PaymentRepository paymentRepository(PaymentMapper mapper) {
        return new MybatisPlusPaymentRepository(mapper);
    }

    @Bean
    @ConditionalOnMissingBean(PaymentAttemptRepository.class)
    PaymentAttemptRepository paymentAttemptRepository(PaymentAttemptMapper mapper) {
        return new MybatisPlusPaymentAttemptRepository(mapper);
    }

    @Bean
    @ConditionalOnMissingBean(PaymentCallbackRecordRepository.class)
    PaymentCallbackRecordRepository paymentCallbackRecordRepository(PaymentCallbackRecordMapper mapper) {
        return new MybatisPlusPaymentCallbackRecordRepository(mapper);
    }
}
