# 后置质量评估与持久修复契约

日期：2026-10-26。配合[完整流程](implementation-contract.md)、[自动区域检测](region-detection.md)及[组合版面与抽取策略](advanced-extraction.md)阅读。本文描述当前执行契约，不代表外部 OCR/AI 的在线验收或实际文档准确率。

## 业务扩展与执行顺序

`business-handler.match@2` 在实际配置的 CLEAN/MAP/AGGREGATE 之后运行：先解析可信业务上下文和冻结组绑定、校验当前业务权限，调用 `FileParseBusinessHandler.assessQuality(context, reference, view)`；必要时执行有界修复并重新评估；质量通过后才调用正式 `match`。后续 BUSINESS_VALIDATE、输出 Schema、候选构建、人工审核和采纳各自的校验继续执行。

`FileParseQualityView` 是不可变只读视图，包含当前组候选、该组稳定根单元 code、真实源制品 ID、当前选中结果摘要，以及从实际结果重算的待修复映射发现。业务实现可以复用自己的只读查询与校验，但不得在评估中采纳候选、修改业务事实或发送业务通知。银行名单、金额裁决、账号修正和其他领域判断由独立业务模块持有。

| 决定 | 约束与后续处理 |
| --- | --- |
| `ACCEPT` | repairs 必须为空；仍须检查普通阻断和待修复映射，不能用 ACCEPT 清除这些事实 |
| `REPAIR_REQUIRED` | repairs 指定 1–512 个当前组内不重复的根单元及安全 reasonCode；只修复这些单元 |
| `REJECT` | repairs 必须为空；保留本次判断，直接阻断，不换方案掩盖拒绝 |

repair 的 unitCode 最多 128 字符，使用字母、数字、点、下划线和连字符；reasonCode 是最多 128 字符、以大写字母开头的机器码。评估结果不能指定处理器、版本、地址、Header、凭据、App/租户或操作主体。跨组根、重复根和无来源根一律拒绝。

普通 match/validate 的 BLOCKING 问题、权限/作用域错误、无效配置、摘要损坏及远程异常都不是自动修复信号。已持久化普通 BLOCKING 问题保持阻断。框架明确处理的另一种修复信号是 Profile 配置的标量 `repairOnInvalid`，见下文。

## 冻结参数与入口根、目标 Profile

BUSINESS_MATCH 的 safeParameters 只接受 `{}`，或以下配置；示例中的能力档必须由所属 App 在服务器登记：

```json
{
  "repair": {
    "rounds": [
      {
        "code": "retry-text",
        "processorCode": "document.ocr-extract",
        "processorVersion": "1",
        "parameters": {
          "ocrRecognitionType": "GENERAL_TEXT",
          "executionProfile": {"code":"text-repair","version":"registered-1"}
        }
      },
      {
        "code": "retry-layout",
        "processorCode": "document.layout-extract",
        "processorVersion": "2",
        "parameters": {
          "layoutRules": {"version":"v2","fields":[
            {"target":"/reference","anchor":{"text":"Label"},"direction":"RIGHT","required":true}
          ]}
        }
      }
    ]
  }
}
```

rounds 必须为 1–2 轮，code 不重复；处理器、精确版本和 parameters 对象均显式冻结。发布及运行时核对每一轮实际注册的 IN_PROCESS EXTRACT 和安全参数 Schema，禁止路由、策略、尝试或修复包装器递归。初次抽取可使用 `document.strategy-extract@1`，但后置修复轮次必须直接绑定具体提取器。Profile 不能注入服务器地址、凭据或任意脚本。

入口根与目标配置分别校验，不能要求目标再嵌套一套入口流程：

