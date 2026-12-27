import { formatDateTime } from '../../shared/utils/dateTime';
import { ConsolePageHeader } from '../../shared/design/ConsolePageHeader';
import { FilterPanel } from '../../shared/design/FilterPanel';
import { useConfirmAction } from '../../shared/design/useFeedback';
import { usePageFeedback } from '../../shared/design/usePageFeedback';
import { useSubmissionLock } from '../../shared/hooks/useSubmissionLock';
import { useRequestEpoch } from '../../shared/hooks/useRequestEpoch';
import { DeleteOutlined, EditOutlined, PlusOutlined, ReloadOutlined } from '@ant-design/icons';
import { Button, Form, Input, Space, Tag } from 'antd';
import type { ColumnsType } from 'antd/es/table';
import { useCallback, useEffect, useMemo, useState } from 'react';

import type {
  ManagedFunctionRouteSummary,
  PublishManagedFunctionRoutePayload
} from '../../entities/managed-function/types';
import { ManagedFunctionRoutePublishDrawer } from '../../features/managed-function/route/ManagedFunctionRoutePublishDrawer';
import { PermissionGate } from '../../features/permissions/PermissionGate';
import { usePermissionRequirement } from '../../features/permissions/usePermission';
import { ApiError } from '../../shared/api/httpClient';
import {
  deleteManagedFunctionRoute,
  listManagedFunctionRoutes,
  publishManagedFunctionRoute
} from '../../shared/api/managedFunctionApi';
import { DataTableShell } from '../../shared/ui/DataTableShell/DataTableShell';

type Filters = {
  functionCode?: string;
};

type RouteRow = ManagedFunctionRouteSummary & { id: string };

type DrawerState =
  | { open: false }
  | { open: true; mode: 'create'; functionCode: null }
  | { open: true; mode: 'edit'; functionCode: string };

