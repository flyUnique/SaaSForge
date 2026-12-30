import { Alert, Button, Card, Checkbox, Empty, Space, Spin, Typography } from 'antd';
import { useCallback, useEffect, useMemo, useState } from 'react';
import type {
  FileParseDebugMode,
  FileParseDebugSourceItems,
  FileParseDebugSourceRoot,
  FileParseDebugSourceSelection
} from '../../../entities/file-parsing/debugTypes';
import { listFileParseDebugSourceItems, listFileParseDebugSourceRoots } from '../../../shared/api/fileParsingApi';
import { useGoldenQuery } from './useGoldenQuery';
import { useGoldenSourceFocus } from './useGoldenSourceFocus';

type Selection = FileParseDebugSourceSelection['roots'][number];
type Choice = { selection: Selection; issue?: string };
type Props = {
  requestId: string;
  mode: FileParseDebugMode;
  onChange: (selection: FileParseDebugSourceSelection | null) => void;
  onForbidden?: () => void;
  disabled?: boolean;
};

export function GoldenSourcePicker(props: Props) {
  return <SourcePickerSession key={`${props.requestId}:${props.mode}`} {...props} />;
}

function SourcePickerSession({ requestId, mode, onChange, onForbidden, disabled }: Props) {
  const [cursor, setCursor] = useState('0');
  const [previous, setPrevious] = useState<FileParseDebugSourceRoot[]>([]);
  const [selections, setSelections] = useState<Record<string, Choice>>({});
  const load = useCallback(
    (signal: AbortSignal) => listFileParseDebugSourceRoots(requestId, { mode, afterId: cursor }, signal),
    [requestId, mode, cursor]
  );
  const query = useGoldenQuery(`${requestId}:${cursor}`, load, onForbidden);
  const focus = useGoldenSourceFocus(query.loading);
  const reset = Boolean(query.error && !query.temporary);
  const roots = query.data ? merge(previous, query.data.entries, (row) => row.rootUnitId) : reset ? [] : previous;

  useEffect(() => {
    if (reset) {
      setPrevious([]);
      setSelections({});
    }
  }, [reset]);
  useEffect(() => {
    const chosen = Object.values(selections);
    onChange(
      !reset && chosen.length && chosen.every((choice) => !choice.issue)
        ? { sourceRequestId: requestId, roots: chosen.map((choice) => choice.selection) }
        : null
    );
  }, [requestId, selections, onChange, reset]);

  const selectRoot = useCallback((root: FileParseDebugSourceRoot, selection: Choice | null) => {
    setSelections((previous) => {
      const next = { ...previous };
      if (selection) next[root.rootCode] = selection;
      else delete next[root.rootCode];
      return next;
    });
  }, []);

  return (
    <Space {...focus.group} direction="vertical" style={{ width: '100%' }}>
      <Alert type="info" showIcon message="来源目录仅提供元数据候选；保存和执行时仍会进行当前授权与完整性准入。" />
      {query.loading && <Spin aria-label="加载来源 ROOT" />}
      {query.error && (
        <Alert
          type="error"
          message={query.error}
          action={
            <Button
              data-retry="roots"
              disabled={disabled}
              onClick={(event) => {
                focus.follow(event.currentTarget, 'root', roots.length);
                if (reset && cursor !== '0') setCursor('0');
                else query.reload();
              }}
            >
              重试来源
            </Button>
          }
        />
      )}
      {query.data && roots.length === 0 && <Empty description="本页无可见 ROOT；若有后续游标可继续读取" />}
      {roots.map((root) => (
        <Card
          size="small"
          data-source-row="root"
          tabIndex={-1}
          key={root.rootUnitId}
          title={`${root.groupCode ?? '无分组映射'} · ${root.rootCode}`}
        >
          <Typography.Paragraph>
            分组顺序 {root.groupOrder} · {root.pageCount} 页 · {root.unitState} · {root.availability}
          </Typography.Paragraph>
          <Typography.Paragraph type="secondary">
            Profile {root.profileCode} v{root.profileVersion} · groupId {root.groupId ?? '无'} · ROOT {root.rootUnitId}
          </Typography.Paragraph>
          <RootItems root={root} mode={mode} disabled={disabled} onChange={selectRoot} onForbidden={onForbidden} />
        </Card>
      ))}
      <div data-source-end="root" tabIndex={-1}>
        <Button
          disabled={disabled || !query.data?.hasMore}
          onClick={(event) => {
            if (!query.data?.nextAfterId) return;
            focus.follow(event.currentTarget, 'root', roots.length);
            setPrevious(roots);
            setCursor(query.data.nextAfterId);
          }}
        >
          继续读取 ROOT
        </Button>
      </div>
    </Space>
  );
}

