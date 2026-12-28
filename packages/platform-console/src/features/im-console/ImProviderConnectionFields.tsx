import { Button, Input, Typography } from 'antd';
import { useId, useState } from 'react';
import type { ImProviderField } from '../../entities/im/providerChannels';
import { providerConfigurationIssue, type ProviderConfigurationIssue } from './providerConfiguration';
import { CredentialSelect } from '../credentials/CredentialSelect';

const providerCredentialKinds = ['API_KEY'] as const;

export function useProviderConfiguration(provider: string, fields: ImProviderField[], settings: Record<string, string>,
  credentialIds: Record<string, string>, groups: string) {
  const [checked, setChecked] = useState(false);
  const payload = {
    allowedGroups: [...new Set(groups.split(/\r?\n/).map(group => group.trim()).filter(Boolean))],
    settings: Object.fromEntries(fields.filter(field => !field.secret && settings[field.key]?.trim())
      .map(field => [field.key, settings[field.key]!.trim()])),
    credentialIds: Object.fromEntries(fields.filter(field => field.secret && credentialIds[field.key])
      .map(field => [field.key, credentialIds[field.key]!]))
  };
  const issue = providerConfigurationIssue(provider, payload.settings, payload.allowedGroups, fields);
  return {
    payload, issue: checked ? issue : undefined,
    reset: () => setChecked(false),
    validate(form: HTMLFormElement) {
      setChecked(Boolean(issue));
      if (!issue) return true;
      const input = form.elements.namedItem(issue.field);
      if (input instanceof HTMLElement) input.focus();
      return false;
    }
  };
}

export function ImProviderConnectionFields({ provider, issue, fields, settings, credentialIds, savedCredentialIds, groups, disabled, canBind,
  onSettingChange, onCredentialChange, onGroupsChange }: {
  provider: string; issue?: ProviderConfigurationIssue;
  fields: ImProviderField[]; settings: Record<string, string>; credentialIds: Record<string, string>;
  savedCredentialIds?: Record<string, string>; groups: string; disabled: boolean; canBind: boolean;
  onSettingChange: (key: string, value: string) => void; onCredentialChange: (key: string, id: string) => void;
  onGroupsChange: (value: string) => void;
}) {
  const helpId = useId();
  const errorId = useId();
  const error = issue && <Typography.Text id={errorId} type="danger" role="alert">{issue.message}</Typography.Text>;
  const groupError = issue?.field === 'allowedGroups';
  const hint = canBind
    ? savedCredentialIds ? '未更换的凭据会保留。' : '请在当前租户的凭据目录中创建 API_KEY 凭据，再选择对应记录。'
    : savedCredentialIds ? '当前无权更换凭据。保存其他设置时会保留已绑定的凭据。'
      : '选择平台凭据需要读取、绑定和使用权限，以及相应的全部数据范围。';
  return <>{fields.some(field => field.secret) && <p className="im-help" role="status">{hint}</p>}
  {fields.map(field => {
    if (!field.secret) return <label className="im-field" key={field.key}>{field.label}
      <Input name={field.key} aria-invalid={issue?.field === field.key}
        aria-describedby={issue?.field === field.key ? errorId : undefined} aria-label={field.label} value={settings[field.key] ?? ''} maxLength={4096} required={field.required}
        disabled={disabled} onChange={event => onSettingChange(field.key, event.target.value)} />
      {issue?.field === field.key && error}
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
  <label className="im-field">允许的群组 ID<Input.TextArea name="allowedGroups" aria-label="允许的群组 ID"
    aria-invalid={groupError} aria-describedby={groupError ? `${errorId} ${helpId}` : helpId}
    rows={3} maxLength={25_700} value={groups} disabled={disabled} onChange={event => onGroupsChange(event.target.value)} /></label>
  {groupError && error}
  <p className="im-help" id={helpId}>{provider === 'yunzhijia' ? '仅填写上方的群聊 ID。'
    : provider === 'mattermost' ? '每行填写一个群组 ID，至少填写一个。' : '每行填写一个群组 ID。留空时不接收群组消息。'}</p></>;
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
