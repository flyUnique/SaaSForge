import { Button, Input } from 'antd';
import { useId, useState } from 'react';
import type { ImProviderField } from '../../entities/im/providerChannels';
import { CredentialSelect } from '../credentials/CredentialSelect';

const providerCredentialKinds = ['API_KEY'] as const;

export function providerGroups(value: string) {
  return [...new Set(value.split(/\r?\n/).map(group => group.trim()).filter(Boolean))];
}

export function providerGroupError(provider: string, allowedGroups: string[]) {
  if (allowedGroups.length > 100 || allowedGroups.some(group => group.length > 256)) {
    return '最多填写 100 个群组 ID。单个 ID 最多 256 字符。';
  }
  return provider === 'mattermost' && !allowedGroups.length ? 'Mattermost 出站 Webhook 需要至少一个允许的群组 ID。' : '';
}

export function providerFieldValues(fields: ImProviderField[], settings: Record<string, string>, credentialIds: Record<string, string>) {
  return {
    settings: Object.fromEntries(fields.filter(field => !field.secret && settings[field.key]?.trim())
      .map(field => [field.key, settings[field.key]!.trim()])),
    credentialIds: Object.fromEntries(fields.filter(field => field.secret && credentialIds[field.key])
      .map(field => [field.key, credentialIds[field.key]!]))
  };
}

export function ImProviderConnectionFields({ fields, settings, credentialIds, savedCredentialIds, groups, disabled, canBind,
  onSettingChange, onCredentialChange, onGroupsChange }: {
  fields: ImProviderField[]; settings: Record<string, string>; credentialIds: Record<string, string>;
  savedCredentialIds?: Record<string, string>; groups: string; disabled: boolean; canBind: boolean;
  onSettingChange: (key: string, value: string) => void; onCredentialChange: (key: string, id: string) => void;
  onGroupsChange: (value: string) => void;
}) {
  const helpId = useId();
  const hint = canBind
    ? savedCredentialIds ? '未更换的凭据会保留。' : '请在当前租户的凭据目录中创建 API_KEY 凭据，再选择对应记录。'
    : savedCredentialIds ? '当前无权更换凭据。保存其他设置时会保留已绑定的凭据。'
      : '选择平台凭据需要读取、绑定和使用权限，以及相应的全部数据范围。';
  return <>{fields.some(field => field.secret) && <p className="im-help" role="status">{hint}</p>}
  {fields.map(field => {
    if (!field.secret) return <label className="im-field" key={field.key}>{field.label}
      <Input aria-label={field.label} value={settings[field.key] ?? ''} maxLength={4096} required={field.required}
        disabled={disabled} onChange={event => onSettingChange(field.key, event.target.value)} />
    </label>;
    const savedId = savedCredentialIds?.[field.key];
    const nextId = credentialIds[field.key];
    const required = field.required && !savedCredentialIds;
    return <label className="im-field" key={field.key}>{field.label}{required ? '（必填）' : ''}
      <CredentialSelect label={field.label} scope="tenant" kinds={providerCredentialKinds} value={nextId || savedId}
        unavailableReason={canBind ? undefined : '无权绑定平台凭据'}
        disabled={disabled} required={required} allowClear={!savedId || Boolean(nextId)}
        onChange={id => onCredentialChange(field.key, id === savedId ? '' : id ?? '')} />
    </label>;
  })}
  <label className="im-field">允许的群组 ID<Input.TextArea aria-label="允许的群组 ID" aria-describedby={helpId}
    rows={3} maxLength={25_700} value={groups} disabled={disabled} onChange={event => onGroupsChange(event.target.value)} /></label>
  <p className="im-help" id={helpId}>每行填写一个群组 ID。留空时不接收群组消息。</p></>;
}

export function ImProviderCopyValue({ label, value }: { label: string; value: string }) {
  const [feedback, setFeedback] = useState('');
  async function copy() {
    try {
      await navigator.clipboard.writeText(value);
      setFeedback(`${label}已复制`);
    } catch {
      setFeedback('无法自动复制，请选择内容后手动复制');
    }
  }
  return <div className="im-form">
    <Input aria-label={label} readOnly value={value} onFocus={event => event.target.select()} />
    <div className="im-toolbar"><Button size="small" onClick={() => void copy()}>复制{label}</Button>
      {feedback && <span role="status" className="im-help">{feedback}</span>}
    </div>
  </div>;
}
