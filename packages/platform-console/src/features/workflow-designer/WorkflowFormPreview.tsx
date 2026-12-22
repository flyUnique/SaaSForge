import { Button, Checkbox, DatePicker, Form, Input, InputNumber, Select, Typography } from 'antd';
import type { WorkflowFormSchemaSummary } from './workflowFormSchemaSummary';

export function WorkflowFormPreview({ form }: { form: WorkflowFormSchemaSummary }) {
  return <div className="workflow-form-preview">
    <Typography.Paragraph type="secondary">字段预览 · {form.fields.length} 个字段 · 表单版本 {form.schemaVersion}</Typography.Paragraph>
    <Form scrollToFirstError={{ focus: true }} layout="vertical" component="div" disabled>
      {form.fields.map(field => <Form.Item key={field.key} label={field.label} required={field.required}>
        {field.type === 'BOOLEAN' ? <Checkbox aria-label={field.label} disabled>是 / 否</Checkbox>
          : field.type === 'DATE' ? <DatePicker style={{ width: '100%' }} aria-label={field.label} disabled placeholder="选择日期" />
          : field.type === 'DATETIME' ? <DatePicker style={{ width: '100%' }} aria-label={field.label} disabled showTime placeholder="选择日期与时间" />
          : ['INTEGER', 'DECIMAL', 'NUMBER'].includes(field.type) ? <InputNumber style={{ width: '100%' }} aria-label={field.label} disabled placeholder="输入数值" />
          : field.type === 'TEXTAREA' ? <Input.TextArea aria-label={field.label} disabled placeholder={`填写${field.label}`} rows={3} />
          : ['SELECT', 'MULTI_SELECT'].includes(field.type) ? <Select style={{ width: '100%' }} notFoundContent="暂无可选项" aria-label={field.label} disabled mode={field.type === 'MULTI_SELECT' ? 'multiple' : undefined} placeholder={`选择${field.label}`} />
          : field.type === 'FILE_REF' ? <Button aria-label={field.label} disabled>选择文件</Button>
          : field.type === 'JSON_OBJECT' ? <Input.TextArea aria-label={field.label} disabled placeholder="结构化资料" rows={2} />
          : <Input aria-label={field.label} disabled placeholder={`填写${field.label}`} />}
      </Form.Item>)}
    </Form>
    <Typography.Text type="secondary">此处仅预览字段结构，实际填写界面由业务表单提供。</Typography.Text>
  </div>;
}
