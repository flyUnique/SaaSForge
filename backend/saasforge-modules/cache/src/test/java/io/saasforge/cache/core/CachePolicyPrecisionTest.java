package io.saasforge.cache.core;

import java.time.Duration;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

class CachePolicyPrecisionTest {
    @Test void policyDurationsCannotSilentlyLosePrecisionInTheMillisecondDatabaseAndMetadataCodec() {
        for (int field = 0; field < 3; field++) {
            Duration fractional = Duration.ofMillis(5).plusNanos(1);
            Duration local = field == 0 ? fractional : Duration.ofSeconds(10);
            Duration redis = field == 1 ? fractional : Duration.ofSeconds(30);
            Duration negative = field == 2 ? fractional : Duration.ZERO;
            assertThatThrownBy(() -> new CachePolicy(CacheMode.LOCAL, local, redis, negative, 100, 100000, 1000, true))
                    .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("whole milliseconds");
        }
    }
}
