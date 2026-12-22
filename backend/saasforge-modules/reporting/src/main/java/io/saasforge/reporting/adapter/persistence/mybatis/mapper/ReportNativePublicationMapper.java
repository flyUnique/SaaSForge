package io.saasforge.reporting.adapter.persistence.mybatis.mapper;

import io.saasforge.reporting.application.release.ReportNativePublication;
import io.saasforge.reporting.application.release.ReportNativeWithdrawal;
import io.saasforge.reporting.application.compilation.ReportDependencySelections;
import io.saasforge.reporting.domain.plan.ReportDependencyType;
import java.util.List;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

public interface ReportNativePublicationMapper {
    @Insert("""
            insert into report_native_publication(app_id,installation_id,plan_revision,material_digest,
                definition_id,version_id,candidate_version_id,content_digest,compiled_plan_digest,disposition,published_by,published_at)
            values(#{appId},#{installationId},#{planRevision},#{materialDigest},#{definitionId},#{versionId},
                #{candidateVersionId},#{contentDigest},#{compiledPlanDigest},#{disposition},#{publishedBy},#{publishedAt})
            """)
    int insert(ReportNativePublication publication);

    @Select("""
            select app_id,installation_id,plan_revision,material_digest,definition_id,version_id,candidate_version_id,
                content_digest,compiled_plan_digest,disposition,published_by,published_at
            from report_native_publication where app_id=#{appId} and version_id=#{versionId}
            """)
    ReportNativePublication find(@Param("appId") Long appId, @Param("versionId") Long versionId);

    @Insert("""
            insert into report_native_dependency_selection(app_id,report_version_id,dependency_type,dependency_version_id,selection)
            values(#{appId},#{versionId},#{type},#{dependencyVersionId},#{selection})
            """)
    int insertSelection(@Param("appId") Long appId, @Param("versionId") Long versionId,
            @Param("type") ReportDependencyType type, @Param("dependencyVersionId") Long dependencyVersionId,
            @Param("selection") ReportDependencySelections.Selection selection);

    @Select("""
            select dependency_type,dependency_version_id,selection from report_native_dependency_selection
            where app_id=#{appId} and report_version_id=#{versionId}
            order by dependency_type,dependency_version_id
            """)
    List<ReportNativeSelectionRow> findSelections(@Param("appId") Long appId, @Param("versionId") Long versionId);

    @Insert("""
            insert into report_native_publication_withdrawal(app_id,version_id,withdrawn_by,withdrawn_at,reason)
            values(#{appId},#{versionId},#{withdrawnBy},#{withdrawnAt},#{reason})
            """)
    int insertWithdrawal(ReportNativeWithdrawal withdrawal);
}
