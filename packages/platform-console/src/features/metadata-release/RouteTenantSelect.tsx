import { useRequestEpoch } from '../../shared/hooks/useRequestEpoch';
import { Alert, Button, Select, Space, Spin, Typography } from 'antd';
import { useEffect, useRef, useState } from 'react';

import { ApiError } from '../../shared/api/httpClient';
import { searchManagedTenantCandidates } from '../../shared/api/iamApi';
import type { IamTenantCandidate } from '../../shared/api/iamApi';
import { useAuth } from '../auth/AuthProvider';
import { usePermission } from '../permissions/usePermission';

type Props = {
  value?: string[];
  onChange?: (ids: string[]) => void;
  id?: string;
  'aria-label'?: string;
  disabled?: boolean;
  multiple?: boolean;
};

const PAGE_SIZE = 20;
const HYDRATION_SIZE = 100;

export function RouteTenantSelect(props: Props) {
  const { sessionVersion, me, isSwitchingTenant } = useAuth();
  const canRead = usePermission(['iam:tenant:read']);
  const adminTenant = !me || me.tenant.tenantType === 'ADMIN';
  const allowed = canRead && adminTenant && !isSwitchingTenant;
  // A new trusted session must never reuse tenant labels or in-flight responses.
  const contextKey = JSON.stringify([sessionVersion, me?.app?.appId, me?.tenant.tenantId, allowed]);
  return <TenantSearch key={contextKey} {...props} allowed={allowed}
    notice={!canRead ? '当前账号没有租户查看权限，无法选择租户。'
      : !adminTenant ? '租户选择仅支持管理租户。' : '切换租户中，请稍候。'} />;
}

