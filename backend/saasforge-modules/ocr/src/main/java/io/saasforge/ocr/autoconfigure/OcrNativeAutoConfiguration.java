package io.saasforge.ocr.autoconfigure;

import io.saasforge.common.json.JsonContractSupport;
import io.saasforge.ocr.adapter.persistence.mybatis.JdbcOcrNativeRecognitionRepository;
import io.saasforge.ocr.application.NativeOcrRecognitionService;
import io.saasforge.ocr.application.SynchronousOcrRecognitionService;
import io.saasforge.ocr.port.OcrNativeRecognitionRepository;
import io.saasforge.ocr.port.OcrRecognitionRepository;
import java.time.Clock;
import javax.sql.DataSource;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** Original facts remain available independently of current supplier connectivity. */
@AutoConfiguration(after={OcrPersistenceAutoConfiguration.class,OcrSynchronousRuntimeAutoConfiguration.class})
@ConditionalOnBean({DataSource.class,PlatformTransactionManager.class,OcrRecognitionRepository.class})
public class OcrNativeAutoConfiguration {
    @Bean
    @ConditionalOnMissingBean(OcrNativeRecognitionRepository.class)
    public OcrNativeRecognitionRepository ocrNativeRecognitionRepository(DataSource source,PlatformTransactionManager transactions,
            OcrRecognitionRepository recognitions,ObjectProvider<Clock> clocks) {
        return new JdbcOcrNativeRecognitionRepository(new JdbcTemplate(source),new TransactionTemplate(transactions),
                JsonContractSupport.strictMapper(),com.baomidou.mybatisplus.core.toolkit.IdWorker::getId,clocks.getIfAvailable(Clock::systemUTC),recognitions);
    }
    @Bean
    @ConditionalOnBean(SynchronousOcrRecognitionService.class)
    @ConditionalOnMissingBean(NativeOcrRecognitionService.class)
    public NativeOcrRecognitionService nativeOcrRecognitionService(OcrNativeRecognitionRepository repository,SynchronousOcrRecognitionService synchronous) {
        return new NativeOcrRecognitionService(repository,synchronous);
    }
}
