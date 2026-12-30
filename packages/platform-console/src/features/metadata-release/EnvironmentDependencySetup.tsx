import { Alert, Button, Card, Space, Tag, Typography } from 'antd';
import { CheckCircleOutlined, DatabaseOutlined } from '@ant-design/icons';
import { useEffect, useRef, useState, type Ref } from 'react';

import { releaseResourceManagementPath } from './releaseResourceAdapters';
import { captureDataSourceConfigRevision } from '../../shared/api/dataExchangeApi';
import type { ExchangeDataSource } from '../../shared/api/dataExchangeApi';
import { listEnvironmentBindings, preflightInstallation, saveEnvironmentBinding } from '../../shared/api/metadataReleaseApi';
import type { EnvironmentBindingView, EnvironmentDependencyView, PreflightView } from '../../shared/api/metadataReleaseApi';
import { usePermission } from '../permissions/usePermission';
import { useReleaseScopes } from './useReleaseScopes';
import { findTargetDataSource } from './targetDataSources';
import './metadataReleaseInstallation.css';

type Props = {
  installationId: string;
  requirements: EnvironmentDependencyView[];
  bindings: EnvironmentBindingView[];
  bindingsLoaded: boolean;
  disabled: boolean;
  checked?: boolean;
  checkButtonRef?: Ref<HTMLButtonElement>;
  onPreparing: () => void;
  onBindingsChanged: (bindings: EnvironmentBindingView[]) => void;
  onChecked: (result: PreflightView) => void;
  onFinished: () => void;
  onInstallationVariant?: (installationId: string) => void;
};

