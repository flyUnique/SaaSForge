package io.saasforge.app.credential.broker;

import io.saasforge.app.credential.broker.BrokerCredentialPolicy.Slot;
import io.saasforge.common.json.JsonContractSupport;
import io.saasforge.messaging.core.config.BrokerConnectionSettings;
import io.saasforge.messaging.core.config.KafkaConnectionSettings;
import io.saasforge.messaging.core.config.MessagingConnectionRevision;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.core.JacksonException;

import java.util.Optional;

public final class BrokerCredentialSlots {
    public static final String STAGE = "20261110055806";
    public static final String NATIVE_BATCH = "MESSAGING_ROCKET_RABBIT";
    public static final String NATIVE_STAGE = "20261110074001";
    public static final String NATIVE_PROTOCOLS = """
            (c.broker_type='RABBITMQ' or
                (c.broker_type='ROCKETMQ' and r.settings_payload->>'credentialKind' is distinct from 'NONE'))
            """;
    public static final String EXECUTABLE_REVISION = """
            (c.status<>'ARCHIVED'
                or exists(select 1 from messaging_binding b join messaging_binding_revision br on b.active_revision_id=br.id
                    where b.status='ACTIVE' and br.connection_id=c.id and br.connection_revision_id=r.id)
                or exists(select 1 from messaging_subscription s join messaging_subscription_revision sr on s.active_revision_id=sr.id
                    join messaging_binding_revision br on br.id=sr.binding_revision_id
                    where s.status='ACTIVE' and br.connection_id=c.id and br.connection_revision_id=r.id)
                or exists(select 1 from messaging_outbox_message o where o.connection_id=c.id and o.connection_revision_id=r.id
                    and o.status in ('PENDING','RETRY','SENDING'))
                or exists(select 1 from messaging_async_job_target t join async_job j on j.job_id=t.job_id
                    and j.tenant_id=t.tenant_id and j.source_app_id is not distinct from t.source_app_id
                    where t.connection_id=c.id and t.connection_revision_id=r.id
                        and j.status in ('PENDING','RUNNING','WAITING_RETRY','WAITING_INPUT','WAITING_CALLBACK'))
                or exists(select 1 from messaging_consume_log l where l.connection_id=c.id and l.status='PROCESSING'
                    and (l.connection_revision_id=r.id or l.published_connection_revision_id=r.id)))
            """;
    public static final String LEGACY_ELIGIBLE = """
            c.broker_type='KAFKA' and r.settings_payload->>'authentication'<>'NONE' and
            """ + EXECUTABLE_REVISION;
    public static final String NATIVE_ELIGIBLE = NATIVE_PROTOCOLS + " and " + EXECUTABLE_REVISION;

    private final JdbcTemplate jdbc;

