import { Alert, Button, Card, Flex, Input, Space, Tag, Select, Checkbox } from 'antd';
import { PlusOutlined, ReloadOutlined } from '@ant-design/icons';
import { ImEmpty, ImWorkbenchHeader } from './ImWorkbenchHeader';
import { useOverlayFocusRestore } from '../../shared/hooks/useOverlayFocusRestore';
import { ImChannelRouteField, useImChannelRoute } from './ImChannelRouteField';
import { useEffect, useRef, useState, useSyncExternalStore } from 'react';
import type { ImChannel, ImRoute } from '../../entities/im/catalog';
import { getAuthSessionVersion, subscribeAuthSession } from '../../shared/api/authSessionStorage';
import { isAgentMutationRejected } from '../agent-console/mutationOutcome';
import { imApi } from '../../shared/api/im/imApi';
import { ImChannelBindings } from './ImChannelBindings';
import { standaloneChannelType, parseRoute } from '../../entities/im/catalog';
import * as w from '../../shared/api/wire';
import { useImUnkeyedRecovery } from './useImUnkeyedRecovery';
import { useImEditFocus } from './useImEditFocus';
import { useImPageFocus } from './useImPageFocus';
import { useImManagementList } from './useImManagementList';
import { CredentialSelect } from '../credentials/CredentialSelect';
import type { ImCreateChannel } from '../../entities/im/requests';
import { ImProviderChannelCards, useImProviderChannels } from './ImProviderChannelCards';
import { ImProviderConnectionForm } from './ImProviderConnectionForm';
const createSnapshot = w.record({ route: parseRoute, request: w.record({
  type: standaloneChannelType, definitionId: w.id, alias: w.text, destination: w.nullable(w.text), receiverDedupe: w.boolean,
  ingressCredentialId: w.nullable(w.id), outboundCredentialId: w.nullable(w.id)
}) });

function matchesCreation(row: ImChannel, request: ImCreateChannel) {
  return row.status === 'ACTIVE' && row.type === request.type && row.definitionId === request.definitionId
    && row.alias === request.alias && row.destination === request.destination && row.receiverDedupe === request.receiverDedupe
    && (request.type === 'NATIVE'
      ? !row.ingressConfigured && !row.outboundConfigured
      : row.ingressConfigured && row.outboundConfigured
        && request.ingressCredentialId !== null && request.outboundCredentialId !== null
        && row.ingressCredentialId === request.ingressCredentialId && row.outboundCredentialId === request.outboundCredentialId);
}

const signingKinds = ['SIGNING_KEY'] as const;

function SigningChoices({ ingress, outbound, onIngress, onOutbound, disabled }: {
  ingress: string; outbound: string; onIngress: (value: string) => void; onOutbound: (value: string) => void; disabled: boolean;
}) {
  return <>
    <label className="im-field">入站验签凭据
      <CredentialSelect label="入站验签凭据" kinds={signingKinds} disabled={disabled}
        {...(ingress ? { value: ingress } : {})} onChange={value => onIngress(value ?? '')} />
    </label>
    <label className="im-field">出站签名凭据
      <CredentialSelect label="出站签名凭据" kinds={signingKinds} disabled={disabled}
        {...(outbound ? { value: outbound } : {})} onChange={value => onOutbound(value ?? '')} />
    </label>
    <p className="im-help">请选择当前租户的原生 HMAC-SHA256 凭据，用于入站消息与绑定证明验签，以及出站请求签名与回执验签。</p>
  </>;
}

type ChannelAccess = { canManageAgents: boolean; canBindCredentials: boolean; canReadCredentials: boolean };

