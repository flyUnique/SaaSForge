import { ActionPopconfirm } from '../../../shared/design/ActionPopconfirm';
import {
  Alert,
  Button,
  Collapse,
  Descriptions,
  Empty,
  Modal,
  Space,
  Tag,
  Typography
} from 'antd';
import type { ComponentProps } from 'react';
import type { ColumnsType } from 'antd/es/table';
import { useEffect, useRef, useState } from 'react';
import {
  fileParseDebugMaxReuseDepth,
  type FileParseDebugRun,
  type FileParseDebugRunCase
} from '../../../entities/file-parsing/debugTypes';
import {
  cancelFileParseDebugRun,
  resumeFileParseDebugRun
} from '../../../shared/api/fileParsingApi';
import type { DrawerFocusReturnTarget } from '../../../shared/design/DetailDrawer';
import { useOverlayFocusRestore } from '../../../shared/hooks/useOverlayFocusRestore';
import { DetailDrawer } from '../../../shared/design/DetailDrawer';
import { DataTableShell } from '../../../shared/ui/DataTableShell/DataTableShell';
import { formatDateTime } from '../../../shared/utils/dateTime';
import { GoldenRunCaseResult } from './GoldenRunCaseResult';
import {
  GoldenStateTag,
  goldenModeLabel
} from './GoldenManagementPresentation';
import type { GoldenRunsProps } from './GoldenRuns';
import { MutationFeedback, QueryFeedback } from './GoldenFeedback';
import { useGoldenMutation } from './useGoldenMutation';
import { isGoldenRunActive, useGoldenRun } from './useGoldenRun';

