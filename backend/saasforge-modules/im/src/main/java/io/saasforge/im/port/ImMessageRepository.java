package io.saasforge.im.port;

import io.saasforge.im.core.ImInbox;
import io.saasforge.im.core.ImMessage;
import io.saasforge.im.core.ImScope;
import java.util.List;

public interface ImMessageRepository {
    int insertMessage(ImMessage r);
    ImMessage findMessage(ImScope s, Long id);
    int insertInbox(ImInbox r);
    ImInbox findInbox(ImScope s, Long id);
    ImInbox inbox(ImScope s, Long channelId, String externalMessageKey);
    List<ImMessage> visibleMessages(ImScope s, Long conversationId, Long principalId, boolean handler, long afterSequence, int limit);
    io.saasforge.im.core.ImReadState readState(ImScope s, Long conversationId, Long principalId,
            boolean handler, long readSequence);
    /** Latest visible rows before an exclusive sequence; zero starts at the newest message. */
    List<ImMessage> recentVisibleMessages(ImScope s, Long conversationId, Long principalId, boolean handler, long beforeSequence, int limit);
    Long maxVisibleSequence(ImScope s, Long conversationId, Long principalId, boolean handler);
    int publish(ImScope s, Long id);
    boolean visibleSequence(ImScope s, Long conversationId, Long principalId, boolean handler, long sequence);
}
