import { Alert, Button, Collapse, Descriptions, Modal, Space, Typography } from 'antd';
import { useEffect, useState } from 'react';
import type { FileParseDemoReference } from '../../../entities/file-parsing/demoTypes';
import { getFileParseDemoReference } from '../../../shared/api/fileParsingApi';
import { QueryFeedback } from './GoldenFeedback';
import { useGoldenQuery } from './useGoldenQuery';

type Props = { disabled?: boolean; onApply: (reference: FileParseDemoReference) => void; onForbidden?: () => void };
export function GoldenDemoReference({ disabled, onApply, onForbidden }: Props) {
  const [open, setOpen] = useState(false);
  useEffect(() => { if (disabled) setOpen(false); }, [disabled]);
  const query = useGoldenQuery(open && !disabled ? 'demo-reference' : null, getFileParseDemoReference, onForbidden);
  const reference = query.data;
  return <>
    <Button disabled={disabled} onClick={() => setOpen(true)}>内置示例 Golden 参考</Button>
    <Modal title="内置示例期望与断言" open={open && !disabled} width="min(760px, calc(100vw - 24px))" onCancel={() => setOpen(false)}
      footer={<Space wrap><Button aria-label="取消" onClick={() => setOpen(false)}>取消</Button><Button type="primary" disabled={!reference || query.loading || disabled}
        onClick={() => { if (reference && !disabled) { onApply(reference); setOpen(false); } }}>应用到当前草稿</Button></Space>}>
      <Space direction="vertical" size={16} style={{ width: '100%' }}>
        <Alert type="info" showIcon message="应用会替换当前 Golden 正文与比较断言" description="保留来源选择和捕获模式；不会保存样本或创建运行。仅适用于固定参考文件及完整的两页单组来源。" />
        <QueryFeedback query={query} />
        {reference && <>
          <Typography.Paragraph>{reference.description}</Typography.Paragraph>
          <Descriptions column={1} size="small" items={[
            { key: 'profile', label: '参考配置', children: `${reference.profileCode} · v${reference.profileVersionNo}` },
            { key: 'file', label: '参考文件', children: reference.sampleFilename },
            { key: 'hash', label: '文件摘要', children: <Typography.Text style={{ overflowWrap: 'anywhere' }}>{reference.sampleChecksumSha256}</Typography.Text> },
            { key: 'counts', label: '比较数量', children: `${reference.assertions.expectedPageCount} 页 · ${reference.assertions.expectedCandidateCount} 个候选` }
          ]} />
          <ol>{reference.instructions.map(text => <li key={text}>{text}</li>)}</ol>
          <Collapse items={[{ key: 'expected', label: '查看固定期望与断言', children: <pre style={{ whiteSpace: 'pre-wrap', overflowWrap: 'anywhere', margin: 0 }}>{reference.expected}{'\n'}{JSON.stringify(reference.assertions, null, 2)}</pre> }]} />
        </>}
      </Space>
    </Modal>
  </>;
}
