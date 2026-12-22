package io.saasforge.app.auth.dingtalk.persistence;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;
@Mapper
public interface ExternalLoginAttemptMapper extends BaseMapper<ExternalLoginAttemptEntity> {
    @Select("SELECT * FROM auth_external_login_attempt WHERE attempt_code=#{code} FOR UPDATE")
    ExternalLoginAttemptEntity lockAttempt(@Param("code") String code);
    @Select("SELECT * FROM auth_external_login_attempt WHERE source_app_id=#{app} AND client_code=#{client} AND exchange_digest=#{digest} FOR UPDATE")
    ExternalLoginAttemptEntity lockExchange(@Param("app") Long app, @Param("client") String client, @Param("digest") String digest);
    @Update("""
            UPDATE auth_external_login_attempt SET status=#{row.status},
                expires_at=#{row.expiresAt},
                external_identity_id=#{row.externalIdentityId},
                verified_user_id=#{row.verifiedUserId},
                verified_authentication_version=#{row.verifiedAuthenticationVersion},
                verified_at=#{row.verifiedAt},
                token_expires_at=#{row.tokenExpiresAt},
                exchange_digest=#{row.exchangeDigest},
                exchange_expires_at=#{row.exchangeExpiresAt},
                consumed_at=#{row.consumedAt},
                failure_code=#{row.failureCode},
                version_no=#{row.versionNo}
            WHERE id=#{row.id} AND source_app_id=#{row.sourceAppId} AND client_code=#{row.clientCode} AND version_no=#{expected}
            """)
    int updateVersion(@Param("row") ExternalLoginAttemptEntity row, @Param("expected") long expected);
}
