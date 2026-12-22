package io.saasforge.app.credential.smtp;

import io.saasforge.credential.core.model.CredentialBinding;
import io.saasforge.credential.core.model.CredentialScope;
import io.saasforge.notification.adapter.channel.email.SmtpConnection;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.Optional;

public final class SmtpCredentialSlots {
    private final JdbcTemplate jdbc;

    public SmtpCredentialSlots(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public void lock(CredentialScope owner, Long connectionId) {
        jdbc.query("select pg_advisory_xact_lock(hashtextextended(?, 0))", rows -> { },
                "smtp:" + owner.ownerScope() + ":" + owner.appId() + ":" + connectionId);
    }

    public Optional<Long> find(SmtpConnection connection) {
        var owner = SmtpCredentialPolicy.scope(connection);
        return jdbc.query("""
                select binding_id from notification_smtp_credential_binding
                where connection_id=? and connection_revision=? and owner_scope=?
                    and app_id is not distinct from cast(? as bigint) and policy_digest=?
                """, (row, index) -> row.getLong(1), connection.id(), connection.revision(),
                owner.ownerScope().name(), owner.appId(), SmtpCredentialPolicy.policy(connection).securityConfigurationDigest())
                .stream().findFirst();
    }

    public boolean occupied(SmtpConnection connection) {
        var owner = SmtpCredentialPolicy.scope(connection);
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                select exists (select 1 from notification_smtp_credential_binding
                where connection_id=? and connection_revision=? and owner_scope=? and app_id is not distinct from cast(? as bigint))
                """, Boolean.class, connection.id(), connection.revision(), owner.ownerScope().name(), owner.appId()));
    }

    public void insert(SmtpConnection connection, CredentialBinding binding) {
        var owner = SmtpCredentialPolicy.scope(connection);
        jdbc.update("""
                insert into notification_smtp_credential_binding
                    (connection_id,connection_revision,owner_scope,app_id,policy_digest,binding_id) values (?,?,?,?,?,?)
                """, connection.id(), connection.revision(), owner.ownerScope().name(), owner.appId(),
                SmtpCredentialPolicy.policy(connection).securityConfigurationDigest(), binding.id());
    }

    public boolean linked(CredentialBinding binding) {
        var owner = binding.consumerScope();
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                select exists (select 1 from notification_smtp_credential_binding where connection_id=?
                    and connection_revision=? and owner_scope=? and app_id is not distinct from cast(? as bigint)
                    and policy_digest=? and binding_id=?)
                """, Boolean.class, binding.consumer().id(), binding.consumerPolicy().revision(), owner.ownerScope().name(),
                owner.appId(), binding.consumerPolicy().securityConfigurationDigest(), binding.id()));
    }

    public boolean remove(CredentialBinding binding) {
        var owner = binding.consumerScope();
        return jdbc.update("""
                delete from notification_smtp_credential_binding where connection_id=? and connection_revision=?
                    and owner_scope=? and app_id is not distinct from cast(? as bigint) and policy_digest=? and binding_id=?
                """, binding.consumer().id(), binding.consumerPolicy().revision(), owner.ownerScope().name(), owner.appId(),
                binding.consumerPolicy().securityConfigurationDigest(), binding.id()) == 1;
    }
}
