import { useId } from 'react';
import { parseJsonNumberInput } from '../../../shared/utils/jsonNumber';
import { restoreOverlayFocus } from '../../../shared/utils/overlayFocus';
import { useFormListFocus } from '../../../shared/hooks/useFormListFocus';
import { useReorderButtons } from '../../../shared/hooks/useReorderButtons';

import { Button, Card, Checkbox, Input, InputNumber, Select, Space, Tag, Typography } from 'antd';

import type {
  ContractSignFieldDefinition,
  ContractSignerDefinition,
  JsonObject
} from '../../../entities/contract/types';
import {
  buildVariableSchema,
  compatibleSignAction,
  normalizeSignerOrder,
  readVariableDefinitions,
  sampleDataIssues,
  synchronizeSignFieldActions,
  synchronizeSignFieldForSigner,
  synchronizeSignFieldPosition
} from './contractTemplateEditorModel';

const variableTypes = [
  { value: 'string', label: '文本' },
  { value: 'number', label: '数字' },
  { value: 'integer', label: '整数' },
  { value: 'boolean', label: '是/否' },
  { value: 'object', label: '对象' },
  { value: 'array', label: '数组' }
];

const signerTypeOptions = [
  { value: 'PERSON', label: '个人' },
  { value: 'ORGANIZATION', label: '机构' },
  { value: 'LEGAL_REPRESENTATIVE', label: '法定代表人' }
];

type ValueProps<T> = { value: T; onChange: (value: T) => void; disabled?: boolean };

type KeyEdits = {
  conflicts: Record<string, string>;
  setConflict: (id: string, text?: string) => void;
};

// Keep a duplicate prefix editable (e.g. customerName → customerNameExtra) without merging two definitions.
function IdentifierInput({ kind, index, keys, disabled, onChange, edits }: {
  edits: KeyEdits;
  kind: '变量' | '角色'; index: number; keys: string[]; disabled?: boolean; onChange: (key: string) => void;
}) {
  const id = kind + keys[index];
  const conflict = edits.conflicts[id];
  const errorId = useId();
  return (
    <label>
      <Typography.Text>{kind}标识</Typography.Text>
      <Input aria-label={`${kind} ${index + 1} 标识`} disabled={disabled} style={{ width: 160, maxWidth: '100%' }}
        aria-invalid={conflict !== undefined} aria-describedby={conflict !== undefined ? errorId : undefined}
        status={conflict !== undefined ? 'error' : undefined} value={conflict ?? keys[index]}
        data-contract-key={id}
        onChange={event => {
          const text = event.target.value;
          if (keys.some((key, row) => row !== index && key === text.trim())) {
            edits.setConflict(id, text);
          } else {
            if (conflict !== undefined) edits.setConflict(id);
            onChange(text);
          }
        }} />
      {conflict !== undefined && <Typography.Text id={errorId} type="danger" role="alert">
        {kind}标识 {conflict.trim()} 已存在，请继续输入或改用其他标识
      </Typography.Text>}
    </label>
  );
}

