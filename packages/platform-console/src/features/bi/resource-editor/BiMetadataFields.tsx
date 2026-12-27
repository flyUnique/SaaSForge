import { Form, Input } from 'antd';
import type { BiMetadataValues } from './biEditorFields';
import type { useBiFieldFeedback } from './useBiFieldFeedback';

type Props = {
  values: BiMetadataValues;
  onChange: (value: BiMetadataValues) => void;
  fields: ReturnType<typeof useBiFieldFeedback>;
  codeReadonly: boolean;
  readonly: boolean;
  prefix?: string;
  multiline?: boolean;
};

export function BiMetadataFields({ values, onChange, fields, codeReadonly, readonly, prefix = '', multiline }: Props) {
  function input(field: keyof BiMetadataValues, title: string) {
    const label = prefix + title;
    const Control = field === 'description' && multiline ? Input.TextArea : Input;
    return <Form.Item label={label} required={field !== 'description'} {...fields.feedback(field)}>
      <Control aria-label={label} {...fields.control(field)} value={values[field]}
        disabled={field === 'code' ? codeReadonly : readonly}
        onChange={event => {
          fields.clear(field);
          onChange({ ...values, [field]: event.target.value });
        }} />
    </Form.Item>;
  }

  return <>
    {input('code', '编码')}
    {input('name', '名称')}
    {input('description', '描述')}
  </>;
}
