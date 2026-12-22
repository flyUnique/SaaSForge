import { Alert, Button, Spin } from 'antd';
export function QueryFeedback({ query }: { query: { loading: boolean; error?: string; reload: () => void } }) {
  return <>{query.loading && <Spin aria-label="加载中" />}{query.error && <Alert type="error" showIcon message={query.error} action={<Button onClick={query.reload}>重试读取</Button>} />}</>;
}
export function MutationFeedback({ mutation }: { mutation: { error?: { message: string; status?: number; code?: string } } }) {
  return mutation.error ? <Alert type="error" showIcon message={`${mutation.error.code ?? ''} ${mutation.error.message}`} description={mutation.error.status === 409 ? '版本已变化。请重新读取 CAS，检查当前状态后再提交；表单输入已保留。' : '输入已保留。请检查错误后重试；不会自动重放写入。'} /> : null;
}