export function ContractVariableSchemaEditor({ value, onChange, disabled, edits }: ValueProps<JsonObject> & { edits: KeyEdits }) {
  const definitions = readVariableDefinitions(value);
  const keys = definitions.map(item => item.key);
  const focus = useFormListFocus();

  function update(index: number, patch: Partial<(typeof definitions)[number]>) {
    const next = definitions.map((definition, current) => current === index ? { ...definition, ...patch } : definition);
    onChange(buildVariableSchema(next, value));
  }

  function trimLabel(index: number, field: 'title' | 'description', text: string) {
    if (text.trim() !== text) update(index, { [field]: text.trim() });
  }

  function add() {
    focus.adding(definitions.length);
    const existing = new Set(definitions.map((item) => item.key));
    let sequence = definitions.length + 1;
    while (existing.has(`variable${sequence}`)) sequence += 1;
    onChange(buildVariableSchema([...definitions, {
      key: `variable${sequence}`,
      type: 'string',
      title: `变量 ${sequence}`,
      description: undefined,
      required: false,
      propertyExtensions: {}
    }], value));
  }

  return (
    <Card
      size="small"
      title="业务变量"
      extra={<Button ref={focus.bind('add')} disabled={disabled} onClick={add}>新增变量</Button>}
    >
      <Typography.Paragraph type="secondary">
        变量用于 Document 字段映射和运行时业务数据校验；字段名应与业务发起参数保持一致。
      </Typography.Paragraph>
      {definitions.length === 0 ? <Typography.Text type="secondary">尚未配置变量</Typography.Text> : null}
      <Space direction="vertical" style={{ width: '100%' }}>
        {definitions.map((definition, index) => (
          <Card key={index} size="small">
            <Space ref={focus.bind(index)} wrap align="start">
              <IdentifierInput kind="变量" index={index} keys={keys} disabled={disabled} edits={edits}
                onChange={key => update(index, { key })} />
              <label>
                <Typography.Text>显示名称</Typography.Text>
                <Input
                  aria-label={`${definition.key} 显示名称`}
                  disabled={disabled}
                  value={definition.title ?? ''}
                  onChange={(event) => update(index, { title: event.target.value })}
                  onBlur={(event) => trimLabel(index, 'title', event.target.value)}
                  style={{ width: 160, maxWidth: '100%' }}
                />
              </label>
              <label>
                <Typography.Text>类型</Typography.Text>
                <Select showSearch optionFilterProp="label"
                  aria-label={`${definition.key} 类型`}
                  disabled={disabled}
                  value={definition.type}
                  options={variableTypes}
                  onChange={(type) => update(index, { type })}
                  style={{ width: 120, maxWidth: '100%' }}
                />
              </label>
              <Checkbox
                disabled={disabled}
                checked={definition.required}
                onChange={(event) => update(index, { required: event.target.checked })}
              >必填</Checkbox>
              <Button
                danger
                disabled={disabled}
                onClick={() => {
                  focus.removing(index, definitions.length);
                  edits.setConflict('变量' + definition.key);
                  onChange(buildVariableSchema(definitions.filter((_, current) => current !== index), value));
                }}
              >删除</Button>
            </Space>
            <Input
              aria-label={`${definition.key} 说明`}
              disabled={disabled}
              placeholder="变量说明（可选）"
              value={definition.description ?? ''}
              onChange={(event) => update(index, { description: event.target.value })}
              onBlur={(event) => trimLabel(index, 'description', event.target.value)}
              style={{ marginTop: 8 }}
            />
          </Card>
        ))}
      </Space>
    </Card>
  );
}

