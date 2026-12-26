import { Alert, Form, Modal, Select } from 'antd';
import { useState } from 'react';

import { useOverlayFocusRestore } from '../../shared/hooks/useOverlayFocusRestore';
import { useSubmissionLock } from '../../shared/hooks/useSubmissionLock';
import { primaryInputPort, type WorkflowConnectionCandidate } from './workflowConnectionPolicy';
import type { WorkflowDesignerDocument, WorkflowDesignerNode } from './workflowDesignerModel';

type ConnectionFields = Omit<WorkflowConnectionCandidate, 'targetPort'>;

type WorkflowConnectionDialogProps = {
  document: WorkflowDesignerDocument;
  onConnect: (connection: WorkflowConnectionCandidate) => Promise<boolean>;
  onClose: () => void;
};

export function WorkflowConnectionDialog({ document, onConnect, onClose }: WorkflowConnectionDialogProps) {
  useOverlayFocusRestore();
  const [form] = Form.useForm<ConnectionFields>();
  const [error, setError] = useState<string>();
  const submission = useSubmissionLock();
  const sourceKey = Form.useWatch('sourceNodeKey', form);
  const source = document.nodes.find(node => node.nodeKey === sourceKey);
  const sourceNodes = document.nodes.filter(node => node.ports.some(port => port.direction === 'output'));
  const targets = document.nodes.filter(node => node.nodeKey !== sourceKey && primaryInputPort(node));

  function nodeOption(node: WorkflowDesignerNode) {
    const duplicate = document.nodes.some(other => other.nodeKey !== node.nodeKey && other.nodeName === node.nodeName);
    return { value: node.nodeKey, label: duplicate ? `${node.nodeName}（${node.nodeKey}）` : node.nodeName };
  }

  function submit(values: ConnectionFields) {
    return submission.run(async () => {
      setError(undefined);
      const target = targets.find(node => node.nodeKey === values.targetNodeKey);
      const targetPort = target && primaryInputPort(target);
      if (!targetPort) {
        setError('目标节点已变化，请重新选择。');
        return;
      }
      try {
        if (await onConnect({ ...values, targetPort })) onClose();
      } catch (failure) {
        setError(failure instanceof Error ? failure.message : '添加连线失败，请重试。');
      }
    });
  }

  return <Modal
    open
    title="添加连线"
    okText="添加连线"
    cancelText="取消"
    maskClosable={false}
    keyboard={!submission.pending}
    closable={!submission.pending}
    cancelButtonProps={{ disabled: submission.pending }}
    confirmLoading={submission.pending}
    onCancel={() => { if (!submission.isLocked()) onClose(); }}
    onOk={() => form.submit()}
  >
    {error && <Alert type="error" showIcon message={error} />}
    <Form<ConnectionFields> name="workflow-connection" form={form} layout="vertical" disabled={submission.pending}
      scrollToFirstError={{ focus: true }}
      onValuesChange={(changed: Partial<ConnectionFields>) => {
        setError(undefined);
        if ('sourceNodeKey' in changed) {
          form.setFieldValue('sourcePort', undefined);
          if (form.getFieldValue('targetNodeKey') === changed.sourceNodeKey) form.setFieldValue('targetNodeKey', undefined);
        }
      }}
      onFinish={submit}
    >
      <Form.Item name="sourceNodeKey" label="来源节点" rules={[{ required: true, message: '请选择来源节点' }]}>
        <Select aria-label="来源节点" showSearch optionFilterProp="label" options={sourceNodes.map(nodeOption)} />
      </Form.Item>
      <Form.Item name="sourcePort" label="输出端口" rules={[{ required: true, message: '请选择输出端口' }]}>
        <Select aria-label="输出端口" disabled={!source || submission.pending} options={source?.ports.filter(port => port.direction === 'output')
          .map(port => ({ value: port.portKey, label: port.label || port.portKey }))} />
      </Form.Item>
      <Form.Item name="targetNodeKey" label="目标节点" rules={[{ required: true, message: '请选择目标节点' }]}>
        <Select aria-label="目标节点" showSearch optionFilterProp="label" options={targets.map(nodeOption)} />
      </Form.Item>
    </Form>
  </Modal>;
}
