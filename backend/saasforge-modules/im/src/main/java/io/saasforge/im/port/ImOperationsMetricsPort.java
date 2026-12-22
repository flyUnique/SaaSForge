package io.saasforge.im.port;

import io.saasforge.im.core.ImFeedback;
import java.time.Duration;

public interface ImOperationsMetricsPort {
    enum QueryKind { MESSAGE, CONVERSATION }
    void feedback(ImFeedback.Rating rating, boolean replayed);
    void diagnostic(QueryKind kind, boolean success, Duration duration);
}
