package io.saasforge.fileparsing.adapter.persistence.mybatis;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import io.saasforge.fileparsing.port.FileParseCandidateItemRepository.StateCounts;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Options;
import org.apache.ibatis.annotations.ResultType;
import org.apache.ibatis.session.ResultHandler;

import java.time.Instant;
import java.util.List;

@Mapper
public interface FileParseCandidateItemMapper extends BaseMapper<FileParseCandidateItemEntity> {

    @Select("""
            <script>
            SELECT * FROM file_parse_candidate_item
            WHERE tenant_id = #{tenantId} AND source_app_id = #{sourceAppId}
              AND request_id IN
              <foreach collection="requestIds" item="id" open="(" separator="," close=")">#{id}</foreach>
            ORDER BY request_id, candidate_item_id
            </script>
            """)
    @Options(fetchSize = 128, useCache = false)
    @ResultType(FileParseCandidateItemEntity.class)
    void scanByRequestIds(@Param("tenantId") Long tenantId, @Param("sourceAppId") Long sourceAppId,
            @Param("requestIds") List<Long> requestIds, ResultHandler<FileParseCandidateItemEntity> handler);

    @Select("""
            SELECT count(*) AS total_count,
                   count(*) FILTER (WHERE state IN ('DRAFT', 'READY', 'FAILED')) AS pending_count,
                   count(*) FILTER (WHERE state = 'ACCEPTED') AS accepted_count,
                   count(*) FILTER (WHERE state = 'REJECTED') AS rejected_count,
                   count(*) FILTER (WHERE state = 'DELETED') AS deleted_count
            FROM file_parse_candidate_item
            WHERE tenant_id = #{tenantId}
              AND source_app_id = #{sourceAppId}
              AND request_id = #{requestId}
            """)
    StateCounts countStatesByRequestId(
            @Param("tenantId") Long tenantId,
            @Param("sourceAppId") Long sourceAppId,
            @Param("requestId") Long requestId
    );

    @Select("""
            <script>
            SELECT request.id AS request_id,
                   candidate.candidate_item_id,
                   request.profile_code,
                   request.biz_type,
                   request.biz_id,
                   request.input_file_code,
                   request.status AS request_status,
                   COALESCE(parse_result.safe_summary, '{}'::jsonb)::text AS request_safe_summary,
                   candidate.state AS candidate_state,
                   candidate.candidate_digest,
                   candidate.quality_score,
                   candidate.issue_count,
                   candidate.blocking_issue_count,
                   candidate.safe_summary::text AS candidate_safe_summary,
                   candidate.version_no,
                   candidate.created_at,
                   candidate.updated_at
            FROM file_parse_candidate_item candidate
            JOIN file_parse_request request
              ON request.tenant_id = candidate.tenant_id
             AND request.source_app_id = candidate.source_app_id
             AND request.id = candidate.request_id
            LEFT JOIN file_parse_result parse_result
              ON parse_result.tenant_id = request.tenant_id
             AND parse_result.source_app_id = request.source_app_id
             AND parse_result.request_id = request.id
            WHERE candidate.tenant_id = #{tenantId}
              AND candidate.source_app_id = #{sourceAppId}
              AND request.profile_code = #{profileCode}
              AND request.biz_type = #{bizType}
              AND request.biz_id = #{bizId}
              AND candidate.state = 'READY'
              AND candidate.redacted_at IS NULL
            <foreach collection="summaryPredicate.textRanges" item="range">
              <if test="range.lowerInclusive != null">
                AND (
                  <if test="range.includeMissing">
                    COALESCE(
                      <foreach collection="range.paths" item="path" separator=",">
                        jsonb_extract_path_text(candidate.safe_summary, VARIADIC string_to_array(#{path}, '.'))
                      </foreach>
                    ) IS NULL OR
                  </if>
                  COALESCE(
                    <foreach collection="range.paths" item="path" separator=",">
                      jsonb_extract_path_text(candidate.safe_summary, VARIADIC string_to_array(#{path}, '.'))
                    </foreach>
                  ) &gt;= #{range.lowerInclusive}
                )
              </if>
              <if test="range.upperInclusive != null">
                AND (
                  <if test="range.includeMissing">
                    COALESCE(
                      <foreach collection="range.paths" item="path" separator=",">
                        jsonb_extract_path_text(candidate.safe_summary, VARIADIC string_to_array(#{path}, '.'))
                      </foreach>
                    ) IS NULL OR
                  </if>
                  COALESCE(
                    <foreach collection="range.paths" item="path" separator=",">
                      jsonb_extract_path_text(candidate.safe_summary, VARIADIC string_to_array(#{path}, '.'))
                    </foreach>
                  ) &lt;= #{range.upperInclusive}
                )
              </if>
            </foreach>
            <foreach collection="summaryPredicate.textEqualities" item="equality">
              AND
              <choose>
                <when test="equality.ignoreCase">
                  UPPER(jsonb_extract_path_text(
                    candidate.safe_summary,
                    VARIADIC string_to_array(#{equality.path}, '.')
                  )) = UPPER(#{equality.expected})
                </when>
                <otherwise>
                  jsonb_extract_path_text(
                    candidate.safe_summary,
                    VARIADIC string_to_array(#{equality.path}, '.')
                  ) = #{equality.expected}
                </otherwise>
              </choose>
            </foreach>
            <if test="afterCreatedAt != null">
              AND (candidate.created_at &lt; #{afterCreatedAt}
                   OR (candidate.created_at = #{afterCreatedAt}
                       AND candidate.candidate_item_id &lt; #{afterCandidateItemId}))
            </if>
            ORDER BY candidate.created_at DESC, candidate.candidate_item_id DESC
            LIMIT #{limit}
            </script>
            """)
    List<FileParseCandidateCursorRow> selectReadyAfter(
            @Param("tenantId") Long tenantId,
            @Param("sourceAppId") Long sourceAppId,
            @Param("profileCode") String profileCode,
            @Param("bizType") String bizType,
            @Param("bizId") String bizId,
            @Param("summaryPredicate") io.saasforge.fileparsing.port.FileParseCandidateSummaryPredicate summaryPredicate,
            @Param("afterCreatedAt") Instant afterCreatedAt,
            @Param("afterCandidateItemId") Long afterCandidateItemId,
            @Param("limit") int limit
    );

}