export function ContractSignerSchemaEditor({
  value,
  onChange,
  disabled,
  edits
}: ValueProps<ContractSignerDefinition[]> & { edits: KeyEdits }) {
  const keys = value.map(item => item.signerKey);
  const focus = useFormListFocus();
  function update(index: number, patch: Partial<ContractSignerDefinition>) {
    onChange(normalizeSignerOrder(value.map((signer, current) => current === index ? { ...signer, ...patch } : signer)));
  }

  function add() {
    focus.adding(value.length);
    const existing = new Set(value.map((item) => item.signerKey));
    let sequence = value.length + 1;
    while (existing.has(`SIGNER_${sequence}`)) sequence += 1;
    onChange(normalizeSignerOrder([...value, {
      signerKey: `SIGNER_${sequence}`,
      allowedSignerTypes: ['ORGANIZATION'],
      signerRole: `签署角色 ${sequence}`,
      source: 'OUR_SIDE',
      signOrder: sequence,
      required: true
    }]));
  }

  const move = useReorderButtons(value, next => onChange(normalizeSignerOrder(next)), disabled);

  return (
    <Card
      size="small"
      title="签署角色"
      extra={<Button ref={focus.bind('add')} disabled={disabled} onClick={add}>新增签署角色</Button>}
    >
      <Typography.Paragraph type="secondary">
        可配置多个我方签署角色。角色只表达合同业务责任，不绑定具体 e 签服务商账号。
      </Typography.Paragraph>
      <Space direction="vertical" style={{ width: '100%' }}>
        {value.map((signer, index) => (
          <Card
            key={index}
            size="small"
            className="console-responsive-card"
            title={<Space wrap><Tag>{signer.signOrder}</Tag><span style={{ overflowWrap: 'anywhere' }}>{signer.signerRole || signer.signerKey}</span></Space>}
            extra={<Space wrap>
              <Button {...move(index, -1)}>上移</Button>
              <Button {...move(index, 1)}>下移</Button>
              <Button
                danger
                disabled={disabled}
                onClick={() => {
                  focus.removing(index, value.length);
                  edits.setConflict('角色' + signer.signerKey);
                  onChange(normalizeSignerOrder(value.filter((_, current) => current !== index)));
                }}
              >删除</Button>
            </Space>}
          >
            <Space ref={focus.bind(index)} wrap align="start">
              <IdentifierInput kind="角色" index={index} keys={keys} disabled={disabled} edits={edits}
                onChange={signerKey => update(index, { signerKey })} />
              <label>
                <Typography.Text>角色名称</Typography.Text>
                <Input
                  aria-label={`${signer.signerKey} 角色名称`}
                  disabled={disabled}
                  value={signer.signerRole}
                  onChange={(event) => update(index, { signerRole: event.target.value })}
                  style={{ width: 160, maxWidth: '100%' }}
                />
              </label>
              <label>
                <Typography.Text>签署来源</Typography.Text>
                <Select showSearch optionFilterProp="label"
                  aria-label={`${signer.signerKey} 签署来源`}
                  disabled={disabled}
                  value={signer.source}
                  options={[
                    { value: 'OUR_SIDE', label: '我方' },
                    { value: 'BUSINESS_PARTY', label: '业务相对方' }
                  ]}
                  onChange={(source) => update(index, { source })}
                  style={{ width: 150, maxWidth: '100%' }}
                />
              </label>
              <label>
                <Typography.Text>允许签署人类型</Typography.Text>
                <Select showSearch optionFilterProp="label"
                  mode="multiple"
                  aria-label={`${signer.signerKey} 允许签署人类型`}
                  disabled={disabled}
                  value={signer.allowedSignerTypes}
                  options={signerTypeOptions}
                  onChange={(allowedSignerTypes) => update(index, { allowedSignerTypes })}
                  style={{ width: 250, maxWidth: '100%' }}
                />
              </label>
              <Checkbox
                disabled={disabled}
                checked={signer.required}
                onChange={(event) => update(index, { required: event.target.checked })}
              >必须签署</Checkbox>
            </Space>
          </Card>
        ))}
      </Space>
    </Card>
  );
}

type SignFieldEditorProps = ValueProps<ContractSignFieldDefinition[]> & {
  signers: ContractSignerDefinition[];
};