export function ManagedFunctionRoutesPage() {
  const handlePublishLock = useSubmissionLock();
  const handleDeleteLock = useSubmissionLock();
  const confirm = useConfirmAction();
  const requests = useRequestEpoch();
  const { message, feedbackError } = usePageFeedback();
  const [form] = Form.useForm<Filters>();
  const [filters, setFilters] = useState<Filters>({});
  const [routes, setRoutes] = useState<ManagedFunctionRouteSummary[]>([]);
  const [loading, setLoading] = useState(false);
  const [listError, setListError] = useState<string>();
  const [drawer, setDrawer] = useState<DrawerState>({ open: false });
  const canPublish = usePermissionRequirement({
    permissions: ['managed-function:route:publish']
  });
  const canDelete = usePermissionRequirement({
    permissions: ['managed-function:route:delete']
  });

  const load = useCallback(async () => {
    const isCurrent = requests.begin('load');
    setLoading(true);
    setListError(undefined);
    try {
      const response = await listManagedFunctionRoutes();
      if (!isCurrent()) return;
      setRoutes(response);
    } catch (error) {
      if (!isCurrent()) return;
      setRoutes([]);
      setListError(resolveErrorMessage(error, '受控函数路由加载失败'));
    } finally {
      if (isCurrent()) {
      setLoading(false);

      }
    }
  }, [requests, ]);

  useEffect(() => {
    void load();
  }, [load]);

  const filtered = useMemo(() => {
    const keyword = filters.functionCode?.trim().toLowerCase();
    if (!keyword) {
      return routes;
    }
    return routes.filter((route) => route.functionCode.toLowerCase().includes(keyword));
  }, [filters.functionCode, routes]);

  const rows: RouteRow[] = filtered.map((route) => ({
    ...route,
    id: `${route.metadataScope}:${route.functionCode}`
  }));

  function resetFilters() {
    form.resetFields();
    setFilters({});
  }

  async function handlePublish(functionCode: string, payload: PublishManagedFunctionRoutePayload) {
    return handlePublishLock.run(async () => {
    await publishManagedFunctionRoute(functionCode, payload);

    });
  }

  function confirmDelete(route: ManagedFunctionRouteSummary) {
    void confirm({
      title: `删除路由“${route.functionCode}”？`,
      content: `将删除此${routeScopeLabel(route.metadataScope)}路由及其全部目标，不可恢复。`,
      okText: '删除路由',
      danger: true,
      canRetry: error => !(error instanceof ApiError && error.status === 409),
      getErrorMessage: error => error instanceof ApiError && error.status === 409
        ? '路由已被他人更新，请取消后刷新列表。'
        : resolveErrorMessage(error, '路由删除失败，请重试。'),
      onConfirm: () => handleDeleteLock.run(async () => {
        const isCurrent = requests.begin('delete');
        if (!isCurrent()) return;
        await deleteManagedFunctionRoute(route.functionCode, route.versionNo);
        if (!isCurrent()) return;
        message.success('路由已删除');
        await load();
      })
    });
  }

  const columns: ColumnsType<RouteRow> = [
    {
      title: '函数编码',
      dataIndex: 'functionCode',
      key: 'functionCode',
      width: 280
    },
    {
      title: '路由配置版本',
      dataIndex: 'routeConfigVersion',
      key: 'routeConfigVersion',
      width: 180
    },
    {
      title: '作用域',
      dataIndex: 'metadataScope',
      key: 'metadataScope',
      width: 140,
      render: (metadataScope: RouteRow['metadataScope']) => (
        <Tag color={metadataScope === 'GLOBAL' ? 'gold' : 'blue'}>{routeScopeLabel(metadataScope)}</Tag>
      )
    },
    {
      title: '修订号',
      dataIndex: 'versionNo',
      key: 'versionNo',
      width: 120
    },
    {
      title: '更新时间',
      dataIndex: 'updatedAt',
      key: 'updatedAt',
      width: 220, render: formatDateTime
    },
    {
      title: '操作',
      key: 'actions',
      fixed: 'right',
      width: 200,
      render: (_, record) => (
        <Space size={0}>
          <PermissionGate permissions={['managed-function:route:read']}>
            <Button
              type="link"
              icon={<EditOutlined />}
              aria-label={canPublish ? `编辑 ${record.functionCode}` : `查看 ${record.functionCode}`}
              onClick={() => setDrawer({ open: true, mode: 'edit', functionCode: record.functionCode })}
            >
              {canPublish ? '编辑' : '查看'}
            </Button>
          </PermissionGate>
          {canDelete ? (
            <PermissionGate permissions={['managed-function:route:delete']}>
              <Button
                type="link"
                danger
                icon={<DeleteOutlined />}
                disabled={handleDeleteLock.pending}
                aria-label={`删除 ${record.functionCode}`}
                onClick={() => confirmDelete(record)}
              >
                删除
              </Button>
            </PermissionGate>
          ) : null}
        </Space>
      )
    }
  ];

  return <>{feedbackError}{(
    <Space direction="vertical" size={16} style={{ width: '100%' }}>
      <ConsolePageHeader
        title="受控函数路由"
        description="支持全局共享或 App 共享的 functionCode 路由。"
        primaryAction={canPublish && (
          <PermissionGate permissions={['managed-function:route:publish']}>
            <Button type="primary" icon={<PlusOutlined />} aria-label="新建路由"
              onClick={() => setDrawer({ open: true, mode: 'create', functionCode: null })}>
              新建路由
            </Button>
          </PermissionGate>
        )}
      />
      <FilterPanel applied={{ 函数编码: filters.functionCode }} onClear={resetFilters}>
        <Form name="function-route-search"
          scrollToFirstError={{ focus: true }} form={form}
          layout="inline"
          onFinish={(values) => setFilters({ functionCode: values.functionCode?.trim() || undefined })}
        >
          <Form.Item name="functionCode" label="函数编码">
            <Input allowClear placeholder="external.site-operation" style={{ width: 260 }} />
          </Form.Item>
          <Form.Item>
            <Space>
              <Button type="primary" htmlType="submit" aria-label="筛选路由">筛选</Button>
              <Button onClick={resetFilters}>重置</Button>
              <Button aria-label="刷新路由列表" loading={loading} icon={<ReloadOutlined />} onClick={() => void load()}>
                刷新
              </Button>
            </Space>
          </Form.Item>
        </Form>
      </FilterPanel>

      <DataTableShell
        recordLayout={{ title: 'functionCode', status: 'metadataScope', fields: ['routeConfigVersion', 'updatedAt'] }}
        ariaLabel="路由列表" hasActiveFilters={Boolean(filters.functionCode)}
        error={listError}
        onRetry={() => void load()}
        columns={columns}
        dataSource={rows}
        loading={loading}
        scrollX={1120}
      />

      <ManagedFunctionRoutePublishDrawer
        open={drawer.open}
        mode={drawer.open ? drawer.mode : 'edit'}
        functionCode={drawer.open ? drawer.functionCode : null}
        canPublish={canPublish}
        onClose={() => setDrawer({ open: false })}
        onRefresh={() => {
          void load();
        }}
        onPublish={handlePublish}
      />
    </Space>
  )}</>;
}

function routeScopeLabel(metadataScope: RouteRow['metadataScope']): string {
  return metadataScope === 'GLOBAL' ? '全局共享' : 'App 共享';
}

function resolveErrorMessage(error: unknown, fallback: string) {
  if (error instanceof ApiError && error.message) {
    return error.message;
  }
  if (error instanceof Error && error.message) {
    return error.message;
  }
  return fallback;
}