export function GoldenRunDetailDrawer({
  runId,
  open,
  onClose,
  returnFocusTo,
  onCancelled,
  canExecute,
  onSelectRun,
  onForbidden,
  renderDiagnostics,
  onOpenResult
}: GoldenRunsProps & {
  runId: string;
  open: boolean;
  onClose: () => void;
  returnFocusTo?: DrawerFocusReturnTarget;
  onCancelled: () => void;
}) {
  const query = useGoldenRun(runId, onForbidden, open);
  const mutation = useGoldenMutation(onForbidden);
  const resumeKey = useRef<string>();
  const [resumeStarted, setResumeStarted] = useState(false);
  const [runCaseId, setRunCaseId] = useState<string>();
  const [pagination, setPagination] = useState({ pageNo: 1, pageSize: 20 });
  useEffect(() => {
    if (!open) setRunCaseId(undefined);
  }, [open]);
  const run = query.data?.run;
  const atReuseLimit = run && run.reuseDepth >= fileParseDebugMaxReuseDepth;
  const cases = query.data?.cases ?? [];
  const selected = cases.find((item) => item.runCaseId === runCaseId);
  const columns: ColumnsType<FileParseDebugRunCase> = [
    { title: '执行项编号', dataIndex: 'runCaseId', width: 190 },
    { title: '样本版本编号', dataIndex: 'revisionId', width: 190 },
    {
      title: '状态',
      dataIndex: 'state',
      width: 140,
      render: (state) => <GoldenStateTag state={state} />
    },
    { title: '执行次数', dataIndex: 'attempt', width: 100 },
    {
      title: '下次执行',
      dataIndex: 'nextRunAt',
      width: 180,
      render: formatDateTime
    },
    {
      title: '复用来源',
      dataIndex: 'reusedFromRunCaseId',
      width: 150,
      render: (value) => (value ? <Tag>复用自 {value}</Tag> : '—')
    },
    {
      title: '错误码',
      dataIndex: 'errorCode',
      width: 170,
      render: (value) => value ?? '—'
    },
    {
      title: '操作', key: 'actions',
      width: 100,
      fixed: 'right',
      render: (_, item) => (
        <Button
          type="link"
          size="small"
          aria-label={`查看执行项 ${item.runCaseId}`}
          disabled={mutation.pending}
          onClick={() => {
            if (mutation.pending) return;
            if (onOpenResult) {
              onClose();
              onOpenResult({
                runId,
                runCaseId: item.runCaseId,
                side: 'CANDIDATE'
              });
            } else setRunCaseId(item.runCaseId);
          }}
        >
          查看结果
        </Button>
      )
    }
  ];
  const blocked = mutation.pending || Boolean(selected);
  return (
    <>
      <DetailDrawer
        className="golden-management-detail"
        returnFocusTo={returnFocusTo}
        title={`运行详情 · ${runId}`}
        open={open}
        width="min(1120px, calc(100vw - 24px))"
        onClose={() => {
          if (!blocked) onClose();
        }}
        closable={!blocked}
        maskClosable={!blocked}
        keyboard={!blocked}
        footer={
          <Button
            aria-label="关闭运行详情"
            disabled={blocked}
            onClick={onClose}
          >
            关闭
          </Button>
        }
      >
        <Space
          direction="vertical"
          size={16}
          className="golden-management-stack"
        >
          <QueryFeedback key="query" query={query} />
          <Space key="actions" wrap>
            <Button
              onClick={query.reload}
              disabled={!open}
              loading={query.loading}
            >
              刷新运行详情
            </Button>
            {run &&
              canExecute &&
              (isGoldenRunActive(run) ? (
                <ActionPopconfirm
                  title="取消此运行？"
                  description="已完成远端效果不会重放或撤销。"
                  okText="确认取消"
                  cancelText="继续运行"
                  onConfirm={() =>
                    mutation.execute(
                      (signal) => cancelFileParseDebugRun(runId, signal),
                      (cancelled) => {
                        query.acceptCancelled(cancelled);
                        onCancelled();
                        query.reload();
                      }
                    )
                  }
                >
                  <Button danger disabled={mutation.pending}>
                    取消运行
                  </Button>
                </ActionPopconfirm>
              ) : (
                <Button
                  type="primary"
                  loading={mutation.pending}
                  disabled={atReuseLimit}
                  onClick={() => {
                    if (!resumeKey.current)
                      resumeKey.current = crypto.randomUUID();
                    setResumeStarted(true);
                    void mutation.execute(
                      (signal) =>
                        resumeFileParseDebugRun(
                          runId,
                          resumeKey.current!,
                          signal
                        ),
                      (next) => onSelectRun(next.runId)
                    );
                  }}
                >
                  {resumeStarted ? '重试续跑提交' : '按原配置续跑'}
                </Button>
              ))}
          </Space>
          <MutationFeedback key="mutation" mutation={mutation} />
          {canExecute && atReuseLimit && (
            <Alert type="info" message="已达到续跑上限。如需再次评估，请在工作区选择样本和配置版本。" />
          )}
          {resumeStarted && (
            <Alert
              key="resume"
              type="info"
              message={`续跑幂等键 ${resumeKey.current}`}
              description="新运行保留原来源、Golden 和两侧冻结目标；通过与有差异项可复用，异常/取消项按服务端协议重做。UNKNOWN 外部效果由服务端阻止自动重放。"
            />
          )}
          {run && (
            <Descriptions
              key="summary"
              size="small"
              column={{ xs: 1, sm: 2 }}
              items={[
                {
                  key: 'state',
                  label: '状态',
                  children: <GoldenStateTag state={run.state} />
                },
                {
                  key: 'mode',
                  label: '模式',
                  children: goldenModeLabel(run.mode)
                },
                {
                  key: 'counts',
                  label: '评估结果',
                  children: `通过 ${run.passCount} / 差异 ${run.failCount} / 异常 ${run.errorCount} / 取消 ${run.cancelledCount}`
                },
                { key: 'count', label: '样本数', children: run.caseCount },
                {
                  key: 'created',
                  label: '创建时间',
                  children: formatDateTime(run.createdAt)
                },
                {
                  key: 'completed',
                  label: '完成时间',
                  children: formatDateTime(run.completedAt)
                },
                { key: 'bytes', label: '输出字节', children: run.outputBytes },
                {
                  key: 'resume',
                  label: '续跑来源',
                  children: run.resumeFromRunId
                    ? `${run.resumeFromRunId} · 复用深度 ${run.reuseDepth}`
                    : '—'
                }
              ]}
            />
          )}
          <DataTableShell
            recordLayout={{ title: 'runCaseId', showTitleLabel: true, status: 'state', fields: ['revisionId', 'attempt'] }}
            key="cases"
            title="执行项"
            ariaLabel="运行执行项"
            columns={columns}
            dataSource={cases.map((item) => ({ ...item, id: item.runCaseId }))}
            loading={query.loading}
            emptyText={<Empty description="暂无可见执行项" />}
            pagination={{
              ...pagination,
              total: cases.length,
              onChange: (pageNo, pageSize) =>
                setPagination({ pageNo, pageSize })
            }}
          />
          {run && (
            <Collapse
              key="frozen"
              items={[
                {
                  key: 'frozen',
                  label: '冻结来源与配置',
                  children: <FrozenSelections run={run} />
                }
              ]}
            />
          )}
        </Space>
      </DetailDrawer>
      {open && selected && run && (
        <ResultModal
          className="golden-management-modal"
          title={`执行项 ${selected.runCaseId} · 输出与差异`}
          open
          width="min(1000px, calc(100vw - 24px))"
          onCancel={() => setRunCaseId(undefined)}
          maskClosable={false}
          footer={
            <Button
              aria-label="关闭结果"
              onClick={() => setRunCaseId(undefined)}
            >
              关闭
            </Button>
          }
        >
          <GoldenRunCaseResult
            key={`${runId}:${selected.runCaseId}:${selected.state}:${selected.attempt}`}
            runId={runId}
            runCaseId={selected.runCaseId}
            state={selected.state}
            resultAvailable={selected.resultAvailable}
            errorCode={selected.errorCode}
            hasBaseline={Boolean(
              run.selections
                .find((item) => item.caseOrder === selected.caseOrder)
                ?.targets.some((target) => target.side === 'BASELINE')
            )}
            onForbidden={onForbidden}
            renderDiagnostics={renderDiagnostics}
          />
        </ResultModal>
      )}
    </>
  );
}
function FrozenSelections({ run }: { run: FileParseDebugRun }) {
  return (
    <Space direction="vertical" className="golden-management-stack">
      <Typography.Text className="golden-break-word">
        冻结摘要 {run.frozenDigest}
      </Typography.Text>
      {run.selections.map((item) => (
        <div key={item.caseOrder}>
          <Typography.Paragraph strong>
            样本 {item.caseOrder + 1} · 版本 {item.revisionId} · 来源请求{' '}
            {item.sourceRequestId}
          </Typography.Paragraph>
          {item.targets.map((target) => (
            <Descriptions
              key={target.side}
              size="small"
              column={1}
              title={target.side === 'CANDIDATE' ? '候选配置' : '基线配置'}
              items={[
                {
                  key: 'version',
                  label: target.kind === 'PUBLISHED' ? '发布版本' : '草稿快照',
                  children: target.versionId
                },
                {
                  key: 'profile',
                  label: '配置编号',
                  children: target.profileId
                },
                { key: 'cas', label: '数据版本', children: target.rowVersion },
                {
                  key: 'hash',
                  label: '内容摘要',
                  children: (
                    <span className="golden-break-word">
                      {target.contentHash}
                    </span>
                  )
                },
                {
                  key: 'plan',
                  label: '计划摘要',
                  children: (
                    <span className="golden-break-word">
                      {target.planDigest}
                    </span>
                  )
                }
              ]}
            />
          ))}
        </div>
      ))}
    </Space>
  );
}

function ResultModal(props: ComponentProps<typeof Modal>) {
  useOverlayFocusRestore();
  return <Modal {...props} />;
}
