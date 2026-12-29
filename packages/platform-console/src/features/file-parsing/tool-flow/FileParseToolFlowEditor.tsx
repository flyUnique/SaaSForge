import { useMediaQuery } from '../../../shared/hooks/useMediaQuery';
import { ActionPopconfirm } from '../../../shared/design/ActionPopconfirm';
import { ConsoleTabs } from '../../../shared/design/ConsoleTabs';
import {
  Alert,
  Badge,
  Button,
  Segmented,
  Tooltip,
  Typography
} from 'antd';
import {
  forwardRef,
  useEffect,
  useImperativeHandle,
  useLayoutEffect,
  useMemo,
  useRef,
  useState,
  type ReactNode
} from 'react';
import type {
  FileParseFlowDefinition,
  FileParseFlowNode,
  FileParseFlowNodeType
} from '../../../entities/file-parsing/toolFlowTypes';
import type {
  FileParseExpressionProvider,
  FileParseToolOption
} from '../../../shared/api/fileParsingToolFlowApi';
import type { JsonEntry } from '../../../shared/ui/JsonEditor/jsonObjectEditorModel';
import { FlowBindingSchemaContext } from './fileParseFlowSchemaContext';
import { flowBindingContext } from './fileParseFlowSchemas';
import { FlowEditorDraftContext } from './fileParseFlowEditorDrafts';
import {
  createFlowEditorKeys,
  editorFlowNodePosition,
  flowEditorRows,
  flowEditorBranchOwners,
  insertEditorFlowNode,
  removeEditorFlowNode,
  replaceEditorFlowNode,
  uniqueFlowNode,
  flattenFlowNodes,
  validateFlowModel
} from './fileParseToolFlowModel';
import {
  flowNodePresentation,
  projectFileParseFlow
} from './fileParseFlowCanvasModel';
import {
  FileParseFlowCanvas,
  type FileParseFlowCanvasHandle,
  type FlowAddAnchor
} from './FileParseFlowCanvas';
import { FileParseFlowNodePicker } from './FileParseFlowNodePicker';
import { FileParseFlowNodeLibrary } from './FileParseFlowNodeLibrary';
import { FileParseFlowNodeInspector } from './FileParseFlowNodeInspector';
import {
  fileParseFlowEditorProblems,
  nodeLimitProblems,
  type FlowEditorProblem
} from './fileParseFlowEditorDiagnostics';
import { toolPresentation } from '../tool-catalog/fileParseToolCatalogModel';
import './fileParseFlowDesigner.css';

export type FileParseToolFlowEditorHandle = {
  validate: () => FileParseFlowDefinition;
  focusFirstProblem?: () => void;
};
type Props = {
  value: FileParseFlowDefinition;
  onChange: (flow: FileParseFlowDefinition) => void;
  onEdit?: () => void;
  onValidate?: (valid: boolean, error?: string) => void;
  disabled?: boolean;
  providers?: FileParseExpressionProvider[];
  tools?: FileParseToolOption[];
  stageInputSchema?: Record<string, unknown>;
  catalogControls?: ReactNode;
  previewControls?: ReactNode;
  previewReady?: boolean;
  previewContent?: ReactNode;
};
type JsonDrafts = Record<string, JsonEntry | undefined>;
type NameDrafts = Record<string, string | undefined>;
type Snapshot = {
  draft: FileParseFlowDefinition;
  selected: string;
  json: JsonDrafts;
  names: NameDrafts;
  invalid: Record<string, boolean>;
};

const noTools: FileParseToolOption[] = [];

export const FileParseToolFlowEditor = forwardRef<
  FileParseToolFlowEditorHandle,
  Props
