import { useConsoleTab } from '../../shared/hooks/useConsoleTab';
import { formatDateTime } from '../../shared/utils/dateTime';
import { ConsoleTabs } from '../../shared/design/ConsoleTabs';
import { ConsolePageHeader } from '../../shared/design/ConsolePageHeader';
import { FilterPanel } from '../../shared/design/FilterPanel';
import { Link } from 'react-router-dom';
import { HttpProfileSelect } from '../../features/http-profiles/HttpProfileSelect';
import { useEditorInteraction } from '../../shared/hooks/useEditorInteraction';
import { useSubmissionLock } from '../../shared/hooks/useSubmissionLock';
import { useRequestEpoch } from '../../shared/hooks/useRequestEpoch';
import { usePageFeedback } from '../../shared/design/usePageFeedback';

import {
  CheckCircleOutlined,
  EditOutlined,
  PauseCircleOutlined,
  PlayCircleOutlined,
  PlusOutlined,
  SearchOutlined
} from '@ant-design/icons';
import { Alert,
  Button,
  Descriptions,
  Form,
  Input,
  InputNumber,
  Modal,
  Popconfirm,
  Select,
  Space,
  Typography} from 'antd';
import type { ColumnsType } from 'antd/es/table';
import { useCallback, useEffect, useRef, useState } from 'react';

import type {
  ScheduledTaskClusterPolicy,
  ScheduledTaskDefinition,
  ScheduledTaskDefinitionScope,
  ScheduledTaskExecutionMode,
  ScheduledTaskExternalSyncStatus,
  ScheduledTaskSchedule,
  ScheduledTaskSchedulePayload,
  ScheduledTaskScheduleStatus,
  ScheduledTaskSchedulerType,
  ScheduledTaskTriggerRecord,
  ScheduledTaskTriggerStatus,
  ScheduledTaskTriggerType
} from '../../entities/scheduled-task/types';
import { PermissionGate } from '../../features/permissions/PermissionGate';
import {
  activateScheduledTaskDefinition,
  createScheduledTaskSchedule,
  disableScheduledTaskDefinition,
  disableScheduledTaskSchedule,
  enableScheduledTaskSchedule,
  listScheduledTaskDefinitions,
  listScheduledTaskSchedules,
  listScheduledTaskTriggers,
  syncScheduledTaskSchedule,
  triggerScheduledTaskSchedule,
  updateScheduledTaskSchedule,
  updateScheduledTaskDefinitionScope
} from '../../shared/api/scheduledTaskApi';
import { ApiError } from '../../shared/api/httpClient';
import type { PageResult } from '../../shared/api/pageTypes';
import { executionScopeLabels } from '../../shared/constants/status';
import { usePaginationState } from '../../shared/hooks/usePaginationState';
import type { ExecutionScope } from '../../shared/types/executionScope';
import { DataTableShell } from '../../shared/ui/DataTableShell/DataTableShell';
import type { JsonObjectEditorHandle } from '../../shared/ui/JsonEditor/JsonObjectEditor';
import { JsonObjectEditor } from '../../shared/ui/JsonEditor/JsonObjectEditor';
import { StatusTag } from '../../shared/ui/StatusTag/StatusTag';

type ScheduleFilters = {
  keyword?: string;
  enabled?: boolean;
  schedulerType?: ScheduledTaskSchedulerType;
  definitionCode?: string;
};

type TriggerFilters = {
  scheduleId?: string;
  status?: ScheduledTaskTriggerStatus;
};

type ScheduleFormValues = {
  definitionId: string;
  scheduleCode: string;
  scheduleName: string;
  schedulerType: ScheduledTaskSchedulerType;
  clusterPolicy: ScheduledTaskClusterPolicy;
  executionMode: ScheduledTaskExecutionMode;
  triggerType: ScheduledTaskTriggerType;
  cronExpression?: string;
  fixedDelaySeconds?: number;
  fixedRateSeconds?: number;
  timezone: string;
  httpEndpointProfileId?: string;
};



type ScheduleAction = 'save' | 'enable' | 'disable' | 'sync' | 'trigger';
type DefinitionAction = 'activate-definition' | 'disable-definition' | 'scope';
type ViewingScheduleDetail = {
  record: ScheduledTaskTriggerRecord;
  schedule?: ScheduledTaskSchedule;
};
type ViewingDefinitionDetail = {
  schedule: ScheduledTaskSchedule;
  definition?: ScheduledTaskDefinition;
};

const emptySchedulePage: PageResult<ScheduledTaskSchedule> = {
  items: [],
  total: 0,
  pageNo: 1,
  pageSize: 20,
  totalPages: 0,
  hasNext: false
};

const emptyTriggerPage: PageResult<ScheduledTaskTriggerRecord> = {
  items: [],
  total: 0,
  pageNo: 1,
  pageSize: 20,
  totalPages: 0,
  hasNext: false
};

const schedulerTypeLabels: Record<ScheduledTaskSchedulerType, string> = {
  SPRING: 'Spring',
  XXL_JOB: 'XXLJob',
  ELASTIC_JOB: 'ElasticJob'
};

const clusterPolicyLabels: Record<ScheduledTaskClusterPolicy, string> = {
  SINGLETON: '单节点',
  BROADCAST: '广播'
};

const executionModeLabels: Record<ScheduledTaskExecutionMode, string> = {
  ASYNC_JOB: '异步任务',
  DIRECT: '直接执行'
};

const triggerTypeLabels: Record<ScheduledTaskTriggerType, string> = {
  CRON: 'Cron',
  FIXED_DELAY: '固定延迟',
  FIXED_RATE: '固定频率',
  MANUAL: '手动'
};

const scheduleStatusLabels: Record<ScheduledTaskScheduleStatus, string> = {
  ENABLED: '启用',
  DISABLED: '停用'
};

const externalSyncStatusLabels: Record<ScheduledTaskExternalSyncStatus, string> = {
  NOT_SYNCED: '未同步',
  SYNCED: '已同步',
  FAILED: '同步失败',
  DISABLED: '已停用'
};

const triggerStatusLabels: Record<ScheduledTaskTriggerStatus, string> = {
  RUNNING: '运行中',
  SUCCEEDED: '成功',
  FAILED: '失败',
  SKIPPED: '跳过'
};
const taskKindLabels: Record<ScheduledTaskDefinition['taskKind'], string> = {
  CODE: '代码任务',
  HTTP_CALLBACK: 'HTTP 回调'
};

const definitionScopeLabels = {
  global: '全局任务',
  tenant: '租户任务'
} as const;
const tableLinkButtonStyle = { height: 'auto', padding: 0, fontWeight: 600 };

