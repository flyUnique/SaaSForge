# 能力平台枚举与责任 code 字典

版本：scaffold-v2
日期：2026-09-30
范围：已保留核心契约与业务中立收敛；非全部 Java enum 的复制目录

## 序列化与演进

Java 常量、数据库枚举文本和 API JSON 使用 UPPER_SNAKE_CASE。有限状态用 enum；WorkflowOwnerType 是开放责任 code 值对象，不能当成有限枚举或权限目录。历史契约收敛通过新增 migration，不能改写历史 migration 或把旧业务身份自动映射为更大授权。

IamTenantType 使用 ADMIN/PLATFORM/ORGANIZATION，IamUserType 使用 INTERNAL/EXTERNAL。组织 PLATFORM/DEPARTMENT 不携带行业身份。WorkflowOwnerType 只表达由所属 App 解释的责任 code，FileVisibility 的 EXTERNAL 仍需当前资源授权；FileActorType/VerificationSubjectType/RecipientType 的 EXTERNAL_SUBJECT 保留外部主体语义，不能将旧外部 ID 冒充 SYS_USER。

DataScopeType 保留 ALL/DEPARTMENT/SELF/ASSIGNED；默认求值器只支持前 3 种，ASSIGNED 必须显式注册资源规则，未知/未支持 scope 拒绝。旧行业 scope 授权撤销，保留来源的历史绑定不自动恢复授权。

## 核心契约

### AsyncJobStatus

`PENDING`, `RUNNING`, `WAITING_RETRY`, `WAITING_INPUT`, `WAITING_CALLBACK`, `SUCCEEDED`, `FAILED`, `CANCELLED`, `TIMEOUT`。源码：[契约定义](../../backend/saasforge-modules/async-task/src/main/java/io/saasforge/asynctask/core/AsyncJobStatus.java)。

### AsyncJobTriggerMode

`THREAD`, `MQ`, `SCHEDULED`, `MANUAL`。源码：[契约定义](../../backend/saasforge-modules/async-task/src/main/java/io/saasforge/asynctask/core/AsyncJobTriggerMode.java)。

### WorkflowInstanceStatus

`ACTIVE`, `COMPLETED`, `CANCELLED`。源码：[契约定义](../../backend/saasforge-modules/workflow/src/main/java/io/saasforge/workflow/core/WorkflowInstanceStatus.java)。

### WorkflowNodeRunStatus

`BLOCKED`, `READY`, `RUNNING`, `SKIPPED`, `SUCCEEDED`, `WAITING_SIGNAL`, `WAITING_TIMER`, `WAITING_APPROVAL`, `RETRY_SCHEDULED`, `HANDLED_FAILURE`, `FAILED`, `RECONCILIATION_REQUIRED`, `CANCELLED`。源码：[契约定义](../../backend/saasforge-modules/workflow/src/main/java/io/saasforge/workflow/core/runtime/WorkflowNodeRunStatus.java)。

### WorkflowOwnerType

责任 code 值对象，格式为 `[A-Z][A-Z0-9_]{0,29}`。保留 `CUSTOMER`、`PLATFORM`、`EXTERNAL` 常量，所属 App 可声明其他合法 code 并注入解释策略。不自动注册行业责任策略或授权。源码：[契约定义](../../backend/saasforge-modules/workflow/src/main/java/io/saasforge/workflow/core/WorkflowOwnerType.java)。

### FileAssetStatus

`PENDING_UPLOAD`, `UPLOADING`, `UPLOADED`, `AVAILABLE`, `BLOCKED`, `DELETED`。源码：[契约定义](../../backend/saasforge-modules/file/src/main/java/io/saasforge/file/domain/FileAssetStatus.java)。

### FileVisibility

`PUBLIC`, `INTERNAL`, `CUSTOMER`, `EXTERNAL`, `COMPLIANCE`。源码：[契约定义](../../backend/saasforge-modules/file/src/main/java/io/saasforge/file/domain/FileVisibility.java)。

### FileSensitivityLevel

`NORMAL`, `INTERNAL`, `RESTRICTED`。源码：[契约定义](../../backend/saasforge-modules/file/src/main/java/io/saasforge/file/domain/FileSensitivityLevel.java)。

### FileActorType

`SYS_USER`, `CUSTOMER`, `EXTERNAL_SUBJECT`, `SYSTEM`。源码：[契约定义](../../backend/saasforge-modules/file/src/main/java/io/saasforge/file/domain/FileActorType.java)。

### FileParseRequestStatus

`CREATED`, `PROCESSING`, `WAITING_CALLBACK`, `WAITING_CONFIRMATION`, `CANDIDATE_READY`, `PARTIALLY_READY`, `ACCEPTED`, `PARTIALLY_ACCEPTED`, `REJECTED`, `CANCELLED`, `FAILED`。源码：[契约定义](../../backend/saasforge-modules/file-parsing/src/main/java/io/saasforge/fileparsing/core/request/FileParseRequestStatus.java)。

### FileParseStageCode

