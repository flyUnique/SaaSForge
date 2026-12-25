import { Button, Card, Descriptions, Input, Modal, Result, Space, Spin, Typography } from 'antd';
import { useEffect, useState } from 'react';
import { createRoot } from 'react-dom/client';
import { DesignProvider } from '@saasforge/platform-console';
import { adminTheme } from '../src/app/providers/theme';
import '../src/shared/styles/global.css';
import type { SigningPreview } from './mocks/contractSigning';
import { renderContract } from './mocks/contractPreview';
import { readShare, submitShare } from './mocks/sharing';

const token = location.hash.slice(1);

function Signing() {
  const [preview, setPreview] = useState<SigningPreview>();
  const [file, setFile] = useState('');
  const [outcome, setOutcome] = useState<'SIGNED' | 'REJECTED' | 'INVALID'>();
  const [action, setAction] = useState<'sign' | 'reject'>();
  const [reason, setReason] = useState('');
  const [pending, setPending] = useState(false);
  useEffect(() => {
    let url = '';
    let active = true;
    async function open() {
      if (!/^signing-[0-9a-f-]{36}$/.test(token)) throw new Error();
      const view = (await readShare(token)) as SigningPreview;
      const pdf = await renderContract(view.title, view.variables);
      if (!active) return;
      url = URL.createObjectURL(pdf);
      setPreview(view);
      setFile(url);
    }
    open().catch(() => {
      if (active) setOutcome('INVALID');
    });
    return () => {
      active = false;
      if (url) URL.revokeObjectURL(url);
    };
  }, []);
  async function confirm() {
    if (!action || pending) return;
    setPending(true);
    try {
      const result = await submitShare(token, { action, reason: action === 'reject' ? reason.trim() : undefined });
      setOutcome(result === 'SIGNED' || result === 'REJECTED' ? result : 'INVALID');
    } catch {
      setOutcome('INVALID');
    } finally {
      setAction(undefined);
      setPending(false);
    }
  }
  const rejecting = action === 'reject';
  return (
    <main style={{ maxWidth: 680, margin: '6vh auto', padding: 16 }}>
      <Card>
        {outcome ? (
          <Result
            status={outcome === 'SIGNED' ? 'success' : outcome === 'INVALID' ? 'warning' : 'info'}
            title={
              outcome === 'SIGNED' ? '模拟签署已完成' : outcome === 'REJECTED' ? '已拒绝本次签署' : '签署链接已失效'
            }
            subTitle={
              outcome === 'INVALID'
                ? '请返回原型窗口查看合同的最新状态。'
                : '请返回原型窗口刷新状态，查看本次模拟结果。'
            }
            extra={<Button onClick={() => window.close()}>返回控制台</Button>}
          />
        ) : preview ? (
          <Space direction="vertical" size="middle" style={{ width: '100%' }}>
            <Typography.Text type="secondary">SaaSForge · 本地演示</Typography.Text>
            <Typography.Title level={2} style={{ margin: 0 }}>
              签署确认
            </Typography.Title>
            <Typography.Text>仅更新原型中的合同状态。不会联系签署服务或生成真实签名。</Typography.Text>
            <Descriptions column={1} size="small" bordered>
              <Descriptions.Item label="合同名称">{preview.title}</Descriptions.Item>
              <Descriptions.Item label="合同编号">{preview.contractNo}</Descriptions.Item>
              <Descriptions.Item label="签署角色">{preview.role}</Descriptions.Item>
              {preview.organization && <Descriptions.Item label="签署主体">{preview.organization}</Descriptions.Item>}
              <Descriptions.Item label="签署人">{preview.operator}</Descriptions.Item>
              <Descriptions.Item label="有效期至">
                {new Date(preview.expiresAt).toLocaleString('zh-CN')}
              </Descriptions.Item>
            </Descriptions>
            <Button href={file} download={preview.contractNo + '.pdf'}>
              下载待签合同
            </Button>
            <Space wrap>
              <Button onClick={() => window.close()}>返回控制台</Button>
              <Button danger onClick={() => setAction('reject')}>
                拒绝签署
              </Button>
              <Button type="primary" onClick={() => setAction('sign')}>
                模拟签署
              </Button>
            </Space>
            <Modal
              title={rejecting ? '拒绝本次签署？' : '确认模拟签署？'}
              open={Boolean(action)}
              onCancel={() => {
                if (!pending) {
                  setAction(undefined);
                  setReason('');
                }
              }}
              cancelText={rejecting ? '暂不拒签' : '暂不签署'}
              confirmLoading={pending}
              okButtonProps={{ danger: rejecting, disabled: rejecting && !reason.trim() }}
              okText={rejecting ? '确认拒签' : '确认签署'}
              onOk={() => void confirm()}
            >
              <Typography.Paragraph>
                {preview.title} · {preview.contractNo}
              </Typography.Paragraph>
              {rejecting ? (
                <Input.TextArea
                  aria-label="拒签原因"
                  placeholder="请填写拒签原因"
                  showCount
                  maxLength={200}
                  value={reason}
                  rows={3}
                  onChange={(event) => setReason(event.target.value)}
                />
              ) : (
                <Typography.Text>确认后将记录本次模拟签署。所有必签方完成后，原型会生成归档文件。</Typography.Text>
              )}
            </Modal>
          </Space>
        ) : (
          <Spin aria-label="正在读取签署信息" />
        )}
      </Card>
    </main>
  );
}

createRoot(document.getElementById('root')!).render(
  <DesignProvider theme={adminTheme}>
    <Signing />
  </DesignProvider>
);
