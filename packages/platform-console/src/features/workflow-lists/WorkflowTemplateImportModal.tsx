import { UploadOutlined } from '@ant-design/icons';
import { Button, Form, Input, Modal, Space, Upload, type UploadFile, type UploadProps } from 'antd';
import { useEffect, useRef, useState, type ComponentRef } from 'react';
import type { WorkflowTemplateDetail } from '../../entities/workflow/types';
import { createWorkflowTemplateDraft } from '../../shared/api/workflowTemplateApi';
import { useOverlayFocusRestore } from '../../shared/hooks/useOverlayFocusRestore';
import { useRequestEpoch } from '../../shared/hooks/useRequestEpoch';
import { useSubmissionLock } from '../../shared/hooks/useSubmissionLock';
import { jsonSubmissionError } from '../../shared/utils/jsonSource';
import {
  parseWorkflowTemplateImportPayload,
  WORKFLOW_TEMPLATE_EXPORT_FORMAT
} from '../workflow-designer/workflowTemplateImportExport';

type Props = {
  onClose: () => void;
  onImported: (draft: WorkflowTemplateDetail) => void;
};

export function WorkflowTemplateImportModal({ onClose, onImported }: Props) {
  useOverlayFocusRestore();
  const epoch = useRequestEpoch();
  const submission = useSubmissionLock();
  const field = useRef<ComponentRef<typeof Input.TextArea>>(null);
  const [text, setText] = useState('');
  const [file, setFile] = useState<UploadFile>();
  const [reading, setReading] = useState(false);
  const [error, setError] = useState<string>();

  useEffect(() => {
    if (error && !submission.pending) field.current?.focus();
  }, [error, submission.pending]);

  function edit(next: string) {
    epoch.invalidate('file');
    setText(next);
    setFile(undefined);
    setError(undefined);
    setReading(false);
  }

  const read: UploadProps['beforeUpload'] = (selected) => {
    const current = epoch.begin('file');
    if (file && !reading) setText('');
    setFile(selected);
    setReading(true);
    setError(undefined);
    void selected.text().then(value => {
      if (!current()) return;
      setText(value);
      setReading(false);
    }).catch(() => {
      if (!current()) return;
      setReading(false);
      setFile(undefined);
      setError('模板文件读取失败');
    });
    return false;
  };

  function submit() {
    if (reading || submission.isLocked()) return;
    let parsed: ReturnType<typeof parseWorkflowTemplateImportPayload>;
    try {
      parsed = parseWorkflowTemplateImportPayload(text);
    } catch (failure) {
      setError(jsonSubmissionError(failure, '模板 JSON 无效'));
      field.current?.focus();
      return;
    }
    const current = epoch.begin('import');
    setError(undefined);
    void submission.run(async () => {
      try {
        const draft = await createWorkflowTemplateDraft(parsed.flowCode, parsed.template);
        if (current()) onImported(draft);
      } catch {
        if (current()) setError('工作流模板导入失败');
      }
    });
  }

  return <Modal
    open
    title="导入工作流模板"
    okText="导入为草稿"
    cancelText="取消"
    confirmLoading={submission.pending}
    okButtonProps={{ disabled: reading }}
    cancelButtonProps={{ disabled: submission.pending }}
    keyboard={!submission.pending}
    closable={!submission.pending}
    maskClosable={false}
    onOk={submit}
    onCancel={() => { if (!submission.isLocked()) onClose(); }}
  >
    <Space direction="vertical" size={12} style={{ width: '100%' }}>
      <Upload
        accept=".json,application/json"
        disabled={submission.pending}
        fileList={file ? [file] : []}
        maxCount={1}
        beforeUpload={read}
        onRemove={() => {
          edit(reading ? text : '');
          field.current?.focus();
        }}
      >
        <Button disabled={submission.pending} icon={<UploadOutlined aria-hidden />}>选择 JSON 文件</Button>
      </Upload>
      {reading && <span role="status">正在读取模板文件</span>}
      <Form layout="vertical">
        <Form.Item label="模板 JSON" required validateStatus={error ? 'error' : undefined}
          help={error && <span id="workflow-import-error" role="alert">{error}</span>}>
          <Input.TextArea
            ref={field}
            aria-label="模板 JSON"
            aria-invalid={Boolean(error)}
            aria-describedby={error ? 'workflow-import-error' : undefined}
            disabled={submission.pending}
            value={text}
            onChange={event => edit(event.target.value)}
            rows={12}
            placeholder={`粘贴 ${WORKFLOW_TEMPLATE_EXPORT_FORMAT} 导出 JSON`}
          />
        </Form.Item>
      </Form>
    </Space>
  </Modal>;
}
