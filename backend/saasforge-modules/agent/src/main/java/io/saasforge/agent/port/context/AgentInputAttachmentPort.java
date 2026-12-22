package io.saasforge.agent.port.context;

import io.saasforge.agent.core.run.AgentRun;
import io.saasforge.security.SecurityContext;

import java.util.List;
import java.util.regex.Pattern;

/** Trusted input-origin adapters may project authenticated files attached to the original user input. */
public interface AgentInputAttachmentPort {
    int MAX_IMAGE_BYTES = 256 * 1024;
    Pattern IMAGE_REFERENCE = Pattern.compile("agent-input://([1-9][0-9]*)/([1-9][0-9]*)/([1-9][0-9]*)");

    record Attachment(String text, String imageReference) { }

    record Image(String contentType, byte[] bytes) {
        public Image { bytes = bytes.clone(); }
        @Override public byte[] bytes() { return bytes.clone(); }
        @Override public String toString() { return "AgentInputImage[REDACTED]"; }
    }

    List<Attachment> list(AgentRun run, SecurityContext context, Long sessionId, boolean imagesSupported);

    /** Must resolve only the original, authorized attachment of a run in the current Agent thread. */
    Image resolveImage(AgentRun run, SecurityContext context, Long sessionId, String reference);
}
