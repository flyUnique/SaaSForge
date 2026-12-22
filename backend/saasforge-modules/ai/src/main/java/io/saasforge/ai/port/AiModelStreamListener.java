package io.saasforge.ai.port;

public interface AiModelStreamListener {
    void content(String fragment);
    /** Called as soon as the authoritative aggregate is parsed, independently of DONE/output validation. */
    void usage(AiUsageEvidence usage);
}
