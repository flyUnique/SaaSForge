import { Alert, Button, Space } from 'antd';
import { useRef, useState, type FormEvent } from 'react';
import type { ImProviderChannel, ImProviderField } from '../../entities/im/providerChannels';
import { imApi } from '../../shared/api/im/imApi';
import { ImProviderConnectionFields, providerFieldValues, providerGroupError, providerGroups } from './ImProviderConnectionFields';
import { useImControlScope } from './useImControlScope';
import { useImProviderCredentialDraft } from './useImProviderCredentialDraft';

export function ImProviderChannelConfiguration({ channel, fields, refreshing, onSaved, onClose }: {
  channel: ImProviderChannel; fields: ImProviderField[]; refreshing: boolean;
  onSaved: (channel: ImProviderChannel) => void; onClose: () => void;
}) {
  const scope = useImControlScope();
  const pending = useRef(false);
  const [version] = useState(channel.version);
  const [settings, setSettings] = useState(channel.settings);
  const { canBind, credentialIds, selectCredential } = useImProviderCredentialDraft();
  const [groups, setGroups] = useState(channel.allowedGroups.join('\n'));
  const [validation, setValidation] = useState('');
  const stale = version !== channel.version;
  const disabled = refreshing || scope.busy || scope.denied || stale;

  function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    if (disabled || pending.current || fields.some(field => field.required && !field.secret && !settings[field.key]?.trim())) return;
    const allowedGroups = providerGroups(groups);
    const error = providerGroupError(channel.provider, allowedGroups);
    if (error) { setValidation(error); return; }
    pending.current = true;
    setValidation('');
    void scope.run(signal => imApi.configureProviderChannel(channel.id, {
      version, allowedGroups, ...providerFieldValues(fields, settings, credentialIds)
    }, signal), onSaved).finally(() => { pending.current = false; });
  }

  return <form className="im-form" onSubmit={submit} autoComplete="off">
    {scope.error && <Alert type="error" message={scope.error} />}
    {validation && <Alert type="error" message={validation} />}
    {stale && <Alert type="warning" message="渠道配置已有更新。关闭后重新打开以读取最新配置。" />}
    <ImProviderConnectionFields fields={fields} settings={settings} canBind={canBind} credentialIds={credentialIds}
      savedCredentialIds={channel.credentialIds ?? {}} groups={groups} disabled={disabled}
      onSettingChange={(key, value) => setSettings(current => ({ ...current, [key]: value }))}
      onCredentialChange={selectCredential} onGroupsChange={setGroups} />
    <Space wrap>
      <Button type="primary" htmlType="submit" disabled={disabled} loading={scope.busy}>保存平台配置</Button>
      <Button disabled={scope.busy} onClick={onClose}>关闭配置编辑</Button>
    </Space>
  </form>;
}