type ItemsCursor = { pageOffset: number; replayAfterId: string; list: 'page' | 'replay' };
const firstItems: ItemsCursor = { pageOffset: 0, replayAfterId: '0', list: 'page' };
type ItemsProps = Pick<Props, 'mode' | 'onForbidden' | 'disabled'> & {
  root: FileParseDebugSourceRoot;
  onChange: (root: FileParseDebugSourceRoot, selection: Choice | null) => void;
};

function canChoosePage(page: FileParseDebugSourceItems['pages'][number]) {
  return page.selectable && page.groupItemOrder >= 0 && page.groupItemRole !== null;
}

function canChooseReplay(row: FileParseDebugSourceItems['replay'][number], pages: Set<string>) {
  return (
    row.selectable &&
    !row.coverageTruncated &&
    row.pageArtifactIds.length > 0 &&
    row.pageArtifactIds.every((id) => pages.has(id))
  );
}

function RootItems({ root, mode, onChange, onForbidden, disabled }: ItemsProps) {
  const [cursor, setCursor] = useState<ItemsCursor>();
  const [previous, setPrevious] = useState<FileParseDebugSourceItems>();
  const [pages, setPages] = useState<string[]>([]);
  const [replay, setReplay] = useState<string[]>([]);
  const { pageOffset, replayAfterId, list } = cursor ?? firstItems;
  const load = useCallback(
    async (signal: AbortSignal) => {
      const result = await listFileParseDebugSourceItems(
        root.requestId,
        root.rootCode,
        { mode, pageOffset, replayAfterId },
        signal
      );
      const fields = [
        'rootUnitId',
        'groupId',
        'profileVersionId',
        'profileContentHash',
        'generation',
        'attempt'
      ] as const;
      if (fields.some((field) => result.root[field] !== root[field]))
        throw new Error('ROOT 来源映射已变化，请刷新来源目录并重新选择');
      return result;
    },
    [root, mode, pageOffset, replayAfterId]
  );
  const query = useGoldenQuery(cursor ? `${root.rootCode}:${pageOffset}:${replayAfterId}` : null, load, onForbidden);
  const focus = useGoldenSourceFocus(query.loading);
  const reset = Boolean(query.error && !query.temporary);
  const items = useMemo(() => {
    if (reset) return undefined;
    if (!query.data) return previous;
    return {
      ...query.data,
      pages: merge(previous?.pages ?? [], query.data.pages, (row) => row.artifactId),
      replay: merge(previous?.replay ?? [], query.data.replay, (row) => row.artifactId)
    };
  }, [query.data, previous, reset]);

  useEffect(() => {
    if (reset) {
      setPrevious(undefined);
      setPages([]);
      setReplay([]);
    }
  }, [reset]);
  const checkedPages = useMemo(() => new Set(pages), [pages]);
  const checkedReplay = useMemo(() => new Set(replay), [replay]);
  const choice = useMemo<Choice | null>(() => {
    if (!items || !checkedPages.size) return null;
    const ordered = items.pages
      .filter((page) => checkedPages.has(page.artifactId))
      .sort((a, b) => a.rootOrder - b.rootOrder);
    const selected = items.replay.filter((row) => checkedReplay.has(row.artifactId));
    const selection = {
      groupId: root.groupId,
      rootCode: root.rootCode,
      pageArtifactIds: ordered.map((page) => page.artifactId),
      replayArtifactIds: selected.map((row) => row.artifactId)
    };
    if (
      ordered.length !== checkedPages.size ||
      selected.length !== checkedReplay.size ||
      !ordered.every(canChoosePage) ||
      !selected.every((row) => canChooseReplay(row, checkedPages))
    ) {
      return { selection, issue: '来源可用状态已变化，请刷新目录并重新选择。' };
    }
    // Parse comparison may omit replay entirely. Once selected, it must cover every chosen page.
    const covered = new Set(selected.flatMap((row) => row.pageArtifactIds));
    const missing = ordered.length - covered.size;
    if (missing && (mode === 'RULE_REPLAY' || selected.length)) {
      const hint = mode === 'RULE_REPLAY' ? '请补齐回放。' : '请补齐回放，或取消本组全部回放。';
      return { selection, issue: `还有 ${missing} 个已选页面缺少回放，${hint}` };
    }
    return { selection };
  }, [items, checkedPages, checkedReplay, root, mode]);
  useEffect(() => {
    if (cursor) onChange(root, choice);
  }, [choice, root, onChange, cursor]);

  function togglePage(id: string, checked: boolean) {
    setPages((value) => toggle(value, id, checked));
    if (checked || !items || !replay.length) return;
    const dependent = new Set(
      items.replay.filter((row) => row.pageArtifactIds.includes(id)).map((row) => row.artifactId)
    );
    setReplay((value) => value.filter((id) => !dependent.has(id)));
  }

  if (!cursor)
    return (
      <Space {...focus.group}>
        <Button
          disabled={disabled || !root.groupId}
          onClick={(event) => {
            focus.follow(event.currentTarget, 'page', 0);
            setCursor(firstItems);
          }}
        >
          选择 ROOT {root.rootCode}
        </Button>
      </Space>
    );

  return (
    <Space {...focus.group} direction="vertical" style={{ width: '100%' }}>
      <Typography.Text>
        当前为显式部分选择：{pages.length}/{root.pageCount} 页。只提交所选 ROOT、页和回放覆盖，不代表整份请求。
      </Typography.Text>
      {query.loading && <Spin aria-label="加载来源页和回放" />}
      {query.error && (
        <Alert
          type="error"
          message={query.error}
          action={
            <Button
              data-retry="items"
              disabled={disabled}
              onClick={(event) => {
                const target = reset ? 'page' : list;
                focus.follow(
                  event.currentTarget,
                  target,
                  (target === 'page' ? items?.pages : items?.replay)?.length ?? 0
                );
                if (reset && cursor !== firstItems) setCursor(firstItems);
                else query.reload();
              }}
            >
              重试来源项
            </Button>
          }
        />
      )}
      {items?.pages.map((page) => (
        <div key={page.artifactId} data-source-row="page" tabIndex={-1}>
          <Checkbox
            aria-label={`页 ${page.artifactId}`}
            checked={checkedPages.has(page.artifactId)}
            disabled={disabled || !root.groupId || !canChoosePage(page)}
            onChange={(event) => togglePage(page.artifactId, event.target.checked)}
          >
            页 {page.artifactId} · frame {page.pageIndex ?? '未知'} · ROOT 顺序 {page.rootOrder} ·{' '}
            {availabilityLabel(page.availability)}
          </Checkbox>
        </div>
      ))}
      <div data-source-end="page" tabIndex={-1}>
        <Button
          disabled={disabled || !query.data?.hasMorePages}
          onClick={(event) => {
            if (!items || items.nextPageOffset === null) return;
            focus.follow(event.currentTarget, 'page', items.pages.length);
            setPrevious(items);
            setCursor({ pageOffset: items.nextPageOffset, replayAfterId, list: 'page' });
          }}
        >
          继续读取页
        </Button>
      </div>
      <Typography.Text strong>回放来源（勾选前先选择其全部覆盖页）</Typography.Text>
      {choice?.issue && <Alert type="warning" showIcon message={choice.issue} />}
      {items?.replay.map((row) => (
        <div key={row.artifactId} data-source-row="replay" tabIndex={-1}>
          <Checkbox
            aria-label={`回放 ${row.artifactId}`}
            checked={checkedReplay.has(row.artifactId)}
            disabled={disabled || !canChooseReplay(row, checkedPages)}
            onChange={(event) => setReplay((value) => toggle(value, row.artifactId, event.target.checked))}
          >
            {row.role} {row.artifactId} · 覆盖 {row.pageArtifactIds.join(', ')} · {availabilityLabel(row.availability)}
            {row.coverageTruncated ? ' · 覆盖截断，不可选择' : ''}
          </Checkbox>
        </div>
      ))}
      {items && !items.replay.length && (
        <Typography.Text>{items.hasMoreReplay ? '本页没有匹配回放，仍有后续候选' : '无可用回放来源'}</Typography.Text>
      )}
      <div data-source-end="replay" tabIndex={-1}>
        <Button
          disabled={disabled || !query.data?.hasMoreReplay}
          onClick={(event) => {
            if (!items?.nextReplayAfterId) return;
            focus.follow(event.currentTarget, 'replay', items.replay.length);
            setPrevious(items);
            setCursor({ pageOffset, replayAfterId: items.nextReplayAfterId, list: 'replay' });
          }}
        >
          继续读取回放来源
        </Button>
      </div>
    </Space>
  );
}
function toggle(values: string[], id: string, checked: boolean) {
  return checked ? [...new Set([...values, id])] : values.filter((value) => value !== id);
}
function merge<T>(old: T[], incoming: T[], key: (value: T) => string): T[] {
  return [...new Map([...old, ...incoming].map((value) => [key(value), value])).values()];
}

function availabilityLabel(value: string) {
  return value === 'PREPROCESS_PRODUCER_UNAVAILABLE' ? '预处理来源证明缺失或不可用，请新建解析任务生成来源' : value;
}