function ChannelCreationForm({ canBindCredentials, canManageAgents, formDisabled, onRoutes, onCreate, onClose }: {
  canBindCredentials: boolean; canManageAgents: boolean; formDisabled: boolean;
  onRoutes: (rows: ImRoute[]) => void; onCreate: (route: ImRoute, request: ImCreateChannel) => void; onClose: () => void;
}) {
  const selection = useImChannelRoute(onRoutes);
  const selected = selection.selected;
  const [type, setType] = useState<ImCreateChannel['type']>('NATIVE');
  const [destination, setDestination] = useState('');
  const [ingress, setIngress] = useState('');
  const [outbound, setOutbound] = useState('');
  const [dedupe, setDedupe] = useState(false);

  useEffect(() => {
    if (!canBindCredentials) { setIngress(''); setOutbound(''); }
  }, [canBindCredentials]);

  return <Card className="im-panel" title="新建渠道" extra={<Button type="text" autoFocus onClick={onClose}>关闭渠道创建</Button>}>
    <div className="im-form">
      <label className="im-field">渠道类型 <Select aria-label="渠道类型" disabled={formDisabled} value={type} onChange={setType} style={{ width: '100%' }} showSearch optionFilterProp="label" placeholder="请选择" notFoundContent="暂无可用选项" options={[({ value: "NATIVE", label: `原生会话` }), ({ value: "SIGNED_HTTP", label: "签名 HTTP", disabled: !canBindCredentials })]} /></label>
      {!canBindCredentials && <p className="im-help">签名 HTTP 渠道需要当前租户的凭据读取、绑定及使用权限。</p>}
      <ImChannelRouteField selection={selection} disabled={formDisabled} canManageAgents={canManageAgents} />
      <p className="im-help">渠道创建后固定 Agent 定义与别名；选中的发布版本用于核对当前路由。</p>
      {type === 'SIGNED_HTTP' && <>
        <label className="im-field">投递地址
          <Input aria-label="投递地址" disabled={formDisabled} value={destination}
            onChange={event => setDestination(event.target.value)} placeholder="https://" />
        </label>
        <SigningChoices ingress={canBindCredentials ? ingress : ''} outbound={canBindCredentials ? outbound : ''}
          onIngress={setIngress} onOutbound={setOutbound}
          disabled={formDisabled || !canBindCredentials} />
        <Checkbox disabled={formDisabled} checked={dedupe} onChange={event => setDedupe(event.target.checked)}>接收方支持幂等去重</Checkbox>
      </>}
      <Button type="primary" disabled={!selected || formDisabled || (type === 'SIGNED_HTTP' && (!canBindCredentials || !destination || !ingress || !outbound))} onClick={() => {
        if (!selected) return;
        const request: ImCreateChannel = {
          type, definitionId: selected.definitionId, alias: selected.alias, destination: type === 'SIGNED_HTTP' ? destination : null,
          receiverDedupe: type === 'NATIVE' || dedupe, ingressCredentialId: type === 'SIGNED_HTTP' ? ingress : null,
          outboundCredentialId: type === 'SIGNED_HTTP' ? outbound : null
        };
        onCreate(selected, request);
      }}>创建渠道</Button>
    </div>
  </Card>;
}