- 实际入口根要求活动 `document.route@1`、`document.routed-extract@1` 与 IN_PROCESS 的 `business-handler.match@2`。实际重放只有根中活动的 CLEAN/MAP/AGGREGATE，必须使用已注册并冻结精确依赖的纯转换；不执行 NORMALIZE，也不补执行缺失或跳过的阶段。
- 目标可使用直接 OCR、版面或 strategy EXTRACT，并声明自己的 match@2、修复轮次及纯转换参数。目标保留但未由入口根执行的 NORMALIZE 元数据不参与重放。配置一旦声明活动 ROUTE 或 routed-extract，则必须构成完整合法入口根。
- `PostQualityConfiguration.matchParameters(target, root)` 是执行与证明校验共同使用的选择规则：只有目标的活动 BUSINESS_MATCH 显式带 repair 键时才覆盖根；目标 match 为 `{}`、缺失或被跳过时继承根的活动 match 参数。显式但非法的 repair 直接拒绝，不改用根参数。
- 每个实际执行的纯阶段读取该组精确冻结目标的有效规则；目标未声明或跳过该阶段时使用根阶段规则。目标自己的阶段元数据不会使根跳过的阶段自动运行。

Profile 元数据没有独立的“入口/目标”角色，同一个直接提取 Profile 可作为目标复用。运行时只要根或目标声明修复能力，就必须验证实际入口根及真实持久单元；无持久根的执行不能修复。未声明修复的普通原生内容流程仍可进行只读质量评估，返回 REPAIR_REQUIRED 时明确拒绝。

## 延期映射与真实来源

MAP 字段显式配置 `repairOnInvalid:true` 后，日期、decimal、integer、enum 等受限标量转换失败产生 `MAPPING_REPAIR_REQUIRED`；保留原始标量、原路径和规则 ID，不填造合法值或使用 default 掩盖现有非法值。数组项中的标量字段同样适用。配置错误、对象/数组误作标量、必填来源缺失及普通聚合冲突仍走普通阻断边界。

```json
{
  "rules": {
    "version": "1",
    "fields": [{
      "id": "amount",
      "source": "/fields/rawAmount",
      "target": "/amount",
      "type": "decimal",
      "repairOnInvalid": true
    }]
  }
}
```

延期发现不是普通 WARNING/BLOCKING issue，技术阶段输出单独保留：

```json
{
  "_fileParsePendingQuality": [{
    "groupId": "21",
    "unitCode": "page-1",
    "sourceResultDigest": "<实际根结果的64位小写SHA-256>",
    "problem": {
      "code": "MAPPING_REPAIR_REQUIRED",
      "path": "/amount",
      "message": "Source requires quality repair before its declared conversion",
      "blocking": false,
      "repair": {"sourcePointer":"/fields/rawAmount","value":"O0","ruleId":"amount"}
    }
  }]
}
```

普通 MAP 处理器从同请求/App/租户内 SUCCEEDED ROOT 和已核对的 canonical 结果摘要生成来源，不采信输入候选附带的根或摘要声明。CLEAN/AGGREGATE 保留既有发现；MAP 只替换实际重算单元的发现，保留其他单元。无真实根、旧发现引用不符或摘要损坏时拒绝处理。

质量服务随后从持久根或已验证修复结果重新运行纯转换，计算当前有效 pending；当前选中结果为修复子结果时，来源摘要与制品引用随之指向该实际结果。即使业务返回 ACCEPT，仍有有效延期映射时也会请求配置的修复轮次；未修复的延期发现不能进入候选。删除 payload 中的 pending 或手动填写 amount 不能替代这个重算过程。

## 根、策略与修复尝试

| kind | 父来源与围栏 |
| --- | --- |
| `ROOT` | 普通持久抽取单元；没有父单元，不被修复结果覆盖 |
| `STRATEGY` | 初次抽取策略子尝试；父根必须 RUNNING，且当前 generation 与父租约有效 |
| `REPAIR` | 后置修复子尝试；父根必须 SUCCEEDED，绑定真实父 generation、attempt 与 resultDigest，并独立持有本次子租约 |

修复仍使用原组、Profile、Handler、根来源和输入摘要；不允许嵌套子修复。成功根可能来自之前的请求 generation，其事实保持不可变；`repairSource` 单独保存父根实际 generation/attempt/digest，新建修复子尝试使用当前请求 generation，复用已成功子结果不改写其执行事实。不能通过把父根改写为当前代次满足校验。

