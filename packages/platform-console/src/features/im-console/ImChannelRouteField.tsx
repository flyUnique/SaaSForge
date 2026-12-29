import { Alert, Button, Select, Space } from 'antd';
import { useEffect, useState } from 'react';
import type { ImRoute } from '../../entities/im/catalog';
import { imApi } from '../../shared/api/im/imApi';
import { useActionGroupFocus } from '../../shared/hooks/useActionGroupFocus';
import { useImRecordPages } from './ImRecordDisclosure';
import { imCursors } from './imHelpers';

/** Each form owns one route scan, including while its QR step is visible. */
export function useImChannelRoute(onRoutes: (rows: ImRoute[]) => void) {
  const { rows, setRows, scope, load, more } = useImRecordPages(imApi.routes, imCursors.routes);
  const [id, select] = useState<string>();
  useEffect(() => { onRoutes(scope.denied ? [] : rows); }, [rows, scope.denied, onRoutes]);
  const selected = scope.denied ? undefined : rows.find(item => item.aliasId === id);

  function refresh() {
    select(undefined);
    setRows([]);
    void load(true);
  }

  return { selected, select, rows, scope, refresh, load, more };
}

export function ImChannelRouteField({ selection, disabled, canManageAgents }: {
  selection: ReturnType<typeof useImChannelRoute>; disabled: boolean; canManageAgents: boolean;
}) {
  const { selected, select, rows, scope, refresh, load, more } = selection;
  const paging = useActionGroupFocus(scope.busy);
  const locked = scope.busy || disabled;
  if (scope.denied) return <Alert type="error" message={scope.error} description="请关闭后重新打开表单以核验权限" />;
  return <div className="im-form" {...paging.group} aria-busy={scope.busy}>
    <label className="im-field">Agent 路由
      <Select aria-label="Agent 路由" disabled={locked} loading={scope.busy} value={selected?.aliasId}
        onChange={select} style={{ width: '100%' }} showSearch optionFilterProp="label" allowClear
        placeholder="请选择当前发布路由" notFoundContent="暂无可用选项"
        options={rows.map(item => ({ value: item.aliasId, label: `${item.definitionName} · ${item.alias} · 发布 ${item.releaseNo}` }))} />
    </label>
    {scope.error && <Alert type="error" message={scope.error} />}
    <Space wrap>
      <Button disabled={locked} onClick={event => { paging.remember(event.currentTarget); refresh(); }}>刷新发布路由</Button>
      {more && <Button disabled={locked} onClick={event => {
        const trigger = event.currentTarget;
        paging.remember(trigger);
        paging.focusResult(() => trigger.isConnected ? trigger
          : paging.group.ref.current?.querySelector<HTMLInputElement>('input[role="combobox"]'));
        void load();
      }}>加载更多路由</Button>}
    </Space>
    {!rows.length && !scope.busy && !scope.error && <Alert type="info" message="暂无可用发布路由" description={canManageAgents
      ? <>请先发布 Agent 并绑定别名，再刷新发布路由。<Button href="/platform/agents">配置并发布 Agent</Button></>
      : '请联系管理员发布当前应用和租户可用的 Agent 并绑定别名，然后刷新发布路由。'} />}
  </div>;
}