export function ContractSignFieldSchemaEditor({ value, signers, onChange, disabled }: SignFieldEditorProps) {
  function update(index: number, patch: Partial<ContractSignFieldDefinition>) {
    let next = { ...value[index], ...patch };
    if (patch.signerKey) {
      const signer = signers.find((item) => item.signerKey === patch.signerKey);
      next = signer ? synchronizeSignFieldForSigner(next, signer) : synchronizeSignFieldActions(next, []);
    }
    onChange(value.map((field, current) => current === index ? next : field));
  }

  function add() {
    const signer = signers[0];
    const existing = new Set(value.map((item) => item.fieldKey));
    let sequence = value.length + 1;
      while (existing.has(`SIGN_FIELD_${sequence}`)) sequence += 1;
      const field: ContractSignFieldDefinition = {
      fieldKey: `SIGN_FIELD_${sequence}`,
      signerKey: signer?.signerKey ?? '',
      actionsBySignerType: {},
      positionType: 'KEYWORD',
      width: '120',
      height: '60',
      keyword: `{{SIGN_FIELD_${sequence}}}`,
      keywordOffsetX: '0',
      keywordOffsetY: '0'
    };
    onChange([...value, synchronizeSignFieldActions(field, signer?.allowedSignerTypes ?? [])]);
  }

  return (
    <Card
      size="small"
      title="签署区域"
      extra={<Button disabled={disabled || signers.length === 0} onClick={add}>新增签署区域</Button>}
    >
      <Typography.Paragraph type="secondary">
        优先使用关键字定位；坐标定位基于 A4 参考坐标，最终位置由签署通道在运行时转换。
      </Typography.Paragraph>
      <Space direction="vertical" style={{ width: '100%' }}>
        {value.map((field, index) => {
          const signer = signers.find((item) => item.signerKey === field.signerKey);
          return (
            <Card
              key={index}
              size="small"
              title={field.fieldKey || `签署区域 ${index + 1}`}
              extra={<Button
                danger
                disabled={disabled}
                onClick={() => onChange(value.filter((_, current) => current !== index))}
              >删除</Button>}
            >
              <Space wrap align="start">
                <label>
                  <Typography.Text>区域标识</Typography.Text>
                  <Input
                    aria-label={`签署区域 ${index + 1} 标识`}
                    disabled={disabled}
                    value={field.fieldKey}
                    onChange={(event) => update(index, { fieldKey: event.target.value })}
                    style={{ width: 170, maxWidth: '100%' }}
                  />
                </label>
                <label>
                  <Typography.Text>签署角色</Typography.Text>
                  <Select showSearch optionFilterProp="label"
                    aria-label={`${field.fieldKey} 签署角色`}
                    disabled={disabled}
                    value={field.signerKey}
                    options={signers.map((item) => ({ value: item.signerKey, label: item.signerRole }))}
                    onChange={(signerKey) => update(index, { signerKey })}
                    style={{ width: 170, maxWidth: '100%' }}
                  />
                </label>
                <label>
                  <Typography.Text>定位方式</Typography.Text>
                  <Select showSearch optionFilterProp="label"
                    aria-label={`${field.fieldKey} 定位方式`}
                    disabled={disabled}
                    value={field.positionType}
                    options={[
                      { value: 'KEYWORD', label: '关键字定位' },
                      { value: 'COORDINATE', label: '坐标定位' }
                    ]}
                    onChange={(positionType) => onChange(value.map((item, current) => current === index
                      ? synchronizeSignFieldPosition(item, positionType, item.pageNo ?? 1)
                      : item))}
                    style={{ width: 150, maxWidth: '100%' }}
                  />
                </label>
                <NumberField label={`${field.fieldKey} 宽度`} value={field.width} disabled={disabled}
                  onChange={(width) => update(index, { width })} />
                <NumberField label={`${field.fieldKey} 高度`} value={field.height} disabled={disabled}
                  onChange={(height) => update(index, { height })} />
              </Space>
              <Space wrap style={{ marginTop: 10 }}>
                {(signer?.allowedSignerTypes ?? []).map((signerType) => (
                  <Tag key={signerType}>{signerTypeOptions.find((item) => item.value === signerType)?.label}
                    ：{actionLabel(compatibleSignAction(signerType))}</Tag>
                ))}
              </Space>
              {field.positionType === 'KEYWORD' ? (
                <Space wrap align="start" style={{ marginTop: 12 }}>
                  <label>
                    <Typography.Text>定位关键字</Typography.Text>
                    <Input
                      aria-label={`${field.fieldKey} 定位关键字`}
                      disabled={disabled}
                      value={field.keyword}
                      onChange={(event) => update(index, { keyword: event.target.value })}
                      style={{ width: 260, maxWidth: '100%' }}
                    />
                  </label>
                  <NumberField label={`${field.fieldKey} X 偏移`} value={field.keywordOffsetX ?? '0'} disabled={disabled}
                    onChange={(keywordOffsetX) => update(index, { keywordOffsetX })} />
                  <NumberField label={`${field.fieldKey} Y 偏移`} value={field.keywordOffsetY ?? '0'} disabled={disabled}
                    onChange={(keywordOffsetY) => update(index, { keywordOffsetY })} />
                </Space>
              ) : (
                <>
                  <Space wrap align="start" style={{ marginTop: 12 }}>
                    <NumberField label={`${field.fieldKey} 签署页`} value={String(field.pageNo ?? 1)} disabled={disabled}
                      min={1} onChange={(pageNo) => update(index, { pageNo: number(pageNo, 1) })} />
                    <NumberField label={`${field.fieldKey} X 坐标`} value={field.x ?? '0'} disabled={disabled}
                      onChange={(x) => update(index, { x })} />
                    <NumberField label={`${field.fieldKey} Y 坐标`} value={field.y ?? '0'} disabled={disabled}
                      onChange={(y) => update(index, { y })} />
                  </Space>
                </>
              )}
              <label style={{ display: 'block', marginTop: 12 }}>
                <Typography.Text>用印用途（可选）</Typography.Text>
                <Input
                  aria-label={`${field.fieldKey} 用印用途`}
                  disabled={disabled}
                  value={field.sealPurpose}
                  onChange={(event) => update(index, { sealPurpose: event.target.value })}
                />
              </label>
            </Card>
          );
        })}
      </Space>
    </Card>
  );
}

