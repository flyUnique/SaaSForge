import { useContext, type ReactNode } from 'react';
import { ArrowDownOutlined, ArrowUpOutlined } from '@ant-design/icons';
import { FlowEditorDraftContext } from './fileParseFlowEditorDrafts';
import {
  Alert,
  Button,
  Input,
  InputNumber,
  Select,
  Space,
  Switch,
  Typography
} from 'antd';
import type {
  FileParseFlowNode,
  FileParseFlowBranch
} from '../../../entities/file-parsing/toolFlowTypes';
import type {
  FileParseExpressionProvider,
  FileParseToolOption
} from '../../../shared/api/fileParsingToolFlowApi';
import { JsonSchemaValueEditor } from '../../../shared/ui/JsonEditor/JsonSchemaValueEditor';
import type { JsonEntry } from '../../../shared/ui/JsonEditor/jsonObjectEditorModel';
import { parseJsonSource } from '../../../shared/utils/jsonSource';
import { FlowBindingSchemaContext } from './fileParseFlowSchemaContext';
import type { FlowBindingContext } from './fileParseFlowSchemas';
import {
  FileParseFlowBindingEditor,
  FileParseNamedBindings
} from './FileParseFlowBindingEditor';
import { FileParseEvalEditor } from './FileParseEvalEditor';
import { FileParseFlowAcceptanceEditor } from './FileParseFlowAcceptanceEditor';
import { createFlowNode, flowNodeTypes } from './fileParseToolFlowModel';
import { flowNodePresentation } from './fileParseFlowCanvasModel';
import { toolPresentation } from '../tool-catalog/fileParseToolCatalogModel';

