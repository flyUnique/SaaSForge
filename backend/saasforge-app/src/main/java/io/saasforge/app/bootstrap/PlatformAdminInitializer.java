package io.saasforge.app.bootstrap;

import io.saasforge.iam.port.PasswordHasher;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.util.Objects;

/** One-time activation of the disabled platform administrator provisioned by initialization. */
public final class PlatformAdminInitializer {
    public static final String UNINITIALIZED_PASSWORD = "!INITIALIZATION_REQUIRED";
    private final JdbcTemplate jdbc;
    private final TransactionTemplate transactions;
    private final PasswordHasher passwords;
    private final Clock clock;

    public PlatformAdminInitializer(JdbcTemplate jdbc, TransactionTemplate transactions, PasswordHasher passwords,
            Clock clock) {
        this.jdbc = Objects.requireNonNull(jdbc);
        this.transactions = Objects.requireNonNull(transactions);
        this.passwords = Objects.requireNonNull(passwords);
        this.clock = Objects.requireNonNull(clock);
    }

    public boolean initialize(String username, String password, String executionId) {
        if (username == null || username.isBlank() || password == null || password.length() < 16
                || executionId == null || executionId.isBlank() || executionId.length() > 160) {
            throw new IllegalArgumentException("Administrator initialization requires username, a 16-character password and execution ID");
        }
        return Boolean.TRUE.equals(transactions.execute(status -> {
            var rows = jdbc.queryForList("select id,status,password_hash,user_type from sys_user where username=? for update", username);
            if (rows.size() != 1) {
                throw new IllegalStateException("Platform administrator initialization target does not exist");
            }
            var row = rows.getFirst();
            if (!UNINITIALIZED_PASSWORD.equals(row.get("password_hash"))) {
                return false;
            }
            if (!"DISABLED".equals(row.get("status")) || !"INTERNAL".equals(row.get("user_type"))) {
                throw new IllegalStateException("Platform administrator initialization target is invalid");
            }
            long id = ((Number) row.get("id")).longValue();
            var now = clock.instant();
            if (jdbc.update("update sys_user set password_hash=?,status='ACTIVE',updated_at=?,updated_by_type='SYSTEM',updated_by_id=null,updated_execution_reference=?,version_no=version_no+1 where id=? and status='DISABLED' and password_hash=?",
                    passwords.hash(password), java.sql.Timestamp.from(now), "bootstrap:" + executionId, id, UNINITIALIZED_PASSWORD) != 1) {
                throw new IllegalStateException("Platform administrator initialization lost persistence race");
            }
            return true;
        }));
    }
}
