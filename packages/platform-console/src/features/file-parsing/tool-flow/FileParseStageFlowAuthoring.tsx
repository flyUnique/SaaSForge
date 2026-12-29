import {
  forwardRef,
  useCallback,
  useEffect,
  useImperativeHandle,
  useRef,
  useState,
  useSyncExternalStore
} from 'react';
import { Alert, Button, Space, Tooltip, Typography } from 'antd';
import { LeftOutlined, RightOutlined } from '@ant-design/icons';
import {
  getAuthSessionVersion,
  subscribeAuthSession
} from '../../../shared/api/authSessionStorage';
import type { FileParseToolOption } from '../../../shared/api/fileParsingToolFlowApi';
const subscribe = (notify: () => void) => subscribeAuthSession(() => notify());
import type { FileParseFlowDefinition } from '../../../entities/file-parsing/toolFlowTypes';
import {
  listFileParseExpressionProviders,
  listFileParseFlowStageSchemas,
  listFileParseTools,
  previewFileParseToolFlow
} from '../../../shared/api/fileParsingToolFlowApi';
import { useGoldenQuery } from '../golden/useGoldenQuery';
import {
  FileParseToolFlowEditor,
  type FileParseToolFlowEditorHandle
} from './FileParseToolFlowEditor';
import { useFileParseToolFlowAuthoring } from './useFileParseToolFlowAuthoring';
import { useFileParseFlowAuthoringResources } from './FileParseFlowAuthoringResources';
export type FileParseFlowAuthoringContext = {
  profileCode: string;
  rowVersionNo: string;
};
export const FileParseStageFlowAuthoring = forwardRef<
  FileParseToolFlowEditorHandle,
  {
    stageCode: string;
    value: FileParseFlowDefinition;
    onChange: (value: FileParseFlowDefinition) => void;
    onEdit?: () => void;
    disabled?: boolean;
    context?: FileParseFlowAuthoringContext;
  }
