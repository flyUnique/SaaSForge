package io.saasforge.im.port;

import io.saasforge.im.core.ImDispatch;
import io.saasforge.im.core.ImScope;
import io.saasforge.im.core.ImThreadBinding;
import java.util.List;
import java.time.Instant;

public interface ImDispatchRepository {
    int insertDispatch(ImDispatch r);
    /** Call only after locking the scoped conversation. */
    ImDispatch lockDispatch(ImScope s, Long id);
    ImDispatch findDispatch(ImScope s, Long id);
    int updateDispatch(ImDispatch r, long expectedVersion);
    int insertThreadBinding(ImThreadBinding r);
    ImThreadBinding findThreadBinding(ImScope s, Long id);
    ImDispatch nextQueued(ImScope s, Long conversationId);
    ImThreadBinding threadBinding(ImScope s, Long conversationId, Long principalId);
    List<ImDispatch> scanDueSystem(Instant now, int limit);
}
