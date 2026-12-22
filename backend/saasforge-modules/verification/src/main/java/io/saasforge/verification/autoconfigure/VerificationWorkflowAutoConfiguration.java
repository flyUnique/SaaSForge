package io.saasforge.verification.autoconfigure;

import io.saasforge.common.id.MybatisPlusIdGenerator;
import io.saasforge.verification.application.VerificationApplicationService;
import io.saasforge.verification.application.VerificationFailureRecorder;
import io.saasforge.verification.application.VerificationProperties;
import io.saasforge.verification.port.VerificationCodeGenerator;
import io.saasforge.verification.port.VerificationCodeHasher;
import io.saasforge.verification.port.VerificationEmailMasker;
import io.saasforge.verification.port.VerificationEmailNormalizer;
import io.saasforge.verification.port.VerificationNotificationPort;
import io.saasforge.verification.port.VerificationPhoneNormalizer;
import io.saasforge.verification.port.VerificationRepository;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

import java.time.Clock;

@AutoConfiguration(
        after = {VerificationRuntimeAutoConfiguration.class, VerificationNotificationAutoConfiguration.class}
)
public class VerificationWorkflowAutoConfiguration {

    @Bean
    @ConditionalOnBean({
            VerificationRepository.class,
            VerificationFailureRecorder.class,
            VerificationNotificationPort.class,
            VerificationCodeHasher.class
    })
    @ConditionalOnMissingBean(VerificationApplicationService.class)
    public VerificationApplicationService verificationApplicationService(
            VerificationRepository repository,
            VerificationFailureRecorder failureRecorder,
            VerificationNotificationPort notificationPort,
            VerificationCodeGenerator codeGenerator,
            VerificationCodeHasher codeHasher,
            VerificationPhoneNormalizer phoneNormalizer,
            VerificationEmailNormalizer emailNormalizer,
            VerificationEmailMasker emailMasker,
            VerificationProperties properties,
            Clock clock
    ) {
        return new VerificationApplicationService(
                repository,
                failureRecorder,
                notificationPort,
                MybatisPlusIdGenerator::nextId,
                codeGenerator,
                codeHasher,
                phoneNormalizer,
                VerificationWorkflowAutoConfiguration::maskPhone,
                emailNormalizer,
                emailMasker,
                clock,
                properties.getPolicy()
        );
    }

    private static String maskPhone(String phoneNumber) {
        if (phoneNumber == null || phoneNumber.isBlank()) {
            return "";
        }
        String normalized = phoneNumber.trim();
        if (normalized.length() <= 7) {
            return "***";
        }
        return normalized.substring(0, 3) + "****" + normalized.substring(normalized.length() - 4);
    }
}
