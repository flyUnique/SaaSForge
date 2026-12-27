import { formatDateTime } from '../../shared/utils/dateTime';
import { DraftRouteGuard, useDraftNavigationGuard } from '../../shared/hooks/useDraftNavigationGuard';
import { captureOverlayOpener } from '../../shared/hooks/useOverlayFocusRestore';
import { useEditorInteraction } from '../../shared/hooks/useEditorInteraction';
import { useSubmissionLock } from '../../shared/hooks/useSubmissionLock';
import { useNarrowContainer } from '../../shared/hooks/useNarrowContainer';
import { useRequestEpoch } from '../../shared/hooks/useRequestEpoch';
import { useConfirmAction } from '../../shared/design/useFeedback';
import { usePageFeedback } from '../../shared/design/usePageFeedback';

import {
  CheckCircleOutlined,
  CloseOutlined,
  CopyOutlined,
  DeleteOutlined,
  EditOutlined,
  PlusOutlined,
  ReloadOutlined,
  StopOutlined
} from '@ant-design/icons';
import {
  Alert,
  Button,
  Card,
  Checkbox,
  DatePicker,
  Descriptions,
  Empty,
  Form,
  Input,
  Modal,
  Radio,
  Select,
  Space,
  Table,
  Tag,
  Tree,
  Typography} from 'antd';
import type { InputProps, InputRef } from 'antd';
import type { ColumnsType } from 'antd/es/table';
import type { DataNode } from 'antd/es/tree';
import dayjs from 'dayjs';
import type { Dayjs } from 'dayjs';
import { useCallback, useEffect, useLayoutEffect, useMemo, useRef, useState } from 'react';
import { ActionMenu } from '../../shared/design/ActionMenu';
import type { ClipboardEvent, KeyboardEvent, ReactNode } from 'react';

import { useAuth } from '../../features/auth/AuthProvider';
import type { PlatformConsoleAuthState } from '../../types';
import { ApiError } from '../../shared/api/httpClient';
import { isMutationRejected } from '../../shared/api/mutationOutcome';
import {
  createApiKey,
  disableApiKey,
  enableApiKey,
  listApiKeys,
  listPermissions,
  resetApiKey,
  revokeApiKey,
  updateApiKey
} from '../../shared/api/iamApi';
import type {
  CreateIamApiKeyPayload,
  IamApiKey,
  IamPermission,
  IamApiKeySecretResponse,
  IamApiKeyStatus,
  IamApiKeyType
} from '../../shared/api/iamApi';

const keyActions = {
  reset: {
    label: '重置',
    description: '旧密钥将立即失效。请保存生成的新密钥，并更新使用此密钥的客户端。'
  },
  disable: {
    label: '停用',
    description: '使用此密钥的请求将无法通过认证，直到重新启用。',
    execute: disableApiKey
  },
  revoke: {
    label: '撤销',
    description: '此密钥将永久失效，撤销后无法重新启用。',
    execute: revokeApiKey
  }
};

type ApiKeyAction = {
  name: string;
  icon: ReactNode;
  danger?: boolean;
  disabled?: boolean;
  loading?: boolean;
  execute: () => void;
};

function ApiKeyMenu({ apiKey, actions, busy, onAction }: {
  apiKey: IamApiKey;
  actions: ApiKeyAction[];
  busy: boolean;
  onAction: (trigger: HTMLElement, execute: () => void) => void;
}) {
  return <ActionMenu aria-label={`更多操作 ${apiKey.keyName} 尾号 ${apiKey.keyLast4}`}
    disabled={busy} style={{ minHeight: 44 }}
    items={actions.map(action => ({
      key: action.name, label: action.name, icon: action.icon, danger: action.danger, disabled: action.disabled,
      onClick: trigger => onAction(trigger, action.execute)
    }))}>更多操作</ActionMenu>;
}

type ApiKeyDialogMode = 'create' | 'edit' | null;
type PermissionDialogMode = 'create' | 'edit' | null;
type ExpiryPreset = 'NONE' | '7' | '30' | '90' | 'CUSTOM';
type ApiKeyBasePayload = Omit<CreateIamApiKeyPayload, 'permissionCodes'>;

type ApiKeyFormValues = {
  keyName: string;
  keyType: IamApiKeyType;
  expiryPreset?: ExpiryPreset;
  scenarioCode?: string;
  noExpiryReason?: string;
  expiresAt?: Dayjs | null;
  allowedIpCidrs?: string[];
};

const keyTypeOptions: Array<{ label: string; value: IamApiKeyType }> = [
  { label: '短期 Key', value: 'SHORT_TERM' },
  { label: '场景 Key', value: 'SCENARIO' },
  { label: '不限时 Key', value: 'NO_EXPIRY' }
];

const shortTermExpiryOptions: Array<{ label: string; value: ExpiryPreset }> = [
  { label: '7 天', value: '7' },
  { label: '30 天', value: '30' },
  { label: '90 天', value: '90' },
  { label: '自定义', value: 'CUSTOM' }
];

const scenarioExpiryOptions: Array<{ label: string; value: ExpiryPreset }> = [
  { label: '不设置', value: 'NONE' },
  ...shortTermExpiryOptions
];

const keyStatus: Record<IamApiKeyStatus, { label: string; color: string }> = {
  ACTIVE: { label: '已启用', color: 'green' },
  DISABLED: { label: '已停用', color: 'default' },
  SUSPICIOUS: { label: '状态可疑', color: 'orange' },
  REVOKED: { label: '已撤销', color: 'red' },
  EXPIRED: { label: '已过期', color: 'volcano' }
};

function renderKeyStatus(status: IamApiKeyStatus) {
  const { color, label } = keyStatus[status];
  return <Tag color={color}>{label}</Tag>;
}

const API_KEY_SELF_READ = 'iam:api-key:self-read';
const API_KEY_SELF_CREATE = 'iam:api-key:self-create';
const API_KEY_SELF_UPDATE = 'iam:api-key:self-update';
const API_KEY_SELF_RESET = 'iam:api-key:self-reset';
const API_KEY_SELF_REVOKE = 'iam:api-key:self-revoke';

function parseIpAllowlistTokens(value?: string) {
  return (value ?? '')
    .split(/[\n,;]/)
    .map((item) => item.trim())
    .filter(Boolean);
}

function normalizePermissionCodes(values?: string[]) {
  const unique = new Set<string>();
  for (const value of values ?? []) {
    const permissionCode = value.trim();
    if (permissionCode) {
      unique.add(permissionCode);
    }
  }
  return [...unique];
}

function selectAllowedPermissionCodes(values: string[] | undefined, allowedPermissionCodes: string[]) {
  return normalizePermissionCodes(values)
    .filter((permissionCode) => allowedPermissionCodes.some((allowedCode) => permissionCodeMatches(allowedCode, permissionCode)));
}

