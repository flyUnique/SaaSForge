package io.saasforge.app.auth.dingtalk;
import java.util.Optional;
public interface ExternalLoginAttemptRepository {
    void insert(ExternalLoginAttempt attempt);
    boolean update(ExternalLoginAttempt attempt, long expectedVersion);
    /** Public opaque callback capability; App/client/source are recovered solely from this persisted row. */
    Optional<ExternalLoginAttempt> lockGlobalByAttemptCode(String attemptCode);
    Optional<ExternalLoginAttempt> lockExchangeScoped(Long appId, String clientCode, String exchangeDigest);
}
