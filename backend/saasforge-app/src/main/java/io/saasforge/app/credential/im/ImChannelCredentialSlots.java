package io.saasforge.app.credential.im;

import io.saasforge.im.core.ImChannel;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.Optional;

import static io.saasforge.app.im.channel.ImSignedProtocol.MAX_CLOCK_SKEW_SECONDS;

public record ImChannelCredentialSlots(JdbcTemplate jdbc) {
    record View(Long ingressBindingId, Long outboundBindingId) { }

    View view(ImChannel channel) {
        return jdbc.query("""
                select max(a.binding_id) filter (where a.purpose='IM_INGRESS'),
                    max(a.binding_id) filter (where a.purpose='IM_OUTBOUND')
                from im_channel c left join im_channel_credential_binding a on a.channel_id=c.id
                    and a.source_app_id=c.source_app_id and a.tenant_id=c.tenant_id
                where c.tenant_id=? and c.source_app_id=? and c.id=? and c.version=? group by c.id
                """, (row, index) -> new View(row.getObject(1, Long.class), row.getObject(2, Long.class)),
                channel.tenantId(), channel.sourceAppId(), channel.id(), channel.version())
                .stream().findFirst().orElseThrow(ImChannelCredentialAuthority::denied);
    }

    public Optional<Instant> legacySelfBindingCutoff(ImChannel channel) {
        return jdbc.query("""
                select date_trunc('second', b.cutover_at)
                from credential_adoption_batch b join credential_import_entry e on e.adoption_attempt_id=b.id
                where b.batch_code='IM_HTTP' and b.state='CUTOVER' and b.superseded_by_attempt_id is null
                    and e.adoption_batch_code=b.batch_code and e.source_owner_scope='TENANT' and e.app_id=?
                    and e.tenant_id=? and e.source_kind='IM_INGRESS' and e.source_id=?
                """, (row, index) -> row.getObject(1, OffsetDateTime.class).toInstant().plusSeconds(MAX_CLOCK_SKEW_SECONDS),
                channel.sourceAppId(), channel.tenantId(), channel.id()).stream().findFirst();
    }

    public Optional<Long> find(ImChannel channel, String purpose) {
        return jdbc.query("""
                select binding_id from im_channel_credential_binding
                where tenant_id=? and source_app_id=? and channel_id=? and purpose=?
                """, (row, index) -> row.getLong(1), channel.tenantId(), channel.sourceAppId(), channel.id(), purpose)
                .stream().findFirst();
    }

    public void insert(ImChannel channel, String purpose, Long bindingId) {
        jdbc.update("""
                insert into im_channel_credential_binding (tenant_id, source_app_id, channel_id, purpose, binding_id)
                values (?,?,?,?,?)
                """, channel.tenantId(), channel.sourceAppId(), channel.id(), purpose, bindingId);
    }

    public boolean delete(ImChannel channel, String purpose, Long bindingId) {
        return jdbc.update("""
                delete from im_channel_credential_binding
                where tenant_id=? and source_app_id=? and channel_id=? and purpose=? and binding_id=?
                """, channel.tenantId(), channel.sourceAppId(), channel.id(), purpose, bindingId) == 1;
    }
}