function uniquePermissions(permissions: IamPermission[]) {
  const seen = new Set<string>();
  return permissions.filter((permission) => {
    if (seen.has(permission.permissionCode)) {
      return false;
    }
    seen.add(permission.permissionCode);
    return true;
  });
}

function permissionCodeMatches(grantedPermissionCode: string, requiredPermissionCode: string) {
  if (grantedPermissionCode === '*' || grantedPermissionCode === requiredPermissionCode) {
    return true;
  }
  if (!grantedPermissionCode.endsWith(':*')) {
    return false;
  }
  return requiredPermissionCode.startsWith(grantedPermissionCode.slice(0, -1));
}

function compactPermissionCodes(values: string[]) {
  const permissionCodes = normalizePermissionCodes(values);
  return permissionCodes.filter((permissionCode) => !permissionCodes.some(
    (otherPermissionCode) => otherPermissionCode !== permissionCode
      && permissionCodeMatches(otherPermissionCode, permissionCode)
  ));
}

function resourceCodeOf(permission: IamPermission) {
  if (permission.resourceCode) {
    return permission.resourceCode;
  }
  const segments = permission.permissionCode.split(':').filter(Boolean);
  return segments.slice(0, 2).join(':') || permission.permissionCode;
}

function moduleCodeOf(permission: IamPermission) {
  return resourceCodeOf(permission).split(':')[0] || permission.permissionCode.split(':')[0] || 'other';
}

function isWildcardPermission(permission: IamPermission) {
  return permission.actionCode === '*' || permission.permissionCode.endsWith(':*');
}

function isApiKeyEnabledPermission(permission: IamPermission) {
  return permission.permissionType === 'API'
    && permission.apiKeyEnabled === true
    && permission.apiKeyRiskLevel !== 'FORBIDDEN';
}

function wildcardPermissionForResource(permissions: IamPermission[]) {
  return permissions.find(isWildcardPermission);
}

function effectivePermissionCodesForResource(permissions: IamPermission[]) {
  const wildcardPermission = wildcardPermissionForResource(permissions);
  return wildcardPermission
    ? [wildcardPermission.permissionCode]
    : permissions.map((permission) => permission.permissionCode);
}

function normalizeIpAllowlist(values?: string[]) {
  const unique = new Set<string>();
  for (const value of values ?? []) {
    for (const item of parseIpAllowlistTokens(value)) {
      unique.add(item);
    }
  }
  return [...unique];
}

function isValidIpv4Address(value: string) {
  const parts = value.split('.');
  if (parts.length !== 4) {
    return false;
  }
  return parts.every((part) => {
    if (!/^\d+$/.test(part)) {
      return false;
    }
    const octet = Number(part);
    return octet >= 0 && octet <= 255;
  });
}

function isValidIpAllowlistEntry(value: string) {
  const parts = value.split('/');
  if (parts.length > 2 || !isValidIpv4Address(parts[0])) {
    return false;
  }
  if (parts.length === 1) {
    return true;
  }
  if (!/^\d+$/.test(parts[1])) {
    return false;
  }
  const prefixLength = Number(parts[1]);
  return prefixLength >= 0 && prefixLength <= 32;
}


function displayKey(apiKey: IamApiKey) {
  return `${apiKey.keyPrefix}...${apiKey.keyLast4}`;
}

function apiKeyErrorMessage(error: unknown, fallback: string) {
  return error instanceof ApiError ? error.message : fallback;
}

function defaultExpiryPreset(keyType: IamApiKeyType): ExpiryPreset | undefined {
  if (keyType === 'SHORT_TERM') {
    return '30';
  }
  if (keyType === 'SCENARIO') {
    return 'NONE';
  }
  return undefined;
}

function expiryOptions(keyType: IamApiKeyType, existingExpiry?: string | null) {
  // An omitted PATCH value preserves an existing expiry. It cannot clear it.
  return keyType === 'SCENARIO' && !existingExpiry ? scenarioExpiryOptions : shortTermExpiryOptions;
}

const futureExpiryMessage = '到期时间必须晚于当前时间';

function hasElapsedExpiry(key: Pick<IamApiKey, 'keyType' | 'expiresAt'>) {
  return key.keyType !== 'NO_EXPIRY' && !!key.expiresAt && Date.parse(key.expiresAt) <= Date.now();
}

function presetExpiresAt(preset?: ExpiryPreset) {
  if (!preset || preset === 'NONE' || preset === 'CUSTOM') {
    return undefined;
  }
  const days = Number(preset);
  return new Date(Date.now() + days * 24 * 60 * 60 * 1000).toISOString();
}

function ipAllowlistRule(draft: string) {
  return {
    validator: async (_: unknown, values: string[] = []) => {
      const invalidEntry = normalizeIpAllowlist([...values, draft]).find((value) => !isValidIpAllowlistEntry(value));
      if (invalidEntry) throw new Error(`IP 或 CIDR 格式不正确：${invalidEntry}`);
    }
  };
}

type IpAllowlistInputProps = Pick<InputProps, 'id' | 'aria-invalid' | 'aria-describedby'> & {
  disabled?: boolean;
  value?: string[];
  onChange?: (value: string[]) => void;
  draft: string;
  onDraftChange: (value: string) => void;
  onDraftErrorChange: (value: string | null) => void;
};

function IpAllowlistInput({
  disabled,
  value = [],
  onChange,
  draft,
  onDraftChange,
  onDraftErrorChange,
  ...inputProps
}: IpAllowlistInputProps) {
  function commitDraft(rawValue = draft) {
    if (disabled) return;
    const entries = normalizeIpAllowlist([rawValue]);
    const invalidEntry = entries.find((entry) => !isValidIpAllowlistEntry(entry));
    if (invalidEntry) {
      onDraftErrorChange(`IP 或 CIDR 格式不正确：${invalidEntry}`);
      return;
    }
    if (entries.length > 0) {
      onChange?.(normalizeIpAllowlist([...value, ...entries]));
    }
    onDraftChange('');
    onDraftErrorChange(null);
  }

  function removeEntry(entry: string) {
    if (disabled) return;
    onChange?.(value.filter((item) => item !== entry));
  }

  function handleKeyDown(event: KeyboardEvent<HTMLInputElement>) {
    if (!draft.trim()) {
      return;
    }
    if (event.key === 'Enter' || event.key === 'Tab' || event.key === ',' || event.key === ';') {
      event.preventDefault();
      commitDraft();
    }
  }

  function handlePaste(event: ClipboardEvent<HTMLInputElement>) {
    const pastedText = event.clipboardData.getData('text');
    if (normalizeIpAllowlist([pastedText]).length <= 1) {
      return;
    }
    event.preventDefault();
    commitDraft(pastedText);
  }

  return (
    <Space direction="vertical" size={8} style={{ width: '100%' }}>
      {value.length > 0 && (
        <Space size={[4, 4]} wrap>
          {value.map((entry) => (
            <Tag key={entry} style={{ display: 'inline-flex', alignItems: 'center', gap: 4, marginInlineEnd: 0 }}>
              <span>{entry}</span>
              <Button
                aria-label={`移除 ${entry}`}
                icon={<CloseOutlined />}
                size="small"
                type="text"
                onClick={() => removeEntry(entry)}
              />
            </Tag>
          ))}
        </Space>
      )}
      <Space.Compact style={{ width: '100%' }}>
        <Input
          {...inputProps}
          value={draft}
          placeholder="添加 IPv4 或 CIDR"
          onBlur={(event) => {
            // Inserting a tag on pointer-down moves the footer out from under the click.
            // Submit already validates and includes the uncommitted draft.
            if (!event.relatedTarget?.closest('button')) commitDraft();
          }}
          onChange={(event) => {
            onDraftChange(event.target.value);
            onDraftErrorChange(null);
          }}
          onKeyDown={handleKeyDown}
          onPaste={handlePaste}
        />
        <Button
          aria-label="添加 IP 白名单项"
          icon={<PlusOutlined />}
          onMouseDown={(event) => event.preventDefault()}
          onClick={() => commitDraft()}
        />
      </Space.Compact>
    </Space>
  );
}

