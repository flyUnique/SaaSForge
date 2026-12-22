package io.saasforge.expression.aviator.autoconfigure;

import io.saasforge.expression.application.ExpressionDigestService;
import io.saasforge.expression.aviator.config.ExpressionProperties;
import io.saasforge.expression.aviator.provider.AviatorSafeV1EvaluatorFactory;
import io.saasforge.expression.aviator.provider.AviatorSafeV1FunctionRegistry;
import io.saasforge.expression.aviator.provider.AviatorSafeV1Provider;
import io.saasforge.expression.aviator.safev1.SafeV1CanonicalEmitter;
import io.saasforge.expression.aviator.safev1.SafeV1Parser;
import io.saasforge.expression.aviator.safev1.SafeV1TypeChecker;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;

@AutoConfiguration
@EnableConfigurationProperties(ExpressionProperties.class)
public class AviatorExpressionProviderAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean
    ExpressionDigestService expressionDigestService() {
        return new ExpressionDigestService();
    }

    @Bean
    @ConditionalOnMissingBean
    AviatorSafeV1EvaluatorFactory aviatorSafeV1EvaluatorFactory() {
        return new AviatorSafeV1EvaluatorFactory();
    }

    @Bean
    @ConditionalOnMissingBean(AviatorSafeV1Provider.class)
    AviatorSafeV1Provider aviatorSafeV1Provider(
            AviatorSafeV1EvaluatorFactory evaluatorFactory,
            ExpressionDigestService digestService) {
        return new AviatorSafeV1Provider(
                evaluatorFactory,
                new SafeV1Parser(),
                new SafeV1TypeChecker(),
                new SafeV1CanonicalEmitter(),
                new AviatorSafeV1FunctionRegistry(),
                digestService);
    }

    @Bean
    SmartInitializingSingleton aviatorSafeV1SelfCheck(AviatorSafeV1Provider provider) {
        return provider::selfCheck;
    }
}
