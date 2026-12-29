import { DetailDrawer as Drawer } from '../../../shared/design/DetailDrawer';
import { Alert, Button, Empty, Select, Space, Tag, Typography } from 'antd';
import {
  useCallback,
  useEffect,
  useLayoutEffect,
  useMemo,
  useRef,
  useState
} from 'react';
import type { ReactNode } from 'react';
import { DEFAULT_PAGE_SIZE } from '../../../shared/api/pageTypes';
import { usePageStepFocus } from '../../../shared/hooks/usePageStepFocus';
import type {
  FileParseDebugRevision,
  FileParseDebugRunCase,
  FileParseDiagnosticEntry
} from '../../../entities/file-parsing/debugTypes';
import { getFileParseDebugRevision } from '../../../shared/api/fileParsingApi';
import { QueryFeedback } from './GoldenFeedback';
import { GoldenResultWorkspace } from './GoldenResultWorkspace';
import { GoldenRulePanel } from './GoldenRulePanel';
import type { GoldenDiagnosticSelection } from './GoldenRuns';
import { useGoldenTheme } from './useGoldenTheme';
import { useGoldenQuery } from './useGoldenQuery';
import { useGoldenRun } from './useGoldenRun';

export type GoldenWorkspaceRunSelection = {
  runId: string;
  runCaseId?: string;
  side: GoldenDiagnosticSelection['side'];
};
type Props = {
  selection: GoldenWorkspaceRunSelection;
  onSelect: (selection: GoldenWorkspaceRunSelection) => void;
  canReadProfile: boolean;
  canWriteProfile: boolean;
  onForbidden?: () => void;
  onEditDraft?: (profileCode: string, entry?: FileParseDiagnosticEntry) => void;
  onRevisionRead?: (
    selection: GoldenDiagnosticSelection,
    revision: FileParseDebugRevision
  ) => void;
  renderExecution?: (selection: GoldenDiagnosticSelection) => ReactNode;
  onViewHistory?: () => void;
};
export function GoldenRunWorkspace({
  selection,
  onSelect,
  canReadProfile,
  canWriteProfile,
  onForbidden,
  onEditDraft,
  onRevisionRead,
  renderExecution,
  onViewHistory
}: Props) {
  const goldenTheme = useGoldenTheme();
  const query = useGoldenRun(selection.runId, onForbidden);
  const run = query.data?.run;
  const cases = useMemo(() => query.data?.cases ?? [], [query.data?.cases]);
  const selected = cases.find((item) => item.runCaseId === selection.runCaseId);
  const frozen =
    selected &&
    run?.selections.find(
      (item) =>
        item.caseOrder === selected.caseOrder &&
        item.revisionId === selected.revisionId
    );
  const target = frozen?.targets.find((item) => item.side === selection.side);
  const [samples, setSamples] = useState(false);
  const revisionId = selected?.revisionId;
  const loadRevision = useCallback(
    (signal: AbortSignal) => getFileParseDebugRevision(revisionId!, signal),
    [revisionId]
  );
  const revision = useGoldenQuery(
    selected && frozen ? `run-revision:${selected.revisionId}` : null,
    loadRevision,
    onForbidden
  );
  useEffect(() => {
    if (!selection.runCaseId && cases[0])
      onSelect({ ...selection, runCaseId: cases[0].runCaseId });
  }, [selection, cases, onSelect]);
  useEffect(() => {
    if (selected && revision.data)
      onRevisionRead?.(
        {
          runId: selection.runId,
          runCaseId: selected.runCaseId,
          side: selection.side
        },
        revision.data
      );
  }, [
    selected,
    revision.data,
    selection.runId,
    selection.side,
    onRevisionRead
  ]);
  const caseList = (
    <RunSamples
      cases={cases}
      selected={selected}
      onPick={(runCaseId) => {
        onSelect({ runId: selection.runId, runCaseId, side: 'CANDIDATE' });
        setSamples(false);
      }}
    />
  );
  const exact = selected
    ? {
        runId: selection.runId,
        runCaseId: selected.runCaseId,
        side: selection.side
      }
    : undefined;
  return (
    <div className="golden-run-workspace">
      <div className="golden-run-context">
        <Space wrap>
          <Button
            className="golden-sample-switch"
            onClick={() => setSamples(true)}
          >
            切换运行样本
          </Button>
          <Typography.Text strong>Run {selection.runId}</Typography.Text>
          {selected && <Tag>当前样本 {selected.caseOrder + 1}</Tag>}
          {run && (
            <>
              <Tag>{run.state}</Tag>
              <Typography.Text type="secondary">
                通过 {run.passCount} · 差异 {run.failCount} · 异常{' '}
                {run.errorCount}
              </Typography.Text>
            </>
          )}
          {revision.data && <Tag>Golden v{revision.data.revisionNo}</Tag>}
        </Space>
        <Space wrap>
          <Select
            aria-label="工作区结果侧"
            value={selection.side}
            style={{ width: 100 }}
            onChange={(side) => onSelect({ ...selection, side })}
            options={[
              { value: 'CANDIDATE', label: '候选' },
              ...(frozen?.targets.some((item) => item.side === 'BASELINE')
                ? [{ value: 'BASELINE', label: '基线' }]
                : [])
            ]}
          />
          {onViewHistory && <Button onClick={onViewHistory}>运行详情</Button>}
        </Space>
      </div>
      <QueryFeedback query={query} />
      <QueryFeedback query={revision} />
      <div className="golden-workspace-layout">
        <aside className="golden-workspace-samples">
          <Typography.Title level={2} className="console-section-heading">
            本次运行的样本
          </Typography.Title>
          {caseList}
        </aside>
        <div className="golden-workspace-center">
          {selection.runCaseId && query.data && !selected ? (
            <Alert type="warning" message="当前运行中没有可读取的该执行项" />
          ) : selected && !frozen ? (
            <Alert
              type="error"
              message="执行项与冻结版本不一致，未读取其结果"
            />
          ) : selected && selection.side === 'BASELINE' && !target ? (
            <Alert type="info" message="此执行项没有基线目标" />
          ) : selected &&
            !['PASS', 'FAIL', 'ERROR'].includes(selected.state) ? (
            <Alert
              type="info"
              message={
                selected.state === 'CANCELLED'
                  ? '本执行项已取消，未生成评估结果。'
                  : '本执行项正在处理，完成后会自动显示评估结果。'
              }
            />
          ) : selected && !selected.resultAvailable ? (
            <Alert
              type="error"
              message={`本执行项未生成评估结果：${selected.errorCode ?? '结果尚不可用'}`}
            />
          ) : selected && exact ? (
            <GoldenResultWorkspace
              key={`${selection.runId}:${selected.runCaseId}:${selected.state}:${selected.attempt}`}
              selection={exact}
              onForbidden={onForbidden}
              renderRules={(entry) => (
                <GoldenRulePanel
                  entry={entry}
                  target={target}
                  canReadProfile={canReadProfile}
                  canWriteProfile={canWriteProfile}
                  onEditDraft={onEditDraft}
                  onForbidden={onForbidden}
                />
              )}
              execution={renderExecution?.(exact)}
            />
          ) : (
            !query.loading && (
              <Empty description="此运行暂时没有可读取的执行项" />
            )
          )}
        </div>
      </div>
      <Drawer
        title="本次运行的样本"
        style={goldenTheme}
        destroyOnHidden
        open={samples}
        width="min(360px, calc(100vw - 24px))"
        onClose={() => setSamples(false)}
      >
        {caseList}
      </Drawer>
    </div>
  );
}

