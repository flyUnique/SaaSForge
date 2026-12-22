import { Button, Form, Input, Select, Space, Typography } from 'antd';
import { useRef, useState } from 'react';
import type {
  FileParseDebugCase,
  FileParseDebugCaseInput
} from '../../../entities/file-parsing/debugTypes';
import {
  createFileParseDebugCase,
  updateFileParseDebugCase
} from '../../../shared/api/fileParsingApi';
import { GoldenFormModal } from './GoldenFormModal';
import type { GoldenFormState } from './GoldenManagementPresentation';
import { MutationFeedback } from './GoldenFeedback';
import { useGoldenMutation } from './useGoldenMutation';
export function GoldenCaseFormModal({
  item,
  readPending = false,
  onSaved,
  onReload,
  onClose,
  onForbidden,
  onFormStateChange
}: {
  item?: FileParseDebugCase;
  readPending?: boolean;
  onSaved: (item: FileParseDebugCase) => void;
  onReload?: () => void;
  onClose: () => void;
  onForbidden?: () => void;
  onFormStateChange?: (state: GoldenFormState) => void;
}) {
  const initial = useRef<FileParseDebugCaseInput>({
    code: item?.code ?? '',
    description: item?.description ?? '',
    tags: item?.tags ?? []
  });
  const [value, setValue] = useState(initial.current),
    mutation = useGoldenMutation(onForbidden);
  const dirty = JSON.stringify(value) !== JSON.stringify(initial.current);
  const enabled =
    Boolean(value.code.trim()) && dirty && !readPending && !item?.archived;
  const submit = () => {
    if (!enabled) return;
    void mutation.execute(
      (signal) =>
        item
          ? updateFileParseDebugCase(
              item.caseId,
              { ...value, expectedVersion: item.versionNo },
              signal
            )
          : createFileParseDebugCase(value, signal),
      onSaved
    );
  };
  return (
    <GoldenFormModal
      title={item ? '编辑样本' : '新建样本'}
      dirty={dirty}
      pending={mutation.pending}
      onClose={onClose}
      onFormStateChange={onFormStateChange}
      okText={item ? '保存样本' : '创建样本'}
      cancelText="取消"
      onOk={submit}
      okButtonProps={{ disabled: !enabled }}
    >
      <Form layout="vertical" onFinish={submit} disabled={mutation.pending}>
        <Form.Item label="样本编码" required>
          <Input
            autoFocus
            aria-label="样本编码"
            value={value.code}
            onChange={(e) => setValue({ ...value, code: e.target.value })}
          />
        </Form.Item>
        <Form.Item label="样本说明">
          <Input.TextArea
            aria-label="样本说明"
            autoSize={{ minRows: 3, maxRows: 8 }}
            value={value.description}
            onChange={(e) =>
              setValue({ ...value, description: e.target.value })
            }
          />
        </Form.Item>
        <Form.Item label="样本标签">
          <Select
            mode="tags"
            aria-label="样本标签"
            style={{ width: '100%' }}
            value={value.tags}
            tokenSeparators={[',', '，']}
            onChange={(tags) => setValue({ ...value, tags })}
          />
        </Form.Item>
      </Form>
      {item && (
        <Space wrap>
          <Typography.Text type="secondary">
            当前数据版本 {item.versionNo}
          </Typography.Text>
        </Space>
      )}
      {onReload && (
        <Space>
          <Button type="link" disabled={mutation.pending} onClick={onReload}>
            刷新样本版本
          </Button>
        </Space>
      )}
      <MutationFeedback mutation={mutation} />
    </GoldenFormModal>
  );
}
