package io.saasforge.im.port;

import io.saasforge.im.core.ImAction;
import io.saasforge.im.core.ImScope;
import java.time.Instant;

public interface ImActionRepository {
    int insertAction(ImAction r);
    ImAction findAction(ImScope s, Long id);
    int claim(ImScope s, Long id, Long subjectId, Instant now);
}
