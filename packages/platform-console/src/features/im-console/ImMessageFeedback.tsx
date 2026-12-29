import { Alert, Button, Select, Space } from 'antd';
import { useState } from 'react';
import { feedbackReason, rating as parseRating, type ImFeedback } from '../../entities/im/operations';
import type { ImSubmitFeedback } from '../../entities/im/requests';
import { imApi, prepareImFeedback } from '../../shared/api/im/imApi';
import { isMutationRejected } from '../../shared/api/mutationOutcome';
import * as w from '../../shared/api/wire';
import { SessionRecoveryWarning } from '../../shared/design/SessionRecoveryWarning';
import { useFeedback } from '../../shared/design/useFeedback';
import { clearImControl, rememberImControl } from './imControlRecovery';
import { imCursors } from './imHelpers';
import { ImRecordMismatch, useImRecords } from './ImRecordDisclosure';
import { useImPageFocus } from './useImPageFocus';
import { useImControlRecovery } from './useImControlRecovery';
import { useImControlScope } from './useImControlScope';

const ratings = { POSITIVE: '满意', NEGATIVE: '不满意' } satisfies Record<ImFeedback['rating'], string>;
const reasons = { ACCURATE: '准确', HELPFUL: '有帮助', INACCURATE: '不准确', UNHELPFUL: '无帮助', OTHER: '其他' } satisfies Record<ImFeedback['reason'], string>;
const ratingOptions = Object.entries(ratings).map(([value, label]) => ({ value, label }));
const reasonOptions = Object.entries(reasons).map(([value, label]) => ({ value, label }));

type FeedbackTarget = { id: string; userId: string };
function matchesTarget(row: ImFeedback, id: string, userId: string) {
  return row.messageId === id && row.submittedBy === userId;
}

export function ImMessageFeedback({ id, userId, canRead, canWrite }: FeedbackTarget & { canRead: boolean; canWrite: boolean }) {
  const [revision, setRevision] = useState(0);
  return <Space direction="vertical" size="large" style={{ width: '100%' }}>
    {canWrite && <FeedbackForm id={id} userId={userId} onSubmitted={() => setRevision(value => value + 1)} />}
    {canRead && <FeedbackHistory key={revision} id={id} userId={userId} />}
  </Space>;
}

function FeedbackHistory({ id, userId }: FeedbackTarget) {
  const { rows, more, load, scope } = useImRecords<ImFeedback>(id, async (messageId, query, signal) => {
    const page = await imApi.feedback(messageId, query, signal);
    if (page.some(item => !matchesTarget(item, messageId, userId))) throw new ImRecordMismatch('评价与当前消息不匹配，请重新加载');
    return page;
  }, imCursors.ids);
  const paging = useImPageFocus(scope.busy, load);
  if (scope.denied) return <Alert type="error" message={scope.error} />;
  return <div {...paging.group} role="region" aria-label="评价历史">
    <h3>我的评价记录</h3>
    {rows.map(row => <p key={row.id} {...paging.row}>{ratings[row.rating]} · {reasons[row.reason]} · 修订 {row.revision} · {row.createdAt}</p>)}
    {scope.busy && <p role="status">读取评价中</p>}
    {!rows.length && !scope.busy && !scope.error && <p>暂无评价</p>}
    {scope.error && <Alert type="error" message={scope.error} />}
    {(more || scope.error) && <Button {...paging.next}>{scope.error ? '重新加载评价' : '加载更多评价'}</Button>}
  </div>;
}

function parseSavedFeedback(value: unknown) {
  const saved = w.record({ operationKey: w.text, rating: parseRating, reason: feedbackReason })(value);
  if (!/^[A-Za-z0-9_.:-]{1,128}$/.test(saved.operationKey)) throw new w.WireContractError('feedback operation key');
  return saved;
}

type FormProps = FeedbackTarget & { onSubmitted: () => void };
function FeedbackForm(props: FormProps) {
  const key = `feedback:${props.id}`;
  const { snapshot, issue, reload } = useImControlRecovery(key, parseSavedFeedback);
  if (issue) return <SessionRecoveryWarning cause={issue.cause} onRetry={reload} />;
  return <FeedbackEditor {...props} storageKey={key} request={snapshot} />;
}

function FeedbackEditor({ id, userId, onSubmitted, storageKey: key, request: initial }: FormProps & {
  storageKey: string; request?: ImSubmitFeedback;
}) {
  const { message } = useFeedback();
  const scope = useImControlScope();
  const [rating, setRating] = useState<ImFeedback['rating']>(initial?.rating ?? 'POSITIVE');
  const [selectedReason, setReason] = useState<ImFeedback['reason'] | undefined>(initial?.reason);
  const reason = selectedReason ?? (rating === 'POSITIVE' ? 'HELPFUL' : 'UNHELPFUL');
  const [pending, setPending] = useState(initial);
  const [storageError, setStorageError] = useState<string>();
  function forget() {
    setPending(undefined);
    try { clearImControl(key); }
    catch { setStorageError('无法清除本地评价记录，请检查浏览器存储后再试'); }
  }
  function submit() {
    if (!scope.current() || scope.busy || scope.denied || storageError) return;
    const body = pending ?? { operationKey: crypto.randomUUID(), rating, reason };
    const request = prepareImFeedback(id, body);
    try { rememberImControl(key, body); }
    catch { scope.setError('无法保存评价请求，请检查浏览器存储后重试'); return; }
    setPending(body);
    void scope.run(async signal => {
      const result = await request.execute(signal);
      if (!matchesTarget(result, id, userId) || result.rating !== body.rating || result.reason !== body.reason) {
        throw new Error('评价回执与原请求不匹配');
      }
    }, () => {
      forget();
      message.success('评价已提交');
      onSubmitted();
    }, error => {
      // A rejection of a later retry cannot resolve an earlier lost response.
      if (!pending && isMutationRejected(error)) forget();
    });
  }
  const disabled = Boolean(pending || storageError || scope.denied);
  return <Space direction="vertical" style={{ width: '100%' }}>
    {storageError && <Alert type="error" message={storageError} />}
    {scope.error && !pending && <Alert type="error" message={scope.error} />}
    <label className="im-field">评价
      <Select aria-label="评价" disabled={disabled} value={rating} onChange={setRating} options={ratingOptions} style={{ width: '100%' }} />
    </label>
    <label className="im-field">原因
      <Select aria-label="评价原因" disabled={disabled} value={reason} onChange={setReason} options={reasonOptions} style={{ width: '100%' }} />
    </label>
    {scope.busy && <span role="status">正在提交评价</span>}
    {pending && !scope.busy && <Alert type="warning" message="评价结果未知"
      description={<>{scope.error && <div>{scope.error}</div>}可以关闭后再处理。重试会沿用原评价。</>} />}
    <Button type="primary" loading={scope.busy} aria-busy={scope.busy}
      disabled={Boolean(storageError || scope.denied)} onClick={submit}>
      {pending && !scope.busy ? '重试原评价' : '提交评价'}
    </Button>
  </Space>;
}
