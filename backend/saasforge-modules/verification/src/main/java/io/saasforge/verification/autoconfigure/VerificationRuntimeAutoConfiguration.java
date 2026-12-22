package io.saasforge.verification.autoconfigure;

import io.saasforge.common.id.MybatisPlusIdGenerator;
import io.saasforge.security.AppContext;
import io.saasforge.security.AppContextResolver;
import io.saasforge.verification.application.DefaultGrantAuthenticationService;
import io.saasforge.verification.application.GrantApplicationService;
import io.saasforge.verification.application.GrantAuthenticationService;
import io.saasforge.verification.application.RegisteredVerificationPurposePolicyRegistry;
import io.saasforge.verification.application.VerificationFailureRecorder;
import io.saasforge.verification.application.VerificationPurposePolicy;
import io.saasforge.verification.application.VerificationPurposePolicyRegistry;
import io.saasforge.verification.application.VerificationProperties;
import io.saasforge.verification.domain.VerificationEventDefinitionProvider;
import io.saasforge.verification.port.VerificationCodeGenerator;
import io.saasforge.verification.port.VerificationCodeHasher;
import io.saasforge.verification.port.VerificationEmailMasker;
import io.saasforge.verification.port.VerificationEmailNormalizer;
import io.saasforge.verification.port.VerificationPhoneNormalizer;
import io.saasforge.verification.port.VerificationRepository;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.beans.factory.ObjectProvider;

import java.security.SecureRandom;
import java.time.Clock;
import java.util.Base64;
import java.util.List;
import java.util.Locale;
import java.util.function.Function;

@AutoConfiguration(
        after = VerificationPersistenceAutoConfiguration.class,
        beforeName = {
                "io.saasforge.notification.autoconfigure.NotificationRuntimeAutoConfiguration",
                "io.saasforge.notification.autoconfigure.NotificationEmailAutoConfiguration"
        }
)
@EnableConfigurationProperties(VerificationProperties.class)
public class VerificationRuntimeAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean(VerificationEventDefinitionProvider.class)
    public VerificationEventDefinitionProvider verificationEventDefinitionProvider() {
        return new VerificationEventDefinitionProvider();
    }

    @Bean
    @ConditionalOnBean(VerificationRepository.class)
    @ConditionalOnMissingBean(VerificationFailureRecorder.class)
    public VerificationFailureRecorder verificationFailureRecorder(VerificationRepository repository) {
        return new VerificationFailureRecorder(repository);
    }

    @Bean
    @ConditionalOnMissingBean(VerificationPurposePolicyRegistry.class)
    public VerificationPurposePolicyRegistry verificationPurposePolicyRegistry(List<VerificationPurposePolicy> policies) {
        return new RegisteredVerificationPurposePolicyRegistry(policies);
    }

    @Bean
    @ConditionalOnMissingBean(Clock.class)
    public Clock verificationClock() {
        return Clock.systemUTC();
    }

    @Bean
    @ConditionalOnMissingBean(VerificationCodeGenerator.class)
    public VerificationCodeGenerator verificationCodeGenerator() {
        SecureRandom random = new SecureRandom();
        return () -> String.format(Locale.ROOT, "%06d", random.nextInt(1_000_000));
    }

    @Bean
    @ConditionalOnProperty(prefix = "saasforge.verification", name = "code-secret")
    @ConditionalOnMissingBean(VerificationCodeHasher.class)
    public VerificationCodeHasher verificationCodeHasher(VerificationProperties properties) {
        properties.validateCodeSecret();
        return properties::hashVerificationCode;
    }

    @Bean
    @ConditionalOnProperty(prefix = "saasforge.verification", name = "code-secret")
    @ConditionalOnMissingBean(io.saasforge.notification.application.NotificationSecretCodec.class)
    public io.saasforge.notification.application.NotificationSecretCodec verificationNotificationSecretCodec(
            VerificationProperties properties
    ) {
        properties.validateCodeSecret();
        byte[] key = Base64.getUrlDecoder().decode(properties.hashVerificationCode("notification-secret-encryption:v1"));
        try {
            return new io.saasforge.notification.application.NotificationSecretCodec(
                    new io.saasforge.security.crypto.AesGcmCredentialCipher(
                            java.util.Map.of("verification-v1", key), "verification-v1", new SecureRandom()));
        } finally { java.util.Arrays.fill(key, (byte) 0); }
    }

    @Bean
    @ConditionalOnMissingBean(VerificationPhoneNormalizer.class)
    public VerificationPhoneNormalizer verificationPhoneNormalizer(VerificationProperties properties) {
        return properties::normalizePhone;
    }

    @Bean
    @ConditionalOnMissingBean
    VerificationEmailNormalizer verificationEmailNormalizer() {
        return value -> {
            if (value == null || value.isBlank()) {
                return null;
            }
            String normalized = value.trim();
            int at = normalized.indexOf('@');
            if (at <= 0 || at != normalized.lastIndexOf('@')
                    || at == normalized.length() - 1 || normalized.length() > 320) {
                return null;
            }
            String local = normalized.substring(0, at);
            String domain = normalized.substring(at + 1).toLowerCase(Locale.ROOT);
            return local + "@" + domain;
        };
    }

    @Bean
    @ConditionalOnMissingBean(VerificationEmailMasker.class)
    VerificationEmailMasker verificationEmailMasker() {
        return value -> {
            if (value == null || value.isBlank()) {
                return "";
            }
            String normalized = value.trim();
            int at = normalized.indexOf('@');
            if (at <= 0 || at != normalized.lastIndexOf('@') || at == normalized.length() - 1) {
                return "";
            }
            return normalized.substring(0, 1) + "***@" + normalized.substring(at + 1);
        };
    }

    @Bean
    @ConditionalOnBean(VerificationRepository.class)
    @ConditionalOnProperty(prefix = "saasforge.verification.grant", name = "secret")
    @ConditionalOnMissingBean(GrantAuthenticationService.class)
    public GrantAuthenticationService grantAuthenticationService(
            VerificationRepository repository,
            VerificationProperties properties,
            ObjectProvider<AppContextResolver> appContextResolver,
            Clock clock
    ) {
        properties.validateGrantSecret();
        return new DefaultGrantAuthenticationService(
                repository,
                properties::hashGrantCode,
                grantAppContextResolver(appContextResolver),
                clock
        );
    }

    @Bean
    @ConditionalOnBean(VerificationRepository.class)
    @ConditionalOnProperty(prefix = "saasforge.verification.grant", name = "secret")
    @ConditionalOnMissingBean(GrantApplicationService.class)
    public GrantApplicationService grantApplicationService(
            VerificationRepository repository,
            VerificationPurposePolicyRegistry policyRegistry,
            VerificationProperties properties,
            Clock clock
    ) {
        properties.validateGrantSecret();
        SecureRandom random = new SecureRandom();
        return new GrantApplicationService(
                repository,
                policyRegistry,
                MybatisPlusIdGenerator::nextId,
                () -> newGrantCode(random),
                properties::hashGrantCode,
                clock
        );
    }

    private static Function<Long, AppContext> grantAppContextResolver(
            ObjectProvider<AppContextResolver> appContextResolver
    ) {
        return appId -> {
            AppContextResolver resolver = appContextResolver.getIfAvailable();
            if (resolver == null) {
                throw new IllegalStateException("AppContextResolver is required for verification grant authentication");
            }
            return resolver.requireAppContext(appId);
        };
    }

    private static String newGrantCode(SecureRandom random) {
        byte[] bytes = new byte[32];
        random.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }
}
