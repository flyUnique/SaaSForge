import { ActionPopconfirm } from '../../../shared/design/ActionPopconfirm';
import { formatDateTime } from '../../../shared/utils/dateTime';
import { FilterPanel } from '../../../shared/design/FilterPanel';
import { useSubmissionLock } from '../../../shared/hooks/useSubmissionLock';
import { useRequestEpoch } from '../../../shared/hooks/useRequestEpoch';
import { usePageFeedback } from '../../../shared/design/usePageFeedback';

import {
  CheckCircleOutlined,
  DeleteOutlined,
  EditOutlined,
  KeyOutlined,
  PlusOutlined,
  SafetyCertificateOutlined,
  StopOutlined
} from '@ant-design/icons';
import { Alert, Button, Form, Input, Space, Typography} from 'antd';
import type { ColumnsType } from 'antd/es/table';
import { useCallback, useEffect, useRef, useState } from 'react';
import { Link } from 'react-router-dom';

import type {
  ExternalSiteAccount,
  ExternalSiteAccountPayload
} from '../../../entities/external-automation/types';
import { ExternalCredentialsModal } from './ExternalCredentialsModal';
import { ExternalSiteAccountFormModal } from './ExternalSiteAccountFormModal';
import { ExternalVerificationDrawer } from './ExternalVerificationDrawer';
import { ExternalVerificationHistoryDrawer } from './ExternalVerificationHistoryDrawer';
import { usePermission } from '../../../features/permissions/usePermission';
import {
  externalAccountStatusLabels,
  externalAccountStatusTones,
  externalAuthModeLabels,
  externalSiteLabel
} from './externalAccountOptions';
import { PermissionGate } from '../../../features/permissions/PermissionGate';
import {
  activateExternalSiteAccount,
  createExternalSiteAccount,
  deleteExternalSiteAccount,
  disableExternalSiteAccount,
  getExternalSiteAccount,
  listExternalSiteAccounts,
  replaceExternalSiteAccountCredentials,
  updateExternalSiteAccount,
  verifyExternalSiteAccount
} from '../../../shared/api/externalAutomationApi';
import { ApiError } from '../../../shared/api/httpClient';
import type { PageResult } from '../../../shared/api/pageTypes';
import { optionalInternalIdRule } from '../../../shared/utils/internalId';
import { usePaginationState } from '../../../shared/hooks/usePaginationState';
import { DataTableShell } from '../../../shared/ui/DataTableShell/DataTableShell';
import { StatusTag } from '../../../shared/ui/StatusTag/StatusTag';

type Filters = {
  ownerType?: string;
  ownerId?: string;
  siteCode?: string;
};

type ExternalSiteAccountRow = ExternalSiteAccount & {
  id: string;
};

type AccountAction = 'save' | 'credential' | 'verify' | 'disable' | 'activate' | 'delete';

const emptyPage: PageResult<ExternalSiteAccount> = {
  items: [],
  total: 0,
  pageNo: 1,
  pageSize: 20,
  totalPages: 0,
  hasNext: false
};