function OneTimeKeyField({ value }: { value: string }) {
  const field = useRef<InputRef>(null);
  const copy = useSubmissionLock();
  const [feedback, setFeedback] = useState<string>();
  async function copySecret() {
    setFeedback(undefined);
    try {
      await navigator.clipboard.writeText(value);
      setFeedback('API Key 已复制');
    } catch {
      field.current?.focus({ cursor: 'all' });
      setFeedback('无法自动复制，已选中明文，请手动复制。');
    }
  }
  return <>
    <Space.Compact style={{ width: '100%' }}>
      <Input ref={field} aria-label="API Key 明文" readOnly value={value} />
      <Button aria-label="复制 API Key" icon={<CopyOutlined aria-hidden />}
        loading={copy.pending} onClick={() => void copy.run(copySecret)} />
    </Space.Compact>
    {feedback && <div role="status">{feedback}</div>}
  </>;
}

type KeyIssuance = {
  kind: 'create' | 'reset';
  signal: AbortSignal;
  rawApiKey?: string;
};

function useKeyIssuanceOwner(allowed: boolean) {
  const owner = useRef<AbortController>();
  useLayoutEffect(() => {
    if (!allowed) return;
    const controller = new AbortController();
    owner.current = controller;
    return () => {
      controller.abort();
      owner.current = undefined;
    };
  }, [allowed]);
  return owner;
}

type AccountSecurityAuth = Pick<PlatformConsoleAuthState, 'me' | 'refreshMe' | 'sessionVersion'>;

export function AccountSecurityPage() {
  return <AccountSecurityView auth={useAuth()} />;
}

export function AccountSecurityView({ auth }: { auth: AccountSecurityAuth }) {
  return <AccountSecurityContent key={auth.sessionVersion} me={auth.me} refreshMe={auth.refreshMe} />;
}

