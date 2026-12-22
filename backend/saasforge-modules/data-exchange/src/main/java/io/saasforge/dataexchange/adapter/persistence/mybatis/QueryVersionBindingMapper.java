package io.saasforge.dataexchange.adapter.persistence.mybatis;

import io.saasforge.dataexchange.application.port.QueryVersionBinding;
import org.apache.ibatis.annotations.Arg;
import org.apache.ibatis.annotations.ConstructorArgs;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.time.Instant;

public interface QueryVersionBindingMapper {
    @Select("""
            select query_version_id, data_source_version_id, config_revision_id,
                   binding_digest, bound_by_id, bound_at
            from exchange_query_version_binding
            where app_id = #{appId} and query_version_id = #{queryVersionId}
            """)
    @ConstructorArgs({
            @Arg(column = "query_version_id", javaType = Long.class),
            @Arg(column = "data_source_version_id", javaType = Long.class),
            @Arg(column = "config_revision_id", javaType = Long.class),
            @Arg(column = "binding_digest", javaType = String.class),
            @Arg(column = "bound_by_id", javaType = Long.class),
            @Arg(column = "bound_at", javaType = Instant.class)
    })
    QueryVersionBinding find(@Param("appId") Long appId, @Param("queryVersionId") Long queryVersionId);

    @Insert("""
            insert into exchange_query_version_binding
                (id, app_id, query_id, query_version_id, data_source_version_id,
                 config_revision_id, binding_digest, bound_by_type, bound_by_id, bound_at)
            select #{id}, #{appId}, q.id, v.id, v.data_source_version_id,
                   r.id, #{binding.bindingDigest}, 'SYS_USER', #{binding.boundBy}, #{binding.boundAt}
            from exchange_query q
            join exchange_query_version v on v.query_id = q.id
            join exchange_data_source_config_revision r
              on r.app_id = q.app_id and r.id = #{binding.configRevisionId}
             and r.data_source_version_id = v.data_source_version_id
            join exchange_data_source s on s.app_id=q.app_id and s.id=r.data_source_id
            where q.app_id = #{appId} and v.id = #{binding.queryVersionId}
              and v.data_source_version_id = #{binding.dataSourceVersionId}
              and r.revoked_at is null and r.data_source_version_digest=v.data_source_version_digest
              and r.metadata_scope=s.metadata_scope and r.tenant_id is not distinct from s.tenant_id
              and (s.metadata_scope='APP' or q.metadata_scope='TENANT' and s.metadata_scope='TENANT' and q.tenant_id=s.tenant_id)
            """)
    int insert(@Param("id") Long id, @Param("appId") Long appId, @Param("binding") QueryVersionBinding binding);
}
