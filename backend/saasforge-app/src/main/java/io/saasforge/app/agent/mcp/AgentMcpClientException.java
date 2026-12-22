package io.saasforge.app.agent.mcp;

/** Only stable, credential-free codes may cross the protocol boundary. */
public final class AgentMcpClientException extends RuntimeException {
    private final Integer jsonRpcCode;

    public AgentMcpClientException(String code) {
        this(code, null);
    }

    public AgentMcpClientException(String code, Integer jsonRpcCode) {
        super(code);
        this.jsonRpcCode = jsonRpcCode;
    }

    public Integer jsonRpcCode() {
        return jsonRpcCode;
    }
}
