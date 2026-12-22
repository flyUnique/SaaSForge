package io.saasforge.messaging.adapter.persistence.mybatis.config;

import io.saasforge.messaging.port.config.MessagingBindingUseCatalog.Target;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import java.util.List;

@Mapper
public interface MessagingBindingUseMapper {
    String USABLE = """
            from messaging_binding b
            join messaging_binding_revision r on r.id=b.active_revision_id and r.binding_id=b.id
                and r.scope=b.scope and r.app_id=b.app_id
            join messaging_connection c on c.id=r.connection_id and c.scope=r.connection_scope
                and c.app_id=r.connection_app_id
            join messaging_connection_revision cr on cr.id=r.connection_revision_id and cr.connection_id=c.id
                and cr.scope=c.scope and cr.app_id=c.app_id
            where b.scope='APP' and b.app_id=#{appId} and b.channel_code=#{channel}
                and b.status='ACTIVE' and c.status='ACTIVE' and r.publish_mode='RELIABLE_OUTBOX'
                and r.connection_scope='APP' and r.connection_app_id=b.app_id and c.broker_type=r.broker_type
                and (c.active_revision_id=cr.id or exists(select 1 from messaging_configuration_action a
                    where a.scope=c.scope and a.app_id=c.app_id and a.resource_kind='CONNECTION'
                        and a.resource_id=c.id and a.action='ACTIVATE' and a.after_revision_id=cr.id))
            """;
    String SEARCH = "<if test='keyword != null and keyword != &quot;&quot;'> and (b.code ilike concat('%',#{keyword},'%') or b.name ilike concat('%',#{keyword},'%'))</if>";
    String COLUMNS = "select b.code,b.name,r.broker_type,case when r.broker_type='RABBITMQ' then concat(r.destination_payload->>'exchange',' / ',r.destination_payload->>'routingKey') else r.destination_payload->>'topic' end as destination_label ";
    @Select("<script>" + COLUMNS + USABLE + SEARCH + " order by b.code limit #{limit} offset #{offset}</script>")
    List<Target> page(@Param("appId") Long appId, @Param("channel") String channel, @Param("keyword") String keyword, @Param("offset") long offset, @Param("limit") int limit);
    @Select("<script>select count(*) " + USABLE + SEARCH + "</script>")
    long count(@Param("appId") Long appId, @Param("channel") String channel, @Param("keyword") String keyword);
    @Select(COLUMNS + USABLE + " and b.code=#{code}")
    Target find(@Param("appId") Long appId, @Param("channel") String channel, @Param("code") String code);
    @Select(COLUMNS + USABLE + " and b.default_target=true")
    Target defaultTarget(@Param("appId") Long appId, @Param("channel") String channel);
}
