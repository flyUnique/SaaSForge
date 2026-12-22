import { Alert, Button, Space } from 'antd';
import { useCallback, useMemo, useRef, useState, type ReactNode } from 'react';
import type { Credential, CredentialRecordScope } from '../../entities/credential/types';
import { credentialPermissions } from '../../iam/consoleMenuCatalog';
import { changeCredentialStatus, listCredentials, type CredentialQuery } from '../../shared/api/credentialApi';
import { ApiError } from '../../shared/api/httpClient';
import { ConsolePageHeader } from '../../shared/design/ConsolePageHeader';
import { useConfirmAction } from '../../shared/design/useFeedback';
import { usePageRequest } from '../../shared/hooks/usePageRequest';
import { usePaginationState } from '../../shared/hooks/usePaginationState';
import { useSubmissionLock } from '../../shared/hooks/useSubmissionLock';
import { DataTableShell } from '../../shared/ui/DataTableShell/DataTableShell';
import { formatDateTime } from '../../shared/utils/dateTime';
import { useAuth } from '../auth/AuthProvider';
import { usePermission } from '../permissions/usePermission';
import { CredentialDetailDrawer } from './CredentialDetailDrawer';
import { CredentialEditor, credentialKindLabels } from './CredentialEditor';
import { CredentialFilters, renderCredentialStatus, type CredentialFilterValues } from './CredentialFilters';

type Props = { scope?: CredentialRecordScope; embedded?: boolean; secondaryActions?: ReactNode };

const statusActions = {
  disable: { label: '停用', content: '使用此凭据的资源将无法认证，直到凭据重新启用。' },
  activate: { label: '启用', content: '有效的资源绑定将可以重新使用此凭据。' },
  revoke: { label: '撤销', content: '此凭据将永久失效，使用它的资源将无法认证。' }
};

export function CredentialManager({ scope = 'tenant', ...props }: Props) {
  const { sessionVersion } = useAuth();
  const canRead = usePermission([credentialPermissions(scope).read]);
  if (!canRead) return <Alert type="info" message="无权限查看通用凭据" />;
  return <CredentialDirectory {...props} key={`${sessionVersion}:${scope}`} scope={scope} />;
}

function CredentialDirectory({ scope, embedded, secondaryActions }: Props & { scope: CredentialRecordScope }) {
  const permissions = credentialPermissions(scope);
  const canWrite = usePermission([permissions.write]);
  const canRotate = usePermission([permissions.rotate]);
  const canDisable = usePermission([permissions.disable]);
  const canRevoke = usePermission([permissions.revoke]);
  const confirm = useConfirmAction();
  const lock = useSubmissionLock();
  const [editor, setEditor] = useState<{ row?: Credential }>();
  const detailTrigger = useRef<HTMLElement>();
  const [selected, setSelected] = useState<Credential>();
  const [filters, setFilters] = useState<CredentialFilterValues>({});
  const { pageQuery, setPage, onTablePageChange } = usePaginationState();
  const query = useMemo(() => ({ ...pageQuery, ...filters }), [pageQuery, filters]);
  const load = useCallback((criteria: CredentialQuery) => listCredentials(criteria, scope), [scope]);
  const { page, hasResult, error, loading, reload } = usePageRequest(
    true, load, query, '凭据加载失败，请重试。', setPage
  );

  function apply(next: CredentialFilterValues) {
    setFilters(next);
    setPage(1);
  }

  function confirmStatus(row: Credential, action: keyof typeof statusActions) {
    if (lock.isLocked()) return;
    const { label, content } = statusActions[action];
    void confirm({
      title: `${label}凭据“${row.name}”（${row.code}）？`,
      content,
      okText: `${label}凭据`,
      danger: action !== 'activate',
      getErrorMessage: failure => failure instanceof ApiError ? failure.message : `${label}凭据失败，请重试。`,
      onConfirm: () => lock.run(async () => {
        await changeCredentialStatus(row.id, action, row.versionNo, scope);
        await reload();
      })
    });
  }

  function actions(row: Credential) {
    if (row.status === 'REVOKED') return null;
    const active = row.status === 'ACTIVE';
    return (
      <Space wrap>
        {canRotate && <Button disabled={lock.pending} onClick={() => setEditor({ row })}>替换材料</Button>}
        {canDisable && <Button danger={active} disabled={lock.pending}
          aria-label={`${active ? '停用' : '启用'} ${row.name}`}
          onClick={() => confirmStatus(row, active ? 'disable' : 'activate')}>{active ? '停用' : '启用'}</Button>}
        {canRevoke && <Button danger disabled={lock.pending} aria-label={`撤销 ${row.name}`}
          onClick={() => confirmStatus(row, 'revoke')}>撤销</Button>}
      </Space>
    );
  }

  const commands = (
    <Space wrap>
      <Button loading={loading} onClick={() => void reload()}>刷新</Button>
      {canWrite && <Button type="primary" onClick={() => setEditor({})}>创建凭据</Button>}
      {secondaryActions}
    </Space>
  );
  const filtered = Boolean(filters.keyword || filters.kind || filters.status);
  return (
    <Space direction="vertical" size={16} style={{ width: '100%', minWidth: 0 }}>
      {embedded ? commands : <ConsolePageHeader title="通用凭据" primaryAction={commands}
        description="集中维护认证材料，通过受控绑定供 HTTP、外部账号及其他能力使用。" />}
      <CredentialFilters scope={scope} applied={filters} onApply={apply} />
      {hasResult && error && <Alert type="warning" showIcon message={error} description="仍显示上次查询的结果。"
        action={<Button onClick={() => void reload()}>重试</Button>} />}
      <DataTableShell<Credential>
        ariaLabel="凭据列表"
        recordLayout={{ title: 'name', status: 'status', fields: ['code', 'kind', 'expiresAt'] }}
        dataSource={page.items}
        loading={loading}
        error={!hasResult ? error : undefined}
        onRetry={reload}
        hasActiveFilters={filtered}
        onClearFilters={() => apply({})}
        pagination={{ ...pageQuery, total: page.total, onChange: onTablePageChange }}
        columns={[
          { title: '名称', key: 'name', render: (_, row) => <Button type="link" onClick={event => { detailTrigger.current = event.currentTarget; setSelected(row); }}>{row.name}</Button> },
          { title: '编码', dataIndex: 'code' },
          { title: '类型', dataIndex: 'kind', render: (_, row) =>
            row.cloudVendor ? `${credentialKindLabels[row.kind]} · ${row.cloudVendor}` : credentialKindLabels[row.kind] },
          { title: '状态', dataIndex: 'status', width: 98, render: renderCredentialStatus },
          { title: '材料版本', dataIndex: 'currentVersion', width: 94 },
          { title: '到期时间', dataIndex: 'expiresAt', width: 168, render: formatDateTime },
          { title: '操作', key: 'actions', width: 246, hidden: !canRotate && !canDisable && !canRevoke, render: (_, row) => actions(row) }
        ]}
      />
      {editor && <CredentialEditor identity={editor.row?.id} scope={scope} open credential={editor.row}
        onClose={() => setEditor(undefined)} onSaved={reload} />}
      {selected && <CredentialDetailDrawer key={selected.id} initial={selected} scope={scope}
        returnFocusTo={() => detailTrigger.current} onClose={() => setSelected(undefined)} onUpdated={reload} />}
    </Space>
  );
}