function ChannelScope({ canManageAgents, canBindCredentials, canReadCredentials }: ChannelAccess) {
  const recovery = useImUnkeyedRecovery('create-channel', createSnapshot);
  const unknown = Boolean(recovery.snapshot);
  const { scope, availability, checkAvailability, rows, setRows, replaceRow, load, more } = useImManagementList(
    'canManageChannels',
    imApi.channels,
    row => row.type !== 'PROVIDER'
  );
  const [creating, setCreating] = useState(false);
  const [providerFormOpen, setProviderFormOpen] = useState(false);
  const providers = useImProviderChannels(Boolean(availability?.enabled && availability.canManageChannels));
  const [routes, setRoutes] = useState<ImRoute[]>([]);
  const addButton = useRef<HTMLButtonElement>(null);
  const connectButton = useRef<HTMLButtonElement>(null);
  const refreshButton = useRef<HTMLButtonElement>(null);
  useOverlayFocusRestore(creating, addButton.current, () => refreshButton.current);
  useOverlayFocusRestore(providerFormOpen, connectButton.current, () => refreshButton.current);
  const [replacement, setReplacement] = useState<{ id: string; version: string; ingress: string; outbound: string }>();
  useEffect(() => {
    if (replacement && (!canBindCredentials || !rows.some(row => row.id === replacement.id))) setReplacement(undefined);
  }, [canBindCredentials, replacement, rows]);

  function create(route: ImRoute, request: ImCreateChannel) {
    void scope.run(signal => {
      recovery.begin({ route, request });
      return imApi.createChannel(request, signal);
    }, row => {
      setRows(old => [row, ...old]);
      setCreating(false);
      recovery.clear();
    }, error => { if (isAgentMutationRejected(error)) recovery.clear(); });
  }

  const changeButton = useImEditFocus(replacement?.id);
  const paging = useImPageFocus(scope.busy, load);
  return <div className="im-workbench"><ImWorkbenchHeader title="IM 渠道管理" description="配置 Agent 连接渠道，管理启用状态与外部身份。" actions={availability?.enabled && availability.canManageChannels && <>
      <Button ref={refreshButton} icon={<ReloadOutlined aria-hidden="true" />} loading={scope.busy || providers.busy} aria-busy={scope.busy || providers.busy} onClick={() => { void load(true); void providers.refresh(); }}>刷新渠道</Button>
      <Button ref={addButton} type="primary" icon={<PlusOutlined aria-hidden="true" />} disabled={creating || providerFormOpen || unknown || Boolean(recovery.error)}
        onClick={() => setCreating(true)}>新增渠道</Button>
      {!providers.denied && providers.catalog.length > 0 && <Button ref={connectButton} disabled={creating || providerFormOpen}
        onClick={() => setProviderFormOpen(true)}>接入 IM 平台</Button>}
    </>} />
    {recovery.error && <Alert type="error" message={recovery.error} />}
    {scope.error && <Alert type="error" showIcon message={scope.error}
      action={!availability && !scope.denied && (
        <Button loading={scope.busy} onClick={checkAvailability}>重新读取权限</Button>
      )} />}{!availability && !scope.error && <p role="status">加载渠道权限中</p>}
    {availability && (!availability.enabled || !availability.canManageChannels) && <Alert type="warning" message="当前范围未开放渠道管理" />}
    {availability?.enabled && availability.canManageChannels && <>
      {unknown && <Alert type="warning" message="创建结果未确认，原配置已锁定；刷新渠道核对，不自动重复创建" />}
      {providers.error && providers.error !== scope.error && <Alert type="error" message="IM 平台渠道加载失败" description={providers.error} />}
      {providerFormOpen && !providers.denied && <ImProviderConnectionForm catalog={providers.catalog} onRoutes={setRoutes}
        canManageAgents={canManageAgents} onClose={() => setProviderFormOpen(false)}
        onCreated={channel => { providers.acceptChannel(channel); setProviderFormOpen(false); }} />}
      {creating && <ChannelCreationForm canManageAgents={canManageAgents} canBindCredentials={canBindCredentials}
        formDisabled={scope.busy || unknown || Boolean(recovery.error)} onRoutes={setRoutes}
        onClose={() => setCreating(false)} onCreate={create} />}
      {more !== undefined && !rows.length && !providers.rows.length &&
        !scope.busy && !providers.busy && !scope.error && !providers.error && <ImEmpty description="暂无渠道" />}
      {!providers.denied && <ImProviderChannelCards channels={providers.rows} catalog={providers.catalog} routes={routes}
        canReadBindings={availability.canManageBindings} busy={providers.busy} onToggle={channel => { void providers.toggle(channel); }}
        more={providers.more} onMore={() => { void providers.loadMore(); }} onUpdated={providers.acceptChannel} />}
      <Flex {...paging.group} vertical gap={16} role="region" aria-label="原生与签名渠道">
        <div className="im-card-grid">{!scope.denied && rows.map((row) => <Card {...paging.row} className="im-panel" key={row.id} title={`${row.type === 'NATIVE' ? '原生会话' : '签名 HTTP'} · ${row.id.slice(-6)}`} extra={<Tag color={row.status === 'ACTIVE' ? 'success' : 'default'}>{row.status === 'ACTIVE' ? '已启用' : '已停用'}</Tag>}>
          <div className="im-channel-content"><dl className="im-facts">
            <dt>Agent 路由</dt><dd>{routes.find((r) => r.definitionId === row.definitionId && r.alias === row.alias)?.definitionName ?? 'Agent 定义'} · {row.alias}</dd>
            {row.destination && <><dt>投递地址</dt><dd>{row.destination}</dd></>}
            {row.type === 'SIGNED_HTTP' && <>
              <dt>入站验签凭据</dt><dd>{canReadCredentials && row.ingressCredentialId ? row.ingressCredentialId : row.ingressConfigured ? '已配置' : '未配置'}</dd>
              <dt>出站签名凭据</dt><dd>{canReadCredentials && row.outboundCredentialId ? row.outboundCredentialId : row.outboundConfigured ? '已配置' : '未配置'}</dd>
            </>}
            <dt>接收方去重</dt><dd>{row.receiverDedupe ? '支持' : '不支持'}</dd>
          </dl><div className="im-toolbar">
            <Button disabled={scope.busy || replacement?.id === row.id} onClick={event => { paging.remember(event.currentTarget); void scope.run((signal) => imApi.channelStatus(row.id, { status: row.status === 'ACTIVE' ? 'DISABLED' : 'ACTIVE', version: row.version }, signal), replaceRow); }}>{row.status === 'ACTIVE' ? '停用渠道' : '启用渠道'}</Button>
            {row.type === 'NATIVE' && row.status === 'ACTIVE' && availability.canRead && <Button href="/platform/im">前往 IM 会话</Button>}
            {recovery.snapshot && (row.type === 'NATIVE' || canReadCredentials) && matchesCreation(row, recovery.snapshot.request) && <Button onClick={() => {
              recovery.clear(); setCreating(false);
            }}>使用匹配的已有渠道</Button>}
            {canBindCredentials && row.type === 'SIGNED_HTTP' && !unknown && replacement?.id !== row.id
              && <Button ref={changeButton(row.id)} disabled={scope.busy || Boolean(replacement)} onClick={() => setReplacement({
                id: row.id, version: row.version, ingress: row.ingressCredentialId ?? '', outbound: row.outboundCredentialId ?? ''
              })}>更换签名凭据</Button>}
          </div>
          {canBindCredentials && replacement?.id === row.id && !unknown && <div className="im-form">
            {replacement.version !== row.version && <Alert type="warning" message="渠道配置已有更新。关闭后重新打开以读取最新配置。" />}
            <SigningChoices ingress={replacement.ingress} outbound={replacement.outbound}
              onIngress={value => setReplacement({ ...replacement, ingress: value })}
              onOutbound={value => setReplacement({ ...replacement, outbound: value })} disabled={scope.busy} />
            <Space wrap>
              <Button type="primary" disabled={scope.busy || !replacement.ingress || !replacement.outbound || replacement.version !== row.version}
                onClick={() => void scope.run(signal => imApi.channelCredentials(row.id, {
                  version: replacement.version, ingressCredentialId: replacement.ingress, outboundCredentialId: replacement.outbound
                }, signal), updated => { setReplacement(undefined); replaceRow(updated); })}>保存签名凭据</Button>
              <Button autoFocus disabled={scope.busy} onClick={() => setReplacement(undefined)}>关闭凭据更换</Button>
            </Space>
          </div>}
          {row.type === 'SIGNED_HTTP'  && <ImChannelBindings channelId={row.id} canReadBindings={availability.canManageBindings} />}</div>
        </Card>)}</div>
        {more && !scope.denied && <Button className="im-list-more" {...paging.next}>加载更多管理渠道</Button>}
      </Flex>
    </>}
  </div>;
}
export function ImChannelWorkbench({ userId, canManageAgents = false, canBindCredentials = false,
  canReadCredentials = canBindCredentials }: { userId: string } & Partial<ChannelAccess>) {
  const version = useSyncExternalStore(subscribeAuthSession, getAuthSessionVersion, getAuthSessionVersion);
  return <ChannelScope key={`${version}:${userId}`} canManageAgents={canManageAgents}
    canReadCredentials={canReadCredentials} canBindCredentials={canBindCredentials && canReadCredentials} />;
}