    public BrokerCredentialSlots(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public Optional<Long> find(MessagingConnectionRevision revision) {
        return jdbc.query("""
                select binding_id from messaging_broker_credential_revision
                where scope=? and app_id is not distinct from cast(? as bigint) and broker_type=?
                    and connection_id=? and connection_revision_id=?
                """, (row, index) -> row.getLong(1), revision.owner().scope().name(), revision.owner().appId(),
                revision.settings().brokerType().name(), revision.connectionId(), revision.id()).stream().findFirst();
    }

    public void insert(MessagingConnectionRevision revision, Long bindingId) {
        jdbc.update("""
                insert into messaging_broker_credential_revision(scope,app_id,broker_type,connection_id,connection_revision_id,binding_id)
                values (?,?,?,?,?,?)
                """, revision.owner().scope().name(), revision.owner().appId(), revision.settings().brokerType().name(),
                revision.connectionId(), revision.id(), bindingId);
    }

    public Optional<Long> find(MessagingConnectionRevision revision, Slot slot) {
        if (slot == Slot.KAFKA) return find(revision);
        return jdbc.query("""
                select binding_id from messaging_broker_credential_revision
                where scope=? and app_id is not distinct from cast(? as bigint) and broker_type=?
                    and connection_id=? and connection_revision_id=? and binding_purpose=?
                """, (row, index) -> row.getLong(1), revision.owner().scope().name(), revision.owner().appId(),
                slot.broker().name(), revision.connectionId(), revision.id(), slot.purpose()).stream().findFirst();
    }

    public void insert(MessagingConnectionRevision revision, Slot slot, Long bindingId) {
        if (slot == Slot.KAFKA) {
            insert(revision, bindingId);
            return;
        }
        jdbc.update("""
                insert into messaging_broker_credential_revision(scope,app_id,broker_type,connection_id,connection_revision_id,binding_id,binding_purpose)
                values (?,?,?,?,?,?,?)
                """, revision.owner().scope().name(), revision.owner().appId(), slot.broker().name(),
                revision.connectionId(), revision.id(), bindingId, slot.purpose());
    }

    public boolean detach(MessagingConnectionRevision revision, Long bindingId) {
        return jdbc.update("""
                delete from messaging_broker_credential_revision
                where scope=? and app_id is not distinct from cast(? as bigint) and broker_type=?
                    and connection_id=? and connection_revision_id=? and binding_id=?
                """, revision.owner().scope().name(), revision.owner().appId(), revision.settings().brokerType().name(),
                revision.connectionId(), revision.id(), bindingId) == 1;
    }

    public boolean stillReferenced(MessagingConnectionRevision revision) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                select exists(select 1 from messaging_connection c where c.id=? and c.status<>'ARCHIVED'
                    and (c.active_revision_id=? or c.latest_revision_no=?))
                or exists(select 1 from messaging_binding b join messaging_binding_revision r on b.active_revision_id=r.id
                    where b.status='ACTIVE' and r.connection_revision_id=?)
                or exists(select 1 from messaging_subscription s join messaging_subscription_revision r on s.active_revision_id=r.id
                    join messaging_binding_revision b on b.id=r.binding_revision_id
                    where s.status='ACTIVE' and b.connection_revision_id=?)
                or exists(select 1 from messaging_outbox_message where connection_revision_id=? and status in ('PENDING','RETRY','SENDING'))
                or exists(select 1 from messaging_async_job_target t where t.connection_revision_id=?)
                or exists(select 1 from messaging_consume_log where status='PROCESSING'
                    and (connection_revision_id=? or published_connection_revision_id=?))
                """, Boolean.class, revision.connectionId(), revision.id(), revision.revisionNo(), revision.id(), revision.id(),
                revision.id(), revision.id(), revision.id(), revision.id()));
    }

    public void requireCompleteAdoption() {
        var json = JsonContractSupport.strictMapper();
        jdbc.query("""
                select r.id,r.connection_id,r.settings_payload,b.target_identity,b.security_configuration_digest,
                    (c.broker_type='KAFKA' and l.broker_type='KAFKA' and l.connection_id=c.id
                        and l.scope=c.scope and l.app_id is not distinct from c.app_id and b.id is not null
                        and m.id is not null and v.id is not null) as exact_link
                from messaging_connection_revision r
                full outer join messaging_broker_credential_revision l on l.connection_revision_id=r.id
                left join messaging_connection c on c.id=r.connection_id and c.scope=r.scope
                    and c.app_id is not distinct from r.app_id
                left join credential_binding b on b.id=l.binding_id and b.owner_scope=l.scope
                    and b.app_id is not distinct from l.app_id and b.tenant_id is null
                    and b.consumer_owner_scope=l.scope and b.consumer_app_id is not distinct from l.app_id
                    and b.consumer_tenant_id is null and b.consumer_type='MESSAGING_KAFKA'
                    and b.consumer_id=r.id and b.consumer_policy_revision=r.id
                    and b.use_purpose='BROKER_CONNECTION' and b.authentication_scheme='USERNAME_PASSWORD' and b.target_kind='BROKER'
                left join credential m on m.id=b.credential_id and m.owner_scope=b.owner_scope
                    and m.app_id is not distinct from b.app_id and m.tenant_id is null and m.material_kind='USERNAME_PASSWORD'
                left join credential_version v on v.owner_scope=b.owner_scope and v.app_id is not distinct from b.app_id
                    and v.tenant_id is null and v.credential_id=b.credential_id and v.material_version=b.fixed_material_version
                    and v.material_kind='USERNAME_PASSWORD'
                where l.broker_type='KAFKA' or (c.broker_type='KAFKA' and l.connection_revision_id is not null) or (
                """ + LEGACY_ELIGIBLE + ")",
                row -> {
                    if (!row.getBoolean("exact_link")) throw incomplete();
                    BrokerConnectionSettings settings;
                    try {
                        settings = json.readValue(row.getString("settings_payload"), BrokerConnectionSettings.class);
                    } catch (JacksonException invalid) {
                        throw incomplete();
                    }
                    if (!(settings instanceof KafkaConnectionSettings kafka)
                            || kafka.credentialKind() != io.saasforge.messaging.core.config.MessagingCredentialKind.USERNAME_PASSWORD) {
                        throw incomplete();
                    }
                    var expected = BrokerCredentialPolicy.policy(row.getLong("connection_id"), row.getLong("id"), kafka);
                    if (!expected.target().identity().equals(row.getString("target_identity"))
                            || !expected.securityConfigurationDigest().equals(row.getString("security_configuration_digest"))) {
                        throw incomplete();
                    }
                });
    }

    public void requireCompleteNativeAdoption() {
        var json = JsonContractSupport.strictMapper();
        jdbc.query("""
                select e.revision_id,e.connection_id,e.settings_payload,e.consumer_type,b.target_identity,b.security_configuration_digest,
                    (l.broker_type=e.broker_type and l.connection_id=e.connection_id and l.scope=e.scope
                        and l.app_id is not distinct from e.app_id and b.id is not null and m.id is not null and v.id is not null) as exact_link
                from (
                    select r.id as revision_id,c.id as connection_id,r.settings_payload,c.broker_type,c.scope,c.app_id,
                        p.consumer_type,p.purpose,p.scheme,p.kind,
                """ + EXECUTABLE_REVISION + """
                         as required
                    from messaging_connection_revision r join messaging_connection c on c.id=r.connection_id and c.scope=r.scope
                        and c.app_id is not distinct from r.app_id
                    join (values
                        ('ROCKETMQ','MESSAGING_ROCKETMQ','BROKER_CONNECTION','ROCKETMQ_ACL','ROCKETMQ_ACL'),
                        ('RABBITMQ','MESSAGING_RABBITMQ_AMQP','BROKER_CONNECTION','USERNAME_PASSWORD','USERNAME_PASSWORD'),
                        ('RABBITMQ','MESSAGING_RABBITMQ_MANAGEMENT','BROKER_TOPOLOGY_READ','BASIC','USERNAME_PASSWORD')
                    ) p(broker_type,consumer_type,purpose,scheme,kind) on p.broker_type=c.broker_type
                    where
                """ + NATIVE_PROTOCOLS + """
                        and (p.purpose<>'BROKER_TOPOLOGY_READ' or r.settings_payload->>'managementEndpoint' is not null)
                ) e
                full outer join (select * from messaging_broker_credential_revision where broker_type<>'KAFKA') l
                    on l.connection_revision_id=e.revision_id and l.binding_purpose=e.purpose
                left join credential_binding b on b.id=l.binding_id and b.owner_scope=l.scope
                    and b.app_id is not distinct from l.app_id and b.tenant_id is null
                    and b.consumer_owner_scope=l.scope and b.consumer_app_id is not distinct from l.app_id
                    and b.consumer_tenant_id is null and b.consumer_type=e.consumer_type
                    and b.consumer_id=e.revision_id and b.consumer_policy_revision=e.revision_id
                    and b.use_purpose=e.purpose and b.authentication_scheme=e.scheme and b.target_kind='BROKER'
                left join credential m on m.id=b.credential_id and m.owner_scope=b.owner_scope
                    and m.app_id is not distinct from b.app_id and m.tenant_id is null and m.material_kind=e.kind
                left join credential_version v on v.owner_scope=b.owner_scope and v.app_id is not distinct from b.app_id
                    and v.tenant_id is null and v.credential_id=b.credential_id and v.material_version=b.fixed_material_version
                    and v.material_kind=e.kind
                where e.required or l.binding_id is not null
                """, row -> {
                    if (!row.getBoolean("exact_link")) throw nativeIncomplete();
                    try {
                        var settings = json.readValue(row.getString("settings_payload"), BrokerConnectionSettings.class);
                        String consumerType = row.getString("consumer_type");
                        var slot = java.util.Arrays.stream(Slot.values()).filter(value -> value.consumerType().equals(consumerType))
                                .findFirst().orElseThrow(BrokerCredentialSlots::nativeIncomplete);
                        var expected = slot.policy(row.getLong("connection_id"), row.getLong("revision_id"), settings);
                        if (!expected.target().identity().equals(row.getString("target_identity"))
                                || !expected.securityConfigurationDigest().equals(row.getString("security_configuration_digest"))) {
                            throw nativeIncomplete();
                        }
                    } catch (JacksonException | IllegalArgumentException invalid) {
                        throw nativeIncomplete();
                    }
                });
    }

    private static IllegalStateException nativeIncomplete() {
        return new IllegalStateException("MESSAGING_ROCKET_RABBIT_ADOPTION_INCOMPLETE");
    }

    private static IllegalStateException incomplete() {
        return new IllegalStateException("MESSAGING_KAFKA_ADOPTION_INCOMPLETE");
    }
}
