package io.saasforge.app.im.provider.command;

import io.saasforge.im.application.ImAccess;
import io.saasforge.im.core.ImScope;
import org.springframework.jdbc.core.JdbcTemplate;

import java.sql.Timestamp;
import java.time.Instant;

final class ImProviderRouteStore {
    private final JdbcTemplate jdbc;

    ImProviderRouteStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    long generation(ImScope scope, Long channelId, String routeKey) {
        return jdbc.queryForList("""
                select generation from im_provider_route
                where tenant_id=? and source_app_id=? and channel_id=? and route_key=?
                """, Long.class, scope.tenantId(), scope.sourceAppId(), channelId, routeKey).stream().findFirst().orElse(0L);
    }

    /** Call with the conversation and channel fenced and the authorizing inbox receipt already stored. */
    void advance(ImScope scope, Long channelId, String routeKey, long generation, Long messageId, Instant now) {
        ImAccess.changed(jdbc.update("""
                insert into im_provider_route (tenant_id,source_app_id,channel_id,route_key,generation,advanced_by_message_id,advanced_at)
                values (?,?,?,?,?,?,?)
                on conflict (tenant_id,source_app_id,channel_id,route_key) do update
                set generation=excluded.generation,advanced_by_message_id=excluded.advanced_by_message_id,advanced_at=excluded.advanced_at
                where im_provider_route.generation=?
                """, scope.tenantId(), scope.sourceAppId(), channelId, routeKey, Math.incrementExact(generation),
                messageId, Timestamp.from(now), generation));
    }

    boolean hasUserInput(ImScope scope, Long conversationId) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                select exists (select 1 from im_message where tenant_id=? and source_app_id=? and conversation_id=? and role='USER')
                """, Boolean.class, scope.tenantId(), scope.sourceAppId(), conversationId));
    }
}
