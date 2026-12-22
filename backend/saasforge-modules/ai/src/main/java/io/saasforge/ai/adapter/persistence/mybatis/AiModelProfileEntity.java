package io.saasforge.ai.adapter.persistence.mybatis;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import io.saasforge.ai.core.AiInputModality;
import io.saasforge.ai.core.AiManagedModelProfile;
import io.saasforge.ai.core.AiModelProfileRevision;
import io.saasforge.ai.core.AiModelProfileSettings;
import io.saasforge.metadata.MetadataScope;
import java.time.Instant;
import java.util.Arrays;
import java.util.stream.Collectors;

@TableName("ai_model_profile")
public class AiModelProfileEntity {
    @TableId(type = IdType.ASSIGN_ID)
    public Long id;
    public Long appId;
    public MetadataScope metadataScope;
    public String gatewayKey;
    public String code;
    public String modelName;
    public int maxInputTokens;
    public int maxOutputTokens;
    public String inputModalities;
    public int imageInputTokenReserve;
    public int audioInputTokenReserve;
    public boolean enabled;
    public Long versionNo;
    public Long createdBy;
    public Long updatedBy;
    public Instant createdAt;
    public Instant updatedAt;
    public Long revisionId;
    public String action;
    public Long actorId;
    public Instant occurredAt;

    public AiManagedModelProfile toDomain() {
        return new AiManagedModelProfile(id, appId, code, new AiModelProfileSettings(modelName, maxInputTokens,
                maxOutputTokens, Arrays.stream(inputModalities.split(",")).map(AiInputModality::valueOf).collect(Collectors.toSet()),
                imageInputTokenReserve, audioInputTokenReserve), enabled, versionNo, createdBy, updatedBy, createdAt, updatedAt,
                metadataScope, gatewayKey);
    }
    public AiModelProfileRevision toRevision() {
        return new AiModelProfileRevision(revisionId, toDomain(), AiModelProfileRevision.Action.valueOf(action), actorId, occurredAt);
    }
    public static AiModelProfileEntity from(AiManagedModelProfile p) {
        var e = new AiModelProfileEntity();
        e.id=p.id(); e.appId=p.appId(); e.code=p.code(); e.modelName=p.settings().modelName();
        e.metadataScope=p.metadataScope(); e.gatewayKey=p.gatewayKey();
        e.maxInputTokens=p.settings().maxInputTokens(); e.maxOutputTokens=p.settings().maxOutputTokens();
        e.inputModalities=p.settings().inputModalities().stream().map(Enum::name).sorted().collect(Collectors.joining(","));
        e.imageInputTokenReserve=p.settings().imageInputTokenReserve(); e.audioInputTokenReserve=p.settings().audioInputTokenReserve();
        e.enabled=p.enabled(); e.versionNo=p.versionNo(); e.createdBy=p.createdBy(); e.updatedBy=p.updatedBy();
        e.createdAt=p.createdAt(); e.updatedAt=p.updatedAt();
        return e;
    }
}