export function EnvironmentDependencySetup({ installationId, requirements, bindings, bindingsLoaded, disabled, checked = false, checkButtonRef,
  onPreparing, onBindingsChanged, onChecked, onFinished, onInstallationVariant }: Props) {
  const scopes = useReleaseScopes();
  const canReadSources = usePermission(['data-exchange:data-source:read']) && scopes.dataSources;
  const canCapture = usePermission(['data-exchange:data-source:update']) && scopes.dataSources;
  const canBind = usePermission(['metadata-release:binding:write']) && scopes.bindings;
  const canCheck = usePermission(['metadata-release:installation:install']) && scopes.installations;
  const canReadBindings = usePermission(['metadata-release:binding:read']) && scopes.bindings;
  const [sources, setSources] = useState<Record<string, ExchangeDataSource | undefined>>({});
  const [loading, setLoading] = useState(true);
  const [refresh, setRefresh] = useState(0);
  const [running, setRunning] = useState(false);
  const [progress, setProgress] = useState<string>();
  const [error, setError] = useState<string>();
  const loadSequence = useRef(0);
  const operationSequence = useRef(0);
  const inFlight = useRef(false);

  useEffect(() => {
    operationSequence.current += 1;
    inFlight.current = false;
    setRunning(false);
    setProgress(undefined);
    setError(undefined);
    return () => { operationSequence.current += 1; onFinished(); };
  }, [installationId, canBind, canCapture, canCheck, canReadBindings, canReadSources, requirements, onFinished]);

  useEffect(() => {
    const seq = ++loadSequence.current;
    setSources({});
    setLoading(true);
    setError(undefined);
    const isCurrent = () => loadSequence.current === seq;
    void Promise.all(requirements.map(async (requirement) => [requirement.logicalKey,
      canReadSources && requirement.kind === 'EXCHANGE_DATA_SOURCE' && requirement.sourceResourceCode
        ? await findTargetDataSource(requirement.sourceResourceCode, isCurrent) : undefined
    ] as const)).then((entries) => {
      if (isCurrent()) setSources(Object.fromEntries(entries));
    }).catch((caught) => {
      if (isCurrent()) setError(messageOf(caught, '目标数据源加载失败，请重新匹配'));
    }).finally(() => { if (isCurrent()) setLoading(false); });
    return () => { loadSequence.current += 1; };
  }, [installationId, requirements, canReadSources, refresh]);

  const missing = requirements.filter((requirement) => !bindings.some((binding) => binding.logicalKey === requirement.logicalKey));
  const hasDependencies = requirements.length > 0;
  const canPrepare = canCheck && !loading && !disabled && (!hasDependencies || (canReadBindings
    && (!bindingsLoaded || missing.every((requirement) => requirement.kind === 'EXCHANGE_DATA_SOURCE'
      && canReadSources && canCapture && canBind && sources[requirement.logicalKey]))));

  async function prepare() {
    if (!canPrepare || inFlight.current) return;
    inFlight.current = true;
    const seq = ++operationSequence.current;
    const isCurrent = () => operationSequence.current === seq;
    setRunning(true);
    setError(undefined);
    onPreparing();
    try {
      let current: EnvironmentBindingView[] = [];
      if (hasDependencies) {
        setProgress('读取已保存的绑定');
        current = await listEnvironmentBindings(installationId);
        if (!isCurrent()) return;
        onBindingsChanged(current);
      }
      for (const requirement of requirements) {
        if (current.some((binding) => binding.logicalKey === requirement.logicalKey)) continue;
        const versionId = sources[requirement.logicalKey]?.currentPublishedVersionId;
        if (!versionId || requirement.kind !== 'EXCHANGE_DATA_SOURCE' || !canBind || !canCapture || !canReadSources) {
          throw new Error(`请先配置目标依赖 ${requirement.logicalKey}`);
        }
        setProgress(`正在保存 ${requirement.logicalKey}`);
        const revision = await captureDataSourceConfigRevision(versionId);
        if (!isCurrent()) return;
        const updated = await saveEnvironmentBinding(installationId, {
          logicalKey: requirement.logicalKey, value: { kind: 'EXCHANGE_DATA_SOURCE', versionId, configRevisionId: revision.revisionId }, expectedRevision: '0'
        });
        if (!isCurrent()) return;
        if (updated.installationId !== installationId) {
          if (!onInstallationVariant) throw new Error('已创建新的安装记录，请返回发布列表继续配置');
          onInstallationVariant(updated.installationId);
          return;
        }
        current = [...current.filter((binding) => binding.logicalKey !== updated.logicalKey), updated];
        onBindingsChanged(current);
      }
      setProgress('正在检查依赖和版本兼容性');
      const checked = await preflightInstallation(installationId);
      if (isCurrent()) onChecked(checked);
    } catch (caught) {
      if (isCurrent()) setError(messageOf(caught, '准备未完成，已保存的绑定会保留，请重试'));
    } finally {
      if (isCurrent()) {
        inFlight.current = false;
        setRunning(false);
        setProgress(undefined);
        onFinished();
      }
    }
  }

  const savedCount = requirements.length - missing.length;
  return <div className="metadata-installation-stack">
    <Typography.Paragraph className="metadata-installation-intro">
      {checked ? '本次安装将使用以下已确认的目标配置。' : requirements.length
        ? '确认目标环境的数据源后，保存并检查依赖。' : '此发布包无需配置环境依赖，检查通过后即可安装。'}
    </Typography.Paragraph>
    {hasDependencies && <div className="metadata-installation-dependency-summary">
      <DatabaseOutlined />
      <Typography.Text strong>{requirements.length} 项环境依赖</Typography.Text>
      {savedCount > 0 && <Typography.Text type="secondary">{savedCount} 项已保存</Typography.Text>}
      {missing.length > 0 && <Tag color="gold">{missing.length} 项待确认</Tag>}
      {!missing.length && <Tag color="success">已准备</Tag>}
    </div>}
    {missing.map((requirement) => {
      const source = sources[requirement.logicalKey];
      return <Card className="metadata-installation-dependency" key={requirement.logicalKey + ':' + requirement.kind} size="small"
        title={requirement.logicalKey}
        extra={<Tag color={source ? 'gold' : 'orange'}>{loading ? '匹配中' : source ? '待确认' : '待配置'}</Tag>}>
        {loading ? <Typography.Text type="secondary">正在匹配目标数据源…</Typography.Text>
            : requirement.kind !== 'EXCHANGE_DATA_SOURCE' ? <Typography.Text>此类依赖需在高级设置中配置。</Typography.Text>
              : !canReadSources || !canCapture || !canBind ? <Typography.Text>配置此依赖需要数据源读取、维护和环境绑定权限。</Typography.Text>
                : !requirement.sourceResourceCode ? <Typography.Text>请在高级设置中为此依赖选择目标数据源。</Typography.Text>
                : source ? <Typography.Text>已匹配同名目标数据源，将固定当前已发布版本的配置。</Typography.Text>
                  : <Space direction="vertical"><Typography.Text>未找到已发布且启用的同编码平台数据源</Typography.Text>
                    <Button href={releaseResourceManagementPath('EXCHANGE_DATA_SOURCE')} target="_blank" rel="noopener noreferrer">去配置数据源</Button></Space>}
      </Card>;
    })}
    {savedCount > 0 && <details className="metadata-installation-details metadata-installation-details-inset">
      <summary><CheckCircleOutlined /> 查看已保存的依赖（{savedCount}）</summary>
      <div className="metadata-installation-detail-body">
        {requirements.filter((requirement) => bindings.some((binding) => binding.logicalKey === requirement.logicalKey))
          .map((requirement) => <div key={requirement.logicalKey} className="metadata-installation-saved-dependency">
            <Typography.Text>{requirement.logicalKey}</Typography.Text><Tag color="success">已保存</Tag>
          </div>)}
        <Typography.Text type="secondary">继续使用已保存的目标配置；如需更换，可展开高级设置。</Typography.Text>
      </div>
    </details>}
    {hasDependencies && !canReadBindings && <Alert type="info" showIcon message="查看和准备依赖需要环境绑定读取权限" />}
    {!canCheck && <Alert type="info" showIcon message="检查依赖需要安装权限" />}
    {error && <Alert type="error" showIcon message={error} />}
    {progress && <Typography.Text type="secondary" role="status">{progress}</Typography.Text>}
    <Space wrap>
      <Button ref={checkButtonRef} type={checked ? 'default' : 'primary'} loading={running} disabled={!canPrepare || running} onClick={() => void prepare()}>保存并检查</Button>
      {missing.length > 0 && <Button type="text" loading={loading} disabled={running || disabled} onClick={() => setRefresh((value) => value + 1)}>重新匹配</Button>}
    </Space>
  </div>;
}

function messageOf(value: unknown, fallback: string) {
  return value instanceof Error ? value.message : fallback;
}
