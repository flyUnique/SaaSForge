package io.saasforge.bi.adapter.persistence.mybatis.release;

import io.saasforge.bi.application.release.BiNativePublication;
import io.saasforge.bi.application.release.BiNativeWithdrawal;
import io.saasforge.bi.application.release.BiPublicationKind;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

public interface BiNativePublicationMapper {
    @Insert("""
            insert into bi_native_publication(app_id,installation_id,plan_revision,material_digest,kind,
                resource_id,version_id,candidate_version_id,content_digest,disposition,published_by,published_at)
            values(#{appId},#{installationId},#{planRevision},#{materialDigest},#{kind},#{resourceId},#{versionId},
                #{candidateVersionId},#{contentDigest},#{disposition},#{publishedBy},#{publishedAt})
            """)
    int insert(BiNativePublication publication);

    @Select("""
            select app_id,installation_id,plan_revision,material_digest,kind,resource_id,version_id,
                candidate_version_id,content_digest,disposition,published_by,published_at
            from bi_native_publication where app_id=#{appId} and kind=#{kind} and version_id=#{versionId}
            """)
    BiNativePublication find(@Param("appId") Long appId, @Param("kind") BiPublicationKind kind, @Param("versionId") Long versionId);

    @Insert("""
            insert into bi_native_publication_withdrawal(app_id,kind,version_id,withdrawn_by,withdrawn_at,reason)
            values(#{appId},#{kind},#{versionId},#{withdrawnBy},#{withdrawnAt},#{reason})
            """)
    int insertWithdrawal(BiNativeWithdrawal withdrawal);
}