export function ScheduledTasksPage() {
  const submitScheduleLock = useSubmissionLock();
  const changeScheduleStatusLock = useSubmissionLock();
  const triggerScheduleLock = useSubmissionLock();
  const syncScheduleLock = useSubmissionLock();
  const changeDefinitionStatusLock = useSubmissionLock();
  const requests = useRequestEpoch();
  const { message, feedbackError } = usePageFeedback();
  const [scheduleFilterForm] = Form.useForm<ScheduleFilters>();
  const [triggerFilterForm] = Form.useForm<TriggerFilters>();
  const [scheduleForm] = Form.useForm<ScheduleFormValues>();
  const [editingDefinitionScope, setEditingDefinitionScope] = useState<ScheduledTaskDefinition | null>(null);
  const [definitionScope, setDefinitionScope] = useState<ScheduledTaskDefinitionScope>('GLOBAL');
  const [definitions, setDefinitions] = useState<ScheduledTaskDefinition[]>([]);
  const [scheduleFilters, setScheduleFilters] = useState<ScheduleFilters>({});
  const [triggerFilters, setTriggerFilters] = useState<TriggerFilters>({});
  const [schedulePage, setSchedulePage] = useState<PageResult<ScheduledTaskSchedule>>(emptySchedulePage);
  const [triggerPage, setTriggerPage] = useState<PageResult<ScheduledTaskTriggerRecord>>(emptyTriggerPage);
  const [referenceLoading, setReferenceLoading] = useState(true);
  const [referenceError, setReferenceError] = useState<string>();
  const [activeTab, setActiveTab] = useConsoleTab<string>(['definitions', 'schedules', 'triggers'], 'schedules');
  const [scheduleLoading, setScheduleLoading] = useState(true);
  const [scheduleError, setScheduleError] = useState<string>();
  const [triggerLoading, setTriggerLoading] = useState(true);
  const [triggerError, setTriggerError] = useState<string>();
  const [scheduleModalOpen, setScheduleModalOpen] = useState(false);
  const [editingSchedule, setEditingSchedule] = useState<ScheduledTaskSchedule | null>(null);
  const [viewingScheduleDetail, setViewingScheduleDetail] = useState<ViewingScheduleDetail | null>(null);
  const [viewingDefinitionDetail, setViewingDefinitionDetail] = useState<ViewingDefinitionDetail | null>(null);
  const [parameters, setParameters] = useState<Record<string, unknown>>({});
  const [action, setAction] = useState<{ type: ScheduleAction; scheduleId?: string } | null>(null);
  const [definitionAction, setDefinitionAction] =
    useState<{ type: DefinitionAction; definitionId: string } | null>(null);
  const parametersEditorRef = useRef<JsonObjectEditorHandle>(null);
  const schedulePagination = usePaginationState();
  const triggerPagination = usePaginationState();
  const selectedTriggerType = Form.useWatch('triggerType', scheduleForm);
  const selectedDefinitionId = Form.useWatch('definitionId', scheduleForm);
  const selectedDefinition = definitions.find((definition) => definition.id === selectedDefinitionId);
  const definitionScopeEditor = useEditorInteraction({
    open: editingDefinitionScope !== null,
    identity: editingDefinitionScope?.id,
    onClose: () => setEditingDefinitionScope(null)
  });

  const loadReferences = useCallback(async () => {
    const isCurrent = requests.begin('loadReferences');
    setReferenceLoading(true);
    setReferenceError(undefined);
    try {
      const definitionList = await listScheduledTaskDefinitions();
      if (!isCurrent()) return;
      setDefinitions(definitionList);
    } catch {
      if (!isCurrent()) return;
      setReferenceError('任务模板加载失败');
      setDefinitions([]);
    } finally {
      if (isCurrent()) setReferenceLoading(false);
    }
  }, [requests]);

  const loadSchedules = useCallback(async () => {
    const isCurrent = requests.begin('loadSchedules');
    setScheduleLoading(true);
    setScheduleError(undefined);
    try {
      const response = await listScheduledTaskSchedules({
        ...schedulePagination.pageQuery,
        ...scheduleFilters
      });
      if (!isCurrent()) return;
      setSchedulePage(response);
    } catch {
      if (!isCurrent()) return;
      setScheduleError('运行计划加载失败');
      setSchedulePage({
        ...emptySchedulePage,
        pageNo: schedulePagination.pageQuery.pageNo,
        pageSize: schedulePagination.pageQuery.pageSize
      });
    } finally {
      if (isCurrent()) {
      setScheduleLoading(false);

      }
    }
  }, [requests, scheduleFilters, schedulePagination.pageQuery]);

  const loadTriggers = useCallback(async () => {
    const isCurrent = requests.begin('loadTriggers');
    setTriggerLoading(true);
    setTriggerError(undefined);
    try {
      const response = await listScheduledTaskTriggers({
        ...triggerPagination.pageQuery,
        ...triggerFilters
      });
      if (!isCurrent()) return;
      setTriggerPage(response);
    } catch {
      if (!isCurrent()) return;
      setTriggerError('触发记录加载失败');
      setTriggerPage({
        ...emptyTriggerPage,
        pageNo: triggerPagination.pageQuery.pageNo,
        pageSize: triggerPagination.pageQuery.pageSize
      });
    } finally {
      if (isCurrent()) {
      setTriggerLoading(false);

      }
    }
  }, [requests, triggerFilters, triggerPagination.pageQuery]);

  useEffect(() => {
    void loadReferences();
  }, [loadReferences]);

  useEffect(() => {
    void loadSchedules();
  }, [loadSchedules]);

  useEffect(() => {
    if (activeTab !== 'triggers') return;
    void loadTriggers();
    return () => requests.invalidate('loadTriggers');
  }, [activeTab, loadTriggers, requests]);

  function handleScheduleSearch(values: ScheduleFilters) {
    setScheduleFilters(normalizeScheduleFilters(values));
    schedulePagination.setPage(1);
  }

  function handleScheduleReset() {
    scheduleFilterForm.resetFields();
    setScheduleFilters({});
    schedulePagination.setPage(1);
  }

  function handleTriggerSearch(values: TriggerFilters) {
    setTriggerFilters({
      scheduleId: normalize(values.scheduleId),
      status: values.status
    });
    triggerPagination.setPage(1);
  }

  function handleTriggerReset() {
    triggerFilterForm.resetFields();
    setTriggerFilters({});
    triggerPagination.setPage(1);
  }

  function openCreateModal() {
    const firstDefinition = definitions[0];
    const values: ScheduleFormValues = {
      definitionId: firstDefinition?.id ?? '',
      scheduleCode: '',
      scheduleName: '',
      schedulerType: 'SPRING',
      clusterPolicy: 'SINGLETON',
      executionMode: firstDefinition?.defaultExecutionMode ?? 'ASYNC_JOB',
      triggerType: 'CRON',
      cronExpression: '0 0 3 * * *',
      timezone: 'Asia/Hong_Kong'
    };
    setEditingSchedule(null);
    setParameters({});
    scheduleForm.setFieldsValue(values);
    setScheduleModalOpen(true);
  }

  function openEditModal(schedule: ScheduledTaskSchedule) {
    setEditingSchedule(schedule);
    const definition = findDefinitionForSchedule(schedule, definitions);
    const editableParameters = { ...schedule.parameters };
    if (definition?.taskKind === 'HTTP_CALLBACK') delete editableParameters.profileId;
    setParameters(editableParameters);
    scheduleForm.setFieldsValue({
      definitionId: schedule.definitionId,
      scheduleCode: schedule.scheduleCode,
      scheduleName: schedule.scheduleName,
      schedulerType: schedule.schedulerType,
      clusterPolicy: schedule.clusterPolicy,
      executionMode: schedule.executionMode,
      triggerType: schedule.triggerType,
      cronExpression: schedule.cronExpression,
      fixedDelaySeconds: schedule.fixedDelaySeconds,
      fixedRateSeconds: schedule.fixedRateSeconds,
      timezone: schedule.timezone,
      httpEndpointProfileId: schedule.httpEndpointProfileId
    });
    setScheduleModalOpen(true);
  }

  function closeScheduleModal() {
    setScheduleModalOpen(false);
    setEditingSchedule(null);
    setParameters({});
    scheduleForm.resetFields();
  }







  async function submitSchedule(values: ScheduleFormValues) {
    return submitScheduleLock.run(async () => {
    let nextParameters: Record<string, unknown>;
    try {
      nextParameters = parametersEditorRef.current?.validate() ?? parameters;
    } catch {
      return;
    }
    const payload = toSchedulePayload(values, nextParameters);
    setAction({ type: 'save', scheduleId: editingSchedule?.id });
    try {
      if (editingSchedule) {
        await updateScheduledTaskSchedule(editingSchedule.id, payload);
        message.success('运行计划已更新');
      } else {
        await createScheduledTaskSchedule(payload);
        message.success('运行计划已新增');
      }
      closeScheduleModal();
      await loadSchedules();
    } catch (failure) {
      message.error('运行计划保存失败');

      throw failure;
    } finally {
      setAction(null);
    }

    });
  }

  async function changeScheduleStatus(schedule: ScheduledTaskSchedule, enabled: boolean) {
    return changeScheduleStatusLock.run(async () => {
    setAction({ type: enabled ? 'enable' : 'disable', scheduleId: schedule.id });
    try {
      if (enabled) {
        await enableScheduledTaskSchedule(schedule.id);
        message.success('运行计划已启用');
      } else {
        await disableScheduledTaskSchedule(schedule.id);
        message.success('运行计划已停用');
      }
      await loadSchedules();
    } catch {
      message.error(enabled ? '运行计划启用失败' : '运行计划停用失败');
    } finally {
      setAction(null);
    }

    });
  }

  async function triggerSchedule(schedule: ScheduledTaskSchedule) {
    return triggerScheduleLock.run(async () => {
    setAction({ type: 'trigger', scheduleId: schedule.id });
    try {
      await triggerScheduledTaskSchedule(schedule.id);
      message.success('手动触发已提交');
      await loadSchedules();
    } catch {
      message.error('手动触发失败');
    } finally {
      setAction(null);
    }

    });
  }

  async function syncSchedule(schedule: ScheduledTaskSchedule) {
    return syncScheduleLock.run(async () => {
    setAction({ type: 'sync', scheduleId: schedule.id });
    try {
      const syncedSchedule = await syncScheduledTaskSchedule(schedule.id);
      if (syncedSchedule.externalSchedulerSyncStatus === 'FAILED') {
        message.error('外部调度同步失败');
      } else if (isExternalSyncComplete(syncedSchedule)) {
        message.success('外部调度已同步');
      } else {
        message.warning('外部调度仍未同步');
      }
      await loadSchedules();
    } catch {
      message.error('外部调度同步失败');
    } finally {
      setAction(null);
    }

    });
  }

  async function changeDefinitionStatus(definition: ScheduledTaskDefinition, enabled: boolean) {
    return changeDefinitionStatusLock.run(async () => {
    setDefinitionAction({
      type: enabled ? 'activate-definition' : 'disable-definition',
      definitionId: definition.id
    });
    try {
      if (enabled) {
        await activateScheduledTaskDefinition(definition.id);
        message.success('任务模板已启用');
      } else {
        await disableScheduledTaskDefinition(definition.id);
        message.success('任务模板已停用');
      }
      await loadReferences();
    } catch {
      message.error(enabled ? '任务模板启用失败' : '任务模板停用失败');
    } finally {
      setDefinitionAction(null);
    }

    });
  }





  async function saveDefinitionScope() {
    return definitionScopeEditor.submit(async (isCurrent) => {
      if (!editingDefinitionScope) return;
      try {
        await updateScheduledTaskDefinitionScope(editingDefinitionScope.id, definitionScope, editingDefinitionScope.versionNo);
        if (!isCurrent()) return;
        definitionScopeEditor.markClean();
        setEditingDefinitionScope(null);
        message.success('任务定义作用域已更新');
        await loadReferences();
      } catch (error) {
        if (!isCurrent()) return;
        const failure = error instanceof ApiError && error.code === 'SCHEDULED_TASK_DEFINITION_USED_BY_OTHER_APPS'
          ? '该定义仍被其他 App 的运行计划引用，无法收回到当前 App'
          : error instanceof ApiError && error.code === 'SCHEDULED_TASK_DEFINITION_CONFLICT'
            ? '任务定义已更新，请刷新后重试'
            : '任务定义作用域更新失败';
        definitionScopeEditor.setError(failure);
        message.error(failure);
      }
    });
  }

  function openScheduleDetail(record: ScheduledTaskTriggerRecord) {
    setViewingScheduleDetail({
      record,
      schedule: findScheduleForTrigger(record, schedulePage.items)
    });
  }

  function closeScheduleDetail() {
    setViewingScheduleDetail(null);
  }

  function openDefinitionDetail(schedule: ScheduledTaskSchedule) {
    setViewingDefinitionDetail({
      schedule,
      definition: findDefinitionForSchedule(schedule, definitions)
    });
  }

  function closeDefinitionDetail() {
    setViewingDefinitionDetail(null);
  }

  const scheduleColumns: ColumnsType<ScheduledTaskSchedule> = [
    {
      title: '运行计划',
      key: 'schedule',
      width: 230,
      render: (_, schedule) => (
        <Space direction="vertical" size={2}>
          <Typography.Text strong>{schedule.scheduleName}</Typography.Text>
          <Typography.Text type="secondary">{schedule.scheduleCode}</Typography.Text>
        </Space>
      )
    },
    {
      title: '任务模板',
      key: 'definition',
      width: 180,
      render: (_, schedule) => {
        const definition = findDefinitionForSchedule(schedule, definitions);
        const definitionName = schedule.definitionName ?? definition?.definitionName ?? schedule.definitionCode;
        const definitionCode = schedule.definitionCode ?? definition?.definitionCode;
        return (
          <Space direction="vertical" size={2}>
            {definitionName ? (
              <Button
                type="link"
                size="small"
                onClick={() => openDefinitionDetail(schedule)}
                style={tableLinkButtonStyle}
              >
                {definitionName}
              </Button>
            ) : (
              <Typography.Text strong>-</Typography.Text>
            )}
            <Typography.Text type="secondary">{definitionCode ?? '-'}</Typography.Text>
          </Space>
        );
      }
    },
    {
      title: '调度',
      key: 'scheduler',
      width: 180,
      render: (_, schedule) => (
        <Space direction="vertical" size={2}>
          <Typography.Text>{schedulerTypeLabels[schedule.schedulerType]}</Typography.Text>
          <Typography.Text type="secondary">{triggerDescription(schedule)}</Typography.Text>
        </Space>
      )
    },
    {
      title: '执行',
      key: 'execution',
      width: 140,
      render: (_, schedule) => (
        <Space direction="vertical" size={2}>
          <Typography.Text>{executionScopeLabels[schedule.executionScope]}</Typography.Text>
          <Typography.Text>{executionModeLabels[schedule.executionMode]}</Typography.Text>
          <Typography.Text type="secondary">{clusterPolicyLabels[schedule.clusterPolicy]}</Typography.Text>
        </Space>
      )
    },
    {
      title: '状态',
      dataIndex: 'status',
      width: 110,
      render: (status: ScheduledTaskScheduleStatus) => (
        <StatusTag tone={status === 'ENABLED' ? 'success' : 'default'}>
          {scheduleStatusLabels[status]}
        </StatusTag>
      )
    },
    {
      title: '外部同步',
      key: 'externalSync',
      width: 210,
      render: (_, schedule) => schedule.schedulerType === 'XXL_JOB' ? (
        <Space direction="vertical" size={2}>
          <StatusTag tone={externalSyncStatusTone(schedule.externalSchedulerSyncStatus)}>
            {externalSyncStatusLabels[schedule.externalSchedulerSyncStatus ?? 'NOT_SYNCED']}
          </StatusTag>
          <Typography.Text type="secondary">
            {schedule.externalSchedulerJobId ? `Job ${schedule.externalSchedulerJobId}` : '-'}
          </Typography.Text>
          <Typography.Text type="secondary">
            {schedule.externalSchedulerSyncedAt ? formatDateTime(schedule.externalSchedulerSyncedAt) : '未同步'}
          </Typography.Text>
          {schedule.externalSchedulerError ? (
            <Typography.Text type="danger">{schedule.externalSchedulerError}</Typography.Text>
          ) : null}
        </Space>
      ) : '-'
    },
    {
      title: '下次触发',
      dataIndex: 'nextTriggerAt',
      width: 180,
      render: (value?: string) => value ? formatDateTime(value) : '-'
    },
    {
      title: '更新时间',
      dataIndex: 'updatedAt',
      width: 180,
      render: (value?: string) => value ? formatDateTime(value) : '-'
    },
    {
      title: '操作',
      key: 'actions',
      fixed: 'right',
      width: 330,
      render: (_, schedule) => (
        <Space size={2} wrap>
          <PermissionGate permissions={['scheduled-task:schedule:write']}>
            <Button type="link" size="small" icon={<EditOutlined />} disabled={referenceLoading || Boolean(referenceError)} onClick={() => openEditModal(schedule)}>
              编辑
            </Button>
          </PermissionGate>
          <PermissionGate permissions={['scheduled-task:schedule:write']}>
            <Popconfirm
              title={`确认${schedule.status === 'ENABLED' ? '停用' : '启用'}该运行计划？`}
              okText={`确认${schedule.status === 'ENABLED' ? '停用' : '启用'}`}
              cancelText="取消"
              onConfirm={() => changeScheduleStatus(schedule, schedule.status !== 'ENABLED')}
            >
              <Button
                type="link"
                size="small"
                danger={schedule.status === 'ENABLED'}
                icon={schedule.status === 'ENABLED' ? <PauseCircleOutlined /> : <CheckCircleOutlined />}
                loading={
                  action?.scheduleId === schedule.id &&
                  (action.type === 'enable' || action.type === 'disable')
                }
              >
                {schedule.status === 'ENABLED' ? '停用' : '启用'}
              </Button>
            </Popconfirm>
          </PermissionGate>
          {schedule.schedulerType === 'XXL_JOB'
              && (schedule.externalSchedulerSyncStatus === 'FAILED'
                || schedule.externalSchedulerSyncStatus === 'NOT_SYNCED') ? (
            <PermissionGate permissions={['scheduled-task:schedule:write']}>
              <Button
                type="link"
                size="small"
                loading={action?.type === 'sync' && action.scheduleId === schedule.id}
                onClick={() => syncSchedule(schedule)}
              >
                重试同步
              </Button>
            </PermissionGate>
          ) : null}
          <PermissionGate permissions={['scheduled-task:schedule:trigger']}>
            <Popconfirm
              title="确认立即触发该运行计划？"
              okText="确认触发"
              cancelText="取消"
              onConfirm={() => triggerSchedule(schedule)}
            >
              <Button
                type="link"
                size="small"
                icon={<PlayCircleOutlined />}
                loading={action?.type === 'trigger' && action.scheduleId === schedule.id}
              >
                触发
              </Button>
            </Popconfirm>
          </PermissionGate>
        </Space>
      )
    }
  ];

  const definitionColumns: ColumnsType<ScheduledTaskDefinition> = [
    {
      title: '任务模板',
      key: 'definition',
      width: 230,
      render: (_, definition) => (
        <Space direction="vertical" size={2}>
          <Typography.Text strong>{definition.definitionName}</Typography.Text>
          <Typography.Text type="secondary">{definition.definitionCode}</Typography.Text>
        </Space>
      )
    },
    {
      title: '类型',
      dataIndex: 'taskKind',
      width: 130,
      render: (taskKind: ScheduledTaskDefinition['taskKind']) =>
        taskKind === 'HTTP_CALLBACK' ? 'HTTP 回调' : '代码任务'
    },
    {
      title: '默认执行',
      dataIndex: 'defaultExecutionMode',
      width: 130,
      render: (mode: ScheduledTaskExecutionMode) => executionModeLabels[mode]
    },
    {
      title: '定义作用域',
      dataIndex: 'metadataScope',
      width: 120,
      render: (scope: ScheduledTaskDefinitionScope) => (
        <StatusTag tone={scope === 'GLOBAL' ? 'processing' : 'default'}>
          {scope === 'GLOBAL' ? '全局' : '当前 App'}
        </StatusTag>
      )
    },
    {
      title: '调度范围',
      dataIndex: 'allowTenantSchedule',
      width: 120,
      render: (allowTenantSchedule: boolean) => (
        <StatusTag tone={allowTenantSchedule ? 'processing' : 'warning'}>
          {allowTenantSchedule ? definitionScopeLabels.tenant : definitionScopeLabels.global}
        </StatusTag>
      )
    },
    {
      title: '状态',
      dataIndex: 'enabled',
      width: 100,
      render: (enabled: boolean) => (
        <StatusTag tone={enabled ? 'success' : 'default'}>{enabled ? '启用' : '停用'}</StatusTag>
      )
    },
    {
      title: '说明',
      dataIndex: 'description',
      render: (description?: string) => description ?? '-'
    },
    {
      title: '操作',
      key: 'actions',
      fixed: 'right',
      width: 210,
      render: (_, definition) => (
        <PermissionGate permissions={['scheduled-task:definition:write']}>
          <Space size={0}>
            <Button type="link" size="small" disabled={definitionScopeEditor.pending}
              onClick={() => void definitionScopeEditor.discard(() => {
                setDefinitionScope(definition.metadataScope);
                setEditingDefinitionScope(definition);
              })}>修改作用域</Button>
            <Popconfirm
              title={`确认${definition.enabled ? '停用' : '启用'}该任务模板？`}
              okText={`确认${definition.enabled ? '停用' : '启用'}`}
              cancelText="取消"
              onConfirm={() => changeDefinitionStatus(definition, !definition.enabled)}
            >
              <Button
                type="link"
                size="small"
                danger={definition.enabled}
                icon={definition.enabled ? <PauseCircleOutlined /> : <CheckCircleOutlined />}
                loading={
                  definitionAction?.definitionId === definition.id &&
                  (definitionAction.type === 'activate-definition' ||
                    definitionAction.type === 'disable-definition')
                }
              >
                {definition.enabled ? '停用' : '启用'}
              </Button>
            </Popconfirm>
          </Space>
        </PermissionGate>
      )
    }
  ];

  const triggerColumns: ColumnsType<ScheduledTaskTriggerRecord> = [
    {
      title: '运行计划',
      key: 'schedule',
      width: 220,
      render: (_, record) => {
        const schedule = findScheduleForTrigger(record, schedulePage.items);
        const scheduleName = record.scheduleName ?? schedule?.scheduleName ?? record.scheduleCode ?? schedule?.scheduleCode;
        const scheduleCode = record.scheduleCode ?? schedule?.scheduleCode;
        return (
          <Space direction="vertical" size={2}>
            {scheduleName ? (
              <Button
                type="link"
                size="small"
                onClick={() => openScheduleDetail(record)}
                style={tableLinkButtonStyle}
              >
                {scheduleName}
              </Button>
            ) : (
              <Typography.Text strong>-</Typography.Text>
            )}
            <Typography.Text type="secondary">{scheduleCode ?? '-'}</Typography.Text>
          </Space>
        );
      }
    },
    {
      title: '执行范围',
      dataIndex: 'executionScope',
      width: 120,
      render: (scope: ExecutionScope) => executionScopeLabels[scope]
    },
    {
      title: '触发方式',
      dataIndex: 'triggerType',
      width: 120,
      render: (triggerType: ScheduledTaskTriggerType) => triggerTypeLabels[triggerType]
    },
    {
      title: '状态',
      dataIndex: 'status',
      width: 110,
      render: (status: ScheduledTaskTriggerStatus) => (
        <StatusTag tone={triggerStatusTone(status)}>{triggerStatusLabels[status]}</StatusTag>
      )
    },
    {
      title: '异步任务',
      dataIndex: 'asyncJobId',
      width: 140,
      render: (asyncJobId?: string) => asyncJobId ?? '-'
    },
    {
      title: '执行节点',
      dataIndex: 'nodeId',
      width: 130,
      render: (nodeId?: string) => nodeId ?? '-'
    },
    {
      title: '触发实例',
      dataIndex: 'fireInstanceKey',
      width: 130,
      render: (fireInstanceKey?: string) => fireInstanceKey ?? '-'
    },
    {
      title: '耗时',
      dataIndex: 'durationMs',
      width: 110,
      render: (durationMs?: number) => durationMs == null ? '-' : `${durationMs} ms`
    },
    {
      title: '开始时间',
      dataIndex: 'startedAt',
      width: 180,
      render: (value?: string) => value ? formatDateTime(value) : '-'
    },
    {
      title: '结果',
      key: 'result',
      render: (_, record) => formatTriggerResult(record)
    }
  ];

    const modalEditor1 = useEditorInteraction({ open: Boolean(scheduleModalOpen), busy: false, onClose: closeScheduleModal });
  const createAction = (
    <PermissionGate permissions={['scheduled-task:schedule:write']}>
      <Button type="primary" icon={<PlusOutlined aria-hidden />} disabled={referenceLoading || !definitions.length} onClick={openCreateModal}>新增计划</Button>
    </PermissionGate>
  );

  return <>{feedbackError}{(
    <Space direction="vertical" size={16} style={{ width: '100%' }}>
      <ConsolePageHeader title="定时任务" primaryAction={activeTab === 'schedules' && createAction} />
      {activeTab === 'schedules' && referenceError && <Alert type="error" showIcon message={referenceError}
        description="暂时无法按模板筛选或编辑计划，可继续查看运行计划。"
        action={<Button onClick={() => void loadReferences()}>重试加载任务模板</Button>} />}
      {activeTab === 'schedules' && !referenceError && !referenceLoading && !definitions.length &&
        <PermissionGate permissions={['scheduled-task:schedule:write']}>
          <Alert type="info" showIcon message="暂无任务模板，暂时无法新增计划。"
            action={<Button onClick={() => void loadReferences()}>刷新任务模板</Button>} />
        </PermissionGate>}
      <ConsoleTabs tabListLabel="定时任务"
        activeKey={activeTab}
        onChange={setActiveTab}
        items={[
          {
            key: 'definitions',
            label: '任务模板',
            children: <DataTableShell<ScheduledTaskDefinition> recordLayout={{ title: 'definition', status: 'enabled', fields: ['taskKind', 'metadataScope'] }}
              ariaLabel="任务模板"
              emptyText="暂无任务模板"
              columns={definitionColumns}
              dataSource={definitions}
              loading={referenceLoading}
              error={referenceError}
              onRetry={() => void loadReferences()}
            />
          },
          {
            key: 'schedules',
            label: '运行计划',
            children: (
              <Space direction="vertical" size={16} style={{ width: '100%' }}>
                {renderScheduleFilters()}
                <DataTableShell<ScheduledTaskSchedule>
                  recordLayout={{
                    title: 'schedule', status: 'status', fields: ['scheduler', 'nextTriggerAt'],
                    groups: [
                      ['scheduler', 'execution'],
                      ['status', 'externalSync'],
                      ['nextTriggerAt', 'updatedAt']
                    ]
                  }}
                  ariaLabel="运行计划"
                  emptyText="暂无运行计划"
                  hasActiveFilters={Object.keys(scheduleFilters).length > 0}
                  onClearFilters={handleScheduleReset}
                  error={scheduleError}
                  onRetry={() => void loadSchedules()}
                  columns={scheduleColumns}
                  dataSource={schedulePage.items}
                  loading={scheduleLoading}
                  pagination={{
                    pageNo: schedulePage.pageNo,
                    pageSize: schedulePage.pageSize,
                    total: schedulePage.total,
                    onChange: schedulePagination.onTablePageChange
                  }}
                />
              </Space>
            )
          },
          {
            key: 'triggers',
            label: '触发记录',
            children: (
              <Space direction="vertical" size={16} style={{ width: '100%' }}>
                {renderTriggerFilters()}
                <DataTableShell<ScheduledTaskTriggerRecord>
                  recordLayout={{ title: 'schedule', status: 'status', fields: ['triggerType', 'startedAt', 'durationMs'] }}
                  ariaLabel="触发记录"
                  emptyText="暂无触发记录"
                  hasActiveFilters={Object.values(triggerFilters).some((value) => value !== undefined)}
                  onClearFilters={handleTriggerReset}
                  error={triggerError}
                  onRetry={() => void loadTriggers()}
                  columns={triggerColumns}
                  dataSource={triggerPage.items}
                  loading={triggerLoading}
                  pagination={{
                    pageNo: triggerPage.pageNo,
                    pageSize: triggerPage.pageSize,
                    total: triggerPage.total,
                    onChange: triggerPagination.onTablePageChange
                  }}
                />
              </Space>
            )
          },
        ]}
      />
      <Modal title="修改任务定义作用域" open={editingDefinitionScope !== null}
        onCancel={() => void definitionScopeEditor.close()} onOk={() => void saveDefinitionScope()}
        maskClosable={!definitionScopeEditor.pending} keyboard={!definitionScopeEditor.pending} closable={!definitionScopeEditor.pending}
        cancelButtonProps={{ disabled: definitionScopeEditor.pending }}
        confirmLoading={definitionScopeEditor.pending} okText="保存" cancelText="取消">
        <Space direction="vertical" style={{ width: '100%' }}>
          {definitionScopeEditor.error ? <Alert type="error" showIcon message={definitionScopeEditor.error} /> : null}
          <Typography.Text>{editingDefinitionScope?.definitionName}</Typography.Text>
          <Select aria-label="定义作用域" disabled={definitionScopeEditor.pending} value={definitionScope}
            onChange={(value) => { setDefinitionScope(value); definitionScopeEditor.markDirty(); }}
            style={{ width: '100%' }} options={[
              { value: 'GLOBAL', label: '全局（所有 App 可用）' },
              { value: 'APP', label: '当前 App（仅当前 App 可用）' }
            ]} />
          <Typography.Text type="secondary">
            定义作用域与执行范围独立；应用执行计划保留真实来源 App，平台执行计划不绑定 App。
            切换为当前 App 时，已有其他 App 的计划引用会阻止保存。
          </Typography.Text>
        </Space>
      </Modal>

      <Modal
        open={Boolean(viewingScheduleDetail)}
        title="运行计划详情"
        onCancel={closeScheduleDetail}
        destroyOnHidden
        footer={[
          <Button key="close" type="primary" onClick={closeScheduleDetail}>关闭</Button>
        ]}
      >
        {viewingScheduleDetail && renderScheduleDetail(viewingScheduleDetail)}
      </Modal>
      <Modal
        open={Boolean(viewingDefinitionDetail)}
        title="任务模板详情"
        onCancel={closeDefinitionDetail}
        destroyOnHidden
        footer={[
          <Button key="close" type="primary" onClick={closeDefinitionDetail}>关闭</Button>
        ]}
      >
        {viewingDefinitionDetail && renderDefinitionDetail(viewingDefinitionDetail)}
      </Modal>
      <Modal maskClosable={!modalEditor1.pending} keyboard={!modalEditor1.pending} closable={!modalEditor1.pending} cancelButtonProps={{ ...({}), disabled: modalEditor1.pending }} confirmLoading={modalEditor1.pending}
        open={scheduleModalOpen}
        title={editingSchedule ? '编辑运行计划' : '新增运行计划'}
        onCancel={() => void modalEditor1.close()}
        destroyOnHidden
        footer={[
          <Button key="cancel" disabled={modalEditor1.pending} onClick={() => void modalEditor1.close()}>取消</Button>,
          <Button
            key="submit"
            type="primary"
            loading={modalEditor1.pending}
            onClick={() => scheduleForm.submit()}
          >
            保存计划
          </Button>
        ]}
      >
      {modalEditor1.error && <Alert type="error" showIcon message={modalEditor1.error} />}
        <Form scrollToFirstError={{ focus: true }} disabled={modalEditor1.pending} onValuesChange={modalEditor1.markDirty} form={scheduleForm} layout="vertical" onFinish={(values) => modalEditor1.submit(async () => { await (submitSchedule)(values); }, scheduleForm)}>
          {editingSchedule && (
            <Form.Item label="执行范围">
              <Typography.Text>{executionScopeLabels[editingSchedule.executionScope]}</Typography.Text>
              {editingSchedule.executionScope === 'APP' && (
                <Typography.Text type="secondary">（来源 App：{editingSchedule.sourceAppId}）</Typography.Text>
              )}
            </Form.Item>
          )}
          <Form.Item label="任务模板" name="definitionId" rules={[{ required: true, message: '请选择任务模板' }]}>
            <Select
              aria-label="任务模板"
              options={definitions.map((definition) => ({
                label: definition.definitionName,
                value: definition.id
              }))}
            />
          </Form.Item>
          <Form.Item label="计划编码" name="scheduleCode" rules={[{ required: true, message: '请输入计划编码' }]}>
            <Input aria-label="计划编码" disabled={(Boolean(editingSchedule)) || modalEditor1.pending} />
          </Form.Item>
          <Form.Item label="计划名称" name="scheduleName" rules={[{ required: true, message: '请输入计划名称' }]}>
            <Input aria-label="计划名称" />
          </Form.Item>
          <Space size={12} style={{ width: '100%' }} align="start">
            <Form.Item label="调度器" name="schedulerType" rules={[{ required: true }]} style={{ flex: 1 }}>
              <Select aria-label="调度器" options={schedulerOptions} />
            </Form.Item>
            <Form.Item label="集群策略" name="clusterPolicy" rules={[{ required: true }]} style={{ flex: 1 }}>
              <Select aria-label="集群策略" options={clusterPolicyOptions} />
            </Form.Item>
          </Space>
          <Space size={12} style={{ width: '100%' }} align="start">
            <Form.Item label="执行模式" name="executionMode" rules={[{ required: true }]} style={{ flex: 1 }}>
              <Select aria-label="执行模式" options={executionOptions} />
            </Form.Item>
            <Form.Item label="触发方式" name="triggerType" rules={[{ required: true }]} style={{ flex: 1 }}>
              <Select aria-label="触发方式" options={triggerOptions.filter((option) => option.value !== 'MANUAL')} />
            </Form.Item>
          </Space>
          <Space size={12} style={{ width: '100%' }} align="start">
            <Form.Item label="时区" name="timezone" rules={[{ required: true, message: '请输入时区' }]} style={{ flex: 1 }}>
              <Input aria-label="时区" />
            </Form.Item>
            <span style={{ flex: 1 }} />
          </Space>
          {selectedTriggerType === 'FIXED_DELAY' ? (
            <Form.Item
              label="固定延迟秒数"
              name="fixedDelaySeconds"
              rules={[{ required: true, message: '请输入固定延迟秒数' }]}
            >
              <InputNumber aria-label="固定延迟秒数" min={1} precision={0} style={{ width: '100%' }} />
            </Form.Item>
          ) : selectedTriggerType === 'FIXED_RATE' ? (
            <Form.Item
              label="固定频率秒数"
              name="fixedRateSeconds"
              rules={[{ required: true, message: '请输入固定频率秒数' }]}
            >
              <InputNumber aria-label="固定频率秒数" min={1} precision={0} style={{ width: '100%' }} />
            </Form.Item>
          ) : (
            <Form.Item
              label="Cron 表达式"
              name="cronExpression"
              rules={[{ required: true, message: '请输入 Cron 表达式' }]}
            >
              <Input aria-label="Cron 表达式" />
            </Form.Item>
          )}
          <Form.Item label="HTTP Profile" name="httpEndpointProfileId">
            <HttpProfileSelect disabled={selectedDefinition?.taskKind !== 'HTTP_CALLBACK' || modalEditor1.pending} />
          </Form.Item>
          <PermissionGate permissions={['http-client:profile:read']}><Link to="/platform/http-endpoint-profiles">管理 HTTP 端点</Link></PermissionGate>
          <Form.Item label="执行参数">
            <JsonObjectEditor
              ref={parametersEditorRef}
              value={parameters}
              onChange={setParameters}
              onEdit={modalEditor1.markDirty}
              addButtonLabel="新增执行参数"
              emptyText="暂无执行参数"
              ariaLabelPrefix="执行参数"
            />
          </Form.Item>
        </Form>
      </Modal>

    </Space>
  )}</>;

  function renderScheduleFilters() {
    return (
      <FilterPanel applied={{
        关键词: scheduleFilters.keyword, 状态: scheduleFilters.enabled === undefined ? undefined : scheduleFilters.enabled ? '启用' : '停用',
        调度器: scheduleFilters.schedulerType && schedulerTypeLabels[scheduleFilters.schedulerType],
        任务模板: definitions.find(item => item.definitionCode === scheduleFilters.definitionCode)?.definitionName ?? scheduleFilters.definitionCode
      }} onClear={handleScheduleReset}>
        <Form scrollToFirstError={{ focus: true }} form={scheduleFilterForm} layout="inline" onFinish={handleScheduleSearch}>
        <Form.Item name="keyword">
          <Input aria-label="计划编码 / 名称" placeholder="计划编码 / 名称" allowClear />
        </Form.Item>
        <Form.Item label="状态" name="enabled">
          <Select
            allowClear
            aria-label="状态"
            placeholder="状态"
            style={{ width: 120 }}
            options={[
              { label: '启用', value: true },
              { label: '停用', value: false }
            ]}
          />
        </Form.Item>
        <Form.Item label="调度器" name="schedulerType">
          <Select
            allowClear
            aria-label="调度器"
            placeholder="调度器"
            style={{ width: 150 }}
            options={schedulerOptions}
          />
        </Form.Item>
        <Form.Item label="任务模板" name="definitionCode">
          <Select
            allowClear
            aria-label="任务模板"
            loading={referenceLoading}
            disabled={referenceLoading || Boolean(referenceError)}
            placeholder="任务模板"
            style={{ width: 180 }}
            options={definitions.map((definition) => ({
              label: definition.definitionName,
              value: definition.definitionCode
            }))}
          />
        </Form.Item>
        <Form.Item>
          <Space>
            <Button type="primary" htmlType="submit" icon={<SearchOutlined />}>查询</Button>
            <Button onClick={handleScheduleReset}>重置</Button>
          </Space>
        </Form.Item>
      </Form></FilterPanel>
    );
  }

  function renderTriggerFilters() {
    return (
      <FilterPanel applied={{
        '计划 ID': triggerFilters.scheduleId, 状态: triggerFilters.status && triggerStatusLabels[triggerFilters.status]
      }} onClear={handleTriggerReset}>
        <Form scrollToFirstError={{ focus: true }} form={triggerFilterForm} layout="inline" onFinish={handleTriggerSearch}>
        <Form.Item label="运行计划" name="scheduleId">
          <Select
            allowClear
            showSearch
            aria-label="运行计划"
            placeholder="运行计划"
            style={{ width: 220 }}
            options={schedulePage.items.map((schedule) => ({
              label: schedule.scheduleName,
              value: schedule.id
            }))}
          />
        </Form.Item>
        <Form.Item label="状态" name="status">
          <Select
            allowClear
            aria-label="触发状态"
            placeholder="状态"
            style={{ width: 140 }}
            options={triggerStatusOptions}
          />
        </Form.Item>
        <Form.Item>
          <Space>
            <Button type="primary" htmlType="submit" icon={<SearchOutlined />}>查询</Button>
            <Button onClick={handleTriggerReset}>重置</Button>
          </Space>
        </Form.Item>
      </Form></FilterPanel>
    );
  }
}

