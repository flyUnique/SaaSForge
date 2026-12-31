import { GoldenDemoReference } from './GoldenDemoReference';
import {
  Alert,
  Button,
  Collapse,
  Flex,
  Form,
  Input,
  Select,
  Space,
  Typography
} from 'antd';
import {
  forwardRef,
  useEffect,
  useImperativeHandle,
  useRef,
  useState
} from 'react';
import type {
  FileParseDebugCase,
  FileParseDebugMode,
  FileParseDebugRevision,
  FileParseDebugSourceSelection
} from '../../../entities/file-parsing/debugTypes';
import { appendFileParseDebugRevision } from '../../../shared/api/fileParsingApi';
import { JsonValueEditor } from '../../../shared/ui/JsonEditor/JsonValueEditor';
import type { JsonEntry } from '../../../shared/ui/JsonEditor/jsonObjectEditorModel';
import {
  GoldenAssertionsEditor,
  emptyGoldenAssertions
} from './GoldenAssertionsEditor';
import { GoldenSourcePicker } from './GoldenSourcePicker';
import { MutationFeedback } from './GoldenFeedback';
import { useGoldenMutation } from './useGoldenMutation';
import { GoldenProductionPicker } from './GoldenProductionPicker';

export type GoldenRevisionFormHandle = { submit: () => void };
export type GoldenRevisionFormState = {
  dirty: boolean;
  pending: boolean;
  canSubmit: boolean;
};
export const GoldenRevisionForm = forwardRef<
  GoldenRevisionFormHandle,
  {
    canBrowseProduction?: boolean;
    item: FileParseDebugCase;
    disabled?: boolean;
    onAppended: (revision: FileParseDebugRevision) => void;
    onReloadCase: () => void;
    onForbidden?: () => void;
    renderActions?: boolean;
    onStateChange?: (state: GoldenRevisionFormState) => void;
  }
