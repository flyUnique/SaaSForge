import { Alert, Button, Spin } from 'antd';
import { ConfirmationError } from '../../../shared/design/useFeedback';

export function QueryFeedback({ query }: { query: { loading: boolean; error?: string; reload: () => void } }) {
  return <>{query.loading && <Spin aria-label="加载中" />}{query.error && <Alert type="error" showIcon message={query.error} action={<Button onClick={query.reload}>重试读取</Button>} />}</>;
}
export function MutationFeedback({ mutation, focusOnError }: {
  mutation: { error?: { message: string; status?: number; code?: string } };
  focusOnError?: boolean;
}) {
  const { error } = mutation;
  if (!error) return null;
  const message = `${error.code ?? ''} ${error.message}`;
  const description = error.status === 409 ? '版本已变化。请重新读取 CAS，检查当前状态后再提交；表单输入已保留。' : '输入已保留。请检查错误后重试；不会自动重放写入。';
  // Evaluation and resume already focus their own retry buttons.
  return focusOnError ? <ConfirmationError message={message} description={description} />
    : <Alert type="error" showIcon message={message} description={description} />;
}
