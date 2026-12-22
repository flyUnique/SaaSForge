import { Alert, Form, Input } from 'antd';
import { HttpProfileSelect } from '../../features/http-profiles/HttpProfileSelect';

type Props = { blocked: boolean; canRead: boolean; keepBinding: boolean };

export function NotificationHttpAccountFields({ blocked, canRead, keepBinding }: Props) {
  const reason = blocked ? '保存 HTTP 回调账号需要通知管理、端点维护和受控凭据使用权限。'
    : !canRead ? (keepBinding ? '无权查看或更换端点。本次保存将保留已关联的端点。'
      : '选择端点需要端点读取权限和全部端点的数据范围。') : undefined;
  return <>
    {reason && <Alert type={blocked || !keepBinding ? 'warning' : 'info'} showIcon message={reason} />}
    <Form.Item label="HTTP Profile" name="httpEndpointProfileId" rules={[{ required: true, message: '请选择 HTTP Profile' }]}>
      <HttpProfileSelect disabled={blocked || !canRead}
        renderSummary={selected => <Alert type="info" showIcon style={{ marginTop: 8 }}
          message={selected ? `认证：${selected.authType}${selected.tlsCredentialId ? ' · mTLS 已配置' : ''}` : '认证由 HTTP Profile 和通用凭据管理'}
          description="固定使用 POST 发送 JSON。端点需允许 Content-Type、Idempotency-Key 和 X-Request-Id。执行时会再次校验账号、端点和凭据状态。" />} />
    </Form.Item>
    <Form.Item label="回调路径" name="callbackPath" rules={[{ required: true, message: '请填写回调路径' },
      { pattern: /^\/(?!\/)[^?#\r\n]*$/, message: '使用 Profile 下的固定路径，不含查询参数或完整 URL' }]}>
      <Input placeholder="/notifications" maxLength={2048} />
    </Form.Item>
  </>;
}
