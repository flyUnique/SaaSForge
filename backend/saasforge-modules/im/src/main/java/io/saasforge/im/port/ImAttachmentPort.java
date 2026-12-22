package io.saasforge.im.port;

import io.saasforge.im.core.ImContent;
import io.saasforge.im.core.ImScope;
import io.saasforge.security.SecurityContext;

public interface ImAttachmentPort {
    /** Revalidate file, citation and action references on both write and every read. */
    void authorize(SecurityContext context, ImScope scope, Long conversationId, ImContent content);
    /** Read projection may omit a denied citation; default references retain strict behavior. */
    default ImContent forRead(SecurityContext context, ImScope scope, Long conversationId, ImContent content) {
        authorize(context,scope,conversationId,content);return content;
    }
    /** DB-only reference association after the message is inserted, joining its transaction. */
    void recordReferences(SecurityContext context, ImScope scope, Long conversationId, Long messageId, ImContent content);
}