function RunSamples({
  cases,
  selected,
  onPick
}: {
  cases: FileParseDebugRunCase[];
  selected?: FileParseDebugRunCase;
  onPick: (runCaseId: string) => void;
}) {
  const { pager } = usePageStepFocus(false);
  const list = useRef<HTMLDivElement>(null);
  // caseOrder identifies a frozen item. Only its position in the visible list determines the page.
  const index = selected ? cases.indexOf(selected) : -1;
  const selectedPage = Math.floor(Math.max(0, index) / DEFAULT_PAGE_SIZE);
  const pages = Math.max(1, Math.ceil(cases.length / DEFAULT_PAGE_SIZE));
  const [browse, setBrowse] = useState<number>();
  const page = Math.min(browse ?? selectedPage, pages - 1);
  const start = page * DEFAULT_PAGE_SIZE;

  useLayoutEffect(() => {
    setBrowse(undefined);
  }, [selected?.runCaseId, selectedPage]);
  useLayoutEffect(() => {
    const container = list.current;
    if (!container) return;
    const active = container.querySelector<HTMLElement>(
      '[aria-pressed="true"]'
    );
    if (!active) {
      container.scrollTop = 0;
      return;
    }
    // Portaled drawers and the responsive sidebar can be mounted before they are visible.
    const reveal = () => {
      if (!container.clientHeight) return;
      const top = active.offsetTop;
      const bottom = top + active.offsetHeight;
      if (
        top < container.scrollTop ||
        bottom > container.scrollTop + container.clientHeight
      ) {
        container.scrollTop = Math.max(
          0,
          top - (container.clientHeight - active.offsetHeight) / 2
        );
      }
    };
    reveal();
    if (typeof ResizeObserver === 'undefined') return;
    const observer = new ResizeObserver(reveal);
    observer.observe(container);
    return () => observer.disconnect();
  }, [page, selected?.runCaseId]);

  return (
    <>
      {pages > 1 && (
        <div
          className="golden-management-pagination"
          role="region"
          aria-label="运行样本分页"
        >
          <Typography.Text type="secondary" role="status">
            第 {page + 1} / {pages} 页 · 共 {cases.length} 项
          </Typography.Text>
          <Space wrap {...pager}>
            <Button
              size="small"
              disabled={!page}
              onClick={() => setBrowse(page - 1)}
            >
              上一页
            </Button>
            <Button
              size="small"
              disabled={page + 1 >= pages}
              onClick={() => setBrowse(page + 1)}
            >
              下一页
            </Button>
          </Space>
        </div>
      )}
      <div ref={list} className="golden-run-sample-list">
        {cases.slice(start, start + DEFAULT_PAGE_SIZE).map((item) => (
          <Button
            block
            type="text"
            key={item.runCaseId}
            className={`golden-sample-item${item === selected ? ' is-selected' : ''}`}
            aria-label={`打开运行样本 ${item.caseOrder + 1}`}
            aria-pressed={item === selected}
            onClick={() => onPick(item.runCaseId)}
          >
            <span>
              <strong>样本 {item.caseOrder + 1}</strong>
              <small>
                {item.state} · 第 {item.attempt} 次尝试
              </small>
            </span>
          </Button>
        ))}
      </div>
    </>
  );
}
