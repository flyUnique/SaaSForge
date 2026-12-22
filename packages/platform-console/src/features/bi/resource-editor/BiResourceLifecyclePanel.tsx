import { Alert, Button, Card, Form, Input, Space, Typography } from 'antd';
import { useState } from 'react';

import type { BiValidationResult, BiVersionNo, BiVersionStatus } from '../../../entities/bi/commonTypes';
import {
  type BiLifecycleActions,
  type BiLifecyclePermissions,
  lifecycleButtonStates,
  normalizeBiLifecycleError,
  versionStatusLabel
} from './biLifecycleModel';
import { BiValidationSummary } from './BiValidationSummary';

type BiResourceLifecyclePanelProps = {
  title: string;
  name: string;
  status: BiVersionStatus;
  versionNo: BiVersionNo;
  validation?: BiValidationResult;
  permissions: BiLifecyclePermissions;
  actions: BiLifecycleActions;
};

export function BiResourceLifecyclePanel({
  title,
  name,
  status,
  versionNo,
  validation,
  permissions,
  actions
}: BiResourceLifecyclePanelProps) {
  const state = lifecycleButtonStates({ status, permissions, validation });
  const [error, setError] = useState<string>();
  const [running, setRunning] = useState<string>();

  async function run(label: string, action: () => Promise<void>) {
    setError(undefined);
    setRunning(label);
    try {
      await action();
    } catch (caught) {
      setError(normalizeBiLifecycleError(caught));
    } finally {
      setRunning(undefined);
    }
  }

  return (
    <Card title={title}>
      <Space direction="vertical" size={16} style={{ width: '100%' }}>
        <Space wrap>
          <Typography.Text strong>{versionStatusLabel(status)}</Typography.Text>
          <Typography.Text type="secondary">Version {versionNo}</Typography.Text>
        </Space>
        <Form scrollToFirstError={{ focus: true }} layout="vertical">
          <Form.Item label="名称">
            <Input aria-label="名称" value={name} disabled={state.fieldsReadonly} readOnly />
          </Form.Item>
        </Form>
        <BiValidationSummary validation={validation} />
        {error && <Alert type="error" showIcon message={error} />}
        <Space wrap>
          <Button
            aria-label="创建草稿"
            disabled={state.createDraftDisabled}
            loading={running === '创建草稿'}
            onClick={() => run('创建草稿', actions.onCreateDraft)}
          >
            创建草稿
          </Button>
          <Button
            aria-label="保存草稿"
            disabled={state.saveDraftDisabled}
            loading={running === '保存草稿'}
            onClick={() => run('保存草稿', actions.onSaveDraft)}
          >
            保存草稿
          </Button>
          <Button
            aria-label="校验"
            disabled={state.validateDisabled}
            loading={running === '校验'}
            onClick={() => run('校验', actions.onValidate)}
          >
            校验
          </Button>
          <Button
            aria-label="预览"
            disabled={state.previewDisabled}
            loading={running === '预览'}
            onClick={() => run('预览', actions.onPreview)}
          >
            预览
          </Button>
          <Button
            aria-label="发布"
            type="primary"
            disabled={state.publishDisabled}
            loading={running === '发布'}
            onClick={() => run('发布', actions.onPublish)}
          >
            发布
          </Button>
          <Button
            aria-label="启用"
            disabled={state.enableDisabled}
            loading={running === '启用'}
            onClick={() => run('启用', actions.onEnable)}
          >
            启用
          </Button>
          <Button
            aria-label="停用"
            danger
            disabled={state.disableDisabled}
            loading={running === '停用'}
            onClick={() => run('停用', actions.onDisable)}
          >
            停用
          </Button>
          <Button
            aria-label="放弃草稿"
            danger
            disabled={state.discardDraftDisabled}
            loading={running === '放弃草稿'}
            onClick={() => run('放弃草稿', actions.onDiscardDraft)}
          >
            放弃草稿
          </Button>
        </Space>
      </Space>
    </Card>
  );
}