export function ContractSampleDataEditor({
  schema,
  value,
  onChange,
  disabled
}: ValueProps<JsonObject> & { schema: JsonObject }) {
  const definitions = readVariableDefinitions(schema);
  const issues = sampleDataIssues(schema, value);
  const prefix = useId();
  function change(key: string, next: unknown) {
    const updated = { ...value, [key]: next };
    if (next === undefined) delete updated[key];
    onChange(updated);
  }
  return (
    <Card size="small" title="预览样例数据">
      <Typography.Paragraph type="secondary">保存后可用该数据渲染 Document 模板预览。</Typography.Paragraph>
      <Space direction="vertical" style={{ width: '100%' }}>
        {definitions.map(({ key, type, title, required }, index) => {
          const sample = Object.prototype.hasOwnProperty.call(value, key) ? value[key] : undefined;
          const issue = issues.get(key);
          const errorId = `${prefix}-sample-${index}`;
          const field = {
            'aria-label': `${key} 样例值`,
            'aria-invalid': Boolean(issue),
            'aria-describedby': issue ? errorId : undefined,
            status: issue ? 'error' as const : undefined,
            disabled,
            style: { width: '100%' }
          };
          return (
            <div key={key} data-contract-sample="">
              <label>
                <Typography.Text>{title || key}{required ? ' *' : ''}</Typography.Text>
                {type === 'boolean' ? (
                  <Select {...field} showSearch optionFilterProp="label" allowClear
                    value={typeof sample === 'boolean' ? sample : undefined}
                    options={[{ value: true, label: '是' }, { value: false, label: '否' }]}
                    onChange={(next) => change(key, next)}
                  />
                ) : type === 'number' || type === 'integer' ? (
                  <InputNumber {...field} stringMode changeOnBlur={false}
                    inputMode="decimal"
                    value={typeof sample === 'number' || typeof sample === 'string' ? String(sample) : null}
                    onInput={(text) => change(key, parseJsonNumberInput(text))}
                    onStep={(text) => change(key, parseJsonNumberInput(text))}
                  />
                ) : type === 'object' || type === 'array' ? (
                  <Input.TextArea {...field} readOnly
                    value={sample === undefined ? '' : JSON.stringify(sample, null, 2)}
                    placeholder="复杂值请使用高级 JSON 模式"
                    autoSize={{ minRows: 2, maxRows: 6 }}
                  />
                ) : (
                  <Input {...field} value={typeof sample === 'string' ? sample : ''}
                    onChange={(event) => change(key, event.target.value)}
                  />
                )}
              </label>
              {issue && (
                <div>
                  <Typography.Text type="danger" id={errorId}>{issue}</Typography.Text>
                  {sample !== undefined && (
                    <Button type="link" size="small" disabled={disabled} aria-label={`清空 ${key} 样例值`}
                      onClick={(event) => {
                        const row = event.currentTarget.closest('[data-contract-sample]');
                        restoreOverlayFocus(() => row?.querySelector<HTMLElement>('input,textarea'));
                        change(key, undefined);
                      }}>清空样例</Button>
                  )}
                </div>
              )}
            </div>
          );
        })}
        {definitions.length === 0 ? <Typography.Text type="secondary">请先添加业务变量</Typography.Text> : null}
      </Space>
    </Card>
  );
}

function NumberField({
  label,
  value,
  disabled,
  min,
  onChange
}: {
  label: string;
  value: string;
  disabled?: boolean;
  min?: number;
  onChange: (value: string) => void;
}) {
  return (
    <label>
      <Typography.Text>{label.replace(/^.*? /, '')}</Typography.Text>
      <InputNumber
        aria-label={label}
        disabled={disabled}
        min={min}
        value={number(value, 0)}
        onChange={(next) => onChange(String(next ?? ''))}
        style={{ width: 100, maxWidth: '100%' }}
      />
    </label>
  );
}

function actionLabel(action: ReturnType<typeof compatibleSignAction>) {
  if (action === 'ORG_SEAL') return '机构盖章';
  if (action === 'LEGAL_REP_SIGNATURE') return '法定代表人签名';
  return '个人签名';
}

function number(value: string | undefined, fallback: number) {
  const parsed = Number(value);
  return Number.isFinite(parsed) ? parsed : fallback;
}