冻结、claim、complete 和 fail 均受请求状态、App/租户、实际父绑定、当前 generation、attempt 和租约截止约束。取消、旧代次、父尝试变化、子租约截止后返回的结果不能写回。远程 OCR/AI 在短持久化事务之外执行，不扩大租约写入事务。

修复子 code 由根身份、冻结轮次与实际父来源确定。发生临时远程失败时重试同一个冻结子尝试；中断恢复先检查全部已有修复轮次、父来源和结果摘要，再恢复未完成子尝试，已成功子结果直接验证复用，不再次调用成功的远程识别。存在轮次断层或前轮尚未完成却出现后轮时拒绝恢复。

同一批选中的完整修复计划通过 `freezeBatch` 在一次请求锁事务中冻结，全部提交后才进入远程识别。后续成员无效时整批回滚，已有快照保持原样，避免中断留下不完整轮次而改变续跑策略。

完整质量判断保存在受限 EVIDENCE。阶段输出中的 `_fileParseQualityHistory` 只保留轮次、制品引用与判断摘要，避免将多轮原始发现反复复制到内存和最终 payload；不代替采纳证明。

只重新识别被选中的根；其他成功页继续使用原结果。成功修复按原根 code 建立有效结果索引，再重算整个组的纯转换和聚合。GROUP 单元按整组修复；需要逐页或裁片保存成功结果时使用 PAGE。全部原始根、策略结果、修复结果和质量判断保留；耗尽轮次或失败不发布旧的无效候选。

## 候选构建、人工修改与采纳证明

当根或目标配置修复能力/延期映射时，候选构建和采纳都必须通过 `FileParseQualityProofVerifier`。证明来源为同作用域最新 BUSINESS_MATCH 尝试的成功 match@2 IN_PROCESS receipt；校验保存的输出信封、safeContext 和 canonical 摘要，不能回退到较早成功记录来忽略最新失败。

