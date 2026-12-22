package io.saasforge.notification.domain;

import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class MessageTemplateIdentityTest {
    @Test void editingContentCannotRenameTheHistoryOrChangeItsBusinessVersion() {
        var draft = MessageTemplate.draft(101L, 2L, 9L, "history", "Name", MessageChannel.EMAIL, MessageType.OPERATIONS,
                "en", 1, "Subject", "Body", null, "{}", "{}", 1L, Instant.parse("2026-10-01T00:00:00Z"));
        assertThatThrownBy(() -> draft.updateDraft("renamed", "Name", draft.channels(), draft.messageType(), draft.contentFormat(),
                "en", 1, "Subject", "Changed", null, "{}", "{}", 1L, draft.updatedAt())).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> draft.updateDraft("history", "Name", draft.channels(), draft.messageType(), draft.contentFormat(),
                "en", 2, "Subject", "Changed", null, "{}", "{}", 1L, draft.updatedAt())).isInstanceOf(IllegalArgumentException.class);
    }
}