type Props = {
  node: FileParseFlowNode;
  owner: string;
  disabled?: boolean;
  providers: FileParseExpressionProvider[];
  tools: FileParseToolOption[];
  schemaContext: FlowBindingContext;
  jsonDrafts: Record<string, JsonEntry | undefined>;
  onJsonDraft: (key: string, draft: JsonEntry | undefined) => void;
  validity: (key: string, valid: boolean) => void;
  getNodeKey: (node: FileParseFlowNode) => string;
  getBranchKey: (branch: FileParseFlowBranch) => string;
  update: (node: FileParseFlowNode) => void;
};
export function FileParseFlowNodeInspector({
  node,
  owner,
  disabled,
  providers,
  tools,
  schemaContext,
  jsonDrafts,
  onJsonDraft,
  validity,
  update,
  getNodeKey,
  getBranchKey
}: Props) {
  const draftStore = useContext(FlowEditorDraftContext);
  const branchBindingProps = (branch: FileParseFlowBranch, slot: string) => ({
    providers,
    disabled,
    onValidityChange: (valid: boolean) =>
      validity(`${getBranchKey(branch)}:${slot}`, valid)
  });
  const selectedTool =
    node.type === 'TOOL'
      ? tools.find(
          (tool) =>
            tool.descriptor.code === node.tool.code &&
            tool.descriptor.version === node.tool.version
        )
      : undefined;
  const common = { providers, disabled };
  const bindingProps = (slot: string) => ({
    ...common,
    onValidityChange: (valid: boolean) => validity(`${owner}:${slot}`, valid)
  });
  const branches =
    node.type === 'SWITCH'
      ? node.cases
      : node.type === 'PARALLEL'
        ? node.branches
        : node.type === 'FALLBACK'
          ? node.attempts
          : [];
  return (
    <div className="file-parse-flow-node-fields">
      <InspectorSection title="基本信息">
        <InspectorField label="节点标识">
          <Input
            aria-label="节点 ID"
            data-flow-field="id"
            value={node.id}
            disabled={disabled}
            onChange={(event) => update({ ...node, id: event.target.value })}
          />
        </InspectorField>
        <InspectorField label="节点类型">
          <Select
            aria-label="节点类型"
            value={node.type}
            disabled={disabled}
            options={flowNodeTypes.map((type) => ({
              value: type,
              label: flowNodePresentation[type].label
            }))}
            onChange={(type) => {
              update(createFlowNode(type, node.id));
            }}
          />
        </InspectorField>
      </InspectorSection>
      {node.type === 'TOOL' ? (
        <>
          <InspectorSection title="工具调用">
            <InspectorField label="工具版本">
              <Select
                aria-label="Tool 版本"
                showSearch
                optionFilterProp="label"
                value={`${node.tool.code}@${node.tool.version}`}
                disabled={disabled}
                style={{ width: '100%' }}
                options={tools.map((tool) => ({
                  value: `${tool.descriptor.code}@${tool.descriptor.version}`,
                  label: `${tool.descriptor.code}@${tool.descriptor.version}`
                }))}
                onChange={(key) => {
                  const tool = tools.find(
                    (item) =>
                      `${item.descriptor.code}@${item.descriptor.version}` ===
                      key
                  );
                  if (tool)
                    update({
                      ...node,
                      tool: {
                        code: tool.descriptor.code,
                        version: tool.descriptor.version
                      }
                    });
                }}
              />
            </InspectorField>
            {selectedTool ? (
              <Typography.Paragraph
                className="file-parse-flow-field__hint"
                type="secondary"
              >
                {toolPresentation(selectedTool).description}
              </Typography.Paragraph>
            ) : null}
            {!selectedTool ? (
              <Alert
                type="warning"
                message="所选 Tool 不在当前目录中，预览会校验实际可用性"
              />
            ) : null}
            {selectedTool ? (
              <details className="file-parse-flow-schema">
                <summary>查看输入、参数与输出 Schema</summary>
                <pre
                  style={{
                    whiteSpace: 'pre-wrap',
                    overflowWrap: 'anywhere'
                  }}
                >
                  {JSON.stringify(
                    {
                      input: selectedTool.descriptor.inputSchema,
                      parameters: selectedTool.descriptor.parameterSchema,
                      output: selectedTool.descriptor.outputSchema
                    },
                    null,
                    2
                  )}
                </pre>
              </details>
            ) : null}
          </InspectorSection>
          <InspectorSection title="输入数据">
            <FileParseNamedBindings
              label="Tool 输入"
              schema={selectedTool?.descriptor.inputSchema}
              value={node.inputs}
              {...bindingProps('inputs')}
              onChange={(inputs) => update({ ...node, inputs })}
            />
          </InspectorSection>
          <InspectorSection title="工具参数">
            <JsonSchemaValueEditor
              layout="stacked"
              schema={selectedTool?.descriptor.parameterSchema ?? {}}
              label="Tool 参数"
              draft={jsonDrafts[`${owner}:parameters`]}
              onDraftChange={(draft) => {
                onJsonDraft(`${owner}:parameters`, draft);
              }}
              value={node.parameters.literal}
              disabled={disabled}
              onValidityChange={(valid) =>
                validity(`${owner}:parameters`, valid)
              }
              onChange={(source) =>
                update({
                  ...node,
                  parameters: parseJsonSource(source)
                })
              }
            />
          </InspectorSection>
          <InspectorSection title="执行策略">
            <InspectorField label="最大尝试次数">
              <InputNumber
                aria-label="最大尝试次数"
                min={1}
                max={
                  selectedTool?.descriptor.retryContract.maximumAttempts ?? 3
                }
                value={node.retry.maxAttempts}
                disabled={disabled}
                onChange={(maxAttempts) =>
                  update({
                    ...node,
                    retry: { maxAttempts: maxAttempts ?? 1 }
                  })
                }
              />
            </InspectorField>
          </InspectorSection>
        </>
      ) : null}
      {node.type === 'SEQUENCE' ? (
        <>
          <InspectorSection title="输出设置">
            <FileParseFlowBindingEditor
              label="顺序输出 yield"
              title="输出来源"
              value={node.yield}
              {...bindingProps('yield')}
              onChange={(yieldValue) => update({ ...node, yield: yieldValue })}
            />
          </InspectorSection>
          {node.steps.length > 0 ? (
            <InspectorSection title="内部步骤">
              {node.steps.map((step, index) => (
                <div
                  className="file-parse-flow-step-order"
                  key={getNodeKey(step)}
                >
                  <Typography.Text ellipsis title={step.id}>
                    {step.id}
                  </Typography.Text>
                  <Space size={4}>
                    <Button
                      size="small"
                      type="text"
                      aria-label={`上移 ${step.id}`}
                      icon={<ArrowUpOutlined />}
                      disabled={disabled || index === 0}
                      onClick={() => {
                        const steps = [...node.steps];
                        [steps[index - 1], steps[index]] = [
                          steps[index],
                          steps[index - 1]
                        ];
                        update({ ...node, steps });
                      }}
                    />
                    <Button
                      size="small"
                      type="text"
                      aria-label={`下移 ${step.id}`}
                      icon={<ArrowDownOutlined />}
                      disabled={disabled || index === node.steps.length - 1}
                      onClick={() => {
                        const steps = [...node.steps];
                        [steps[index + 1], steps[index]] = [
                          steps[index],
                          steps[index + 1]
                        ];
                        update({ ...node, steps });
                      }}
                    />
                  </Space>
                </div>
              ))}
            </InspectorSection>
          ) : null}
        </>
      ) : null}
      {node.type === 'FOREACH' ? (
        <InspectorSection title="遍历设置">
          <FileParseFlowBindingEditor
            label="循环集合"
            value={node.items}
            {...bindingProps('items')}
            onChange={(items) => update({ ...node, items })}
          />
          <InspectorField label="页并发上限">
            <InputNumber
              aria-label="页并发上限"
              min={1}
              max={32}
              value={node.parallelism}
              disabled={disabled}
              onChange={(parallelism) =>
                update({ ...node, parallelism: parallelism ?? 1 })
              }
            />
          </InspectorField>
          <InspectorField label="集合项数上限">
            <InputNumber
              aria-label="集合项数上限"
              min={1}
              max={10000}
              precision={0}
              placeholder="使用来源上限"
              value={node.maximumItems}
              disabled={disabled}
              onChange={(maximumItems) => {
                if (maximumItems === null) {
                  const next = { ...node };
                  delete next.maximumItems;
                  update(next);
                } else update({ ...node, maximumItems });
              }}
            />
          </InspectorField>
          <InspectorField label="失败处理方式">
            <Select
              aria-label="循环失败策略"
              value={node.failurePolicy}
              disabled={disabled}
              options={[
                { value: 'REQUIRE_ALL', label: '全部成功后继续' },
                { value: 'COLLECT_OUTCOMES', label: '收集各项处理结果' }
              ]}
              onChange={(failurePolicy) => update({ ...node, failurePolicy })}
            />
          </InspectorField>
        </InspectorSection>
      ) : null}
      {node.type === 'PARALLEL' ? (
        <InspectorSection title="汇合策略">
          <Typography.Text type="secondary">
            等待所有分支完成（ALL）
          </Typography.Text>
        </InspectorSection>
      ) : null}
      {branches.map((branch, index) => (
        <FlowEditorDraftContext.Provider
          key={getBranchKey(branch)}
          value={
            draftStore
              ? { ...draftStore, owner: getBranchKey(branch) }
              : undefined
          }
        >
          <section
            aria-label={`分支 ${index + 1}`}
            className="file-parse-flow-inspector-section file-parse-flow-branch-fields"
          >
            <h4 className="file-parse-flow-inspector-section__title">
              {node.type === 'FALLBACK' ? '备用方案' : '分支'} {index + 1}
            </h4>
            <InspectorField label="分支代码">
              <Input
                aria-label={`分支 ${index + 1} 代码`}
                value={branch.code}
                disabled={disabled}
                onChange={(event) => {
                  if (node.type === 'SWITCH')
                    update({
                      ...node,
                      cases: node.cases.map((item, i) =>
                        i === index
                          ? { ...item, code: event.target.value }
                          : item
                      )
                    });
                  if (node.type === 'PARALLEL')
                    update({
                      ...node,
                      branches: node.branches.map((item, i) =>
                        i === index
                          ? { ...item, code: event.target.value }
                          : item
                      )
                    });
                  if (node.type === 'FALLBACK')
                    update({
                      ...node,
                      attempts: node.attempts.map((item, i) =>
                        i === index
                          ? { ...item, code: event.target.value }
                          : item
                      )
                    });
                }}
              />
            </InspectorField>
            <Typography.Text
              type="secondary"
              className="file-parse-flow-field__hint"
            >
              分支节点：{branch.body.id}
            </Typography.Text>
            {node.type === 'SWITCH' ? (
              <FileParseEvalEditor
                label="分支条件"
                value={node.cases[index].when}
                {...branchBindingProps(branch, 'condition')}
                onChange={(when) =>
                  update({
                    ...node,
                    cases: node.cases.map((item, i) =>
                      i === index ? { ...item, when } : item
                    )
                  })
                }
              />
            ) : null}
            {node.type === 'FALLBACK' ? (
              <>
                <Space wrap>
                  质量验收
                  <Switch
                    aria-label={`分支 ${index + 1} 质量验收`}
                    disabled={disabled}
                    checked={Boolean(node.attempts[index].acceptance)}
                    onChange={(checked) =>
                      update({
                        ...node,
                        attempts: node.attempts.map((item, i) =>
                          i === index
                            ? {
                                ...item,
                                acceptance: checked
                                  ? { requiredPaths: [] }
                                  : undefined
                              }
                            : item
                        )
                      })
                    }
                  />
                </Space>
                {node.attempts[index].acceptance ? (
                  <FlowBindingSchemaContext.Provider
                    value={{
                      ...schemaContext,
                      nodes: [
                        ...schemaContext.nodes,
                        {
                          id: branch.body.id,
                          schema: schemaContext.outputs[branch.body.id]
                        }
                      ]
                    }}
                  >
                    <FileParseFlowAcceptanceEditor
                      label="备用验收"
                      value={node.attempts[index].acceptance!}
                      {...branchBindingProps(branch, 'acceptance')}
                      onChange={(acceptance) =>
                        update({
                          ...node,
                          attempts: node.attempts.map((item, i) =>
                            i === index ? { ...item, acceptance } : item
                          )
                        })
                      }
                    />
                  </FlowBindingSchemaContext.Provider>
                ) : null}
              </>
            ) : null}
          </section>
        </FlowEditorDraftContext.Provider>
      ))}
      {node.type === 'SWITCH' ? (
        <InspectorSection title="默认分支">
          <InspectorField label="分支代码">
            <Input
              aria-label="默认分支代码"
              value={node.default.code}
              disabled={disabled}
              onChange={(event) =>
                update({
                  ...node,
                  default: {
                    ...node.default,
                    code: event.target.value
                  }
                })
              }
            />
          </InspectorField>
          <Typography.Text
            type="secondary"
            className="file-parse-flow-field__hint"
          >
            分支节点：{node.default.body.id}
          </Typography.Text>
        </InspectorSection>
      ) : null}
      {node.type === 'FALLBACK' ? (
        <InspectorSection title="备用策略">
          <Space wrap>
            质量拒绝后尝试备用
            <Switch
              aria-label="质量拒绝后尝试备用"
              checked={node.continueOn.qualityRejected}
              disabled={disabled}
              onChange={(qualityRejected) =>
                update({
                  ...node,
                  continueOn: {
                    ...node.continueOn,
                    qualityRejected
                  }
                })
              }
            />
          </Space>
          <InspectorField label="可触发备用的内容原因">
            <Select
              aria-label="可备用内容原因"
              mode="multiple"
              value={node.continueOn.contentReasons}
              disabled={disabled}
              options={['FIELD_MISSING', 'AMBIGUOUS_LAYOUT'].map((reason) => ({
                value: reason,
                label: reason
              }))}
              onChange={(contentReasons) =>
                update({
                  ...node,
                  continueOn: { ...node.continueOn, contentReasons }
                })
              }
            />
          </InspectorField>
          <Typography.Text type="secondary">
            UNKNOWN 和系统错误不会触发备用。
          </Typography.Text>
        </InspectorSection>
      ) : null}
    </div>
  );
}

function InspectorSection({
  title,
  children
}: {
  title: string;
  children: ReactNode;
}) {
  return (
    <section className="file-parse-flow-inspector-section">
      <h4 className="file-parse-flow-inspector-section__title">{title}</h4>
      {children}
    </section>
  );
}

function InspectorField({
  label,
  children
}: {
  label: string;
  children: ReactNode;
}) {
  return (
    <div className="file-parse-flow-field">
      <span className="file-parse-flow-field__label">{label}</span>
      {children}
    </div>
  );
}