`_fileParseTransformExecutions` 另外保存精确转换依赖、纯输入及执行结果摘要；重放不能用新结果覆盖旧事实。转换扩展契约见[可信纯转换扩展](implementation-contract.md#可信纯转换扩展)。

`_fileParseQualityProof` 记录 ACCEPT、组与精确目标版本、候选摘要，以及每个稳定根实际选中的根/修复单元和结果摘要。校验器逐一读取真实持久结果，核对父子关系、冻结轮次、来源、generation、attempt 和摘要，重新计算纯转换；要求完整覆盖所有根和组、没有有效 pending 或阻断，且候选结果与保存的成功判断一致。仅修改候选 JSON、删掉 pending、伪造 proof 或指向其他组结果都不能满足要求。

候选构建还要求当前生成内容符合已验证结果。人工审核允许当前权限下修改业务字段；采纳证明校验不以人工编辑后的 JSON 替代原始成功来源，也不要求人工内容逐字等于机器候选。人工内容仍须通过当前 Schema、正式业务校验、授权、审核并发控制和幂等采纳。人工修改不能补造缺失的质量证明或解除原有普通 BLOCKING 问题。

新增的[内容失败备用证明](advanced-extraction.md#类型化内容失败与受控备用)先于“未配置后置修复”返回执行。它核验初次策略根的原始成功来源与失败前缀；无 repair 的构建也要匹配现有纯 CLEAN/MAP/AGGREGATE 投影，不代替本节后置修复的选择和纯转换证明；修复子尝试也不能吞掉普通硬错误。人工编辑语义保持一致。

## 私有证据、审计与资源边界

每次评估保存受限 `EVIDENCE`，kind=`POST_QUALITY_DECISION`，正文包含技术请求 generation、判断、pending、是否阻断、选中结果引用和候选摘要，使用 canonical 摘要并以 `EVIDENCE_OF` 关联真实来源。OCR_RAW、EXTRACTED_JSON、变换轨迹、修复子结果和阶段输出共同支持追溯。私有 EVIDENCE 用于回放判断，不替代权威阶段 receipt 与实际结果校验；摘要证明内容一致，不证明 OCR 文本正确或业务事实成立。

技术过程保留真实 requested_by、空 ID 的 SYSTEM 执行主体及独立执行引用；本轮追加 migration 只扩展既有执行单元表的显式 kind、repairSource、CHECK 与索引，不新增物理外键或业务表，不伪造操作主体，也不改写历史计划和结果摘要。

当前限制分别在入口校验，不能因配置上限较高而绕过后续较小的输出预算：

| 边界 | 当前限制 |
| --- | --- |
| 修复配置 | 最多 2 轮；配置 JSON 深度 24、节点 10000、文本 65536 字符；轮次 code 64、处理器 code 128、版本 64 字符 |
| 业务评估 | 每次 REPAIR_REQUIRED 最多 512 个不重复的同组根；质量服务与执行批次最多 20000 个单元，普通流程保留现有容量 |
| 普通 MAP 延期输出 | 最多 1024 条；深度 24、节点 10000、文本 65536 字符；单个可延期标量编码不超过 4096 字符 |
| 纯转换投影 | 输入结果累计及投影输出各不超过 20 MiB；有界 JSON 深度 64、节点 200000；变换轨迹最多 10000、pending 与普通问题合计最多 10000 |
| 单次质量判断 EVIDENCE | canonical 编码不超过 4 MiB |
| 构建/采纳 proof | JSON 深度 16、节点 100000、文本 1048576 字符；最多 200 组，并独立验证实际单元与全部组覆盖 |

当前执行只注册 match@2 和 layout-extract@2，layoutRules 只接受 v2；旧 match@1、layout-extract@1、layoutRules v1，以及缺少显式 kind/必要修复来源的执行计划均拒绝，不自动适配或重写历史事实。当前 proof 与阶段输出自身的证据协议版本独立于处理器版本，不能据此恢复旧执行器。

后置质量阶段不执行业务写入，不提供行业修正策略库、外部模型可用性保证或生产部署证明；最终业务落库仍由采纳端口所属应用服务负责。实际门禁结果由验证记录索引（历史资料已从开源副本移除）按源码与环境记录，测试类和源码存在本身不构成运行证据。

源码入口：[业务评估类型](../../../backend/saasforge-modules/file-parsing/src/main/java/io/saasforge/fileparsing/core/quality/FileParseQualityAssessment.java)、[冻结参数与继承](../../../backend/saasforge-modules/file-parsing/src/main/java/io/saasforge/fileparsing/core/quality/PostQualityConfiguration.java)、[持久修复执行](../../../backend/saasforge-modules/file-parsing/src/main/java/io/saasforge/fileparsing/adapter/capability/FileParsePostQualityService.java)、[构建与采纳证明](../../../backend/saasforge-modules/file-parsing/src/main/java/io/saasforge/fileparsing/application/quality/FileParseQualityProofVerifier.java)。

## Flow 修复与历史纯投影

修复轮次可声明精确 `flow.extract@1`，EVAL 定义及结果类型交给已封装表达式引擎冻结。Flow 定义保留在完整 Profile 中，普通原生上下文只持有安全策略视图。修复 Flow 的定义版本来自实际策略所属 Profile，允许与路由目标版本不同；原 ROOT、generation/attempt/resultDigest、轮次、当前 Job/receipt 和原始 deadline 分别验证，成功 ROOT 不重写。

修复后的 CLEAN/MAP/AGGREGATE 图使用 PURE_REPLAY 重算并保存独立证明；未修复的原始执行保留 DURABLE_FLOW 证明。受保护的 `/requests/{requestId}/stages/{receiptId}/projections` 列表、冻结结构、输出及证据正文只读取真实 BUSINESS_MATCH 回执；不创建伪 FlowRun/Attempt，也不把查询变成外部调用。构建与审核独立重算选择及 NORMALIZE 边界，不能拿完整证明替换机器候选。详见[Stage Tool Flow](stage-tool-flow.md)。