`INPUT_VALIDATE`, `PREPROCESS`, `EXTRACT`, `NORMALIZE`, `BUSINESS_MATCH`, `BUSINESS_VALIDATE`, `BUILD_CANDIDATE`。源码：[契约定义](../../backend/saasforge-modules/file-parsing/src/main/java/io/saasforge/fileparsing/core/stage/FileParseStageCode.java)。

### FileParseExecutionTarget

`IN_PROCESS`, `MANAGED_FUNCTION`, `SANDBOX`。源码：[契约定义](../../backend/saasforge-modules/file-parsing/src/main/java/io/saasforge/fileparsing/core/stage/FileParseExecutionTarget.java)。

### FileParseStageReceiptStatus

`PREPARED`, `DISPATCH_PENDING`, `WAITING_CALLBACK`, `WAITING_CONFIRMATION`, `SUCCEEDED`, `FAILED`, `CANCELLED`。源码：[契约定义](../../backend/saasforge-modules/file-parsing/src/main/java/io/saasforge/fileparsing/core/stage/FileParseStageReceiptStatus.java)。

### FileParseStageOutcome

`SUCCEEDED`, `PARTIALLY_SUCCEEDED`, `WAITING_CONFIRMATION`, `SKIPPED`, `FAILED`, `CANCELLED`, `TIMEOUT`。源码：[契约定义](../../backend/saasforge-modules/file-parsing/src/main/java/io/saasforge/fileparsing/core/stage/FileParseStageOutcome.java)。

### FileParseReviewDecision

`ACCEPTED`, `REJECTED`。源码：[契约定义](../../backend/saasforge-modules/file-parsing/src/main/java/io/saasforge/fileparsing/core/review/FileParseReviewDecision.java)。

### FileParseBusinessAction

`READ`, `READ_SENSITIVE`, `REVIEW`, `OPERATE`。源码：[契约定义](../../backend/saasforge-modules/file-parsing/src/main/java/io/saasforge/fileparsing/core/business/FileParseBusinessAction.java)。

### EventDispatchMode

`SYNC_IN_TX`, `SYNC_AFTER_COMMIT`, `ASYNC_JOB`, `MQ_ASYNC`。源码：[契约定义](../../backend/saasforge-common/src/main/java/io/saasforge/event/model/EventDispatchMode.java)。

### EventFieldType

`STRING`, `LONG_ID`, `DECIMAL`, `BOOLEAN`, `DATE`, `DATETIME`, `ENUM`。源码：[契约定义](../../backend/saasforge-common/src/main/java/io/saasforge/event/catalog/EventFieldType.java)。

### ActionOutcome

`SUCCEEDED`。源码：[契约定义](../../backend/saasforge-common/src/main/java/io/saasforge/event/action/ActionOutcome.java)。

### PrincipalType

`SYS_USER`, `CUSTOMER`, `GRANT`, `ANONYMOUS`, `SYSTEM`。源码：[契约定义](../../backend/saasforge-common/src/main/java/io/saasforge/security/PrincipalType.java)。

### AuthenticationMethod

`BEARER`, `API_KEY`, `SYSTEM_EXECUTION`, `SHARE_LINK`, `ANONYMOUS`。源码：[契约定义](../../backend/saasforge-common/src/main/java/io/saasforge/security/AuthenticationMethod.java)。

### ExecutionScope

`APP`, `PLATFORM`。源码：[契约定义](../../backend/saasforge-common/src/main/java/io/saasforge/security/ExecutionScope.java)。

### DataScopeType

`ALL`, `DEPARTMENT`, `SELF`, `ASSIGNED`。源码：[契约定义](../../backend/saasforge-common/src/main/java/io/saasforge/security/DataScopeType.java)。

### IamTenantType

`ADMIN`, `PLATFORM`, `ORGANIZATION`。源码：[契约定义](../../backend/saasforge-modules/iam/src/main/java/io/saasforge/iam/core/tenant/IamTenantType.java)。

### IamUserType

`INTERNAL`, `EXTERNAL`。源码：[契约定义](../../backend/saasforge-modules/iam/src/main/java/io/saasforge/iam/core/user/IamUserType.java)。

### IamOrgType

`PLATFORM`, `DEPARTMENT`。源码：[契约定义](../../backend/saasforge-modules/iam/src/main/java/io/saasforge/iam/core/organization/IamOrgType.java)。

### IamApiKeyType

`SHORT_TERM`, `SCENARIO`, `NO_EXPIRY`。源码：[契约定义](../../backend/saasforge-modules/iam/src/main/java/io/saasforge/iam/core/apikey/IamApiKeyType.java)。

### IamApiKeyStatus

`ACTIVE`, `DISABLED`, `SUSPICIOUS`, `REVOKED`, `EXPIRED`。源码：[契约定义](../../backend/saasforge-modules/iam/src/main/java/io/saasforge/iam/core/apikey/IamApiKeyStatus.java)。

### RecipientType

`SYS_USER`, `CUSTOMER`, `EXTERNAL_SUBJECT`, `EMAIL_ADDRESS`, `PHONE_NUMBER`, `DINGTALK_GROUP`。源码：[契约定义](../../backend/saasforge-modules/notification/src/main/java/io/saasforge/notification/domain/RecipientType.java)。

