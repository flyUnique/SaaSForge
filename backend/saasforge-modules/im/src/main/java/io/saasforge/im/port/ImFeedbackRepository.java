package io.saasforge.im.port;

import io.saasforge.im.core.ImFeedback;
import io.saasforge.im.core.ImScope;

import java.util.List;

public interface ImFeedbackRepository {
    boolean lockMessage(ImScope scope, Long messageId);
    ImFeedback findOperation(ImScope scope, Long actorId, String operationKey);
    long nextRevision(ImScope scope, Long messageId, Long actorId);
    int insert(ImFeedback feedback);
    List<ImFeedback> list(ImScope scope, Long messageId, Long actorId, long afterId, int limit);
}