function TenantSearch({ value = [], onChange, id, 'aria-label': ariaLabel, disabled, multiple = true,
  allowed, notice }: Props & { allowed: boolean; notice: string }) {
  const requests = useRequestEpoch();
  const [keyword, setKeyword] = useState('');
  const [items, setItems] = useState<IamTenantCandidate[]>([]);
  const [labels, setLabels] = useState<Record<string, IamTenantCandidate | null>>({});
  const [pageNo, setPageNo] = useState(1);
  const [hasNext, setHasNext] = useState(false);
  const [loading, setLoading] = useState(false);
  const [hydrating, setHydrating] = useState(false);
  const [error, setError] = useState<string>();
  const [denied, setDenied] = useState(false);
  const [retry, setRetry] = useState(0);
  const requestVersion = useRef(0);
  const mounted = useRef(true);
  const busy = useRef(false);
  const hydrated = useRef(new Set<string>());
  const selectedKey = JSON.stringify(value);

  useEffect(() => {
    mounted.current = true;
    return () => { mounted.current = false; requestVersion.current += 1; };
  }, []);

  function reportError(caught: unknown) {
    if (caught instanceof ApiError && (caught.kind === 'permission' || caught.kind === 'auth')) setDenied(true);
    setError(caught instanceof Error ? caught.message : '租户加载失败，请重试。');
  }

  useEffect(() => {
    if (!allowed || denied) return undefined;
    const version = ++requestVersion.current;
    setItems([]);
    setHasNext(false);
    setPageNo(1);
    setLoading(true);
    busy.current = true;
    const timer = window.setTimeout(() => {
      void searchManagedTenantCandidates({ keyword: keyword.trim() || undefined, pageNo: 1, pageSize: PAGE_SIZE })
        .then((page) => {
          if (!mounted.current || version !== requestVersion.current) return;
          setItems(page.items);
          setHasNext(page.hasNext);
          setLabels((previous) => ({ ...previous, ...Object.fromEntries(page.items.map((item) => [item.tenantId, item])) }));
          setError(undefined);
        }).catch((caught: unknown) => {
          if (mounted.current && version === requestVersion.current) reportError(caught);
        }).finally(() => {
          if (mounted.current && version === requestVersion.current) { setLoading(false); busy.current = false; }
        });
    }, keyword ? 250 : 0);
    return () => { window.clearTimeout(timer); requestVersion.current += 1; };
  }, [allowed, denied, keyword, retry]);

  useEffect(() => {
    if (!allowed || denied) return undefined;
    const selected: string[] = JSON.parse(selectedKey);
    const missing = [...new Set(selected)].filter((tenantId) => !hydrated.current.has(tenantId));
    if (!missing.length) { setHydrating(false); return undefined; }
    let active = true;
    setHydrating(true);
    void (async () => {
      for (let start = 0; start < missing.length; start += HYDRATION_SIZE) {
        const ids = missing.slice(start, start + HYDRATION_SIZE);
        const page = await searchManagedTenantCandidates({ ids, pageNo: 1, pageSize: HYDRATION_SIZE });
        if (!active || !mounted.current) return;
        const resolved = new Map(page.items.map((item) => [item.tenantId, item]));
        setLabels((previous) => ({ ...previous, ...Object.fromEntries(ids.map((tenantId) => [tenantId, resolved.get(tenantId) ?? null])) }));
        ids.forEach((tenantId) => hydrated.current.add(tenantId));
      }
    })().catch((caught: unknown) => { if (active && mounted.current) reportError(caught); })
      .finally(() => { if (active && mounted.current) setHydrating(false); });
    return () => { active = false; };
  }, [allowed, denied, selectedKey, retry]);

  async function loadMore() {
    if (busy.current || !hasNext || !allowed || denied) return;
    const isCurrent = requests.begin('loadMore');
    const version = requestVersion.current;
    busy.current = true;
    setLoading(true);
    try {
      const page = await searchManagedTenantCandidates({ keyword: keyword.trim() || undefined, pageNo: pageNo + 1, pageSize: PAGE_SIZE });
      if (!isCurrent()) return;
      if (!mounted.current || version !== requestVersion.current) return;
      setItems((previous) => [...new Map([...previous, ...page.items].map((item) => [item.tenantId, item])).values()]);
      setLabels((previous) => ({ ...previous, ...Object.fromEntries(page.items.map((item) => [item.tenantId, item])) }));
      setPageNo((previous) => previous + 1);
      setHasNext(page.hasNext);
      setError(undefined);
    } catch (caught) {
      if (!isCurrent()) return;
      if (mounted.current && version === requestVersion.current) reportError(caught);
    } finally {
      if (isCurrent()) {
      if (mounted.current && version === requestVersion.current) { busy.current = false; setLoading(false); }

      }
    }
  }

  const label = (tenantId: string) => {
    const candidate = labels[tenantId];
    if (candidate) return `${candidate.tenantName} · ${candidate.tenantCode}${candidate.available ? '' : '（不可用）'}`;
    return candidate === null ? `租户 ${tenantId}（不可用或无权查看）` : `租户 ${tenantId}（名称加载中）`;
  };
  const selected = value.map((tenantId) => ({ value: tenantId, label: label(tenantId) }));
  return <Space direction="vertical" size={4} style={{ width: '100%' }}>
    <Select id={id} aria-label={ariaLabel} style={{ width: '100%' }} mode={multiple ? 'multiple' : undefined}
      showSearch allowClear labelInValue filterOption={false} searchValue={keyword} onSearch={setKeyword}
      placeholder="搜索租户名称或编码" disabled={disabled || !allowed || denied} loading={loading || hydrating}
      value={multiple ? selected : selected[0]}
      options={items.map((item) => ({ value: item.tenantId, label: `${item.tenantName} · ${item.tenantCode}${item.available ? '' : '（不可用）'}`, disabled: !item.available }))}
      onChange={(next) => {
        const values = next ? (Array.isArray(next) ? next : [next]) : [];
        onChange?.(values.map((item) => item.value));
        setKeyword('');
      }}
      notFoundContent={loading ? <Spin size="small" /> : '没有匹配的租户'}
      popupRender={(menu) => <>{menu}{hasNext && <Button type="link" block loading={loading}
        onMouseDown={(event) => event.preventDefault()} onClick={() => void loadMore()}>加载更多租户</Button>}</>} />
    {!allowed && <Typography.Text type="secondary">{notice}</Typography.Text>}
    {denied && <Typography.Text type="secondary">当前会话没有租户查看权限，请刷新权限后再试。</Typography.Text>}
    {error && <Alert type="error" showIcon message={error} action={!denied && <Button size="small"
      onClick={() => { setError(undefined); setRetry((previous) => previous + 1); }}>重试加载租户</Button>} />}
  </Space>;
}