### MessageChannel

`INBOX`, `EMAIL`, `SMS`, `DINGTALK`。源码：[契约定义](../../backend/saasforge-modules/notification/src/main/java/io/saasforge/notification/domain/MessageChannel.java)。

### MessageContentFormat

`PLAIN_TEXT`, `MARKDOWN`, `HTML`。源码：[契约定义](../../backend/saasforge-modules/notification/src/main/java/io/saasforge/notification/domain/MessageContentFormat.java)。

### MessageTriggerKind

`EVENT`, `ACTION`。源码：[契约定义](../../backend/saasforge-modules/notification/src/main/java/io/saasforge/notification/domain/MessageTriggerKind.java)。

### NotificationTriggerStatus

`NO_MATCH`, `CREATED`, `DUPLICATE`。源码：[契约定义](../../backend/saasforge-modules/notification/src/main/java/io/saasforge/notification/application/NotificationTriggerStatus.java)。

### VerificationSubjectType

`GRANT`, `CUSTOMER`, `SYS_USER`, `EXTERNAL_SUBJECT`, `SYSTEM`, `PRE_AUTH`。源码：[契约定义](../../backend/saasforge-modules/verification/src/main/java/io/saasforge/verification/domain/VerificationSubjectType.java)。

### PaymentStatus

`PENDING`, `SUCCEEDED`, `CLOSED`。源码：[契约定义](../../backend/saasforge-modules/payment/src/main/java/io/saasforge/payment/domain/PaymentStatus.java)。

### PaymentAttemptStatus

`INITIATING`, `AWAITING_PAYMENT`, `WAITING_MANUAL_CONFIRMATION`, `SUCCEEDED`, `FAILED`, `CLOSED`。源码：[契约定义](../../backend/saasforge-modules/payment/src/main/java/io/saasforge/payment/domain/PaymentAttemptStatus.java)。

### Exchange 元数据归属

使用统一 `MetadataScope`，Exchange 资源只允许 `APP`、`TENANT`；查询数据范围中的 `PLATFORM` 是独立执行语义。源码：[契约定义](../../backend/saasforge-common/src/main/java/io/saasforge/metadata/MetadataScope.java)。

### ExchangeConfigSource

`CODE`, `ONLINE`。源码：[契约定义](../../backend/saasforge-modules/data-exchange/src/main/java/io/saasforge/dataexchange/domain/common/ExchangeConfigSource.java)。

### ExchangeVersionStatus

`DRAFT`, `PENDING_REVIEW`, `PUBLISHED`, `SEALED`, `REJECTED`, `ARCHIVED`。源码：[契约定义](../../backend/saasforge-modules/data-exchange/src/main/java/io/saasforge/dataexchange/domain/common/ExchangeVersionStatus.java)。

### CredentialMode

`CONFIG_REF`, `ENCRYPTED_DB`。源码：[契约定义](../../backend/saasforge-modules/data-exchange/src/main/java/io/saasforge/dataexchange/domain/datasource/CredentialMode.java)。

### TenantIsolationMode

`DATABASE_POLICY`, `TENANT_DEDICATED`, `SQL_GUARD`。源码：[契约定义](../../backend/saasforge-modules/data-exchange/src/main/java/io/saasforge/dataexchange/domain/datasource/TenantIsolationMode.java)。

### QueryDataScope

`TENANT`, `PLATFORM`。源码：[契约定义](../../backend/saasforge-modules/data-exchange/src/main/java/io/saasforge/dataexchange/domain/query/QueryDataScope.java)。

### ExchangeDirection

`IMPORT`, `EXPORT`。源码：[契约定义](../../backend/saasforge-modules/data-exchange/src/main/java/io/saasforge/dataexchange/domain/template/ExchangeDirection.java)。

### ExchangeProcessingMode

`DIRECT_WRITE`, `TEMPLATE_FILL`, `STRICT_TEMPLATE`。源码：[契约定义](../../backend/saasforge-modules/data-exchange/src/main/java/io/saasforge/dataexchange/domain/template/ExchangeProcessingMode.java)。

### ImportCommitMode

`ATOMIC`, `PARTIAL`。源码：[契约定义](../../backend/saasforge-modules/data-exchange/src/main/java/io/saasforge/dataexchange/domain/template/ImportCommitMode.java)。

### ImportExecutionMode

`AUTO_EXECUTE`, `REQUIRE_CONFIRMATION`。源码：[契约定义](../../backend/saasforge-modules/data-exchange/src/main/java/io/saasforge/dataexchange/domain/template/ImportExecutionMode.java)。

## 维护与验证

API、前端常量和数据库约束随契约同步修改，补成功/拒绝、旧数据迁移、双 App/租户和授权不扩大的回归。行业业务状态由接入模块自行定义，本仓库不提供行业状态目录。

本目录记录本次合同收敛，实际编译、迁移和测试结果在交付报告中独立登记；文档存在不代表旧数据已清理。
