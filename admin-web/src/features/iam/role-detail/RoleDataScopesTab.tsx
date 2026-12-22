import { DraftRouteGuard, useConfirmAction, useDraftNavigationGuard, useFeedback, useRequestEpoch, useSubmissionLock } from '@saasforge/platform-console';
import { Alert, Button, Form, Modal, Select, Space, Typography } from 'antd';
import { useCallback, useEffect, useMemo, useState } from 'react';

import { ApiError } from '../../../shared/api/httpClient';
import type { IamDataScope, IamRole } from '../../../shared/api/iamApi';
import { listDataScopes, listRoleDataScopeIds, replaceRoleDataScopes } from '../../../shared/api/iamApi';
import { hasPermissionCode } from '../../permissions/permissionUtils';

type RoleDataScopesTabProps = {
  role: IamRole;
  canManageRole: boolean;
  savedCodes?: Set<string>;
  permissionsDirty: boolean;
  onClose: () => void;
};

const scopeLabels: Record<IamDataScope['scopeType'], string> = {
  ALL: '全部',
  DEPARTMENT: '本部门及下级',
  SELF: '本人',
  ASSIGNED: '已分配'
};

function scopeLabel(scope?: IamDataScope) {
  return scope
    ? [scopeLabels[scope.scopeType], scope.bindingType, scope.bindingId, scope.description].filter(Boolean).join(' · ')
    : '未分配';
}

type Selection = Map<string, string>;
type ScopeReview = {
  byResource: Map<string, IamDataScope[]>;
  saved: Selection;
  assigned: IamDataScope[];
  conflicts: string[];
};

function reviewScopes(catalog: IamDataScope[], ids: string[]): ScopeReview {
  const granted = new Set(ids);
  const byResource = new Map<string, IamDataScope[]>();
  const saved: Selection = new Map();
  const assigned: IamDataScope[] = [];
  const conflicts = new Set<string>();
  for (const scope of catalog) {
    const list = byResource.get(scope.resourceCode) ?? [];
    list.push(scope);
    byResource.set(scope.resourceCode, list);
    if (!granted.delete(scope.dataScopeId)) continue;
    assigned.push(scope);
    if (saved.has(scope.resourceCode)) conflicts.add(scope.resourceCode);
    saved.set(scope.resourceCode, scope.dataScopeId);
  }
  // Unknown IDs must never be silently dropped. Known duplicates require an explicit choice.
  if (granted.size || assigned.length !== ids.length) throw new Error('Unresolved role scopes');
  for (const resource of conflicts) saved.delete(resource);
  return { byResource, saved, assigned, conflicts: [...conflicts] };
}

