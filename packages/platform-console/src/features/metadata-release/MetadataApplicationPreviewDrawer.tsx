import { CopyableText } from '../../shared/design/CopyableText';
import { DetailDrawer as Drawer } from '../../shared/design/DetailDrawer';
import type { DrawerFocusReturnTarget } from '../../shared/design/DetailDrawer';
import { Alert, Button, Checkbox, Input, Space, Tag, Typography } from 'antd';
import { metadataResourceIdentity } from '../../shared/api/metadataOwnerContract';
import { useEffect, useState } from 'react';
import type { ApplicationPreviewView, ApplicationResourceKey, ApplicationRuntimeField, ApplicationRuntimeImpact, ApplicationRuntimeValue } from '../../shared/api/metadataApplicationApi';
import { applicationFindingMessage } from './applicationErrors';
import { applicationResourceLabels } from './applicationResourceLabels';
import { releaseResourceLabel } from './releaseResourceAdapters';

export function MetadataApplicationPreviewDrawer({ preview, pending, uncertain, error, onClose, onConfirm, onRefresh, returnFocusTo }: {
  preview: ApplicationPreviewView; pending: boolean; uncertain: boolean; error?: string;
  onClose: () => void; onConfirm: (reason: string, replacements: ApplicationResourceKey[]) => void; onRefresh: () => void;
  returnFocusTo?: DrawerFocusReturnTarget;
}) {
  const [reason, setReason] = useState('');
  const [selected, setSelected] = useState<string[]>([]);
  const revert = preview.operation === 'REVERT';
  const displayItems = revert ? preview.reverts.map((item) => ({ ...item.applied.plan, findings: item.findings, runtimeImpact: item.runtimeImpact })) : preview.items;
  const label = applicationResourceLabels(displayItems);
  const replacements = displayItems.filter((item) => item.action === 'REPLACE');
  const blocked = displayItems.some((item) => item.action === 'BLOCKED' || item.findings.length > 0 || item.runtimeImpact.status === 'UNAVAILABLE');
  const [expired, setExpired] = useState(Date.parse(preview.expiresAt) <= Date.now());
  useEffect(() => {
    const check = () => setExpired(Date.parse(preview.expiresAt) <= Date.now());
    check();
    const timer = window.setInterval(check, 1000);
    return () => window.clearInterval(timer);
  }, [preview.expiresAt]);
  const key = (item: ApplicationResourceKey) => metadataResourceIdentity(item);
  const valid = !blocked && !expired && reason.trim().length > 0 && (revert || replacements.every((item) => selected.includes(key(item))));
  return <Drawer open width={680} title={revert ? '撤回正式应用' : '正式应用预览'} onClose={onClose} returnFocusTo={returnFocusTo}
    maskClosable={!pending && !uncertain} closable={!pending && !uncertain} footer={<Space wrap>
      <Button type="primary" danger={revert} loading={pending} disabled={pending || (!uncertain && !valid)}
        onClick={() => onConfirm(reason, revert ? [] : replacements.map(({ resourceType, resourceCode, owner }) => ({ resourceType, resourceCode, owner })))}>
        {uncertain ? '查询结果并重试' : revert ? '确认撤回' : '应用为本地稳定版本'}
      </Button>
      <Button disabled={pending || uncertain} onClick={onRefresh}>重新预览</Button>
    </Space>}>
    <Space direction="vertical" size={18} style={{ width: '100%' }}>
      <Alert type={revert ? 'warning' : 'info'} showIcon message={revert ? '检查并恢复应用前的资源状态' : '按资源作用域和所属模块规则正式发布'}
        description={revert ? '确认时会再次检查后续修改和资源占用。版本路由会随恢复的资源状态调整，包括预览后新建或修改的路由。'
          : '确认后按依赖顺序发布全部资源。资源的权限、作用域与原生运行规则继续生效；受影响的版本路由列在下方。'} />
      {preview.routeVersions.length > 0 && <section aria-label="受影响的版本路由">
        <Typography.Text strong>将调整以下版本路由</Typography.Text>
        <Typography.Paragraph>每个资源都按所属作用域检查当前路由版本，尚未建立路由的资源也参与并发校验。</Typography.Paragraph>
        {preview.routeVersions.map(({ identity, versionNo }) => <Typography.Paragraph key={JSON.stringify(identity)}>
          {identity.resourceType}:{identity.resourceKey} · {identity.scope} · 路由版本 {versionNo}
        </Typography.Paragraph>)}
      </section>}
      {expired && <Alert type="warning" showIcon message={uncertain
        ? '预览已过期，请先查询前次操作结果。重试会复用原操作凭据。' : '预览已过期，请重新预览'} />}
      {error && <Alert type="error" showIcon message={error} />}
      {displayItems.map((item, index) => <div className="metadata-application-item" key={`${key(item)}:${index}`}>
        <Space wrap><Typography.Text strong>{label(item, false)}</Typography.Text><Tag>{releaseResourceLabel(item.resourceType)}</Tag>
          <Tag color={item.action === 'BLOCKED' || item.findings.length > 0 ? 'error' : item.action === 'REPLACE' ? 'gold' : 'blue'}>
            {revert ? item.findings.length > 0 ? '暂不可恢复' : item.action === 'REUSE' || item.action === 'REUSE_PINNED' ? '保持复用' : '恢复原状态' : ({ PUBLISH: '新增本地版本', PUBLISH_PINNED: '发布依赖版本', REPLACE: '替换当前版本', REUSE: '复用已有版本', REUSE_PINNED: '复用依赖版本', BLOCKED: '需处理' })[item.action]}
          </Tag></Space>
        <RuntimeImpact resourceCode={label(item)} impact={item.runtimeImpact} />
        {item.action === 'REPLACE' && !revert && <Checkbox checked={selected.includes(key(item))} disabled={pending || uncertain}
          onChange={(event) => setSelected((values) => event.target.checked ? [...values, key(item)] : values.filter((value) => value !== key(item)))}>
          确认替换 {label(item)}
        </Checkbox>}
        {item.findings.map((issue, index) => <Alert key={index} type="warning" showIcon message={applicationFindingMessage(issue.code)}
          description={<details><summary>检查详情</summary>{issue.code} · {issue.fieldPath}</details>} />)}
      </div>)}
      <div style={{ width: '100%' }}><label htmlFor="metadata-application-reason">操作原因</label>
        <Input.TextArea id="metadata-application-reason" value={reason} onChange={(event) => setReason(event.target.value)}
          disabled={pending || uncertain} rows={3} maxLength={1000} showCount placeholder="说明验收结果或撤回原因" />
      </div>
      <details><summary>技术详情</summary>
        <Typography.Paragraph type="secondary">预览有效期至 {new Date(preview.expiresAt).toLocaleString()}；会校验版本、草稿与策略是否变化。</Typography.Paragraph>
        <CopyableText code label="预览 ID" value={preview.previewId} />
        <Typography.Paragraph code>{preview.digest}</Typography.Paragraph>
        {displayItems.map((item, index) => <Typography.Paragraph key={`${key(item)}:${index}`} type="secondary">
          {label(item)}：资源状态 {item.expectedHead.kind === 'EXISTING' ? '已有资源' : item.expectedHead.kind === 'NAMESPACE' ? '作用域配置' : '尚未建立'} · {item.installedVersionId ? `准备版本 ${item.installedVersionId}` : '正式应用时生成版本'}
        </Typography.Paragraph>)}
      </details>
    </Space>
  </Drawer>;
}