function AccountSecurityContent({ me, refreshMe }: Omit<AccountSecurityAuth, 'sessionVersion'>) {
  const handleSubmitLock = useSubmissionLock();
  const keyActionLock = useSubmissionLock();
  const confirm = useConfirmAction();
  const requests = useRequestEpoch();
  const { message, feedbackError } = usePageFeedback();
  const [form] = Form.useForm<ApiKeyFormValues>();
  const selectedKeyType = Form.useWatch('keyType', form) ?? 'SHORT_TERM';
  const selectedExpiryPreset = Form.useWatch('expiryPreset', form)
    ?? defaultExpiryPreset(selectedKeyType);
  const authPermissionCodes = useMemo(() => normalizePermissionCodes(me?.permissionCodes), [me?.permissionCodes]);
  const superAdmin = me?.roleCodes?.includes('SUPER_ADMIN') ?? false;
  const hasCurrentPermission = useCallback((permissionCode: string) => (
    superAdmin || authPermissionCodes.some(
      (currentPermissionCode) => permissionCodeMatches(currentPermissionCode, permissionCode)
    )
  ), [authPermissionCodes, superAdmin]);
  const canReadApiKeys = hasCurrentPermission(API_KEY_SELF_READ);
  const canCreateApiKeys = hasCurrentPermission(API_KEY_SELF_CREATE);
  const canUpdateApiKeys = hasCurrentPermission(API_KEY_SELF_UPDATE);
  const canResetApiKeys = hasCurrentPermission(API_KEY_SELF_RESET);
  const canRevokeApiKeys = hasCurrentPermission(API_KEY_SELF_REVOKE);
  const hasApiKeyRowActions = canUpdateApiKeys || canResetApiKeys || canRevokeApiKeys;
  const [currentPermissionCodes, setCurrentPermissionCodes] = useState<string[]>(authPermissionCodes);
  const [apiKeys, setApiKeys] = useState<IamApiKey[]>([]);
  const keyTableWidth = hasApiKeyRowActions ? 1096 : 836;
  const { narrow: small, constrained, ref: listContainer } = useNarrowContainer(800, keyTableWidth);
  const narrow = small || constrained;
  const [loading, setLoading] = useState(true);
  const [listError, setListError] = useState<string>();
  const [saving, setSaving] = useState(false);
  const [actingId, setActingId] = useState<string | null>(null);
  const [dialogMode, setDialogMode] = useState<ApiKeyDialogMode>(null);
  const [permissionDialogMode, setPermissionDialogMode] = useState<PermissionDialogMode>(null);
  const [activeApiKey, setActiveApiKey] = useState<IamApiKey | null>(null);
  const [permissionTargetApiKey, setPermissionTargetApiKey] = useState<IamApiKey | null>(null);
  const [pendingCreatePayload, setPendingCreatePayload] = useState<ApiKeyBasePayload | null>(null);
  const [selectedPermissionCodes, setSelectedPermissionCodes] = useState<string[]>([]);
  const [permissionValidationError, setPermissionValidationError] = useState<string | null>(null);
  const [permissionCatalog, setPermissionCatalog] = useState<IamPermission[]>([]);
  const [permissionCatalogLoading, setPermissionCatalogLoading] = useState(false);
  const [permissionCatalogError, setPermissionCatalogError] = useState(false);
  const [uncertainIssue, setUncertainIssue] = useState<{ kind: KeyIssuance['kind']; name: string; signal: AbortSignal }>();
  const [keyIssuance, setKeyIssuance] = useState<KeyIssuance | null>(null);
  const canIssueReset = canReadApiKeys && canResetApiKeys;
  const createOwner = useKeyIssuanceOwner(canCreateApiKeys);
  const resetOwner = useKeyIssuanceOwner(canIssueReset);
  const issuanceAllowed = keyIssuance?.kind === 'create' ? canCreateApiKeys : canIssueReset;
  const protectedIssuance = issuanceAllowed && !keyIssuance?.signal.aborted ? keyIssuance : null;
  const protectIssuance = protectedIssuance !== null;
  const rawApiKey = protectedIssuance?.rawApiKey;
  const navigation = useDraftNavigationGuard(false, undefined, { pending: protectIssuance });
  useLayoutEffect(() => {
    setKeyIssuance(current => current?.signal.aborted ? null : current);
    setUncertainIssue(current => current?.signal.aborted ? undefined : current);
  }, [canCreateApiKeys, canIssueReset]);
  const [ipDraft, setIpDraft] = useState('');
  const refreshTrigger = useRef<HTMLButtonElement>(null);
  const keyOpener = useRef<ReturnType<typeof captureOverlayOpener>>();

  // Keep the original trigger through the form, permission picker and one-time secret.
  function startKeyAction(trigger: HTMLElement, execute: () => void) {
    trigger.focus({ preventScroll: true });
    keyOpener.current = captureOverlayOpener(trigger, () => refreshTrigger.current);
    execute();
  }

  const keyListBusy = loading || keyActionLock.pending || protectIssuance;
  const returnToKeyList = useCallback(() => {
    if (!keyListBusy && !dialogMode && !permissionDialogMode) keyOpener.current?.();
  }, [keyListBusy, dialogMode, permissionDialogMode]);
  // A confirmation may close while both the row and the refresh button are still disabled.
  useEffect(returnToKeyList, [returnToKeyList]);

  const availablePermissions = useMemo(() => uniquePermissions(
    permissionCatalog
      .filter((permission) => permission.status === 'ACTIVE')
      .filter(isApiKeyEnabledPermission)
      .filter((permission) => currentPermissionCodes.some(
        (currentPermissionCode) => permissionCodeMatches(currentPermissionCode, permission.permissionCode)
      ))
  ), [currentPermissionCodes, permissionCatalog]);
  const availablePermissionCodes = useMemo(
    () => availablePermissions.map((permission) => permission.permissionCode),
    [availablePermissions]
  );
  const selectedPermissionCodeSet = useMemo(
    () => new Set(selectedPermissionCodes),
    [selectedPermissionCodes]
  );

  const loadApiKeys = useCallback(async () => {
    const isCurrent = requests.begin('loadApiKeys');
    setListError(undefined);
    if (!canReadApiKeys) {
      setApiKeys([]);
      setLoading(false);
      return;
    }
    setLoading(true);
    try {
      const response = await listApiKeys();
      if (!isCurrent()) return;
      setApiKeys(response);
    } catch (error) {
      if (!isCurrent()) return;
      setApiKeys([]);
      setListError(error instanceof ApiError && error.kind === 'permission'
        ? '当前账号无权查看 API Key，请联系管理员核对权限。'
        : 'API Key 加载失败，请稍后重试。');
    } finally {
      if (isCurrent()) setLoading(false);
    }
  }, [requests, canReadApiKeys]);

  useEffect(() => {
    void loadApiKeys();
  }, [loadApiKeys]);

  useEffect(() => {
    setCurrentPermissionCodes(authPermissionCodes);
  }, [authPermissionCodes]);

  function rowActions(key: IamApiKey): ApiKeyAction[] {
    const actions: ApiKeyAction[] = [];
    const revoked = key.status === 'REVOKED';
    if (canUpdateApiKeys) {
      actions.push(
        { name: '编辑', icon: <EditOutlined />, disabled: revoked, execute: () => openEditDialog(key) },
        { name: '配置权限', icon: <EditOutlined />, disabled: revoked, execute: () => openPermissionDialogForEdit(key) },
        key.status === 'DISABLED'
          ? { name: '启用', icon: <CheckCircleOutlined />, loading: actingId === key.apiKeyId, execute: () => void handleEnable(key) }
          : { name: '停用', icon: <StopOutlined />, danger: true, disabled: key.status !== 'ACTIVE', execute: () => confirmKeyAction(key, 'disable') }
      );
    }
    if (canResetApiKeys) actions.push({
      name: '重置', icon: <ReloadOutlined />, danger: true, disabled: revoked, execute: () => confirmKeyAction(key, 'reset')
    });
    if (canRevokeApiKeys) actions.push({
      name: '撤销', icon: <DeleteOutlined />, danger: true, disabled: revoked, execute: () => confirmKeyAction(key, 'revoke')
    });
    return actions;
  }

  function renderKeyActions(key: IamApiKey) {
    const actions = rowActions(key);
    if (!actions.length) return null;
    if (narrow) return <ApiKeyMenu apiKey={key} actions={actions} busy={keyListBusy} onAction={startKeyAction} />;
    return <Space size={4} wrap>
      {actions.map(action => (
        <Button key={action.name} aria-label={`${action.name} ${key.keyName}`} aria-describedby={`key-${key.apiKeyId}`}
          icon={action.icon} danger={action.danger} loading={action.loading} disabled={keyListBusy || action.disabled}
          size="small" onClick={event => startKeyAction(event.currentTarget, action.execute)}>
          {action.name === '配置权限' ? '权限' : action.name}
        </Button>
      ))}
    </Space>;
  }

  const compactColumns: ColumnsType<IamApiKey> = [{
    title: '密钥与操作',
    render: (_, key) => <div style={{ display: 'grid', gap: 8, gridTemplateColumns: 'minmax(0, 1fr)', overflowWrap: 'anywhere' }}>
      <Typography.Text strong>{key.keyName}</Typography.Text>
      <Typography.Text code>{displayKey(key)}</Typography.Text>
      <Space wrap>
        {renderKeyStatus(key.status)}
        {keyTypeOptions.find(option => option.value === key.keyType)?.label ?? key.keyType}
      </Space>
      <Typography.Text type="secondary">IP 白名单 {key.allowedIpCidrs.join(', ') || '-'}</Typography.Text>
      <Typography.Text type="secondary">最近使用 {formatDateTime(key.lastUsedAt)}</Typography.Text>
      {renderKeyActions(key)}
    </div>
  }];

  const columns: ColumnsType<IamApiKey> = [
    {
      title: '名称',
      dataIndex: 'keyName',
      width: 142
    },
    {
      title: 'Key',
      width: 168,
      render: (_, apiKey) => <Typography.Text id={`key-${apiKey.apiKeyId}`} code>{displayKey(apiKey)}</Typography.Text>
    },
    {
      title: '类型',
      dataIndex: 'keyType',
      width: 108,
      render: (keyType: IamApiKeyType) => (
        <Tag>{keyTypeOptions.find((option) => option.value === keyType)?.label ?? keyType}</Tag>
      )
    },
    {
      title: '状态',
      dataIndex: 'status',
      width: 90,
      render: renderKeyStatus
    },
    {
      title: 'IP 白名单',
      dataIndex: 'allowedIpCidrs',
      width: 142,
      render: (allowedIpCidrs: string[]) => allowedIpCidrs.length === 0 ? '-' : allowedIpCidrs.join(', ')
    },
    {
      title: '最近使用',
      dataIndex: 'lastUsedAt',
      width: 168,
      render: (lastUsedAt?: string) => formatDateTime(lastUsedAt)
    },
    ...(hasApiKeyRowActions ? [{
      title: '操作',
      key: 'actions',
      fixed: 'right' as const,
      width: 268,
      render: (_: unknown, apiKey: IamApiKey) => renderKeyActions(apiKey)
    }] : [])
  ];

  function openCreateDialog() {
    setSelectedPermissionCodes([]);
    setActiveApiKey(null);
    form.setFieldsValue({
      keyName: '',
      keyType: 'SHORT_TERM',
      expiryPreset: '30',
      scenarioCode: undefined,
      noExpiryReason: undefined,
      expiresAt: undefined,
      allowedIpCidrs: []
    });
    setIpDraft('');
    setDialogMode('create');
  }

  function openEditDialog(apiKey: IamApiKey) {
    setActiveApiKey(apiKey);
    form.setFieldsValue({
      keyName: apiKey.keyName,
      keyType: apiKey.keyType,
      expiryPreset: apiKey.expiresAt ? 'CUSTOM' : defaultExpiryPreset(apiKey.keyType),
      scenarioCode: apiKey.scenarioCode,
      noExpiryReason: apiKey.noExpiryReason,
      expiresAt: apiKey.expiresAt ? dayjs(apiKey.expiresAt) : undefined,
      allowedIpCidrs: apiKey.allowedIpCidrs
    });
    setIpDraft('');
    setDialogMode('edit');
  }

  const closeDialog = useCallback(() => {
    setDialogMode(null);
    setActiveApiKey(null);
    setIpDraft('');
    form.resetFields();
  }, [form]);

  async function reloadPermissionCatalog() {
    const isCurrent = requests.begin('permissionCatalog');
    setPermissionCatalog([]);
    setPermissionCatalogLoading(true);
    setPermissionCatalogError(false);
    setPermissionValidationError(null);
    try {
      const [nextMe, catalog] = await Promise.all([refreshMe(), listPermissions({ permissionType: 'API' })]);
      if (!isCurrent()) return;
      if (!nextMe) {
        setPermissionCatalogError(true);
        return;
      }
      const codes = normalizePermissionCodes(nextMe.permissionCodes);
      setCurrentPermissionCodes(codes);
      setPermissionCatalog(catalog);
      setSelectedPermissionCodes(current => selectAllowedPermissionCodes(current, codes));
    } catch {
      if (isCurrent()) setPermissionCatalogError(true);
    } finally {
      if (isCurrent()) setPermissionCatalogLoading(false);
    }
  }

  function openPermissionDialogForCreate(payload: ApiKeyBasePayload) {
    setPendingCreatePayload(payload);
    setPermissionTargetApiKey(null);
    closeDialog();
    setPermissionDialogMode('create');
    void reloadPermissionCatalog();
  }

  function openPermissionDialogForEdit(apiKey: IamApiKey) {
    setPendingCreatePayload(null);
    setPermissionTargetApiKey(apiKey);
    setSelectedPermissionCodes(apiKey.permissionCodes);
    setPermissionDialogMode('edit');
    void reloadPermissionCatalog();
  }

  const closePermissionDialog = useCallback(() => {
    requests.invalidate('permissionCatalog');
    setPermissionCatalogLoading(false);
    setPermissionDialogMode(null);
    setPermissionTargetApiKey(null);
    setPendingCreatePayload(null);
    setSelectedPermissionCodes([]);
    setPermissionValidationError(null);
  }, [requests]);

  useEffect(() => {
    if (canCreateApiKeys) return;
    if (dialogMode === 'create') closeDialog();
    if (permissionDialogMode === 'create') closePermissionDialog();
  }, [canCreateApiKeys, closeDialog, closePermissionDialog, dialogMode, permissionDialogMode]);

  function handleKeyTypeChange(keyType: IamApiKeyType) {
    if (keyType === 'SHORT_TERM') {
      form.setFieldsValue({
        expiryPreset: '30',
        expiresAt: undefined,
        scenarioCode: undefined,
        noExpiryReason: undefined
      });
      return;
    }
    if (keyType === 'SCENARIO') {
      form.setFieldsValue({
        expiryPreset: 'NONE',
        expiresAt: undefined,
        noExpiryReason: undefined
      });
      return;
    }
    form.setFieldsValue({ expiryPreset: undefined, expiresAt: undefined });
  }

  async function handleSubmit() {
    return handleSubmitLock.run(async () => {
    const values = await form.validateFields();
    const scenarioCode = values.scenarioCode?.trim();
    const noExpiryReason = values.noExpiryReason?.trim();
    const expiresAt = values.expiryPreset === 'CUSTOM'
      ? values.expiresAt?.toISOString()
      : presetExpiresAt(values.expiryPreset);
    const payload: ApiKeyBasePayload = {
      keyName: values.keyName.trim(),
      keyType: values.keyType,
      ...(values.keyType !== 'SHORT_TERM' && scenarioCode ? { scenarioCode } : {}),
      ...(values.keyType === 'NO_EXPIRY' && noExpiryReason ? { noExpiryReason } : {}),
      allowedIpCidrs: normalizeIpAllowlist([...(values.allowedIpCidrs ?? []), ipDraft]),
      ...(values.keyType !== 'NO_EXPIRY' && expiresAt ? { expiresAt } : {})
    };
    setSaving(true);
    try {
      if (dialogMode === 'create') {
        openPermissionDialogForCreate(payload);
      }
      if (dialogMode === 'edit' && activeApiKey) {
        await updateApiKey(activeApiKey.apiKeyId, {
          keyName: payload.keyName,
          allowedIpCidrs: payload.allowedIpCidrs,
          ...(payload.expiresAt ? { expiresAt: payload.expiresAt } : {})
        });
        message.success('API Key 已更新');
        closeDialog();
        await loadApiKeys();
      }
    } catch (error) {
      message.error(apiKeyErrorMessage(error, 'API Key 保存失败'));

      throw error;
    } finally {
      setSaving(false);
    }

    });
  }

  async function handlePermissionSubmit() {
    if (permissionCatalogLoading || permissionCatalogError) return;
    const signal = createOwner.current?.signal;
    return handleSubmitLock.run(async () => {
      const permissionCodes = compactPermissionCodes(
        selectAllowedPermissionCodes(
          selectAllowedPermissionCodes(selectedPermissionCodes, currentPermissionCodes),
          availablePermissionCodes
        )
      );
      if (permissionCodes.length === 0) {
        setPermissionValidationError('请选择至少一个权限');
        return;
      }
      // The chosen time can elapse while the operator is assigning permissions.
      if (permissionDialogMode === 'create' && pendingCreatePayload && hasElapsedExpiry(pendingCreatePayload)) {
        form.setFieldsValue({
          ...pendingCreatePayload,
          expiryPreset: 'CUSTOM',
          expiresAt: dayjs(pendingCreatePayload.expiresAt)
        });
        setPendingCreatePayload(null);
        setPermissionDialogMode(null);
        setDialogMode('create');
        return;
      }
      const isCurrent = requests.begin('savePermissions');
      if (!isCurrent()) return;
      setPermissionValidationError(null);
      setSaving(true);
      try {
        if (permissionDialogMode === 'create' && pendingCreatePayload) {
          const issued = await issueSecret('create', pendingCreatePayload.keyName, signal, () => createApiKey({ ...pendingCreatePayload, permissionCodes }));
          if (!issued || !isCurrent()) return;
          message.success('API Key 已创建');
          closePermissionDialog();
          closeDialog();
        }
        if (permissionDialogMode === 'edit' && permissionTargetApiKey) {
          await updateApiKey(permissionTargetApiKey.apiKeyId, { permissionCodes });
          if (!isCurrent()) return;
          message.success('API Key 权限已更新');
          closePermissionDialog();
        }
        await loadApiKeys();
      } catch (error) {
        if (isCurrent()) setPermissionValidationError(apiKeyErrorMessage(error, 'API Key 权限保存失败，请重试。'));
      } finally {
        if (isCurrent()) setSaving(false);
      }
    });
  }

  function togglePermission(permissionCode: string, checked: boolean) {
    setPermissionValidationError(null);
    setSelectedPermissionCodes((current) => {
      if (checked) {
        const withoutCoveredCodes = current.filter((value) => !permissionCodeMatches(permissionCode, value));
        return withoutCoveredCodes.includes(permissionCode)
          ? withoutCoveredCodes
          : [...withoutCoveredCodes, permissionCode];
      }
      return current.filter((value) => value !== permissionCode);
    });
  }

  function togglePermissionGroup(
    permissionCodes: string[],
    effectivePermissionCodes: string[],
    checked: boolean
  ) {
    setPermissionValidationError(null);
    const permissionCodeSet = new Set(permissionCodes);
    setSelectedPermissionCodes((current) => {
      const withoutSelectedCodes = current.filter((permissionCode) => !permissionCodeSet.has(permissionCode));
      if (!checked) {
        return withoutSelectedCodes;
      }
      return compactPermissionCodes([...withoutSelectedCodes, ...effectivePermissionCodes]);
    });
  }

  function renderPermissionLabel(permission: IamPermission, testId: string) {
    return (
      <span
        data-testid={testId}
        style={{ display: 'inline-flex', alignItems: 'center', gap: 8, whiteSpace: 'nowrap' }}
      >
        <span>{permission.permissionName}</span>
        <Typography.Text code type="secondary" style={{ whiteSpace: 'nowrap' }}>
          {permission.permissionCode}
        </Typography.Text>
      </span>
    );
  }

  function renderPermissionGroupCheckbox(
    label: ReactNode,
    ariaLabel: string,
    permissionCodes: string[],
    effectivePermissionCodes: string[]
  ) {
    const checked = effectivePermissionCodes.every((permissionCode) => selectedPermissionCodes.some(
      (selectedPermissionCode) => permissionCodeMatches(selectedPermissionCode, permissionCode)
    ));
    const indeterminate = !checked && permissionCodes.some((permissionCode) => selectedPermissionCodes.some(
      (selectedPermissionCode) => permissionCodeMatches(selectedPermissionCode, permissionCode)
    ));
    return (
      <Checkbox
        aria-label={ariaLabel}
        checked={checked}
        disabled={saving}
        indeterminate={indeterminate}
        onChange={(event) => togglePermissionGroup(permissionCodes, effectivePermissionCodes, event.target.checked)}
      >
        {label}
      </Checkbox>
    );
  }

  function renderPermission(permission: IamPermission) {
    const inheritedFromWildcard = !selectedPermissionCodeSet.has(permission.permissionCode)
      && selectedPermissionCodes.some((selectedPermissionCode) => permissionCodeMatches(
        selectedPermissionCode,
        permission.permissionCode
      ));
    return (
      <Checkbox
        aria-label={permission.permissionName}
        checked={inheritedFromWildcard || selectedPermissionCodeSet.has(permission.permissionCode)}
        disabled={saving || inheritedFromWildcard}
        onChange={(event) => togglePermission(permission.permissionCode, event.target.checked)}
      >
        {renderPermissionLabel(permission, `api-key-permission-label-${permission.permissionCode}`)}
      </Checkbox>
    );
  }

  function permissionTreeData(): DataNode[] {
    const modules = new Map<string, Map<string, IamPermission[]>>();
    for (const permission of availablePermissions) {
      const moduleCode = moduleCodeOf(permission);
      const resourceCode = resourceCodeOf(permission);
      const resources = modules.get(moduleCode) ?? new Map<string, IamPermission[]>();
      const permissions = resources.get(resourceCode) ?? [];
      modules.set(moduleCode, resources);
      resources.set(resourceCode, [...permissions, permission]);
    }
    return Array.from(modules.entries()).map(([moduleCode, resources]) => {
      const modulePermissions = Array.from(resources.values()).flat();
      const modulePermissionCodes = modulePermissions.map((permission) => permission.permissionCode);
      const effectiveModulePermissionCodes = Array.from(resources.values())
        .flatMap(effectivePermissionCodesForResource);
      return {
        key: `module:${moduleCode}`,
        title: renderPermissionGroupCheckbox(
          moduleCode,
          `${moduleCode} 模块`,
          modulePermissionCodes,
          effectiveModulePermissionCodes
        ),
        children: Array.from(resources.entries()).map(([resourceCode, permissions]) => {
          const wildcardPermission = wildcardPermissionForResource(permissions);
          const actionPermissions = permissions.filter((permission) => !isWildcardPermission(permission));
          return {
            key: `resource:${resourceCode}`,
            title: renderPermissionGroupCheckbox(
              wildcardPermission
                ? renderPermissionLabel(
                    wildcardPermission,
                    `api-key-resource-permission-label-${wildcardPermission.permissionCode}`
                  )
                : resourceCode,
              wildcardPermission?.permissionName ?? resourceCode,
              permissions.map((permission) => permission.permissionCode),
              effectivePermissionCodesForResource(permissions)
            ),
            children: actionPermissions.map((permission) => ({
              key: `permission:${permission.permissionCode}`,
              title: renderPermission(permission)
            }))
          };
        })
      };
    });
  }

  async function issueSecret(
    kind: KeyIssuance['kind'],
    name: string,
    signal: AbortSignal | undefined,
    execute: () => Promise<IamApiKeySecretResponse>
  ) {
    if (!signal || signal.aborted) return false;
    const issuance = { kind, signal };
    setKeyIssuance(issuance);
    try {
      const { rawApiKey } = await execute();
      if (signal.aborted) return false;
      if (typeof rawApiKey !== 'string' || !rawApiKey.trim()) {
        throw new ApiError('server', '本次操作未返回密钥明文，请核对密钥列表。');
      }
      setKeyIssuance(current => current === issuance ? { ...issuance, rawApiKey } : current);
      return true;
    } catch (error) {
      if (signal.aborted) return false;
      setKeyIssuance(current => current === issuance ? null : current);
      if (isMutationRejected(error)) throw error;
      // These writes cannot be replayed. A list read can recover status but never the one-time value.
      setUncertainIssue({ kind, name, signal });
      if (kind === 'create') closePermissionDialog();
      await loadApiKeys();
      return false;
    }
  }

  function confirmKeyAction(apiKey: IamApiKey, action: keyof typeof keyActions) {
    if (keyActionLock.isLocked() || protectIssuance) return;
    const { label, description } = keyActions[action];
    const signal = action === 'reset' ? resetOwner.current?.signal : undefined;
    if (action === 'reset' && !signal) return;
    const needsExpiry = action === 'reset' && hasElapsedExpiry(apiKey);
    const expiryRequired = new Error('请为新密钥选择有效期');
    const justExpired = new Error('原有效期已过，请重新打开重置窗口选择有效期');
    let renewal: ExpiryPreset | undefined;
    const execute = action === 'reset'
      ? (id: string) => {
          const expiresAt = presetExpiresAt(renewal);
          if (needsExpiry && !expiresAt) throw expiryRequired;
          if (!needsExpiry && hasElapsedExpiry(apiKey)) throw justExpired;
          return issueSecret('reset', apiKey.keyName, signal, () => expiresAt ? resetApiKey(id, { expiresAt }) : resetApiKey(id));
        }
      : keyActions[action].execute;
    const summary = `密钥标识 ${displayKey(apiKey)}。${description}`;
    void confirm({
      title: `${label} API Key“${apiKey.keyName}”？`,
      content: needsExpiry ? (
        <Space direction="vertical">
          <span>{summary}</span>
          <span>原有效期已过，请选择新密钥的有效期。</span>
          <Radio.Group
            {...{ role: 'radiogroup' }}
            aria-label="新密钥有效期"
            options={shortTermExpiryOptions.filter(option => option.value !== 'CUSTOM')}
            onChange={event => { renewal = event.target.value; }}
          />
        </Space>
      ) : summary,
      okText: `${label}密钥`,
      returnFocusTo: () => refreshTrigger.current,
      danger: true,
      signal,
      getErrorMessage: error => error instanceof Error && (error === expiryRequired || error === justExpired)
        ? error.message
        : apiKeyErrorMessage(error, `API Key ${label}失败，请重试。`),
      canRetry: error => error !== justExpired,
      onConfirm: () => runKeyAction(apiKey, execute, label)
    });
  }

  async function handleEnable(apiKey: IamApiKey) {
    if (keyActionLock.isLocked()) return;
    try {
      await runKeyAction(apiKey, enableApiKey, '启用');
    } catch (error) {
      message.error(apiKeyErrorMessage(error, 'API Key 启用失败，请重试。'));
    }
  }

  function runKeyAction(
    apiKey: IamApiKey,
    execute: (id: string) => Promise<void | boolean>,
    label: string
  ) {
    return keyActionLock.run(async () => {
      const isCurrent = requests.begin('keyAction');
      if (!isCurrent()) return;
      setActingId(apiKey.apiKeyId);
      try {
        const result = await execute(apiKey.apiKeyId);
        if (result === false || !isCurrent()) return;
        message.success(`API Key 已${label}`);
        void loadApiKeys();
      } catch (error) {
        if (isCurrent()) throw error;
      } finally {
        if (isCurrent()) setActingId(null);
      }
    });
  }

  const modalEditor1 = useEditorInteraction({ open: Boolean(dialogMode !== null), busy: saving, onClose: closeDialog });

  return <>{feedbackError}
    {navigation.hasRouter && <DraftRouteGuard blocked={false} pending={protectIssuance} />}
    {(
    <Space direction="vertical" size={16} style={{ width: '100%' }}>
      <Space style={{ width: '100%', justifyContent: 'space-between' }}>
        <Typography.Title level={1} className="console-workspace-heading" style={{ margin: 0 }}>
          账号安全
        </Typography.Title>
        {canCreateApiKeys && (
          <Button aria-label="新建 API Key" icon={<PlusOutlined />} type="primary" disabled={protectIssuance} onClick={event => startKeyAction(event.currentTarget, openCreateDialog)}>
            新建 API Key
          </Button>
        )}
      </Space>
      <Card>
        <Descriptions column={{ xs: 1, sm: 2, lg: 3 }}>
          <Descriptions.Item label="当前用户">
            {me?.principal.displayName ?? '-'}
          </Descriptions.Item>
          <Descriptions.Item label="用户 ID">
            {me?.principal.principalId ?? '-'}
          </Descriptions.Item>
          <Descriptions.Item label="当前租户">
            {me?.tenant.tenantName ?? '-'}
          </Descriptions.Item>
        </Descriptions>
      </Card>
      {uncertainIssue && !uncertainIssue.signal.aborted && (
        <Alert
          type="warning"
          showIcon
          message={`无法确认${uncertainIssue.kind === 'create' ? '新建' : '重置'}结果 · ${uncertainIssue.name}`}
          description={canReadApiKeys
            ? '请核对列表中的名称、尾号和状态，避免重复提交。若已生成新密钥，明文无法补取。'
            : '请联系管理员核对结果，避免重复提交。明文无法补取。'}
          action={<Button disabled={keyListBusy} onClick={() => {
            setUncertainIssue(undefined);
            if (refreshTrigger.current) refreshTrigger.current.focus();
            else keyOpener.current?.();
          }}>我已核对</Button>}
        />
      )}
      {canReadApiKeys && (
        <Card title="API Key" extra={<Button ref={refreshTrigger} aria-label="刷新 API Key" icon={<ReloadOutlined />}
          disabled={keyListBusy} onClick={event => startKeyAction(event.currentTarget, loadApiKeys)}>刷新</Button>}>
          <div ref={listContainer} aria-busy={loading}>
            {listError ? <Alert type="error" showIcon message={listError}
              action={<Button onClick={() => void loadApiKeys()}>重试</Button>} /> : <Table size="small"
              rowKey="apiKeyId"
              columns={narrow ? compactColumns : columns}
              showHeader={!narrow}
              tableLayout={narrow ? 'fixed' : undefined}
              dataSource={apiKeys}
              loading={loading}
              locale={{ emptyText: loading ? <span role="status">正在加载密钥…</span> : <Empty description="当前账号暂无 API Key" /> }}
              pagination={false}
              scroll={narrow ? undefined : { x: keyTableWidth }}
            />}
          </div>
        </Card>
      )}
      <Modal maskClosable={!modalEditor1.pending} keyboard={!modalEditor1.pending} closable={!modalEditor1.pending} cancelButtonProps={{ ...({}), disabled: modalEditor1.pending }}
        title={dialogMode === 'edit' ? '编辑 API Key' : '新建 API Key'}
        open={dialogMode !== null}
        afterOpenChange={open => {
          if (open && dialogMode === 'create' && form.getFieldValue('expiresAt')?.valueOf() <= Date.now()) {
            modalEditor1.markDirty();
            modalEditor1.reportFieldError(form, 'expiresAt', futureExpiryMessage);
          }
        }}
        afterClose={returnToKeyList}
        onCancel={() => void modalEditor1.close()}
        onOk={() => void modalEditor1.submit(async () => { await handleSubmit(); }, form)}
        confirmLoading={modalEditor1.pending}
        destroyOnHidden
      >
      {modalEditor1.error && <Alert type="error" showIcon message={modalEditor1.error} />}
        <Form disabled={modalEditor1.pending} scrollToFirstError={{ focus: true }} onValuesChange={modalEditor1.markDirty} form={form} layout="vertical" initialValues={{ keyType: 'SHORT_TERM' }}>
          <Form.Item label="Key 名称" name="keyName" htmlFor="api-key-name" rules={[{ required: true, whitespace: true, message: '请输入 Key 名称' }]}>
            <Input id="api-key-name" />
          </Form.Item>
          <Form.Item label="Key 类型" name="keyType" htmlFor="api-key-type" rules={[{ required: true, message: '请选择 Key 类型' }]}>
            <Select
              id="api-key-type"
              disabled={(dialogMode === 'edit') || modalEditor1.pending}
              onChange={handleKeyTypeChange}
              options={keyTypeOptions}
            />
          </Form.Item>
          {selectedKeyType !== 'SHORT_TERM' && (
            <Form.Item
              label="场景编码"
              name="scenarioCode"
              htmlFor="api-key-scenario-code"
              rules={[{ required: true, whitespace: true, message: '请输入场景编码' }]}
            >
              <Input id="api-key-scenario-code" disabled={(dialogMode === 'edit') || modalEditor1.pending} />
            </Form.Item>
          )}
          {selectedKeyType === 'NO_EXPIRY' && (
            <Form.Item
              label="不限时原因"
              name="noExpiryReason"
              htmlFor="api-key-no-expiry-reason"
              rules={[{ required: true, whitespace: true, message: '请输入不限时原因' }]}
            >
              <Input.TextArea
                id="api-key-no-expiry-reason"
                autoSize={{ minRows: 2, maxRows: 4 }}
                disabled={(dialogMode === 'edit') || modalEditor1.pending}
              />
            </Form.Item>
          )}
          {selectedKeyType !== 'NO_EXPIRY' && (
            <Form.Item
              label="有效期"
              name="expiryPreset"
              rules={[{ required: selectedKeyType === 'SHORT_TERM', message: '请选择有效期' }]}
            >
              <Radio.Group {...{ role: 'radiogroup' }} aria-label="有效期"
                optionType="button"
                buttonStyle="solid"
                options={expiryOptions(selectedKeyType, activeApiKey?.expiresAt)}
              />
            </Form.Item>
          )}
          {selectedKeyType !== 'NO_EXPIRY' && selectedExpiryPreset === 'CUSTOM' && (
            <Form.Item
              label="自定义到期时间"
              name="expiresAt"
              rules={[
                { required: true, message: '请选择到期时间' },
                { validator: async (_, value?: Dayjs) => {
                  // An existing expired key may still be renamed without changing its lifetime.
                  if (value && value.valueOf() <= Date.now() && value.valueOf() !== Date.parse(activeApiKey?.expiresAt ?? '')) {
                    throw new Error(futureExpiryMessage);
                  }
                } }
              ]}
            >
              <DatePicker
                showTime
                style={{ width: '100%' }}
                format="YYYY-MM-DD HH:mm"
                placeholder="选择到期时间"
              />
            </Form.Item>
          )}
          {selectedKeyType === 'NO_EXPIRY' && (
            <Alert message="不限时 Key 建议配置 IP 白名单" showIcon type="warning" />
          )}
          <Form.Item
            label="IP 白名单"
            name="allowedIpCidrs"
            rules={[ipAllowlistRule(ipDraft)]}
          >
            <IpAllowlistInput disabled={modalEditor1.pending}
              draft={ipDraft}
              onDraftChange={(value) => {
                setIpDraft(value);
                if (value) modalEditor1.markDirty();
              }}
              onDraftErrorChange={(error) => form.setFields([{ name: 'allowedIpCidrs', errors: error ? [error] : [] }])}
            />
          </Form.Item>
        </Form>
      </Modal>
      <Modal
        title="配置 API Key 权限"
        open={permissionDialogMode !== null}
        afterClose={returnToKeyList}
        onCancel={closePermissionDialog}
        onOk={() => void handlePermissionSubmit()}
        okButtonProps={{ disabled: permissionCatalogLoading || permissionCatalogError }}
        confirmLoading={saving}
        maskClosable={!saving}
        keyboard={!saving}
        closable={!saving}
        cancelButtonProps={{ disabled: saving }}
        width={720}
        destroyOnHidden
      >
        <Space direction="vertical" size={12} style={{ width: '100%' }}>
          {permissionValidationError && <Alert message={permissionValidationError} showIcon type="error" />}
          {permissionCatalogError ? (
            <Alert
              message="权限列表加载失败，请重试。"
              showIcon
              type="error"
              action={<Button onClick={() => void reloadPermissionCatalog()}>重新加载权限</Button>}
            />
          ) : permissionCatalogLoading ? (
            <Typography.Text type="secondary">正在加载权限...</Typography.Text>
          ) : availablePermissions.length === 0 ? (
            <Empty description="当前用户暂无可用于 API Key 的权限" />
          ) : (
            <div style={{ maxHeight: 420, overflow: 'auto' }}>
              <Tree
                blockNode
                defaultExpandAll
                selectable={false}
                treeData={permissionTreeData()}
              />
            </div>
          )}
        </Space>
      </Modal>
      <Modal
        title="保存 API Key"
        open={Boolean(rawApiKey)}
        afterClose={returnToKeyList}
        closable={false}
        keyboard={false}
        maskClosable={false}
        footer={(
          <Button type="primary" onClick={() => setKeyIssuance(null)}>
            我已保存
          </Button>
        )}
        destroyOnHidden
      >
        <Space direction="vertical" size={12} style={{ width: '100%' }}>
          <Alert message="明文只显示一次，关闭后无法再次查看。" showIcon type="warning" />
          {rawApiKey && <OneTimeKeyField value={rawApiKey} />}
        </Space>
      </Modal>
    </Space>
  )}</>;
}
