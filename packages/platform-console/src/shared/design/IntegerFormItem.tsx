import { Form, InputNumber } from 'antd';
import type { FormItemProps, InputNumberProps } from 'antd';
import { maxInt32 } from '../utils/int32';

type Props = Pick<FormItemProps, 'name' | 'label' | 'dependencies' | 'extra' | 'rules' | 'style'> & {
  required?: boolean;
  min?: number;
  max?: number;
  inputProps?: Pick<InputNumberProps, 'aria-label' | 'disabled' | 'placeholder' | 'style'>;
};

/** Validate the entered number in Form. InputNumber min/max/precision would silently change it on blur. */
export function IntegerFormItem({
  label,
  required = true,
  min = 1,
  max = maxInt32,
  inputProps,
  rules = [],
  ...item
}: Props) {
  return (
    <Form.Item
      {...item}
      label={label}
      rules={[
        { required, type: 'integer', min, max, message: `请输入 ${min} 至 ${max} 的整数` },
        ...rules
      ]}
    >
      <InputNumber inputMode="numeric" aria-valuemin={min} aria-valuemax={max} {...inputProps} />
    </Form.Item>
  );
}
