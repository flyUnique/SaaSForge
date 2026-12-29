import { Button, Form, Input, Select, Space, Typography } from 'antd';
import { useId, useRef, useState } from 'react';
import { goldenCaseInputErrors } from '../../../shared/api/fileParsingDebugContract';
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
  const [tagInput, setTagInput] = useState('');
  // Include the tag still being typed when the next action is Save or Cancel.
  const tag = tagInput.trim();
  const draft =
    tag && !value.tags.includes(tag)
      ? { ...value, tags: [...value.tags, tag] }
      : value;
  const dirty = JSON.stringify(draft) !== JSON.stringify(initial.current);
  const id = useId();
  const errors = goldenCaseInputErrors(draft);
  const enabled =
    dirty &&
    !Object.values(errors).some(Boolean) &&
    !readPending &&
    !item?.archived;
  function field(name: keyof FileParseDebugCaseInput) {
    const controlId = id + '-' + name;
    const error = dirty && errors[name];
    return {
      item: {
        htmlFor: controlId,
        validateStatus: error ? ('error' as const) : undefined,
        help: error ? <span id={controlId + '-error'}>{error}</span> : undefined
      },
      input: {
        id: controlId,
        'aria-invalid': Boolean(error),
        'aria-describedby': error ? controlId + '-error' : undefined
      }
    };
  }
  const code = field('code'),
    description = field('description'),
    tags = field('tags');
  // Select commits pending text on blur. That can wrap the last tag and
  // move the footer between pointer down and click. The draft already includes it.
  const keepTagInput = (event: React.MouseEvent<HTMLElement>) => {
    if (tagInput && event.button === 0) event.preventDefault();
  };
  const submit = () => {
    if (!enabled) return;
    void mutation.execute(
      (signal) =>
        item
          ? updateFileParseDebugCase(
              item.caseId,
              { ...draft, expectedVersion: item.versionNo },
              signal
            )
          : createFileParseDebugCase(draft, signal),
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
      okButtonProps={{ disabled: !enabled, onMouseDown: keepTagInput }}
      cancelButtonProps={{ onMouseDown: keepTagInput }}
    >
      <Form layout="vertical" onFinish={submit} disabled={mutation.pending}>
        <Form.Item {...code.item} label="样本编码" required>
          <Input
            autoFocus
            {...code.input}
            aria-label="样本编码"
            value={value.code}
            onChange={(e) => setValue({ ...value, code: e.target.value })}
          />
        </Form.Item>
        <Form.Item {...description.item} label="样本说明">
          <Input.TextArea
            {...description.input}
            aria-label="样本说明"
            autoSize={{ minRows: 3, maxRows: 8 }}
            value={value.description}
            onChange={(e) =>
              setValue({ ...value, description: e.target.value })
            }
          />
        </Form.Item>
        <Form.Item {...tags.item} label="样本标签">
          <Select
            mode="tags"
            open={false}
            suffixIcon={null}
            placeholder="回车或逗号添加，最多 20 个"
            {...tags.input}
            aria-label="样本标签"
            style={{ width: '100%' }}
            value={value.tags}
            searchValue={tagInput}
            onSearch={setTagInput}
            onSelect={() => setTagInput('')}
            onBlur={() => setTagInput('')}
            tokenSeparators={[',', '，']}
            onChange={(next) =>
              setValue((current) => ({ ...current, tags: next }))
            }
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
          <Button
            type="link"
            disabled={mutation.pending}
            onMouseDown={keepTagInput}
            onClick={onReload}
          >
            刷新样本版本
          </Button>
        </Space>
      )}
      <MutationFeedback mutation={mutation} />
    </GoldenFormModal>
  );
}
