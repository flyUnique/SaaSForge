package io.saasforge.im.autoconfigure;

import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import java.time.Clock;
import java.util.function.Supplier;

@AutoConfiguration
public class ImFoundationAutoConfiguration {
    @Bean("imClock")
    @ConditionalOnMissingBean(name = "imClock")
    public ImClock imClock(org.springframework.beans.factory.ObjectProvider<Clock> clocks) {
        return new ImClock(clocks.getIfUnique(Clock::systemUTC));
    }
    @Bean("imIds")
    @ConditionalOnMissingBean(name = "imIds")
    public Supplier<Long> imIds() { return com.baomidou.mybatisplus.core.toolkit.IdWorker::getId; }
}