const schedulerOptions = Object.entries(schedulerTypeLabels).map(([value, label]) => ({ value, label }));
const clusterPolicyOptions = Object.entries(clusterPolicyLabels).map(([value, label]) => ({ value, label }));
const executionOptions = Object.entries(executionModeLabels).map(([value, label]) => ({ value, label }));
const triggerOptions = Object.entries(triggerTypeLabels).map(([value, label]) => ({ value, label }));
const triggerStatusOptions = Object.entries(triggerStatusLabels).map(([value, label]) => ({ value, label }));
function renderDefinitionDetail(detail: ViewingDefinitionDetail) {
  const { schedule, definition } = detail;
  const definitionName = definition?.definitionName ?? schedule.definitionName ?? '-';
  const definitionCode = definition?.definitionCode ?? schedule.definitionCode ?? '-';
  const taskKind = definition?.taskKind ?? schedule.taskKind;
  const executionMode = definition?.defaultExecutionMode ?? schedule.executionMode;
  const scope = definition?.allowTenantSchedule
    ? definitionScopeLabels.tenant
    : definitionScopeLabels.global;
  return (
    <Descriptions column={1} size="small" bordered>
      <Descriptions.Item label="模板名称">{definitionName}</Descriptions.Item>
      <Descriptions.Item label="模板编码">{definitionCode}</Descriptions.Item>
      <Descriptions.Item label="类型">{taskKindLabels[taskKind]}</Descriptions.Item>
      <Descriptions.Item label="默认执行">{executionModeLabels[executionMode]}</Descriptions.Item>
      <Descriptions.Item label="作用域">
        {definition ? (
          <StatusTag tone={definition.allowTenantSchedule ? 'processing' : 'warning'}>{scope}</StatusTag>
        ) : '-'}
      </Descriptions.Item>
      <Descriptions.Item label="状态">
        {definition ? (
          <StatusTag tone={definition.enabled ? 'success' : 'default'}>
            {definition.enabled ? '启用' : '停用'}
          </StatusTag>
        ) : '-'}
      </Descriptions.Item>
      <Descriptions.Item label="说明">{definition?.description ?? '-'}</Descriptions.Item>
      <Descriptions.Item label="更新时间">
        {definition?.updatedAt ? formatDateTime(definition.updatedAt) : '-'}
      </Descriptions.Item>
    </Descriptions>
  );
}

