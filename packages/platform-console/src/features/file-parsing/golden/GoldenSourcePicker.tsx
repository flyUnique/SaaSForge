import { Alert, Button, Card, Checkbox, Empty, Space, Spin, Typography } from 'antd';
import { useCallback, useEffect, useState } from 'react';
import type { FileParseDebugMode, FileParseDebugSourceItems, FileParseDebugSourceRoot, FileParseDebugSourceSelection } from '../../../entities/file-parsing/debugTypes';
import { listFileParseDebugSourceItems, listFileParseDebugSourceRoots } from '../../../shared/api/fileParsingApi';
import { useGoldenQuery } from './useGoldenQuery';

type Selection = FileParseDebugSourceSelection['roots'][number];
type Props = { requestId: string; mode: FileParseDebugMode; onChange: (selection: FileParseDebugSourceSelection | null) => void; onForbidden?: () => void; disabled?: boolean };
export function GoldenSourcePicker(props: Props) {
  const [refresh, setRefresh] = useState(0);
  return <Space direction="vertical" style={{ width: '100%' }}>
    <Button disabled={props.disabled} onClick={() => setRefresh(value => value + 1)}>刷新来源目录并清空选择</Button>
    <SourcePickerSession key={`${props.requestId}:${props.mode}:${refresh}`} {...props} />
  </Space>;
}
function SourcePickerSession({ requestId, mode, onChange, onForbidden, disabled }: Props) {
  const [cursor, setCursor] = useState('0');
  const [roots, setRoots] = useState<FileParseDebugSourceRoot[]>([]);
  const [opened, setOpened] = useState<string[]>([]);
  const [selections, setSelections] = useState<Record<string, Selection>>({});
  const load = useCallback((signal: AbortSignal) => listFileParseDebugSourceRoots(requestId, { mode, afterId: cursor }, signal), [requestId, mode, cursor]);
  const query = useGoldenQuery(requestId, load, onForbidden);
  useEffect(() => { if (query.data) setRoots(previous => merge(previous, query.data!.entries, row => row.rootUnitId)); }, [query.data]);
  useEffect(() => { if (query.error) { setRoots([]); setOpened([]); setSelections({}); } }, [query.error]);
  useEffect(() => {
    const chosen = Object.values(selections).filter(row => row.pageArtifactIds.length > 0);
    const complete = mode === 'PARSE_COMPARE' || chosen.every(row => row.replayArtifactIds.length > 0);
    onChange(chosen.length && complete ? { sourceRequestId: requestId, roots: chosen } : null);
  }, [requestId, mode, selections, onChange]);
  const selectRoot = useCallback((root: FileParseDebugSourceRoot, selection: Selection | null) => {
    setSelections(previous => {
      const next = { ...previous };
      if (selection) next[root.rootCode] = selection; else delete next[root.rootCode];
      return next;
    });
  }, []);
  return <Space direction="vertical" style={{ width: '100%' }}>
    <Alert type="info" showIcon message="来源目录仅提供元数据候选；保存和执行时仍会进行当前授权与完整性准入。" />
    {query.loading && <Spin aria-label="加载来源 ROOT" />}
    {query.error && <Alert type="error" message={query.error} action={<Button onClick={query.reload}>重试来源</Button>} />}
    {!query.loading && roots.length === 0 && <Empty description="本页无可见 ROOT；若有后续游标可继续读取" />}
    {(query.error ? [] : roots).map(root => <Card size="small" key={root.rootUnitId} title={`${root.groupCode ?? '无分组映射'} · ${root.rootCode}`}>
      <Typography.Paragraph>分组顺序 {root.groupOrder} · {root.pageCount} 页 · {root.unitState} · {root.availability}</Typography.Paragraph>
      <Typography.Paragraph type="secondary">Profile {root.profileCode} v{root.profileVersion} · groupId {root.groupId ?? '无'} · ROOT {root.rootUnitId}</Typography.Paragraph>
      {opened.includes(root.rootCode)
        ? <RootItems root={root} mode={mode} disabled={disabled} onChange={selectRoot} onForbidden={onForbidden} />
        : <Button disabled={disabled || !root.groupId} onClick={() => setOpened(value => [...value, root.rootCode])}>选择 ROOT {root.rootCode}</Button>}
    </Card>)}
    <Button disabled={disabled || query.loading || !query.data?.hasMore} onClick={() => query.data?.nextAfterId && setCursor(query.data.nextAfterId)}>继续读取 ROOT</Button>
  </Space>;
}
function RootItems({ root, mode, onChange, onForbidden, disabled }: { root: FileParseDebugSourceRoot; mode: FileParseDebugMode; onChange: (root: FileParseDebugSourceRoot, selection: Selection | null) => void; onForbidden?: () => void; disabled?: boolean }) {
  const [cursor, setCursor] = useState({ pageOffset: 0, replayAfterId: '0' });
  const [items, setItems] = useState<FileParseDebugSourceItems>();
  const [pages, setPages] = useState<string[]>([]);
  const [replay, setReplay] = useState<string[]>([]);
  const load = useCallback(async (signal: AbortSignal) => {
    const result = await listFileParseDebugSourceItems(root.requestId, root.rootCode, { mode, ...cursor }, signal);
    const fields = ['rootUnitId', 'groupId', 'profileVersionId', 'profileContentHash', 'generation', 'attempt'] as const;
    if (fields.some(field => result.root[field] !== root[field])) throw new Error('ROOT 来源映射已变化，请刷新来源目录并重新选择');
    return result;
  }, [root, mode, cursor]);
  const query = useGoldenQuery(`${root.rootCode}:${cursor.pageOffset}:${cursor.replayAfterId}`, load, onForbidden);
  useEffect(() => {
    if (query.data) setItems(previous => ({ ...query.data!, pages: merge(previous?.pages ?? [], query.data!.pages, row => row.artifactId), replay: merge(previous?.replay ?? [], query.data!.replay, row => row.artifactId) }));
  }, [query.data]);
  useEffect(() => { if (query.error) { setItems(undefined); setPages([]); setReplay([]); } }, [query.error]);
  useEffect(() => {
    const orderedPages = items?.pages.filter(page => pages.includes(page.artifactId)).sort((a, b) => a.rootOrder - b.rootOrder).map(page => page.artifactId) ?? [];
    const selectedReplayRows = items?.replay.filter(row => replay.includes(row.artifactId) && row.pageArtifactIds.every(id => orderedPages.includes(id))) ?? [];
    const covered = new Set(selectedReplayRows.flatMap(row => row.pageArtifactIds));
    const selectedReplay = orderedPages.every(id => covered.has(id)) ? selectedReplayRows.map(row => row.artifactId) : [];
    onChange(root, orderedPages.length ? { groupId: root.groupId, rootCode: root.rootCode, pageArtifactIds: orderedPages, replayArtifactIds: selectedReplay } : null);
  }, [items, pages, replay, root, onChange]);
  return <Space direction="vertical" style={{ width: '100%' }}>
    <Typography.Text>当前为显式部分选择：{pages.length}/{root.pageCount} 页。只提交所选 ROOT、页和回放覆盖，不代表整份请求。</Typography.Text>
    {query.loading && <Spin aria-label="加载来源页和回放" />}
    {query.error && <Alert type="error" message={query.error} action={<Button onClick={query.reload}>重试来源项</Button>} />}
    {!query.error && items?.pages.map(page => <div key={page.artifactId}><Checkbox aria-label={`页 ${page.artifactId}`} checked={pages.includes(page.artifactId)} disabled={disabled || !page.selectable || !root.groupId || page.groupItemOrder < 0 || page.groupItemRole === null}
      onChange={event => setPages(value => toggle(value, page.artifactId, event.target.checked))}>
      页 {page.artifactId} · frame {page.pageIndex ?? '未知'} · ROOT 顺序 {page.rootOrder} · {availabilityLabel(page.availability)}
    </Checkbox></div>)}
    <Button disabled={disabled || query.loading || !items?.hasMorePages} onClick={() => items?.nextPageOffset !== null && items?.nextPageOffset !== undefined && setCursor(value => ({ ...value, pageOffset: items.nextPageOffset! }))}>继续读取页</Button>
    <Typography.Text strong>回放来源（勾选前先选择其全部覆盖页）</Typography.Text>
    {!query.error && items?.replay.map(row => <div key={row.artifactId}><Checkbox aria-label={`回放 ${row.artifactId}`} checked={replay.includes(row.artifactId) && row.pageArtifactIds.every(id => pages.includes(id))}
      disabled={disabled || !row.selectable || row.coverageTruncated || !row.pageArtifactIds.length || !row.pageArtifactIds.every(id => pages.includes(id))}
      onChange={event => setReplay(value => toggle(value, row.artifactId, event.target.checked))}>
      {row.role} {row.artifactId} · 覆盖 {row.pageArtifactIds.join(', ')} · {availabilityLabel(row.availability)}{row.coverageTruncated ? ' · 覆盖截断，不可选择' : ''}
    </Checkbox></div>)}
    {items && !items.replay.length && <Typography.Text>{items.hasMoreReplay ? '本页没有匹配回放，仍有后续候选' : '无可用回放来源'}</Typography.Text>}
    <Button disabled={disabled || query.loading || !items?.hasMoreReplay} onClick={() => items?.nextReplayAfterId && setCursor(value => ({ ...value, replayAfterId: items.nextReplayAfterId! }))}>继续读取回放来源</Button>
  </Space>;
}
function toggle(values: string[], id: string, checked: boolean) { return checked ? [...new Set([...values, id])] : values.filter(value => value !== id); }
function merge<T>(old: T[], incoming: T[], key: (value: T) => string): T[] { return [...new Map([...old, ...incoming].map(value => [key(value), value])).values()]; }

function availabilityLabel(value: string) {
  return value === 'PREPROCESS_PRODUCER_UNAVAILABLE' ? '预处理来源证明缺失或不可用，请新建解析任务生成来源' : value;
}