>(function FileParseToolFlowEditor(
  {
    value,
    onChange,
    onEdit,
    onValidate,
    disabled,
    providers = [],
    tools = noTools,
    stageInputSchema,
    catalogControls,
    previewControls,
    previewReady,
    previewContent
  },
  ref
) {
  const keys = useRef(createFlowEditorKeys());
  const workbench = useRef<HTMLElement>(null);
  const toolbar = useRef<HTMLDivElement>(null);
  const [picker, setPicker] = useState<{ anchor?: FlowAddAnchor }>();
  const [draft, setDraft] = useState(value),
    [selected, setSelected] = useState(() => keys.current.get(value.body));
  const [jsonDrafts, setJsonDrafts] = useState<JsonDrafts>({}),
    [nameDrafts, setNameDrafts] = useState<NameDrafts>({});
  const [invalid, setInvalid] = useState<Record<string, boolean>>({}),
    [error, setError] = useState<string>();
  const [formEpoch, setFormEpoch] = useState(0),
    [inspectorTab, setInspectorTab] = useState('properties');
  const [mobilePanel, setMobilePanel] = useState('canvas'),
    [libraryCollapsed, setLibraryCollapsed] = useState(false);
  const compact = useMediaQuery('(max-width: 900px)');
  const libraryVisible = compact ? mobilePanel === 'library' : !libraryCollapsed;
  const [insertion, setInsertion] = useState<{
    key: string;
    placement: 'inside' | 'before' | 'after';
  }>();
  const [, setHistoryEpoch] = useState(0);
  const undoStack = useRef<Snapshot[]>([]),
    redoStack = useRef<Snapshot[]>([]);
  const lastEmitted = useRef(value),
    canvas = useRef<FileParseFlowCanvasHandle>(null),
    inspector = useRef<HTMLDivElement>(null);
  const preview = useRef<HTMLDivElement>(null);
  useLayoutEffect(() => {
    if (!previewReady) return;
    // Make the compact inspector visible before measuring and focusing the result.
    setMobilePanel('properties');
    const frame = requestAnimationFrame(() => {
      const result = preview.current;
      if (!result?.getClientRects().length) return;
      result.focus({ preventScroll: true });
      result.scrollIntoView({ block: 'nearest' });
    });
    return () => cancelAnimationFrame(frame);
  }, [previewReady]);
  useEffect(() => {
    if (lastEmitted.current !== value) {
      keys.current = createFlowEditorKeys();
      setDraft(value);
      setSelected(keys.current.get(value.body));
      setFormEpoch((current) => current + 1);
      setInvalid({});
      setJsonDrafts({});
      setNameDrafts({});
      setError(undefined);
      undoStack.current = [];
      redoStack.current = [];
      setHistoryEpoch((current) => current + 1);
      setInsertion(undefined);
      setPicker(undefined);
    }
    lastEmitted.current = value;
  }, [value]);
  const rows = flowEditorRows(draft, keys.current),
    row = rows.find((item) => item.key === selected) ?? rows[0]!;
  const node = row.node,
    owner = row.key;
  const canRemove = !disabled && editorFlowNodePosition(draft, owner, keys.current).index >= 0;
  const projection = useMemo(
    () =>
      projectFileParseFlow(
        draft,
        keys.current,
        new Map(
          tools.map((tool) => [
            `${tool.descriptor.code}@${tool.descriptor.version}`,
            toolPresentation(tool).name
          ])
        )
      ),
    [draft, tools]
  );
  const selectedPresentation = projection.nodes.find(
    (item) => item.key === owner
  );
  const schemaContext = flowBindingContext(
    draft,
    node.id,
    tools,
    stageInputSchema
  );
  const snapshot = (): Snapshot => ({
    draft,
    selected: owner,
    json: jsonDrafts,
    names: nameDrafts,
    invalid
  });
  function checkpoint() {
    const next = snapshot(),
      previous = undoStack.current.at(-1);
    if (!previous || JSON.stringify(previous) !== JSON.stringify(next)) {
      undoStack.current.push(next);
      if (undoStack.current.length > 80) undoStack.current.shift();
    }
    redoStack.current = [];
    setHistoryEpoch((current) => current + 1);
  }
  function emit(next: FileParseFlowDefinition) {
    // A tool descriptor may impose a tighter retry limit than the wire format.
    if (flattenFlowNodes(next).some(({ node }) => nodeLimitProblems(node, tools).length)) return;
    try {
      const valid = validateFlowModel(next);
      lastEmitted.current = valid;
      onChange(valid);
    } catch {
      /* Incomplete logical input remains in the authoring state. */
    }
  }
  function apply(next: FileParseFlowDefinition, clearOwner?: string) {
    if (disabled) return;
    checkpoint();
    const owners = new Set([
      ...flowEditorRows(next, keys.current).map((item) => item.key),
      ...flowEditorBranchOwners(next, keys.current).keys()
    ]);
    const keep = <T,>(cache: Record<string, T>) =>
      Object.fromEntries(
        Object.entries(cache).filter(
          ([key]) =>
            owners.has(key.split(':')[0]!) && key.split(':')[0] !== clearOwner
        )
      );
    setInvalid(keep);
    setJsonDrafts(keep);
    setNameDrafts(keep);
    setDraft(next);
    setError(undefined);
    onEdit?.();
    emit(next);
  }
  function selectNode(key: string, focusCanvas = true, field?: FlowEditorProblem['field']) {
    setPicker(undefined);
    setSelected(key);
    if (key !== owner) setFormEpoch((current) => current + 1);
    setInspectorTab('properties');
    setMobilePanel('properties');
    setInsertion(undefined);
    if (focusCanvas) canvas.current?.focus(key);
    requestAnimationFrame(() => {
      const panel = inspector.current;
      panel?.scrollTo?.({ top: 0 });
      const target = field && panel?.querySelector<HTMLInputElement>(
        field === 'incomplete' ? 'input[aria-invalid="true"]' : '[data-flow-field="' + field + '"]'
      );
      (target || panel)?.focus();
    });
  }
  function update(next: FileParseFlowNode) {
    apply(
      replaceEditorFlowNode(draft, owner, next, keys.current),
      next.type !== node.type ? owner : undefined
    );
  }
  function editJson(key: string, next: JsonEntry | undefined) {
    if (disabled) return;
    checkpoint();
    setJsonDrafts((current) => ({ ...current, [key]: next }));
    onEdit?.();
  }
  function editName(key: string, next: string | undefined) {
    if (disabled) return;
    checkpoint();
    setNameDrafts((current) => ({ ...current, [key]: next }));
    onEdit?.();
  }
  function validity(key: string, valid: boolean) {
    setInvalid((current) =>
      current[key] === !valid ? current : { ...current, [key]: !valid }
    );
  }
  function beginAdd(
    key: string,
    placement: 'inside' | 'before' | 'after',
    anchor?: FlowAddAnchor
  ) {
    if (disabled) return;
    setInsertion({ key, placement });
    setPicker({ anchor });
  }
  function closePicker(restoreFocus = true) {
    const trigger = picker?.anchor?.trigger;
    setPicker(undefined);
    setInsertion(undefined);
    if (restoreFocus)
      requestAnimationFrame(() => {
        if (document.activeElement !== document.body) return;
        (trigger?.isConnected ? trigger : toolbar.current)?.focus({ preventScroll: true });
      });
  }
  function add(type: FileParseFlowNodeType, tool?: FileParseToolOption) {
    if (disabled) return;
    try {
      const next = uniqueFlowNode(draft, type);
      if (next.type === 'TOOL' && tool)
        next.tool = {
          code: tool.descriptor.code,
          version: tool.descriptor.version
        };
      const target = insertion ?? {
        key: owner,
        placement: node.type === 'TOOL' ? 'after' : 'inside'
      };
      apply(
        insertEditorFlowNode(
          draft,
          target.key,
          next,
          keys.current,
          target.placement
        )
      );
      selectNode(keys.current.get(next), false);
    } catch (failure) {
      setError(failure instanceof Error ? failure.message : '添加节点失败');
    }
  }
  function remove() {
    if (!canRemove) return;
    try {
      const next = removeEditorFlowNode(draft, owner, keys.current);
      apply(next);
      selectNode(row.parentKey ?? keys.current.get(next.body), false);
    } catch (failure) {
      setError(failure instanceof Error ? failure.message : '删除节点失败');
    }
  }
  function restore(next: Snapshot) {
    setPicker(undefined);
    setDraft(next.draft);
    setSelected(next.selected);
    setJsonDrafts(next.json);
    setNameDrafts(next.names);
    setInvalid(next.invalid);
    setFormEpoch((current) => current + 1);
    setInsertion(undefined);
    setError(undefined);
    setInspectorTab('properties');
    onEdit?.();
    emit(next.draft);
    setHistoryEpoch((current) => current + 1);
  }
  function undo() {
    if (!disabled) {
      const previous = undoStack.current.pop();
      if (previous) {
        redoStack.current.push(snapshot());
        restore(previous);
      }
    }
  }
  function redo() {
    if (!disabled) {
      const next = redoStack.current.pop();
      if (next) {
        undoStack.current.push(snapshot());
        restore(next);
      }
    }
  }
  const issues = useMemo(
    () =>
      fileParseFlowEditorProblems(
        draft,
        keys.current,
        invalid,
        jsonDrafts,
        nameDrafts,
        owner,
        tools
      ),
    [draft, invalid, jsonDrafts, nameDrafts, owner, tools]
  );
  function locate(problem: FlowEditorProblem) {
    selectNode(problem.key, true, problem.field);
  }
  function validate() {
    const found = issues;
    if (found.length) {
      locate(found[0]!);
      setError(found[0]!.message);
      throw new Error(found[0]!.message);
    }
    return validateFlowModel(draft);
  }
  useImperativeHandle(ref, () => ({
    validate,
    focusFirstProblem: () => {
      if (issues[0]) locate(issues[0]);
    }
  }));
  const validateCallback = useRef(onValidate);
  validateCallback.current = onValidate;
  useEffect(() => {
    const found = issues;
    validateCallback.current?.(!found.length, found[0]?.message);
  }, [issues]);
  const targetRow = rows.find((item) => item.key === insertion?.key) ?? row;
  const targetDescription = `${targetRow.node.id || '未填写 ID'} · ${insertion?.placement === 'before' ? '之前' : (insertion?.placement ?? (node.type === 'TOOL' ? 'after' : 'inside')) === 'inside' ? '内部' : '之后'}`;
  return (
    <FlowEditorDraftContext.Provider
      value={{
        owner,
        json: jsonDrafts,
        names: nameDrafts,
        setJson: editJson,
        setName: editName
      }}
    >
      <FlowBindingSchemaContext.Provider value={schemaContext}>
        <section
          ref={workbench}
          aria-label="Stage Tool Flow 编辑器"
          className={`file-parse-flow-designer${libraryCollapsed ? ' is-library-collapsed' : ''}`}
          data-mobile-panel={mobilePanel}
          onKeyDown={(event) => {
            if (picker) return;
            const target = event.target as HTMLElement;
            if (
              target.closest(
                'input,textarea,select,[contenteditable="true"],[role="combobox"]'
              )
            )
              return;
            if (
              (event.metaKey || event.ctrlKey) &&
              event.key.toLowerCase() === 'z'
            ) {
              event.preventDefault();
              if (event.shiftKey) redo();
              else undo();
            } else if (
              (event.metaKey || event.ctrlKey) &&
              event.key.toLowerCase() === 'y'
            ) {
              event.preventDefault();
              redo();
            } else if (
              event.key === 'Delete' &&
              target.matches('.file-parse-flow-canvas-shell')
            ) {
              event.preventDefault();
              remove();
            }
          }}
        >
          <div
            ref={toolbar}
            role="group"
            tabIndex={-1}
            className="file-parse-flow-designer__toolbar"
            aria-label="Flow 设计工具栏"
          >
            <Button
              aria-label={libraryVisible ? '收起节点库' : '展开节点库'}
              aria-expanded={libraryVisible}
              onClick={() => {
                if (compact) setMobilePanel(libraryVisible ? 'canvas' : 'library');
                else setLibraryCollapsed(!libraryCollapsed);
              }}
            >
              ☰
            </Button>
            <Button
              aria-label="添加节点"
              disabled={disabled}
              onClick={(event) => {
                const bounds = event.currentTarget.getBoundingClientRect();
                beginAdd(owner, node.type === 'TOOL' ? 'after' : 'inside', {
                  x: bounds.left,
                  y: bounds.bottom + 8,
                  trigger: event.currentTarget
                });
              }}
            >
              ＋ 添加
            </Button>
            <Tooltip title="撤销 Ctrl/⌘+Z">
              <Button
                aria-label="撤销"
                disabled={disabled || !undoStack.current.length}
                onClick={() => {
                  if (undoStack.current.length === 1) toolbar.current?.focus({ preventScroll: true });
                  undo();
                }}
              >
                ↶
              </Button>
            </Tooltip>
            <Tooltip title="重做 Ctrl/⌘+Shift+Z">
              <Button
                aria-label="重做"
                disabled={disabled || !redoStack.current.length}
                onClick={() => {
                  if (redoStack.current.length === 1) toolbar.current?.focus({ preventScroll: true });
                  redo();
                }}
              >
                ↷
              </Button>
            </Tooltip>
            <Badge count={issues.length} size="small">
              <Button
                aria-label="检查问题"
                disabled={false}
                onClick={() => {
                  setInspectorTab('problems');
                  setMobilePanel('properties');
                }}
              >
                检查问题
              </Button>
            </Badge>
            {previewControls}
          </div>
          {error && (
            <Alert
              type="error"
              showIcon
              message={error}
              closable
              onClose={() => setError(undefined)}
            />
          )}
          <div className="file-parse-flow-designer__mobile-nav">
            <Segmented
              block
              aria-label="Flow 工作区"
              value={mobilePanel}
              disabled={false}
              onChange={(next) => setMobilePanel(String(next))}
              options={[
                { label: '节点库', value: 'library' },
                { label: '画布', value: 'canvas' },
                { label: '属性', value: 'properties' }
              ]}
            />
          </div>
          <div className="file-parse-flow-designer__workspace">
            <FileParseFlowNodeLibrary
              rows={rows}
              selected={owner}
              disabled={disabled}
              tools={tools}
              controls={catalogControls}
              target={targetDescription}
              onAdd={add}
              onSelect={(key) => selectNode(key)}
            />
            <FileParseFlowCanvas
              ref={canvas}
              projection={projection}
              selected={owner}
              disabled={disabled}
              onSelect={(key) => selectNode(key, false)}
              onAdd={beginAdd}
            />
            <aside
              className="file-parse-flow-inspector"
              role="region"
              aria-label="Flow 属性"
              tabIndex={-1}
              ref={inspector}
            >
              <div className="file-parse-flow-inspector__heading">
                <span
                  className="file-parse-flow-inspector__icon"
                  style={{ color: flowNodePresentation[node.type].color }}
                >
                  {flowNodePresentation[node.type].icon}
                </span>
                <div className="file-parse-flow-inspector__identity">
                  <Typography.Text strong>
                    {selectedPresentation?.label ??
                      flowNodePresentation[node.type].label}
                  </Typography.Text>
                  <Typography.Text type="secondary">
                    {node.id || '未填写 ID'}
                  </Typography.Text>
                </div>
                {canRemove && (
                  <ActionPopconfirm
                    key={owner}
                    title={`删除节点“${node.id || '未填写 ID'}”？`}
                    description="该节点及其内部步骤将从当前编排移除，可在本次编辑中撤销。"
                    okText="删除"
                    cancelText="取消"
                    okButtonProps={{ danger: true }}
                    returnFocusTo={() => inspector.current}
                    onConfirm={remove}
                  >
                    <Button
                      danger
                      type="text"
                      aria-label={`删除节点 ${node.id || '未填写 ID'}`}
                    >
                      删除节点
                    </Button>
                  </ActionPopconfirm>
                )}
              </div>
              <ConsoleTabs tabListLabel="流程节点配置"
                activeKey={inspectorTab}
                onChange={setInspectorTab}
                items={[
                  {
                    key: 'properties',
                    label: disabled ? '详情' : '属性',
                    forceRender: true,
                    children: (
                      <FileParseFlowNodeInspector
                        key={formEpoch}
                        node={node}
                        owner={owner}
                        disabled={disabled}
                        providers={providers}
                        tools={tools}
                        schemaContext={schemaContext}
                        jsonDrafts={jsonDrafts}
                        getNodeKey={keys.current.get}
                        getBranchKey={keys.current.get}
                        onJsonDraft={editJson}
                        validity={validity}
                        update={update}
                      />
                    )
                  },
                  {
                    key: 'problems',
                    label: `问题 ${issues.length}`,
                    children: (
                      <div className="file-parse-flow-problems">
                        {issues.length ? (
                          issues.map((problem, index) => (
                            <Button
                              key={`${problem.key}:${index}`}
                              disabled={false}
                              aria-label={`定位问题 ${problem.message}`}
                              onClick={() => locate(problem)}
                            >
                              <strong>
                                {rows.find((item) => item.key === problem.key)
                                  ?.node.id || '未填写 ID'}
                              </strong>
                              <span>{problem.message}</span>
                            </Button>
                          ))
                        ) : (
                          <Alert
                            type="success"
                            showIcon
                            message="前端结构与输入检查通过"
                            description="完整类型、依赖与发布资格仍以服务端编译为准。"
                          />
                        )}
                      </div>
                    )
                  }
                ]}
              />
              {previewContent && (
                <div
                  ref={preview}
                  className="file-parse-flow-preview"
                  role={previewReady ? 'region' : undefined}
                  aria-label={previewReady ? 'Flow 预览结果' : undefined}
                  tabIndex={previewReady ? -1 : undefined}
                >
                  {previewContent}
                </div>
              )}
            </aside>
          </div>
          {picker && (
            <FileParseFlowNodePicker
              anchor={picker.anchor}
              container={workbench.current}
              target={targetDescription}
              tools={tools}
              disabled={disabled}
              onSelect={add}
              onClose={closePicker}
            />
          )}
        </section>
      </FlowBindingSchemaContext.Provider>
    </FlowEditorDraftContext.Provider>
  );
});