export function ExternalSiteAccountWorkspace({ accountId }: { accountId?: string }) {
  const canReadCredential = usePermission(['credential:record:read']);
  const canReadVerification = usePermission(['async-task:job:read']);
  const canAnswerChallenge = usePermission(['external-automation:account:update']);
  const saveAccountLock = useSubmissionLock();
  const replaceCredentialsLock = useSubmissionLock();
  const verifyAccountLock = useSubmissionLock();
  const disableAccountLock = useSubmissionLock();
  const activateAccountLock = useSubmissionLock();
  const deleteAccountLock = useSubmissionLock();
  const requests = useRequestEpoch();
  const { message, feedbackError } = usePageFeedback();
  const [form] = Form.useForm<Filters>();
  const [filters, setFilters] = useState<Filters>({});
  const [page, setPage] = useState<PageResult<ExternalSiteAccount>>(emptyPage);
  const [loading, setLoading] = useState(false);
  const [listError, setListError] = useState(false);
  const [listErrorMessage, setListErrorMessage] = useState('外部账号加载失败');
  const [modalOpen, setModalOpen] = useState(false);
  const [editing, setEditing] = useState<ExternalSiteAccount | null>(null);
  const [credentialAccount, setCredentialAccount] = useState<ExternalSiteAccount | null>(null);
  const [action, setAction] = useState<{ type: AccountAction; accountId?: string } | null>(null);
  const [verification, setVerification] = useState<{ jobId: string; accountId: string; accountAlias: string }>();
  const [verificationHistory, setVerificationHistory] = useState<ExternalSiteAccount>();
  // 任务详情替换记录抽屉，两次打开共用列表中的入口。
  const historyTrigger = useRef<HTMLElement | null>(null);
  const { pageQuery, setPage: setPageNo, onTablePageChange } = usePaginationState();

  const load = useCallback(async () => {
    const isCurrent = requests.begin('load');
    setLoading(true);
    setListError(false);
    try {
      const response = accountId === undefined ? await listExternalSiteAccounts({ ...pageQuery, ...filters })
        : { ...emptyPage, items: [await getExternalSiteAccount(accountId)], total: 1, totalPages: 1 };
      if (!isCurrent()) return;
      setPage(response);
    } catch (error) {
      if (!isCurrent()) return;
      setPage({ ...emptyPage, ...pageQuery });
      setListErrorMessage(accountId === undefined ? resolveListErrorMessage(error) : '无法查看该外部站点账号。');
      setListError(true);
    } finally {
      if (isCurrent()) {
      setLoading(false);

      }
    }
  }, [requests, filters, pageQuery, accountId]);

  useEffect(() => {
    void load();
  }, [load]);

  async function saveAccount(payload: ExternalSiteAccountPayload) {
    return saveAccountLock.run(async () => {
    setAction({ type: 'save', accountId: editing?.accountId });
    try {
      if (editing) {
        await updateExternalSiteAccount(editing.accountId, {
          accountAlias: payload.accountAlias,
          siteProfile: payload.siteProfile
        });
        message.success('外部账号已保存');
      } else {
        await createExternalSiteAccount(toCreatePayload(payload));
        message.success('外部账号已新增');
      }
      closeAccountModal();
      await load();
    } catch (failure) {
      message.error('外部账号保存失败');

      throw failure;
    } finally {
      setAction(null);
    }

    });
  }

  async function replaceCredentials(credential: import('../../../entities/external-automation/types').ExternalCredentialSelection) {
    return replaceCredentialsLock.run(async () => {
    if (!credentialAccount) {
      return;
    }
    setAction({ type: 'credential', accountId: credentialAccount.accountId });
    try {
      await replaceExternalSiteAccountCredentials(credentialAccount.accountId, {...credential,versionNo:credentialAccount.versionNo});
      message.success('账号凭据已替换');
      closeCredentialsModal();
      await load();
    } catch (failure) {
      message.error('账号凭据替换失败');

      throw failure;
    } finally {
      setAction(null);
    }

    });
  }

  async function verifyAccount(account: ExternalSiteAccount) {
    return verifyAccountLock.run(async () => {
    setAction({ type: 'verify', accountId: account.accountId });
    try {
      const job = await verifyExternalSiteAccount(account.accountId);
      message.success(`验证任务已提交：${job.jobId}`);
      if (job.status === 'SUCCEEDED') await load();
    } catch {
      message.error('验证任务提交失败');
    } finally {
      setAction(null);
    }

    });
  }

  async function disableAccount(account: ExternalSiteAccount) {
    return disableAccountLock.run(async () => {
    setAction({ type: 'disable', accountId: account.accountId });
    try {
      await disableExternalSiteAccount(account.accountId);
      message.success('外部账号已停用');
      await load();
    } catch {
      message.error('外部账号停用失败');
    } finally {
      setAction(null);
    }

    });
  }

  async function activateAccount(account: ExternalSiteAccount) {
    return activateAccountLock.run(async () => {
    setAction({ type: 'activate', accountId: account.accountId });
    try {
      await activateExternalSiteAccount(account.accountId);
      message.success('外部账号已激活');
      await load();
    } catch {
      message.error('外部账号激活失败');
    } finally {
      setAction(null);
    }

    });
  }

  async function deleteAccount(account: ExternalSiteAccount) {
    return deleteAccountLock.run(async () => {
    setAction({ type: 'delete', accountId: account.accountId });
    try {
      await deleteExternalSiteAccount(account.accountId);
      message.success('外部账号已删除');
      await load();
    } catch {
      message.error('外部账号删除失败');
    } finally {
      setAction(null);
    }

    });
  }

  function closeAccountModal() {
    setModalOpen(false);
    setEditing(null);
  }

  function closeCredentialsModal() {
    setCredentialAccount(null);
  }

  function handleSearch(values: Filters) {
    setFilters({
      ownerType: normalize(values.ownerType),
      ownerId: normalize(values.ownerId),
      siteCode: normalize(values.siteCode)
    });
    setPageNo(1);
  }

  function handleReset() {
    form.resetFields();
    setFilters({});
    setPageNo(1);
  }

  const rows: ExternalSiteAccountRow[] = page.items.map((account) => ({
    ...account,
    id: account.accountId
  }));

  const columns: ColumnsType<ExternalSiteAccountRow> = [
    {
      title: '账号',
      key: 'account',
      width: 220,
      render: (_, account) => (
        <Space direction="vertical" size={2}>
          <Typography.Text strong>{account.accountAlias}</Typography.Text>
          <Typography.Text type="secondary">{account.accountDisplayMask}</Typography.Text>
          <Typography.Text type="secondary">{account.accountId}</Typography.Text>
        </Space>
      )
    },
    {
      title: '归属主体',
      key: 'owner',
      width: 170,
      render: (_, account) => (
        <Space direction="vertical" size={2}>
          <Typography.Text>{`${account.ownerType} · ${account.ownerId}`}</Typography.Text>
        </Space>
      )
    },
    {
      title: '站点',
      key: 'site',
      width: 150,
      render: (_, account) => (
        <Space direction="vertical" size={2}>
          <Typography.Text>{externalSiteLabel(account.siteCode)}</Typography.Text>
          <Typography.Text type="secondary">{externalAuthModeLabels[account.authMode]}</Typography.Text>
        </Space>
      )
    },
    {
      title: '状态',
      dataIndex: 'status',
      width: 130,
      render: (status: ExternalSiteAccount['status']) => (
        <StatusTag tone={externalAccountStatusTones[status]}>
          {externalAccountStatusLabels[status]}
        </StatusTag>
      )
    },
    {
      title: '凭据版本',
      key: 'credentialIdentity',
      width: 170,
      render: (_, account) => (
        <Typography.Text>
          凭据 {account.currentCredentialIdentity.credentialId} / 版本 {account.currentCredentialIdentity.materialVersion} / 代次 {account.accountBindingGeneration} · {account.currentIdentityVerified?'当前身份已验证':'待验证（身份可能已变化）'}
        </Typography.Text>
      )
    },
    {
      title: '更新时间',
      dataIndex: 'updatedAt',
      width: 180,
      render: (value: string) => formatDateTime(value)
    },
    {
      title: '操作',
      key: 'actions',
      fixed: 'right',
      width: 440,
      render: (_, account) => (
        <Space size={0}>
          <PermissionGate permissions={['async-task:job:read']}>
            <Button type="link" size="small" onClick={event => {
              historyTrigger.current = event.currentTarget;
              setVerificationHistory(account);
            }}>验证记录</Button>
          </PermissionGate>
          <PermissionGate permissions={['external-automation:account:update']}>
            <Button
              type="link"
              size="small"
              icon={<EditOutlined aria-hidden />}
              onClick={() => {
                setEditing(account);
                setModalOpen(true);
              }}
            >
              编辑
            </Button>
          </PermissionGate>
          <PermissionGate permissions={['external-automation:account:update-credentials']}>
            <Button
              type="link"
              size="small"
              icon={<KeyOutlined aria-hidden />}
              loading={action?.type === 'credential' && action.accountId === account.accountId}
              onClick={() => setCredentialAccount(account)}
            >
              换密
            </Button>
          </PermissionGate>
          <PermissionGate permissions={['external-automation:account:verify']}>
            <ActionPopconfirm
              title="确认验证该外部账号？"
              disabled={account.status !== 'ACTIVE'}
              description="会发起外部函数验证账号，不执行采集动作。"
              okText="确认验证"
              cancelText="取消"
              onConfirm={() => verifyAccount(account)}
            >
              <Button
                type="link"
                size="small"
                icon={<SafetyCertificateOutlined aria-hidden />}
                disabled={account.status !== 'ACTIVE'}
                loading={action?.type === 'verify' && action.accountId === account.accountId}
              >
                验证
              </Button>
            </ActionPopconfirm>
          </PermissionGate>
          {account.status === 'REVOKED' ? (
            <PermissionGate permissions={['external-automation:account:activate']}>
              <ActionPopconfirm
                title="确认激活该外部账号？"
                okText="确认激活"
                cancelText="取消"
                onConfirm={() => activateAccount(account)}
              >
                <Button
                  type="link"
                  size="small"
                  icon={<CheckCircleOutlined aria-hidden />}
                  loading={action?.type === 'activate' && action.accountId === account.accountId}
                >
                  激活
                </Button>
              </ActionPopconfirm>
            </PermissionGate>
          ) : (
            <PermissionGate permissions={['external-automation:account:disable']}>
              <ActionPopconfirm
                title="确认停用该外部账号？"
                okText="确认停用"
                cancelText="取消"
                onConfirm={() => disableAccount(account)}
              >
                <Button
                  danger
                  type="link"
                  size="small"
                  icon={<StopOutlined aria-hidden />}
                  loading={action?.type === 'disable' && action.accountId === account.accountId}
                >
                  停用
                </Button>
              </ActionPopconfirm>
            </PermissionGate>
          )}
          <PermissionGate permissions={['external-automation:account:delete']}>
            <ActionPopconfirm
              title="确认删除该外部账号？"
              description="删除后会移除保存的账号凭据，无法手动激活恢复。"
              okText="确认删除"
              cancelText="取消"
              onConfirm={() => deleteAccount(account)}
            >
              <Button
                danger
                type="link"
                size="small"
                icon={<DeleteOutlined aria-hidden />}
                loading={action?.type === 'delete' && action.accountId === account.accountId}
              >
                删除
              </Button>
            </ActionPopconfirm>
          </PermissionGate>
        </Space>
      )
    }
  ];

  return <>{feedbackError}{(
    <Space direction="vertical" size={16} style={{ width: '100%' }}>
      <Alert
        type="info"
        showIcon
        message="外部站点账号由后台维护，列表仅展示脱敏登录标识；验证会发起异步外部函数任务。"
      />
      {verification && canReadVerification && <ExternalVerificationDrawer key={verification.jobId} {...verification}
        returnFocusTo={() => historyTrigger.current} canAnswer={canAnswerChallenge}
        onClose={() => setVerification(undefined)} onUpdated={() => void load()} />}
      {verificationHistory && canReadVerification && <ExternalVerificationHistoryDrawer key={verificationHistory.accountId} account={verificationHistory} onClose={() => setVerificationHistory(undefined)} onSelect={jobId => { setVerification({ jobId, accountId: verificationHistory.accountId, accountAlias: verificationHistory.accountAlias }); setVerificationHistory(undefined); }} />}
      {accountId !== undefined ? <Link to="/platform/credentials?tab=site">查看全部外部站点账号</Link>
      : <FilterPanel applied={{
          归属主体类型: filters.ownerType, '归属主体 ID': filters.ownerId, 站点: filters.siteCode
        }} onClear={handleReset}><Form name="externalAccountFilters" scrollToFirstError={{ focus: true }} form={form} layout="inline" onFinish={handleSearch}>
        <Form.Item name="ownerType" label="归属主体类型" dependencies={['ownerId']}
          rules={[({ getFieldValue }) => ({
            required: Boolean(normalize(getFieldValue('ownerId'))), transform: normalize, message: '请同时填写归属主体类型'
          })]}>
          <Input allowClear style={{ width: 180 }} />
        </Form.Item>
        <Form.Item name="ownerId" label="归属主体 ID" dependencies={['ownerType']}
          rules={[({ getFieldValue }) => ({
            required: Boolean(normalize(getFieldValue('ownerType'))), transform: normalize, message: '请同时填写归属主体 ID'
          }), optionalInternalIdRule('归属主体 ID')]}>
          <Input allowClear style={{ width: 240 }} />
        </Form.Item>
        <Form.Item name="siteCode" label="站点">
          <Input allowClear style={{ width: 220 }} />
        </Form.Item>
        <Button type="primary" htmlType="submit">查询</Button>
        <Button onClick={handleReset}>重置</Button>
      </Form></FilterPanel>}

      <DataTableShell<ExternalSiteAccountRow>
        recordLayout={{ title: 'account', status: 'status', fields: ['owner', 'site'] }}
        emptyText="暂无外部账号" hasActiveFilters={Object.values(filters).some(Boolean)}
        error={listError ? listErrorMessage : undefined} onRetry={() => void load()} title="外部站点账号"
        toolbar={(
          accountId === undefined && <PermissionGate permissions={['external-automation:account:create']}>
            <Button type="primary" icon={<PlusOutlined aria-hidden />} onClick={() => {
              setEditing(null);
              setModalOpen(true);
            }}>
              新增账号
            </Button>
          </PermissionGate>
        )}
        columns={columns}
        dataSource={rows}
        loading={loading}
        pagination={{
          pageNo: page.pageNo,
          pageSize: page.pageSize,
          total: page.total,
          onChange: onTablePageChange
        }}
      />
      <ExternalSiteAccountFormModal
        open={modalOpen}
        account={editing}
        loading={action?.type === 'save'}
        onCancel={closeAccountModal}
        onSubmit={saveAccount}
      />
      <ExternalCredentialsModal
        open={Boolean(credentialAccount)}
        account={credentialAccount}
        loading={action?.type === 'credential'}
        canReadCredential={canReadCredential}
        onCancel={closeCredentialsModal}
        onSubmit={replaceCredentials}
      />
    </Space>
  )}</>;
}

function toCreatePayload(payload: ExternalSiteAccountPayload) {
  return {
    ownerType: required(payload.ownerType),
    ownerId: required(payload.ownerId),
    siteCode: required(payload.siteCode),
    accountAlias: payload.accountAlias,
    loginId: required(payload.loginId),
    authMode: payload.authMode ?? 'PASSWORD',
    credentialId:payload.credentialId ?? '',
    oauthConnectionId:payload.oauthConnectionId,
    siteProfile: payload.siteProfile
  };
}

function normalize(value?: string) {
  const normalized = value?.trim();
  return normalized || undefined;
}

function required(value?: string) {
  const normalized = normalize(value);
  if (!normalized) {
    throw new Error('required');
  }
  return normalized;
}


function resolveListErrorMessage(error: unknown) {
  if (error instanceof ApiError && error.kind === 'auth') {
    return '登录已过期或认证无效，请重新登录后再查询外部账号';
  }
  return '外部账号加载失败';
}