>(function GoldenRevisionForm(
  {
    canBrowseProduction,
    item,
    disabled,
    onAppended,
    onReloadCase,
    onForbidden,
    renderActions = true,
    onStateChange
  },
  ref
) {
  const [mode, setMode] = useState<FileParseDebugMode>('RULE_REPLAY');
  const [requestInput, setRequestInput] = useState('');
  const [requestId, setRequestId] = useState<string>();
  const [catalogRevision, setCatalogRevision] = useState(0);
  const [browse, setBrowse] = useState(false);
  const [source, setSource] = useState<FileParseDebugSourceSelection | null>(
    null
  );
  const [expected, setExpected] = useState('null');
  const [draft, setDraft] = useState<JsonEntry>();
  const [validExpected, setValidExpected] = useState(true);
  const [assertions, setAssertions] = useState(emptyGoldenAssertions);
  const [validAssertions, setValidAssertions] = useState(true);
  const [assertionRevision, setAssertionRevision] = useState(0);
  const mutation = useGoldenMutation(onForbidden);
  const locked = disabled || mutation.pending || item.archived;
  const dirty =
    mode !== 'RULE_REPLAY' ||
    Boolean(requestInput || requestId || source || draft) ||
    expected !== 'null' ||
    JSON.stringify(assertions) !== JSON.stringify(emptyGoldenAssertions()) ||
    !validExpected ||
    !validAssertions;
  const canSubmit =
    !locked && Boolean(source) && validExpected && validAssertions;
  const notify = useRef(onStateChange);
  notify.current = onStateChange;
  useEffect(
    () => notify.current?.({ dirty, pending: mutation.pending, canSubmit }),
    [dirty, mutation.pending, canSubmit]
  );
  const submit = () => {
    if (source && canSubmit)
      void mutation.execute(
        (signal) =>
          appendFileParseDebugRevision(
            item.caseId,
            {
              expectedVersion: item.versionNo,
              source,
              captureMode: mode,
              expected,
              assertions
            },
            signal
          ),
        onAppended
      );
  };
  useImperativeHandle(ref, () => ({ submit }));

  return (
    <Space direction="vertical" style={{ width: '100%' }}>
      <Alert
        type="info"
        message="新版本保存人工指定的 Golden 和断言，不会从运行输出自动覆盖期望结果。"
      />
      {canBrowseProduction && (
        <Button disabled={locked} onClick={() => setBrowse((value) => !value)}>
          浏览生产 Profile 与请求
        </Button>
      )}
      {browse && canBrowseProduction && (
        <GoldenProductionPicker
          selectedRequestId={requestId}
          disabled={locked}
          onForbidden={onForbidden}
          onChange={(request) => {
            // Browsing another profile or page does not change the captured source.
            if (!request || request.requestId === requestId) return;
            setSource(null);
            setRequestId(request.requestId);
            setRequestInput(request.requestId);
          }}
        />
      )}
      <Form layout="vertical" component="div" disabled={locked}>
        <Form.Item label="来源捕获模式">
          <Select
            aria-label="来源捕获模式"
            value={mode}
            onChange={(value) => {
              setMode(value);
              setSource(null);
            }}
            options={[
              {
                value: 'RULE_REPLAY',
                label: '规则回放来源（需要真实回放覆盖）'
              },
              {
                value: 'PARSE_COMPARE',
                label: '解析对比来源（可仅选择原始页）'
              }
            ]}
          />
        </Form.Item>
        <Form.Item
          label="来源请求 ID"
          extra="填入已有生产请求 ID，然后从受保护目录选择真实 ROOT、分组和页。目录读取不会调用 OCR/AI。"
        >
          <Flex gap={8} wrap>
            <Input
              style={{ flex: '1 1 12em', minWidth: 0 }}
              aria-label="来源请求 ID"
              value={requestInput}
              onChange={(event) => {
                setRequestInput(event.target.value);
                setRequestId(undefined);
                setSource(null);
              }}
            />
            <Button
              disabled={!/^[1-9][0-9]{0,18}$/.test(requestInput)}
              onClick={() => {
                setSource(null);
                if (requestId) setCatalogRevision(value => value + 1);
                else setRequestId(requestInput);
              }}
            >
              {requestId ? '刷新来源目录并清空选择' : '读取来源目录'}
            </Button>
          </Flex>
        </Form.Item>
      </Form>
      {requestId && (
        <GoldenSourcePicker
          key={`${requestId}:${mode}:${catalogRevision}`}
          requestId={requestId}
          mode={mode}
          disabled={locked}
          onChange={setSource}
          onForbidden={onForbidden}
        />
      )}
      <GoldenDemoReference disabled={locked} onForbidden={onForbidden} onApply={reference => {
        setExpected(reference.expected); setDraft(undefined); setValidExpected(true);
        setAssertions(reference.assertions); setValidAssertions(true); setAssertionRevision(value => value + 1);
      }} />
      <JsonValueEditor
        mode="source"
        label="Golden"
        value={expected}
        onChange={setExpected}
        onValidityChange={setValidExpected}
        draft={draft}
        onDraftChange={setDraft}
        disabled={locked}
      />
      <Collapse
        defaultActiveKey={['assertions']}
        items={[
          {
            key: 'assertions',
            label: '明确比较断言',
            children: (
              <GoldenAssertionsEditor
                key={assertionRevision}
                initial={assertions}
                onChange={setAssertions}
                onValidityChange={setValidAssertions}
                disabled={locked}
              />
            )
          }
        ]}
      />
      <Typography.Text>
        保存使用当前 Case CAS {item.versionNo}。
        {source
          ? `已选择 ${source.roots.length} 个 ROOT。`
          : '尚无满足此模式的页与回放选择。'}
      </Typography.Text>
      <MutationFeedback mutation={mutation} focusOnError />
      {renderActions && (
        <Space wrap>
          <Button
            type="primary"
            loading={mutation.pending}
            disabled={!canSubmit}
            onClick={submit}
          >
            保存新 Golden 版本
          </Button>
          <Button disabled={mutation.pending} onClick={onReloadCase}>
            重新读取 CAS，保留 Golden 草稿
          </Button>
        </Space>
      )}
    </Space>
  );
});