function renderScheduleDetail(detail: ViewingScheduleDetail) {
  const { record, schedule } = detail;
  const scheduleName = schedule?.scheduleName ?? record.scheduleName ?? '-';
  const scheduleCode = schedule?.scheduleCode ?? record.scheduleCode ?? '-';
  const definition = schedule?.definitionName ?? schedule?.definitionCode ?? '-';
  const executionMode = schedule?.executionMode ?? record.executionMode;
  const executionContext = schedule ?? record;
  return (
    <Descriptions column={1} size="small" bordered>
      <Descriptions.Item label="计划名称">{scheduleName}</Descriptions.Item>
      <Descriptions.Item label="计划编码">{scheduleCode}</Descriptions.Item>
      <Descriptions.Item label="任务模板">{definition}</Descriptions.Item>
      <Descriptions.Item label="执行范围">
        {executionScopeLabels[executionContext.executionScope]}
      </Descriptions.Item>
      {executionContext.executionScope === 'APP' && (
        <Descriptions.Item label="来源 App">{executionContext.sourceAppId}</Descriptions.Item>
      )}
      <Descriptions.Item label="调度器">
        {schedule ? schedulerTypeLabels[schedule.schedulerType] : '-'}
      </Descriptions.Item>
      <Descriptions.Item label="触发规则">
        {schedule ? triggerDescription(schedule) : '-'}
      </Descriptions.Item>
      <Descriptions.Item label="执行模式">
        {executionMode ? executionModeLabels[executionMode] : '-'}
      </Descriptions.Item>
      <Descriptions.Item label="集群策略">
        {schedule ? clusterPolicyLabels[schedule.clusterPolicy] : '-'}
      </Descriptions.Item>
      <Descriptions.Item label="状态">
        {schedule ? (
          <StatusTag tone={schedule.status === 'ENABLED' ? 'success' : 'default'}>
            {scheduleStatusLabels[schedule.status]}
          </StatusTag>
        ) : '-'}
      </Descriptions.Item>
      {schedule?.schedulerType === 'XXL_JOB' ? (
        <>
          <Descriptions.Item label="外部同步">
            <StatusTag tone={externalSyncStatusTone(schedule.externalSchedulerSyncStatus)}>
              {externalSyncStatusLabels[schedule.externalSchedulerSyncStatus ?? 'NOT_SYNCED']}
            </StatusTag>
          </Descriptions.Item>
          <Descriptions.Item label="外部 Job ID">
            {schedule.externalSchedulerJobId ?? '-'}
          </Descriptions.Item>
          <Descriptions.Item label="同步时间">
            {schedule.externalSchedulerSyncedAt ? formatDateTime(schedule.externalSchedulerSyncedAt) : '-'}
          </Descriptions.Item>
          <Descriptions.Item label="同步错误">
            {schedule.externalSchedulerError ?? '-'}
          </Descriptions.Item>
        </>
      ) : null}
      <Descriptions.Item label="下次触发">
        {schedule?.nextTriggerAt ? formatDateTime(schedule.nextTriggerAt) : '-'}
      </Descriptions.Item>
      <Descriptions.Item label="更新时间">
        {schedule?.updatedAt ? formatDateTime(schedule.updatedAt) : '-'}
      </Descriptions.Item>
    </Descriptions>
  );
}

