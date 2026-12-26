import { Alert, Button, Space } from 'antd';
import { useRef, useState, type FormEvent } from 'react';
import type { ImProviderChannel, ImProviderField } from '../../entities/im/providerChannels';
import { imApi } from '../../shared/api/im/imApi';
import { ImProviderConnectionFields, useProviderConfiguration } from './ImProviderConnectionFields';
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
  const { canBind, credentialIds, selectCredential, clearCredentials } = useImProviderCredentialDraft();
  const [groups, setGroups] = useState(channel.allowedGroups.join('\n'));
  const configuration = useProviderConfiguration(channel.provider, fields, settings, credentialIds, groups);
  const changedServer = channel.provider === 'mattermost' && settings.serverUrl?.trim() !== channel.settings.serverUrl;
  const missingKeys = changedServer && (!credentialIds.botToken || !credentialIds.webhookToken);
  const stale = version !== channel.version;
  const disabled = refreshing || scope.busy || scope.denied || stale;

  function changeSetting(key: string, value: string) {
    if (channel.provider === 'mattermost' && key === 'serverUrl' && value.trim() !== settings.serverUrl?.trim()) {
      clearCredentials();
    }
    setSettings(current => ({ ...current, [key]: value }));
  }

  function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    if (disabled || missingKeys || pending.current || fields.some(field => field.required && !field.secret && !settings[field.key]?.trim())) return;
    if (!configuration.validate(event.currentTarget)) return;
    pending.current = true;
    void scope.run(signal => imApi.configureProviderChannel(channel.id, {
      version, ...configuration.payload
    }, signal), onSaved).finally(() => { pending.current = false; });
  }

  return <form className="im-form" onSubmit={submit} autoComplete="off">
    {scope.error && <Alert type="error" message={scope.error} />}
    {stale && <Alert type="warning" message="渠道配置已有更新。关闭后重新打开以读取最新配置。" />}
    {missingKeys && <Alert type="warning" message="服务地址已变更，请为新地址重新选择机器人令牌和 Webhook 校验令牌" />}
    <ImProviderConnectionFields provider={channel.provider} issue={configuration.issue}
      fields={fields} settings={settings} canBind={canBind} credentialIds={credentialIds}
      savedCredentialIds={changedServer ? undefined : channel.credentialIds ?? {}} groups={groups} disabled={disabled}
      onSettingChange={changeSetting}
      onCredentialChange={selectCredential} onGroupsChange={setGroups} />
    <Space wrap>
      <Button type="primary" htmlType="submit" disabled={disabled || missingKeys} loading={scope.busy}>保存平台配置</Button>
      <Button disabled={scope.busy} onClick={onClose}>关闭配置编辑</Button>
    </Space>
  </form>;
}
