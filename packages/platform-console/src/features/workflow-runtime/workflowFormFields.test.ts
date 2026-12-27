import { describe, expect, it } from 'vitest';

import { conditionValues, formPayload, WorkflowFieldError } from './workflowFormFields';

describe('workflow form fields', () => {
  const reason = { key: 'reason', label: '申请说明', type: 'TEXTAREA', minLength: 2, maxLength: 12, required: true };
  const amount = { key: 'amount', label: '金额', type: 'DECIMAL', minimum: 1, maximum: 500, decimalScale: 2 };

  it('checks missing and blank values only at submission and keeps explicit false and zero', () => {
    const fields = [reason, { key: 'count', label: '数量', type: 'INTEGER', required: true },
      { key: 'ok', label: '已核对', type: 'BOOLEAN', required: true }];
    expect(formPayload(fields, {}, false)).toEqual({});
    expect(() => formPayload(fields, { reason: '   ' }, true)).toThrow('请填写申请说明');
    expect(formPayload(fields, { reason: '申请', count: '0', ok: false }, true)).toEqual({ reason: '申请', count: 0, ok: false });
    expect(() => formPayload([{ ...reason, type: 'JSON_OBJECT' }], { reason: {} }, true)).toThrow('请填写申请说明');
  });

  it.each([
    [reason, '短', '至少填写'], [reason, '0123456789012', '最多填写'],
    [amount, '0.99', '不能小于'], [amount, '501', '不能大于'],
    [amount, '45.123', '最多保留'], [amount, '100.000000000000001', '数值精度'],
    [amount, '1e-400', '数值精度'], [{ ...amount, type: 'INTEGER' }, '7.5', '数值'],
    [{ ...amount, type: 'INTEGER' }, '9007199254740993', '数值精度'],
    [{ ...reason, type: 'DATE' }, '2027-02-29', '有效日期'],
    [{ ...reason, type: 'DATETIME' }, '2027-01-01T12:30:00', '带时区'],
    [{ ...reason, type: 'DATETIME' }, '2027-01-01T12:30:00+18:01', '带时区'],
    [{ ...reason, type: 'FILE_REF' }, '  ', '文件引用'],
    [{ ...reason, type: 'MULTI_SELECT', options: ['生效'] }, ['生效', '已过期'], '有效选项']
  ] as const)('identifies the invalid field in a draft %j / %j', (field, input, message) => {
    const invalid = () => formPayload([field], { [field.key]: input }, false);
    expect(invalid).toThrow(WorkflowFieldError);
    expect(invalid).toThrow(message);
  });

  it('evaluates defaults and edited numbers consistently, without validating hidden values', () => {
    const fields = [{ ...amount, defaultValue: 1 }, { ...reason, visibleWhen: [{ field: 'amount', operator: 'EQUALS', value: 1 }] }];
    expect(conditionValues(fields, {})).toMatchObject({ amount: 1 });
    expect(() => formPayload(fields, {}, true)).toThrow('请填写申请说明');
    expect(() => formPayload(fields, { amount: '1.00' }, true)).toThrow('请填写申请说明');
    expect(formPayload(fields, { amount: '2.5100', reason: '短' }, true)).toEqual({ amount: 2.51 });
  });

  it.each(['2028-02-29T12:30+08:00', '2026-12-27T01:59:43.123456789Z'])('preserves an offset datetime %s', value => {
    expect(formPayload([{ ...reason, type: 'DATETIME' }], { reason: value }, true)).toEqual({ reason: value });
  });
});
