package io.saasforge.im.port;

import io.saasforge.im.core.ImConversation;
import io.saasforge.im.core.ImHistory;
import io.saasforge.im.core.ImParticipant;
import io.saasforge.im.core.ImScope;
import java.util.List;

public interface ImConversationRepository {
    int insertConversation(ImConversation r);
    ImConversation findConversation(ImScope s, Long id);
    int updateConversation(ImConversation r, long expectedVersion);
    int insertParticipant(ImParticipant r);
    ImParticipant findParticipant(ImScope s, Long id);
    int updateParticipant(ImParticipant r);
    int insertHistory(ImHistory r);
    ImHistory findHistory(ImScope s, Long id);
    ImConversation lock(ImScope s, Long id);
    ImParticipant participant(ImScope s, Long conversationId, Long principalId);
    List<ImConversation> conversations(ImScope s, Long principalId, Long afterId, int limit);
    List<ImParticipant> participants(ImScope s, Long conversationId, Long afterId, int limit);
    List<ImHistory> history(ImScope s, Long conversationId, Long afterId, int limit);
}
