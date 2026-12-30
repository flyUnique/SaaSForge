import { Alert, Button, Card, Input, QRCode, Select, Space } from 'antd';
import { useEffect, useId, useRef, useState, type FormEvent } from 'react';
import type { ImRoute } from '../../entities/im/catalog';
import type { ImProvider, ImProviderChannel, ImProviderEnrollment, ImProviderMode } from '../../entities/im/providerChannels';
import { validEnrollmentPin } from './providerConfiguration';
import { formatDateTime } from '../../shared/utils/dateTime';
import { imApi } from '../../shared/api/im/imApi';
import { isAgentMutationRejected } from '../agent-console/mutationOutcome';
import { imProviderModes } from './ImProviderChannelCards';
import { ImProviderConnectionFields, ImProviderCopyValue, useProviderConfiguration } from './ImProviderConnectionFields';
import { ImChannelRouteField, useImChannelRoute } from './ImChannelRouteField';
import { useActionGroupFocus } from '../../shared/hooks/useActionGroupFocus';
import { useImControlScope } from './useImControlScope';
import { useImProviderCredentialDraft } from './useImProviderCredentialDraft';

type ConnectionMethod = ImProviderMode | 'QR';

export function ImProviderConnectionForm({ catalog, onRoutes, canManageAgents, onCreated, onClose }: {
  catalog: ImProvider[]; onRoutes: (routes: ImRoute[]) => void; canManageAgents: boolean;
  onCreated: (channel: ImProviderChannel) => void; onClose: () => void;
}) {
  const selection = useImChannelRoute(onRoutes);
  const { selected: route, rows: routes } = selection;
  const scope = useImControlScope();
  const lookup = useImControlScope();
  const busy = scope.busy || lookup.busy;
  const actions = useActionGroupFocus(busy);
  const pending = useRef(false);
  const [providerId, setProviderId] = useState('');
  const [method, setMethod] = useState<ConnectionMethod>();
  const [accountId, setAccountId] = useState('');
  const [settings, setSettings] = useState<Record<string, string>>({});
  const { canBind, canEnroll, credentialIds, clearCredentials, selectCredential } = useImProviderCredentialDraft();
  const [groups, setGroups] = useState('');
  const [enrollment, setEnrollment] = useState<ImProviderEnrollment>();
  const [pin, setPin] = useState('');
  const pinHelp = useId();
  const invalidPin = enrollment?.phase === 'WAIT_PIN' && !validEnrollmentPin(pin.trim());
  const [unconfirmed, setUnconfirmed] = useState(false);
  useEffect(() => {
    if (!canEnroll) setPin('');
  }, [canEnroll]);

  const provider = catalog.find(item => item.id === providerId);
  const fields = provider?.modes.find(item => item.mode === method)?.fields ?? [];
  const configuration = useProviderConfiguration(providerId, fields, settings, credentialIds, groups);
  const enrollmentRoute = enrollment && routes.find(item => item.definitionId === enrollment.definitionId && item.alias === enrollment.alias);
  const inProgress = enrollment?.phase === 'WAIT_SCAN' || enrollment?.phase === 'WAIT_PIN' || enrollment?.phase === 'WAIT_MESSAGE';
  const frozen = busy || unconfirmed || scope.denied || lookup.denied;
  const missingRequired = !accountId.trim() || fields.some(field => field.required
    && !(field.secret ? credentialIds : settings)[field.key]?.trim());
  const availableMethods: { value: ConnectionMethod; label: string }[] = (provider?.modes ?? [])
    .map(item => ({ value: item.mode, label: imProviderModes[item.mode] }));
  if (provider?.enrollmentMode) availableMethods.push({ value: 'QR', label: '扫码登录' });

  function run<T>(request: (signal: AbortSignal) => Promise<T>, accept: (value: T) => void, reject?: (error: unknown) => void) {
    if (pending.current) return;
    pending.current = true;
    configuration.reset();
    void scope.run(request, accept, reject).finally(() => { pending.current = false; });
  }

  // The form changes between configuration, scanning, PIN and connection instructions.
  // Follow its next control only if focus stayed inside the active request.
  function rememberStep() {
    const root = actions.group.ref.current;
    if (!root) return;
    const active = root.ownerDocument.activeElement;
    const trigger = active instanceof HTMLElement && root.contains(active) ? active : root;
    actions.remember(trigger);
    actions.focusResult(() => {
      const step = root.querySelector<HTMLElement>('[data-im-enrollment]');
      if (step) return step.querySelector<HTMLElement>('input:enabled, button:enabled') ?? root;
      const retry = root.querySelector<HTMLButtonElement>('[data-im-recheck]:enabled');
      if (retry) return retry;
      if (trigger !== root && trigger.isConnected && !trigger.matches(':disabled')) return trigger;
      return root.querySelector<HTMLElement>('button[type="submit"]:enabled')
        ?? root.querySelector<HTMLElement>('[data-im-method] input:enabled')
        ?? root;
    });
  }

  function selectProvider(id: string) {
    lookup.setError('');
    const selected = catalog.find(item => item.id === id);
    setProviderId(id);
    setMethod(selected?.modes[0]?.mode);
    setAccountId(''); setSettings({}); clearCredentials(); setGroups(''); setEnrollment(undefined); setPin('');
    configuration.reset(); scope.setError('');
  }

  function acceptEnrollment(view: ImProviderEnrollment) {
    setEnrollment(view);
    setPin('');
    if (view.phase === 'COMPLETE' && view.channel) onCreated(view.channel);
  }

  function checkEnrollment() {
    if (!provider?.enrollmentMode || lookup.busy) return;
    rememberStep();
    void lookup.run(signal => imApi.currentProviderEnrollment(provider.id, signal), view => {
      if (view) acceptEnrollment(view);
    });
  }

  function selectMethod(next: ConnectionMethod) {
    setMethod(next);
    setSettings({}); clearCredentials(); setEnrollment(undefined); setPin(''); configuration.reset(); scope.setError('');
    lookup.setError('');
    if (next === 'QR') checkEnrollment();
  }

  function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    if (!provider || !route || !method || frozen) return;
    const routeSelection = { provider: provider.id, definitionId: route.definitionId, alias: route.alias };
    if (method === 'QR') {
      if (!canEnroll || lookup.error) return;
      rememberStep();
      run(signal => imApi.startProviderEnrollment(routeSelection, signal), acceptEnrollment);
      return;
    }
    if (missingRequired || !configuration.validate(event.currentTarget)) return;
    run(signal => imApi.createProviderChannel({ ...routeSelection, mode: method, accountId: accountId.trim(),
      ...configuration.payload }, signal), onCreated, error => {
      if (!isAgentMutationRejected(error)) setUnconfirmed(true);
    });
  }

  function poll() {
    if (!canEnroll || !enrollment || !inProgress || frozen || invalidPin) return;
    rememberStep();
    const enteredPin = enrollment.phase === 'WAIT_PIN' ? pin.trim() : undefined;
    run(signal => imApi.pollProviderEnrollment(enrollment.id, enteredPin, signal), acceptEnrollment);
  }

  function cancel() {
    if (!enrollment || !inProgress) return;
    rememberStep();
    run(signal => imApi.cancelProviderEnrollment(enrollment.id, signal), acceptEnrollment);
  }

  return <Card className="im-panel" title="接入 IM 平台" extra={<Button type="text" autoFocus disabled={scope.busy} onClick={onClose}>关闭平台接入</Button>}>
    <div className="im-form" {...actions.group} aria-busy={busy}>
      {scope.error && <Alert type="error" message={scope.error} />}
      {method === 'QR' && !canEnroll && <Alert type="warning" message="扫码接入需要凭据创建、绑定和使用权限，以及相应的全部数据范围。"
        description={inProgress ? '仍可取消当前接入。' : undefined} />}
      {unconfirmed && <Alert type="warning" message="接入结果待核对。请关闭表单并刷新渠道列表，确认是否已接入。" />}
      {!inProgress && <form className="im-form" onSubmit={submit} autoComplete="off">
        <label className="im-field">IM 平台<Select aria-label="IM 平台" value={providerId || undefined} disabled={frozen}
          onChange={selectProvider} showSearch optionFilterProp="label" placeholder="请选择" options={catalog.map(item => ({ value: item.id, label: item.label }))} /></label>
        {provider && <label className="im-field" data-im-method>接入方式<Select aria-label="接入方式" value={method} disabled={frozen}
          onChange={selectMethod} showSearch optionFilterProp="label" placeholder="请选择" options={availableMethods} /></label>}
        {lookup.busy && <p role="status">正在查询已有扫码接入</p>}
        {lookup.error && <Alert type="error" message={lookup.error}
          action={!lookup.denied && <Button data-im-recheck onClick={checkEnrollment}>重新查询扫码接入</Button>} />}
        <ImChannelRouteField selection={selection} disabled={frozen} canManageAgents={canManageAgents} />
        {provider && method && method !== 'QR' && <>
          <label className="im-field">{provider.accountLabel}<Input aria-label={provider.accountLabel} value={accountId} required
            maxLength={256} disabled={frozen} onChange={event => setAccountId(event.target.value)} /></label>
          <ImProviderConnectionFields provider={provider.id} issue={configuration.issue}
            key={`${provider.id}:${method}`} fields={fields} settings={settings}
            credentialIds={credentialIds} canBind={canBind} groups={groups} disabled={frozen}
            onSettingChange={(key, value) => setSettings(current => ({ ...current, [key]: value }))}
            onCredentialChange={selectCredential} onGroupsChange={setGroups} />
        </>}
        {enrollment?.phase === 'EXPIRED' && <Alert type="warning" message="二维码已过期，可以重新生成。" />}
        {enrollment?.phase === 'CANCELLED' && <Alert type="info" message="扫码接入已取消。" />}
        {enrollment?.phase === 'COMPLETE' && !enrollment.channel && <Alert type="error" message="渠道详情暂不可用，请刷新渠道列表。" />}
        {method === 'QR' ? <Button type="primary" htmlType="submit" loading={scope.busy} disabled={!canEnroll || !route || frozen || Boolean(lookup.error)}>生成登录二维码</Button>
          : <Button type="primary" htmlType="submit" loading={scope.busy}
            disabled={!provider || !method || !route || missingRequired || frozen}>接入渠道</Button>}
      </form>}
      {inProgress && enrollment && <form data-im-enrollment className="im-form" onSubmit={event => { event.preventDefault(); poll(); }} autoComplete="off">
        {canEnroll && <p role="status">{enrollment.phase === 'WAIT_SCAN' ? `在${provider?.label ?? '对应平台'}中扫一扫，然后刷新扫码状态。`
          : enrollment.phase === 'WAIT_MESSAGE' ? '复制连接指令，点击「刷新连接状态」后立即在平台中发送给机器人。' : '平台需要 PIN 才能完成登录。'}</p>}
        {canEnroll && enrollment.phase === 'WAIT_SCAN' && enrollment.qrContent && <div role="img" aria-label="平台登录二维码">
          <QRCode value={enrollment.qrContent} type="svg" size={208} errorLevel="L" />
        </div>}
        {canEnroll && enrollment.phase === 'WAIT_MESSAGE' && enrollment.instruction && <ImProviderCopyValue label="连接指令" value={enrollment.instruction} />}
        <p className="im-help">Agent 路由 {enrollmentRoute?.definitionName ?? enrollment.definitionId} · {enrollment.alias}。有效期至 {formatDateTime(enrollment.expiresAt)}</p>
        {canEnroll && enrollment.phase === 'WAIT_PIN' && <label className="im-field">平台 PIN<Input.Password aria-label="平台 PIN" required
          inputMode="numeric" aria-describedby={pinHelp} aria-invalid={!!pin && invalidPin}
          maxLength={128} autoComplete="one-time-code" value={pin} disabled={scope.busy} onChange={event => setPin(event.target.value)} />
          <span id={pinHelp} className="im-help">请输入 4 至 12 位数字。</span></label>}
        <Space wrap><Button type="primary" htmlType="submit" loading={scope.busy} disabled={!canEnroll || frozen || invalidPin}>
          {enrollment.phase === 'WAIT_SCAN' ? '刷新扫码状态' : enrollment.phase === 'WAIT_MESSAGE' ? '刷新连接状态' : '确认 PIN'}
        </Button><Button disabled={scope.busy || scope.denied} onClick={cancel}>取消扫码接入</Button></Space>
      </form>}
    </div>
  </Card>;
}