function findScheduleForTrigger(
  record: ScheduledTaskTriggerRecord,
  schedules: ScheduledTaskSchedule[]
): ScheduledTaskSchedule | undefined {
  return schedules.find((schedule) => (
    (record.scheduleId != null && schedule.id === record.scheduleId) ||
    (record.scheduleCode != null && schedule.scheduleCode === record.scheduleCode)
  ));
}

function findDefinitionForSchedule(
  schedule: ScheduledTaskSchedule,
  definitions: ScheduledTaskDefinition[]
): ScheduledTaskDefinition | undefined {
  return definitions.find((definition) => (
    definition.id === schedule.definitionId ||
    (schedule.definitionCode != null && definition.definitionCode === schedule.definitionCode)
  ));
}

function normalizeScheduleFilters(values: ScheduleFilters): ScheduleFilters {
  const normalized: ScheduleFilters = {};
  const keyword = normalize(values.keyword);
  if (keyword) {
    normalized.keyword = keyword;
  }
  if (values.enabled != null) {
    normalized.enabled = values.enabled;
  }
  if (values.schedulerType) {
    normalized.schedulerType = values.schedulerType;
  }
  if (values.definitionCode) {
    normalized.definitionCode = values.definitionCode;
  }
  return normalized;
}

function toSchedulePayload(
  values: ScheduleFormValues,
  parameters: Record<string, unknown>
): ScheduledTaskSchedulePayload {
  return {
    definitionId: values.definitionId,
    scheduleCode: normalize(values.scheduleCode),
    scheduleName: normalize(values.scheduleName),
    schedulerType: values.schedulerType,
    clusterPolicy: values.clusterPolicy,
    executionMode: values.executionMode,
    triggerType: values.triggerType,
    cronExpression: values.triggerType === 'CRON' ? normalize(values.cronExpression) : undefined,
    fixedDelaySeconds: values.triggerType === 'FIXED_DELAY' ? values.fixedDelaySeconds : undefined,
    fixedRateSeconds: values.triggerType === 'FIXED_RATE' ? values.fixedRateSeconds : undefined,
    timezone: normalize(values.timezone),
    httpEndpointProfileId: normalize(values.httpEndpointProfileId),
    parameters
  };
}