export function RoleDataScopesTab({ role, canManageRole, savedCodes, permissionsDirty, onClose }: RoleDataScopesTabProps) {
  const requests = useRequestEpoch();
  const save = useSubmissionLock();
  const confirm = useConfirmAction();
  const { message } = useFeedback();
  const [review, setReview] = useState<ScopeReview>();
  const [selection, setSelection] = useState<Selection>(new Map());
  const [editing, setEditing] = useState(false);
  const [loadError, setLoadError] = useState(false);
  const [saveError, setSaveError] = useState<string>();
  const load = useCallback(async () => {
    const current = requests.begin('roleScopes');
    setReview(undefined);
    setEditing(false);
    setLoadError(false);
    setSaveError(undefined);
    try {
      const [catalog, ids] = await Promise.all([listDataScopes(), listRoleDataScopeIds(role.roleId)]);
      if (!current()) return;
      const result = reviewScopes(catalog, ids);
      setReview(result);
      setSelection(result.saved);
    } catch {
      if (current()) setLoadError(true);
    }
  }, [requests, role.roleId]);

  useEffect(() => { void load(); }, [load]);

  const changes = useMemo(() => {
    if (!review) return [];
    return [...review.byResource].flatMap(([resource, scopes]) => {
      const before = review.saved.get(resource);
      const after = selection.get(resource);
      const label = (id?: string) => scopeLabel(scopes.find(scope => scope.dataScopeId === id));
      if (review.conflicts.includes(resource)) {
        const previous = review.assigned.filter(scope => scope.resourceCode === resource).map(scopeLabel);
        return after ? [`${resource} · ${previous.join('、')} → ${label(after)}`] : [];
      }
      return before === after ? [] : [`${resource} · ${label(before)} → ${label(after)}`];
    });
  }, [review, selection]);

  const unresolved = review?.conflicts.some(resource => !selection.has(resource));
  const dirty = editing && changes.length > 0;
  const guard = useDraftNavigationGuard(dirty, undefined, { pending: save.pending });
  async function discard(next: () => void) {
    if (save.isLocked()) return;
    if (!dirty || await confirm({
      title: '放弃未保存的数据范围修改？', okText: '放弃修改', cancelText: '继续编辑', danger: true
    })) next();
  }

  async function saveScopes() {
    if (!review || unresolved || !canManageRole || !dirty || permissionsDirty || save.isLocked()) return;
    const current = requests.begin('scopeSave');
    await save.run(async () => {
      if (!await confirm({
        title: `修改“${role.roleName}”的数据范围？`,
        content: <><p>该角色在业务后台和平台配置共用以下变更。</p>{changes.map(change => <div key={change}>{change}</div>)}</>,
        okText: '确认修改', cancelText: '继续编辑', danger: true
      }) || !current()) return;
      try {
        await replaceRoleDataScopes(role.roleId, {
          dataScopeIds: [...review.byResource.keys()].flatMap(resource => selection.get(resource) ?? []),
          expectedDataScopeIds: review.assigned.map(scope => scope.dataScopeId)
        });
        if (!current()) return;
        message.success('角色数据范围已保存');
        await load();
      } catch (error) {
        if (!current()) return;
        setSaveError(error instanceof ApiError && error.status === 409
          ? '数据范围已发生变化，本次未保存。已保留选择，请重新核对后再修改。'
          : '未能确认保存结果。已保留选择，请重新核对数据范围。');
      }
    });
  }

  const assigned = review?.assigned ?? [];
  const missing: string[] = [];
  if (savedCodes && role.roleCode !== 'SUPER_ADMIN') {
    if (hasPermissionCode('mcp:server:read', savedCodes) && !assigned.some(scope => scope.resourceCode === 'mcp:server' && scope.scopeType === 'ALL')) missing.push('MCP Server 需要 mcp:server 的全部数据范围');
    if (hasPermissionCode('im:conversation:read', savedCodes) && hasPermissionCode('im:diagnostic:read', savedCodes)
      && !assigned.some(scope => scope.resourceCode === 'im' && scope.scopeType === 'ALL')) missing.push('会话运营需要 im 的全部数据范围');
  }

  return <>
    {guard.hasRouter && <DraftRouteGuard blocked={dirty} pending={save.pending} />}
    <Modal open title={`核对数据范围 · ${role.roleName}（${role.roleCode}）`} width={736}
      maskClosable={!save.pending} keyboard={!save.pending} closable={!save.pending} onCancel={() => void discard(onClose)}
      footer={<Space wrap>
        <Button disabled={save.pending} onClick={() => void discard(onClose)}>关闭</Button>
        {(review || loadError) && <Button disabled={save.pending} onClick={() => void discard(() => void load())}>重新核对</Button>}
        {canManageRole && review && review.byResource.size > 0 && (editing
          ? <Button type="primary" disabled={!dirty || unresolved || Boolean(saveError)} loading={save.pending} onClick={() => void saveScopes()}>保存数据范围</Button>
          : <Button disabled={permissionsDirty} onClick={() => setEditing(true)}>维护数据范围</Button>)}
      </Space>}>
      <Space direction="vertical" style={{ width: '100%' }} size={12}>
        <Typography.Text type="secondary">仅展示当前租户此角色已保存的授权。成员的实际访问还取决于其他角色和目标页面要求。</Typography.Text>
        {permissionsDirty && <Alert type="info" message="请先保存或放弃功能权限修改，再维护数据范围。" showIcon />}
        {saveError && <Alert type="error" message={saveError} showIcon />}
        {loadError ? <Alert type="error" showIcon message="数据范围加载失败，无法核对完整授权，请重新核对。" />
          : !review ? <span role="status">正在读取已保存的数据范围…</span>
          : <>
            {!savedCodes && <Alert type="info" showIcon message="功能权限目录尚不可用，暂时无法核对功能权限所需的范围。" />}
            {review.conflicts.length > 0 && <Alert type="warning" showIcon
              message={review.conflicts.join('、') + ' 存在多项数据范围。' + (canManageRole ? '请逐项选择要保留的范围，确认后才会修改。' : '请联系管理员核对。')} />}
            {missing.length > 0 && <Alert type="warning" showIcon message={`当前角色尚未满足以下条件。\n${missing.join('。')}`} />}
            {!assigned.length && <Typography.Text>本角色尚未分配数据范围。</Typography.Text>}
            {!editing && assigned.map(scope => <div key={scope.dataScopeId}>{scope.resourceCode} · {scopeLabel(scope)}</div>)}
            {(!canManageRole || !review.byResource.size) && <Typography.Text>请联系租户管理员，提供角色编码 {role.roleCode} 和目标页面，核对数据范围目录及授权。</Typography.Text>}
            {editing && <Form layout="vertical" disabled={save.pending}>
              {[...review.byResource].map(([resource, scopes]) => (
                <Form.Item label={resource} key={resource}>
                  <Select aria-label={resource} allowClear placeholder={review.conflicts.includes(resource) ? '请选择要保留的范围' : '未分配'} value={selection.get(resource)}
                    options={scopes.map(scope => ({ value: scope.dataScopeId, label: scopeLabel(scope) }))}
                    onChange={(value?: string) => setSelection(previous => {
                      const next = new Map(previous);
                      if (value) next.set(resource, value);
                      else next.delete(resource);
                      return next;
                    })} />
                </Form.Item>
              ))}
            </Form>}
          </>}
      </Space>
    </Modal>
  </>;
}
