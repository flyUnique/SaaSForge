package io.saasforge.fileparsing.adapter.persistence.mybatis.preprocess;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.baomidou.mybatisplus.annotation.TableField;
import io.saasforge.common.persistence.mybatis.JsonbStringTypeHandler;
import java.time.Instant;

@TableName(value = "file_parse_preprocess_unit", autoResultMap = true)
public class FileParsePreprocessUnitEntity {
    @TableId(type = IdType.ASSIGN_ID) public Long id;
    public Long tenantId;
    public Long sourceAppId;
    public Long requestId;
    public Long sourceArtifactId;
    public Long stageReceiptId;
    public Integer pageIndex;
    public String operationKind;
    public String unitCode;
    public String recipeCode;
    public String recipeVersion;
    public String recipeDigest;
    public String rendererCode;
    public String rendererVersion;
    public String rendererDigest;
    public String batchCode;
    public String batchDigest;
    public String planDigest;
    @TableField(typeHandler = JsonbStringTypeHandler.class) public String planSnapshot;
    public String inputDigest;
    public String state;
    public Long generation;
    public Integer attempt;
    public String leaseToken;
    public Instant leaseUntil;
    public String resultDigest;
    @TableField(typeHandler = JsonbStringTypeHandler.class) public String resultPayload;
    public Long outputArtifactId;
    public String safeErrorCode;
    public String failureKind;
    public Boolean retryable;
    public Instant nextRunAt;
    public String requestedByType;
    public Long requestedById;
    public String executionRef;
    public Instant createdAt;
    public Instant completedAt;
}