function triggerDescription(schedule: ScheduledTaskSchedule) {
  if (schedule.triggerType === 'CRON') {
    return schedule.cronExpression ?? 'Cron';
  }
  if (schedule.triggerType === 'FIXED_DELAY') {
    return `${schedule.fixedDelaySeconds ?? '-'} 秒延迟`;
  }
  if (schedule.triggerType === 'FIXED_RATE') {
    return `${schedule.fixedRateSeconds ?? '-'} 秒频率`;
  }
  return triggerTypeLabels[schedule.triggerType];
}

function triggerStatusTone(status: ScheduledTaskTriggerStatus) {
  if (status === 'SUCCEEDED') {
    return 'success';
  }
  if (status === 'RUNNING') {
    return 'processing';
  }
  if (status === 'FAILED') {
    return 'error';
  }
  return 'default';
}

function formatTriggerResult(record: ScheduledTaskTriggerRecord) {
  const summary = formatTriggerResultSummary(record.resultSummary);
  return summary ?? record.message ?? '-';
}

function formatTriggerResultSummary(summary?: Record<string, unknown>) {
  if (summary == null || Object.keys(summary).length === 0) {
    return undefined;
  }
  const processedJobs = summaryNumber(summary.processedJobs ?? summary.executedJobs);
  if (processedJobs != null) {
    const executedRunnableJobs = summaryNumber(summary.executedRunnableJobs);
    const timedOutJobs = sumSummaryNumbers([
      summary.timedOutWaitingInputJobs,
      summary.timedOutWaitingCallbackJobs,
      summary.timedOutRunningJobs
    ]);
    if (executedRunnableJobs != null || timedOutJobs > 0) {
      return `处理 ${processedJobs}（执行 ${executedRunnableJobs ?? 0} / 超时 ${timedOutJobs}）`;
    }
    return `处理 ${processedJobs}`;
  }
  const entries = Object.entries(summary)
    .filter(([, value]) => isSummaryScalar(value))
    .slice(0, 3);
  if (entries.length === 0) {
    return undefined;
  }
  return entries.map(([key, value]) => `${summaryLabel(key)} ${formatSummaryValue(value)}`).join(' / ');
}

