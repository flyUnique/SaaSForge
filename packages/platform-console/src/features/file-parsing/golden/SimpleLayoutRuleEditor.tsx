import { Form, Input, InputNumber, Select } from 'antd';
import { forwardRef, useImperativeHandle } from 'react';
import type { SimpleLayoutBinding, SimpleLayoutPatch } from './goldenRuleModel';

type Values = { anchorText: string; direction: string; scopeMode: 'PAGE' | 'RECTANGLE'; x?: number; y?: number; width?: number; height?: number };
export type SimpleLayoutRuleEditorHandle = { validate: () => Promise<SimpleLayoutPatch> };
export const SimpleLayoutRuleEditor = forwardRef<SimpleLayoutRuleEditorHandle, { binding: SimpleLayoutBinding; disabled: boolean; onEdit: () => void }>(function SimpleLayoutRuleEditor({ binding, disabled, onEdit }, ref) {
  const [form] = Form.useForm<Values>();
  const scopeMode = Form.useWatch('scopeMode', form) as Values['scopeMode'] | undefined;
  const scope = binding.rule.scope as SimpleLayoutPatch['scope'];
  useImperativeHandle(ref, () => ({ validate: async () => {
    const value = await form.validateFields();
    return { anchorText: value.anchorText, direction: value.direction, scope: value.scopeMode === 'RECTANGLE' ? { rectangle: { x: value.x!, y: value.y!, width: value.width!, height: value.height! } } : null };
  } }), [form]);
  return <Form form={form} layout="vertical" disabled={disabled} initialValues={{ anchorText: (binding.rule.anchor as Record<string, unknown>).text, direction: binding.rule.direction ?? 'RIGHT', scopeMode: scope ? 'RECTANGLE' : 'PAGE', ...scope?.rectangle }} onValuesChange={onEdit}>
    <Form.Item label="搜索锚点" name="anchorText" rules={[{ required: true, whitespace: true, message: '请输入搜索锚点' }]}><Input /></Form.Item>
    <Form.Item label="搜索方向" name="direction" rules={[{ required: true }]}><Select options={[{ value: 'RIGHT', label: '锚点右侧' }, { value: 'BELOW', label: '锚点下方' }, { value: 'LEFT', label: '锚点左侧' }, { value: 'ABOVE', label: '锚点上方' }, { value: 'SELF', label: '锚点自身' }]} /></Form.Item>
    <Form.Item label="版面搜索范围" name="scopeMode"><Select options={[{ value: 'PAGE', label: '整页' }, { value: 'RECTANGLE', label: '当前解析输入图的矩形范围' }]} /></Form.Item>
    {scopeMode === 'RECTANGLE' && <div className="golden-scope-grid">{(['x', 'y', 'width', 'height'] as const).map((key, index) => <Form.Item key={key} name={key} label={['横向起点', '纵向起点', '宽度', '高度'][index]} rules={[{ required: true, message: '请输入 0–1 范围内的数值' }]}><InputNumber min={0} max={1} step={0.01} style={{ width: '100%' }} /></Form.Item>)}</div>}
  </Form>;
});
