import { Button, Empty, List, Space, Typography } from 'antd';
import { useCallback, useState } from 'react';
import type { FileParseRequestRecord } from '../../../entities/file-parsing/types';
import { listFileParseProfiles, listFileParseRequests } from '../../../shared/api/fileParsingApi';
import { usePageStepFocus } from '../../../shared/hooks/usePageStepFocus';
import { QueryFeedback } from './GoldenFeedback';
import { useGoldenQuery } from './useGoldenQuery';

type PickerProps = {
  onChange: (request: FileParseRequestRecord | null, opener?: HTMLElement) => void;
  selectedRequestId?: string;
  onForbidden?: () => void;
  disabled?: boolean;
};
export function GoldenProductionPicker({ onChange, onForbidden, disabled, selectedRequestId }: PickerProps) {
  const profiles = useGoldenQuery('production-profiles', listFileParseProfiles, onForbidden);
  const [profile, setProfile] = useState<string>();
  return <Space direction="vertical" className="golden-full-width golden-production">
    <Typography.Text>选择真实生产来源（只读）</Typography.Text>
    <QueryFeedback query={profiles} />
    <List dataSource={profiles.data ?? []} renderItem={item => <List.Item key={item.profileId}><Button disabled={disabled} aria-pressed={profile === item.profileCode} type={profile === item.profileCode ? 'primary' : 'default'} onClick={() => { onChange(null); setProfile(item.profileCode); }}>选择 Profile {item.displayName} ({item.profileCode})</Button></List.Item>} />
    {profile && <RequestPage key={profile} profile={profile} selectedRequestId={selectedRequestId} onChange={onChange} onForbidden={onForbidden} disabled={disabled} />}
  </Space>;
}
function RequestPage({ profile, onChange, onForbidden, disabled, selectedRequestId }: PickerProps & { profile: string }) {
  const [pageNo, setPageNo] = useState(1);
  const load = useCallback((signal: AbortSignal) => listFileParseRequests({ profileCode: profile, pageNo, pageSize: 20 }, signal), [profile, pageNo]);
  const query = useGoldenQuery(`${profile}:${pageNo}`, load, onForbidden);
  const { pager } = usePageStepFocus(query.loading);
  return <>
    <QueryFeedback query={query} />
    {query.data && <List locale={{ emptyText: <Empty description="当前页没有可见生产请求" /> }} dataSource={query.data.items} renderItem={item => <List.Item key={item.requestId}><Space wrap><Button disabled={disabled} aria-pressed={item.requestId === selectedRequestId} type={item.requestId === selectedRequestId ? 'primary' : 'default'} onClick={event => onChange(item, event.currentTarget)}>选择请求 {item.requestId}</Button><Typography.Text>{item.status} · {item.createdAt} · {item.inputItemCount} 个输入 · {item.groupCount} 个分组</Typography.Text></Space></List.Item>} />}
    <Space wrap {...pager}><Button disabled={disabled || pageNo === 1 || query.loading} onClick={() => { onChange(null); setPageNo(pageNo - 1); }}>上一页生产请求</Button><Typography.Text>第 {pageNo} 页</Typography.Text><Button disabled={disabled || !query.data?.hasNext || query.loading} onClick={() => { onChange(null); setPageNo(pageNo + 1); }}>下一页生产请求</Button></Space>
  </>;
}
