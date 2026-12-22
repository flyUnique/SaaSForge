package io.saasforge.app.credential.upgrade;

import io.saasforge.fileparsing.adapter.toolflow.extract.FileParseOcrNativeTargets;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolRegistry;
import io.saasforge.fileparsing.port.FileParseProfileRepository;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(prefix = "saasforge.ocr.huawei", name = "managed-enabled", havingValue = "true")
class HistoricalHuaweiOcrConfiguration {
    @Bean
    HistoricalHuaweiOcrAdoption historicalHuaweiOcrAliases(JdbcTemplate jdbc) {
        return new HistoricalHuaweiOcrAdoption(jdbc);
    }

    @Bean
    ApplicationRunner historicalHuaweiOcrQualification(HistoricalHuaweiOcrAdoption aliases,
            ObjectProvider<FileParseProfileRepository> profiles, ObjectProvider<FileParseOcrNativeTargets> targets,
            ObjectProvider<FileParseToolRegistry> tools, TransactionTemplate transactions) {
        return args -> {
            var profileRepository = profiles.getIfAvailable();
            var nativeTargets = targets.getIfAvailable();
            var toolRegistry = tools.getIfAvailable();
            var status = profileRepository != null && nativeTargets != null && toolRegistry != null
                    ? aliases.qualify(profileRepository, nativeTargets, toolRegistry, transactions)
                    : new HistoricalHuaweiOcrAdoption.Qualification(aliases.recorded(), 0);
            var log = LoggerFactory.getLogger(HistoricalHuaweiOcrConfiguration.class);
            if (status.unavailable() > 0) {
                log.warn("OCR_HUAWEI_HISTORICAL_TARGET_UNAVAILABLE recorded={} available={} unavailable={}",
                        status.recorded(), status.available(), status.unavailable());
            } else if (status.recorded() > 0) {
                log.info("OCR_HUAWEI_HISTORICAL_TARGET_READY recorded={} available={}", status.recorded(), status.available());
            }
        };
    }
}