const runtimeFieldLabels: Record<ApplicationRuntimeField, string> = {
  ENABLED: '启用状态', DEFAULT_NAVIGATION: '默认导航', ACTIVE_INITIALIZATION_TEMPLATE: '激活的初始化模板', AGENT_ALIASES: 'Agent 别名', CACHE_MODE: '缓存模式',
  CACHE_LOCAL_TTL_MILLIS: '本地缓存有效期', CACHE_REDIS_TTL_MILLIS: 'Redis 缓存有效期', CACHE_NEGATIVE_TTL_MILLIS: '空结果缓存有效期'
};
const cacheModeLabels: Record<string, string> = { OFF: '不缓存', LOCAL: '本地缓存', REDIS: 'Redis 缓存', TIERED: '两级缓存' };
function RuntimeImpact({ resourceCode, impact }: { resourceCode: string; impact: ApplicationRuntimeImpact }) {
  return <section className="metadata-application-impact" aria-label={`${resourceCode} 的运行时影响`}>
    <Typography.Text strong>运行时影响</Typography.Text>
    {impact.status === 'KNOWN' ? <dl>
      {impact.effects.map((effect) => <div className="metadata-application-impact-row" key={effect.field}>
        <dt>{runtimeFieldLabels[effect.field]}</dt>
        <dd>{`${runtimeValueLabel(effect.field, effect.before)} → ${runtimeValueLabel(effect.field, effect.proposed)}`}</dd>
      </div>)}
    </dl> : <Typography.Paragraph type="secondary">
      {impact.status === 'NOT_APPLICABLE' ? '该资源没有适用的运行时设置变化。' : '运行时影响暂不可用，请检查原生资源。'}
    </Typography.Paragraph>}
  </section>;
}
function runtimeValueLabel(field: ApplicationRuntimeField, value: ApplicationRuntimeValue): string {
  switch (value.kind) {
    case 'BOOLEAN': return field === 'ENABLED' ? value.value ? '启用' : '停用' : value.value ? '是' : '否';
    case 'TEXT': return field === 'CACHE_MODE' ? cacheModeLabels[value.value] ?? value.value : value.value;
    case 'MILLISECONDS': return `${value.value} 毫秒`;
    case 'ABSENT': return '未配置';
    case 'UNCHANGED': return '保持现有设置';
    case 'UNAVAILABLE': return '暂不可用';
  }
}
