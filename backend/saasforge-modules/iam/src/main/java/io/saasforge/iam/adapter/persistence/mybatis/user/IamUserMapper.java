package io.saasforge.iam.adapter.persistence.mybatis.user;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

@Mapper
public interface IamUserMapper extends BaseMapper<IamUserEntity> {
    @Update("""
            update sys_user set user_type=#{user.userType},username=#{user.username},mobile=#{user.mobile},
                email=#{user.email},password_hash=#{user.passwordHash},display_name=#{user.displayName},
                status=#{user.status},mfa_enabled=#{user.mfaEnabled},last_login_at=#{user.lastLoginAt},
                updated_at=#{user.updatedAt},updated_by_type=#{user.updatedByType},
                updated_by_id=#{user.updatedById},updated_execution_reference=#{user.updatedExecutionReference},
                version_no=#{user.versionNo}
            where id=#{user.id} and version_no=#{expectedVersion}
            """)
    int updateUser(@Param("user") IamUserEntity user, @Param("expectedVersion") long expectedVersion);

    @Select("select count(*) from sys_user where id=#{userId} and version_no=#{expectedVersion}")
    int countCurrentVersion(@Param("userId") Long userId, @Param("expectedVersion") long expectedVersion);
}
