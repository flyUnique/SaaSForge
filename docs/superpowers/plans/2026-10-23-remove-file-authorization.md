# 移除文件授权实施计划

**Goal:** 移除文件专属授权，保留业务绑定、登录、App/租户隔离和正常文件生命周期。
**Architecture:** 删除权限策略及凭据层；file_binding继续表达业务关系；内部上传预留复用现有资产生命周期。
**Tech Stack:** Java 21 / Spring Boot 4 / PostgreSQL / Flyway / React TypeScript。
**Spec:** ../specs/2026-10-23-remove-file-authorization-design.md

## 最新范围

用户已纠正保留filebinding，已撤回最初删除绑定/IM附件表/数据交换绑定输入的实现计划。保留业务归属与状态检查，不引入默认App或假SYSTEM主体；实现验收后按用户追加要求提交代码并在本地合并到主分支 `master`，不推送或部署。

## Task 1: 文件核心

- [x] 无file权限上传/读取及双App/租户回归先RED后GREEN。
- [x] 移除FilePermissions、FileBusinessAccessPolicy/Registry、内部文件执行授权及用户/visibility/sensitivity权限检查；保留FileBinding及其业务API。
- [x] 内部grant改资产pending预留及普通binding，移除grant实体/Mapper/Repository/留存Contributor，保留完成/取消/幂等与实际SYSTEM来源。
- [x] 文件模块、自动配置、持久化回归。

## Task 2: 业务接入

- [x] 删除各模块文件访问策略/注册，混合类只去授权接口，不误删绑定角色/删除机制。
- [x] IM保留draft/association业务流程，去文件授权；业务会话/操作权限仍校验。
- [x] 更新各模块构造与业务测试，保留非授权行为覆盖。

## Task 3: 解析与OCR

- [x] 去文件访问策略；保留原生来源/processing绑定一致性。
- [x] 将远程grant协议转为预留fileCode，阶段receipt承担输出槽位/类型/预算与尝试关联。
- [x] 远程成功/失败/取消/迟到/重试与OCR文件来源回归。

## Task 4: 数据库、前端与文档

- [x] 新增移除grant表、四权限和两个文件数据范围的迁移，同步平台表目录/schema测试；保留file_binding和IM表。
- [x] 去掉前端file权限Gate与关联目录，绑定字段与业务流程保持。
- [x] 同步现行授权规范、表目录、审计和AGENTS；历史验证报告保持。

## Task 5: 集成

- [x] 后端clean test已完整执行；旧断言和环境失败定位后，最终14类90项定向复验通过，未再重跑完整后端。前端lint/typecheck/test/build、零外键与diff门禁通过。
- [x] 独立审查、问题修复、定向复验与实际证据记录（历史资料已从开源副本移除）。