>(function FileParseStageFlowAuthoring(
  { stageCode, value, onChange, onEdit, disabled, context },
  ref
) {
  const session = useSyncExternalStore(
    subscribe,
    getAuthSessionVersion,
    getAuthSessionVersion
  );
  const identity = `${session}:${context?.profileCode ?? 'new'}:${stageCode}`;
  const [page, setPage] = useState(1);
  const tools = useGoldenQuery(
    `${identity}:${page}`,
    useCallback(
      (signal) => listFileParseTools(stageCode, page, signal),
      [stageCode, page]
    )
  );
  const catalog = useRef<{
    identity: string;
    pages: Map<number, FileParseToolOption[]>;
  }>({ identity, pages: new Map() });
  if (catalog.current.identity !== identity)
    catalog.current = { identity, pages: new Map() };
  if (tools.data) catalog.current.pages.set(page, tools.data.items);
  const knownTools = [
    ...new Map(
      [...catalog.current.pages.values()]
        .flat()
        .map((tool) => [
          `${tool.descriptor.code}@${tool.descriptor.version}`,
          tool
        ])
    ).values()
  ];
  const resources = useFileParseFlowAuthoringResources();
  const requestResources = resources?.request;
  useEffect(() => { requestResources?.(); }, [requestResources]);
  const localSchemas = useGoldenQuery(
    resources ? null : identity,
    useCallback((signal) => listFileParseFlowStageSchemas(signal), [])
  );
  const localProviders = useGoldenQuery(
    resources ? null : identity,
    useCallback((signal) => listFileParseExpressionProviders(signal), [])
  );
  const schemas = resources?.schemas ?? localSchemas;
  const providers = resources?.providers ?? localProviders;
  const authoring = useFileParseToolFlowAuthoring({
    identity,
    initialFlow: value,
    rowVersionNo: context?.rowVersionNo ?? '0',
    actions: {
      preview: async (flow, _row, signal) => {
        void _row;
        if (!context) throw new Error('请先保存 Profile 草稿');
        return previewFileParseToolFlow(
          context.profileCode,
          stageCode,
          flow,
          signal
        );
      }
    }
  });
  const editor = useRef<FileParseToolFlowEditorHandle>(null);
  useImperativeHandle(
    ref,
    () => ({
      validate: () => {
        if (!editor.current) throw new Error('Flow 编辑器尚未就绪');
        return editor.current.validate();
      },
      focusFirstProblem: () => editor.current?.focusFirstProblem?.()
    }),
    []
  );
  const [valid, setValid] = useState(true);
  return (
    <FileParseToolFlowEditor
      ref={editor}
      value={authoring.draft}
      onEdit={() => {
        // Incomplete inputs stay in the editor without emitting a valid graph.
        authoring.clearPreview();
        onEdit?.();
      }}
      onChange={(next) => {
        authoring.edit(next);
        onChange(next);
      }}
      onValidate={setValid}
      disabled={disabled || authoring.pending}
      tools={knownTools}
      stageInputSchema={
        schemas.data?.find((schema) => schema.stage === stageCode)?.input.schema
      }
      providers={providers.data ?? []}
      catalogControls={
        tools.error ||
        providers.error ||
        schemas.error ||
        page > 1 ||
        tools.data?.hasNext ? (
          <Space direction="vertical" size={8} style={{ width: '100%' }}>
            {tools.error || providers.error || schemas.error ? (
              <Alert
                type="error"
                message={tools.error ?? providers.error ?? schemas.error}
                action={
                  <Button
                    onClick={() => {
                      if (tools.error) tools.reload();
                      if (providers.error) providers.reload();
                      if (schemas.error) schemas.reload();
                    }}
                  >
                    重新加载能力目录
                  </Button>
                }
              />
            ) : null}
            {page > 1 || tools.data?.hasNext ? (
              <nav
                className="file-parse-flow-catalog-pager"
                aria-label="工具目录翻页"
              >
                <Typography.Text type="secondary">第 {page} 页</Typography.Text>
                <Space size={4}>
                  <Tooltip title="上一页工具">
                    <Button
                      size="small"
                      type="text"
                      aria-label="上一页工具"
                      icon={<LeftOutlined />}
                      disabled={page === 1 || tools.loading}
                      onClick={() => setPage(page - 1)}
                    />
                  </Tooltip>
                  <Tooltip title="下一页工具">
                    <Button
                      size="small"
                      type="text"
                      aria-label="下一页工具"
                      icon={<RightOutlined />}
                      disabled={!tools.data?.hasNext || tools.loading}
                      onClick={() => setPage(page + 1)}
                    />
                  </Tooltip>
                </Space>
              </nav>
            ) : null}
          </Space>
        ) : null
      }
      previewControls={
        <Button
          disabled={disabled || !context || !valid || authoring.pending}
          loading={authoring.pending}
          onClick={() => void authoring.preview()}
        >
          预览 Tool Flow
        </Button>
      }
      previewReady={Boolean(authoring.previewResult || authoring.error)}
      previewContent={
        <Space direction="vertical" size={8} style={{ width: '100%' }}>
          {!context ? (
            <Typography.Text type="secondary">
              保存 Profile 草稿后可进行服务端编译预览。
            </Typography.Text>
          ) : null}
          {authoring.error ? (
            <Alert
              type="error"
              message={authoring.error.message}
              description={
                <pre
                  style={{ whiteSpace: 'pre-wrap', overflowWrap: 'anywhere' }}
                >
                  {JSON.stringify(authoring.error.details, null, 2)}
                </pre>
              }
            />
          ) : null}
          {authoring.previewResult ? (
            <Alert
              type="success"
              message="编译预览通过"
              description={
                <>
                  <Typography.Text>
                    计划摘要 {authoring.previewResult.digest}
                  </Typography.Text>
                  <pre style={{ whiteSpace: 'pre-wrap' }}>
                    静态节点 {authoring.previewResult.cost.staticNodes} ·
                    动态节点 {authoring.previewResult.cost.dynamicNodes} · Tool
                    尝试 {authoring.previewResult.cost.toolAttempts} · EVAL{' '}
                    {authoring.previewResult.cost.expressionEvaluations}
                  </pre>
                </>
              }
            />
          ) : null}
        </Space>
      }
    />
  );
});
