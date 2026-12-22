package io.saasforge.ai.adapter.persistence.mybatis;

import io.saasforge.metadata.installation.NativeMetadataOwner;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

@Mapper
public interface AiPromptInstallationMapper {
    record HistoryRow(long count,int maximumOrdinal,Long activeId,long activeCount,String digest) { }
    @Select("""
            select count(*) as count,coalesce(max(template_version),0) as maximum_ordinal,
                min(id) filter (where status='ACTIVE') as active_id,count(*) filter (where status='ACTIVE') as active_count,
                encode(sha256(convert_to(coalesce(string_agg(
                    encode(sha256(convert_to(to_jsonb(p)::text,'UTF8')),'hex'),'' order by template_version,id),''),'UTF8')),'hex') as digest
            from ai_prompt_template p where app_id=#{owner.appId}
                and tenant_id is not distinct from cast(#{owner.tenantId} as bigint) and use_case_code=#{code}
            """)
    HistoryRow history(@Param("owner") NativeMetadataOwner owner,@Param("code") String code);

    @Select("select id::text from ai_prompt_template where app_id=#{appId} and tenant_id is null and use_case_code=#{code} and id=#{id} for update")
    String lockInheritedPrompt(@Param("appId") Long appId,@Param("code") String code,@Param("id") Long id);
    @Select("""
            select exists (select 1 from ai_prompt_installation_withdrawal
                where app_id=#{owner.appId} and tenant_id is not distinct from cast(#{owner.tenantId} as bigint)
                  and use_case_code=#{code} and use_case_id=#{id} and use_case_counter=#{counter})
            """)
    boolean withdrawn(@Param("owner") NativeMetadataOwner owner,@Param("code") String code,@Param("id") Long id,@Param("counter") long counter);
    @Insert("""
            insert into ai_prompt_installation_withdrawal(app_id,tenant_id,use_case_code,use_case_id,use_case_counter,restoration_action_id)
            values(#{owner.appId},#{owner.tenantId},#{code},#{id},#{counter},#{actionId})
            on conflict(app_id,tenant_id,use_case_code) do update set
                use_case_id=excluded.use_case_id,use_case_counter=excluded.use_case_counter,restoration_action_id=excluded.restoration_action_id
            """)
    int markWithdrawn(@Param("owner") NativeMetadataOwner owner,@Param("code") String code,@Param("id") Long id,
            @Param("counter") long counter,@Param("actionId") Long actionId);
}