function summaryNumber(value: unknown): number | undefined {
  if (typeof value === 'number' && Number.isFinite(value)) {
    return value;
  }
  if (typeof value === 'string' && /^\d+$/.test(value.trim())) {
    return Number(value);
  }
  return undefined;
}

function sumSummaryNumbers(values: unknown[]): number {
  return values.reduce<number>((total, value) => total + (summaryNumber(value) ?? 0), 0);
}

function isSummaryScalar(value: unknown) {
  return typeof value === 'string' || typeof value === 'number' || typeof value === 'boolean';
}

function formatSummaryValue(value: unknown) {
  return typeof value === 'boolean' ? (value ? '是' : '否') : String(value);
}

function summaryLabel(key: string) {
  const labels: Record<string, string> = {
    maxJobsPerRun: '上限',
    processedJobs: '处理',
    executedJobs: '处理',
    executedRunnableJobs: '执行',
    timedOutWaitingInputJobs: '输入超时',
    timedOutWaitingCallbackJobs: '回调超时',
    timedOutRunningJobs: '运行超时',
    tenantCount: '租户',
    candidateCount: '候选',
    deletedCount: '删除',
    heldCount: '保留',
    blockedCount: '阻断',
    failedTargetCount: '失败'
  };
  return labels[key] ?? key;
}

function externalSyncStatusTone(status?: ScheduledTaskExternalSyncStatus) {
  if (status === 'SYNCED') {
    return 'success';
  }
  if (status === 'FAILED') {
    return 'error';
  }
  if (status === 'NOT_SYNCED') {
    return 'warning';
  }
  return 'default';
}

function isExternalSyncComplete(schedule: ScheduledTaskSchedule) {
  return schedule.externalSchedulerSyncStatus === 'SYNCED'
    || (schedule.status === 'DISABLED' && schedule.externalSchedulerSyncStatus === 'DISABLED');
}

function normalize(value?: string) {
  const normalized = value?.trim();
  return normalized || undefined;
}
