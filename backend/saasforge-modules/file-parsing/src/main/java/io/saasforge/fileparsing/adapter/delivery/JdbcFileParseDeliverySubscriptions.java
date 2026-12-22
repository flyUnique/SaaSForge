package io.saasforge.fileparsing.adapter.delivery;

import io.saasforge.fileparsing.application.delivery.FileParseDeliverySubscriptionRepository;
import io.saasforge.fileparsing.core.delivery.FileParseCompletionFact;
import io.saasforge.fileparsing.core.delivery.FileParseDeliverySubscription;
import io.saasforge.metadata.installation.MetadataMaintenanceActor;
import org.springframework.jdbc.core.JdbcTemplate;

import java.net.URI;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.stream.Collectors;

public final class JdbcFileParseDeliverySubscriptions implements FileParseDeliverySubscriptionRepository {
    private final JdbcTemplate jdbc;

    public JdbcFileParseDeliverySubscriptions(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public List<FileParseDeliverySubscription> subscriptions(Long appId, Long tenantId) {
        return jdbc.query("""
                select * from file_parse_delivery_subscription where app_id=? and tenant_id=? order by id
                """, this::read, appId, tenantId);
    }

    @Override
    public Page page(Long appId, Long tenantId, long offset, int limit) {
        long total = jdbc.queryForObject("""
                select count(*) from file_parse_delivery_subscription where app_id=? and tenant_id=?
                """, Long.class, appId, tenantId);
        var rows = jdbc.query("""
                select * from file_parse_delivery_subscription where app_id=? and tenant_id=?
                order by id limit ? offset ?
                """, this::read, appId, tenantId, limit, offset);
        return new Page(rows, total);
    }

    @Override
    public Optional<FileParseDeliverySubscription> find(Long appId, Long tenantId, Long id) {
        return jdbc.query("""
                select * from file_parse_delivery_subscription where app_id=? and tenant_id=? and id=?
                """, this::read, appId, tenantId, id).stream().findFirst();
    }

    public Optional<FileParseDeliverySubscription> lock(Long appId, Long tenantId, Long id) {
        return jdbc.query("""
                select * from file_parse_delivery_subscription where app_id=? and tenant_id=? and id=? for update
                """, this::read, appId, tenantId, id).stream().findFirst();
    }

    public Optional<FileParseDeliverySubscription> findByCode(Long appId, Long tenantId, String code) {
        return jdbc.query("""
                select * from file_parse_delivery_subscription where app_id=? and tenant_id=? and subscription_code=?
                """, this::read, appId, tenantId, code).stream().findFirst();
    }

    public boolean insert(FileParseDeliverySubscription row, MetadataMaintenanceActor actor, Instant at) {
        OffsetDateTime time = at.atOffset(ZoneOffset.UTC);
        return jdbc.update("""
                insert into file_parse_delivery_subscription(id,app_id,tenant_id,subscription_code,endpoint,event_kinds,
                    active,allow_loopback_http,binding_id,imported_loopback_endpoint_digest,version_no,created_by_type,created_by_id,created_execution_reference,
                    created_at,updated_by_type,updated_by_id,updated_execution_reference,updated_at)
                values(?,?,?,?,?,string_to_array(?,','),?,?,?,?,?,?,?,?,?,?,?,?,?)
                on conflict (app_id,tenant_id,subscription_code) do nothing
                """, row.id(), row.appId(), row.tenantId(), row.code(), row.definition().endpoint().toASCIIString(),
                kinds(row.definition()), row.definition().active(), row.definition().allowLoopbackHttp(), row.bindingId(),
                row.importedLoopbackEndpointDigest(), row.versionNo(), actor.type().name(), actor.id(), actor.executionReference(), time, actor.type().name(),
                actor.id(), actor.executionReference(), time) == 1;
    }

    public boolean replace(FileParseDeliverySubscription row, long expectedVersion, MetadataMaintenanceActor actor, Instant at) {
        if (row.versionNo() != Math.addExact(expectedVersion, 1)) throw new IllegalArgumentException("DELIVERY_CAS_INVALID");
        return jdbc.update("""
                update file_parse_delivery_subscription
                set endpoint=?,event_kinds=string_to_array(?,','),active=?,allow_loopback_http=?,binding_id=?,imported_loopback_endpoint_digest=?,
                    version_no=?,updated_by_type=?,updated_by_id=?,updated_execution_reference=?,updated_at=?
                where app_id=? and tenant_id=? and id=? and subscription_code=? and version_no=?
                """, row.definition().endpoint().toASCIIString(), kinds(row.definition()), row.definition().active(),
                row.definition().allowLoopbackHttp(), row.bindingId(), row.importedLoopbackEndpointDigest(), row.versionNo(), actor.type().name(), actor.id(),
                actor.executionReference(), at.atOffset(ZoneOffset.UTC), row.appId(), row.tenantId(), row.id(), row.code(),
                expectedVersion) == 1;
    }

    public boolean changeBinding(FileParseDeliverySubscription row, Long expected, Long next) {
        return jdbc.update("""
                update file_parse_delivery_subscription set binding_id=?
                where app_id=? and tenant_id=? and id=? and version_no=? and binding_id is not distinct from cast(? as bigint)
                """, next, row.appId(), row.tenantId(), row.id(), row.versionNo(), expected) == 1;
    }

    private FileParseDeliverySubscription read(ResultSet rs, int index) throws SQLException {
        var eventKinds = Arrays.stream((String[]) rs.getArray("event_kinds").getArray())
                .map(FileParseCompletionFact.Kind::valueOf).collect(Collectors.toUnmodifiableSet());
        var definition = new FileParseDeliverySubscription.Definition(URI.create(rs.getString("endpoint")),
                eventKinds, rs.getBoolean("active"), rs.getBoolean("allow_loopback_http"));
        return new FileParseDeliverySubscription(rs.getLong("id"), rs.getLong("app_id"), rs.getLong("tenant_id"),
                rs.getString("subscription_code"), definition, rs.getLong("version_no"), rs.getObject("binding_id", Long.class),
                rs.getString("imported_loopback_endpoint_digest"));
    }

    private static String kinds(FileParseDeliverySubscription.Definition definition) {
        return definition.kinds().stream().sorted().map(Enum::name).collect(Collectors.joining(","));
    }
}
