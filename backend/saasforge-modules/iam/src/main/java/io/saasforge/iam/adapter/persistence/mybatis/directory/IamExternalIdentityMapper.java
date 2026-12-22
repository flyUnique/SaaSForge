package io.saasforge.iam.adapter.persistence.mybatis.directory;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Update;

@Mapper
public interface IamExternalIdentityMapper extends BaseMapper<IamExternalIdentityEntity> {
    @org.apache.ibatis.annotations.Select("SELECT * FROM sys_user_external_identity WHERE tenant_id=#{tenantId} AND id=#{id} FOR UPDATE")
    IamExternalIdentityEntity lockByTenantAndId(@Param("tenantId") Long tenantId, @Param("id") Long id);

    @Update("""
            update sys_user_external_identity set user_id=#{row.userId},ding_user_id=#{row.dingUserId},
                union_id=#{row.unionId},reported_update_time=#{row.reportedUpdateTime},status=#{row.status},
                binding_status=#{row.bindingStatus},maintenance_mode=#{row.maintenanceMode},
                last_sync_run_id=#{row.lastSyncRunId},bound_by_type=#{row.boundByType},bound_by_id=#{row.boundById},
                bound_execution_reference=#{row.boundExecutionReference},bound_at=#{row.boundAt},
                unbound_by=#{row.unboundBy},unbound_at=#{row.unboundAt},
                updated_by_type=#{row.updatedByType},updated_by_id=#{row.updatedById},
                updated_execution_reference=#{row.updatedExecutionReference},updated_at=#{row.updatedAt},
                version_no=#{row.versionNo}, authentication_version=#{row.authenticationVersion}
            where id=#{row.id} and tenant_id=#{row.tenantId} and source_code=#{row.sourceCode} and enterprise_namespace=#{row.enterpriseNamespace}
                and external_user_uuid=#{row.externalUserUuid} and version_no=#{expectedVersion}
            """)
    int updateIdentity(@Param("row") IamExternalIdentityEntity row, @Param("expectedVersion") long expectedVersion);
}
