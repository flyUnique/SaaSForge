import { Alert, Button, Select } from 'antd';
import { useCallback, useEffect, useRef, useState } from 'react';
import { useAuth } from '../auth/AuthProvider';
import { useRequestEpoch } from '../../shared/hooks/useRequestEpoch';
import { listDingTalkGroups, listMessageChannelAccounts } from '../../shared/api/notificationApi';
import type { SelectOption } from './notificationRecipientModel';
import { optionalText } from './messageObjectValues';

type TargetProps = { id?: string; value?: string; onChange?: (id?: string) => void };

export function NotificationHttpTargetSelect(props: TargetProps) {
  return <RecipientTargetSelect {...props} kind="HTTP_CALLBACK_TARGET" />;
}

export function NotificationDingTalkGroupSelect(props: TargetProps) {
  return <RecipientTargetSelect {...props} kind="DINGTALK_GROUP" />;
}

type TargetKind = 'HTTP_CALLBACK_TARGET' | 'DINGTALK_GROUP';

async function searchTargets(kind: TargetKind, keyword?: string): Promise<SelectOption[]> {
  if (kind === 'DINGTALK_GROUP') {
    const groups = await listDingTalkGroups({ keyword });
    return groups.map((group) => ({ label: group.groupName + ' · ' + group.groupCode, value: group.groupCode }));
  }
  const page = await listMessageChannelAccounts({
    channel: 'HTTP_CALLBACK',
    status: 'ENABLED',
    pageNo: 1,
    pageSize: 50,
    keyword
  });
  return page.items.map((account) => ({ value: account.id, label: account.accountName }));
}

function RecipientTargetSelect({ id, value, onChange, kind }: TargetProps & { kind: TargetKind }) {
  const [options, setOptions] = useState<SelectOption[]>([]);
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState<string>();
  const lastKeyword = useRef<string>();
  const epochs = useRequestEpoch();
  const { sessionVersion } = useAuth();
  const group = kind === 'DINGTALK_GROUP';

  const load = useCallback(
    async (keyword?: string) => {
      const current = epochs.begin('targets');
      lastKeyword.current = keyword;
      setLoading(true);
      setError(undefined);
      try {
        const next = await searchTargets(kind, optionalText(keyword));
        if (current()) setOptions(next);
      } catch {
        if (current()) {
          setOptions([]);
          setError(group ? '钉钉群加载失败' : 'HTTP 回调目标加载失败');
        }
      } finally {
        if (current()) setLoading(false);
      }
    },
    [epochs, group, kind]
  );

  useEffect(() => {
    setOptions([]);
    void load();
    return () => epochs.invalidate('targets');
  }, [epochs, load, sessionVersion]);

  return (
    <>
      {error && (
        <Alert
          type="error"
          showIcon
          message={error}
          action={<Button onClick={() => void load(lastKeyword.current)}>重试加载候选</Button>}
        />
      )}
      <Select
        id={id}
        aria-label={id ? undefined : group ? '钉钉群' : 'HTTP 回调目标'}
        aria-busy={loading}
        value={value}
        onChange={onChange}
        showSearch
        allowClear={group}
        filterOption={false}
        loading={loading}
        options={options}
        onSearch={(keyword) => void load(keyword)}
        placeholder={group ? '选择钉钉群' : '选择已登记的 HTTP 回调目标'}
      />
    </>
  );
}
