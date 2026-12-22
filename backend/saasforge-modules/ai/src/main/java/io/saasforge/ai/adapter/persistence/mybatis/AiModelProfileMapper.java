package io.saasforge.ai.adapter.persistence.mybatis;

import io.saasforge.ai.core.AiModelProfileRevision;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;
import java.util.List;

@Mapper
public interface AiModelProfileMapper {
    String PROFILE_FIELDS = """
            app_id, metadata_scope, gateway_key, code, model_name, max_input_tokens, max_output_tokens,
            array_to_string(input_modalities, ',') AS input_modalities, image_input_token_reserve,
            audio_input_token_reserve, enabled, version_no, created_by, updated_by, created_at, updated_at
            """;
    String SELECT_PROFILES = "SELECT id, " + PROFILE_FIELDS + " FROM ai_model_profile ";
    String APP_SCOPE = " WHERE metadata_scope = 'APP' AND app_id = #{appId}";
    String GLOBAL_GATEWAY_SCOPE = " WHERE metadata_scope = 'GLOBAL' AND app_id IS NULL AND gateway_key = #{key}";

    String INSERT_PROFILE = """
            INSERT INTO ai_model_profile (id, app_id, metadata_scope, gateway_key, code, model_name,
                max_input_tokens, max_output_tokens, input_modalities, image_input_token_reserve, audio_input_token_reserve,
                enabled, version_no, created_by, updated_by, created_at, updated_at)
            VALUES (#{p.id}, #{p.appId,jdbcType=BIGINT}, #{p.metadataScope}, #{p.gatewayKey,jdbcType=VARCHAR}, #{p.code},
                #{p.modelName}, #{p.maxInputTokens}, #{p.maxOutputTokens}, string_to_array(#{p.inputModalities}, ','),
                #{p.imageInputTokenReserve}, #{p.audioInputTokenReserve}, #{p.enabled}, #{p.versionNo},
                #{p.createdBy}, #{p.updatedBy}, #{p.createdAt}, #{p.updatedAt})
            """;

    @Select(SELECT_PROFILES + GLOBAL_GATEWAY_SCOPE + " AND code = #{code}")
    AiModelProfileEntity findGlobalGatewayModel(@Param("key") String gatewayKey, @Param("code") String code);

    @Select(SELECT_PROFILES + GLOBAL_GATEWAY_SCOPE + " ORDER BY code")
    List<AiModelProfileEntity> listGlobalGatewayModels(@Param("key") String gatewayKey);

    @Select(SELECT_PROFILES + GLOBAL_GATEWAY_SCOPE + " ORDER BY code LIMIT #{limit} OFFSET #{offset}")
    List<AiModelProfileEntity> pageGlobalGatewayModels(@Param("key") String gatewayKey, @Param("offset") long offset,
            @Param("limit") int limit);

    @Select("SELECT count(*) FROM ai_model_profile" + GLOBAL_GATEWAY_SCOPE)
    long countGlobalGatewayModels(@Param("key") String gatewayKey);

    @Select("SELECT EXISTS (SELECT 1 FROM ai_model_profile" + GLOBAL_GATEWAY_SCOPE + " AND model_name = #{modelName})")
    boolean globalGatewayModelExists(@Param("key") String gatewayKey, @Param("modelName") String modelName);

    @Insert(INSERT_PROFILE + " ON CONFLICT DO NOTHING")
    int insertGlobalGatewayModelIfAbsent(@Param("p") AiModelProfileEntity profile);

    @Select(SELECT_PROFILES + APP_SCOPE + " AND code = #{code}")
    @org.apache.ibatis.annotations.Options(useCache = false, flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    AiModelProfileEntity find(@Param("appId") Long appId, @Param("code") String code);
    @Select(SELECT_PROFILES + APP_SCOPE + " ORDER BY code")
    List<AiModelProfileEntity> list(@Param("appId") Long appId);
    @Select(SELECT_PROFILES + APP_SCOPE + """
             AND (position(lower(#{search}) in lower(code)) > 0 OR position(lower(#{search}) in lower(model_name)) > 0)
             ORDER BY code LIMIT #{limit} OFFSET #{offset}
            """)
    List<AiModelProfileEntity> search(@Param("appId") Long appId, @Param("search") String search, @Param("offset") long offset, @Param("limit") int limit);
    @Select("SELECT count(*) FROM ai_model_profile" + APP_SCOPE
            + " AND (position(lower(#{search}) in lower(code)) > 0 OR position(lower(#{search}) in lower(model_name)) > 0)")
    long count(@Param("appId") Long appId, @Param("search") String search);
    @Insert(INSERT_PROFILE)
    int insert(@Param("p") AiModelProfileEntity profile);
    @Update("""
            UPDATE ai_model_profile SET model_name=#{p.modelName}, max_input_tokens=#{p.maxInputTokens},
                max_output_tokens=#{p.maxOutputTokens}, input_modalities=string_to_array(#{p.inputModalities},','),
                image_input_token_reserve=#{p.imageInputTokenReserve}, audio_input_token_reserve=#{p.audioInputTokenReserve},
                enabled=#{p.enabled}, version_no=#{p.versionNo}, updated_by=#{p.updatedBy}, updated_at=#{p.updatedAt}
            WHERE metadata_scope = 'APP' AND app_id=#{p.appId} AND code=#{p.code} AND id=#{p.id} AND version_no=#{expected}
            """)
    int update(@Param("expected") long expectedVersionNo, @Param("p") AiModelProfileEntity profile);
    @Insert("""
            INSERT INTO ai_model_profile_revision (model_id, app_id, metadata_scope, gateway_key, code, model_name,
                max_input_tokens, max_output_tokens, input_modalities, image_input_token_reserve, audio_input_token_reserve,
                enabled, version_no, created_by, updated_by, created_at, updated_at, id, action, actor_id, occurred_at)
            VALUES (#{p.id}, #{p.appId,jdbcType=BIGINT}, #{p.metadataScope}, #{p.gatewayKey,jdbcType=VARCHAR}, #{p.code},
                #{p.modelName}, #{p.maxInputTokens}, #{p.maxOutputTokens}, string_to_array(#{p.inputModalities}, ','),
                #{p.imageInputTokenReserve}, #{p.audioInputTokenReserve}, #{p.enabled}, #{p.versionNo},
                #{p.createdBy}, #{p.updatedBy}, #{p.createdAt}, #{p.updatedAt},
                #{revision.id}, #{revision.action}, #{revision.actorId}, #{revision.occurredAt})
            """)
    int appendRevision(@Param("p") AiModelProfileEntity profile, @Param("revision") AiModelProfileRevision revision);
    @Select("SELECT model_id AS id, " + PROFILE_FIELDS + ", id AS revision_id, action, actor_id, occurred_at"
            + " FROM ai_model_profile_revision" + APP_SCOPE + " AND code = #{code} ORDER BY version_no DESC LIMIT #{limit} OFFSET #{offset}")
    List<AiModelProfileEntity> revisions(@Param("appId") Long appId, @Param("code") String code, @Param("offset") long offset, @Param("limit") int limit);
    @Select("SELECT count(*) FROM ai_model_profile_revision" + APP_SCOPE + " AND code = #{code}")
    long revisionCount(@Param("appId") Long appId, @Param("code") String code);
}
