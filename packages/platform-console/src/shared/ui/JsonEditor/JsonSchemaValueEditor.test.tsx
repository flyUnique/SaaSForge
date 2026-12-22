import { fireEvent, render, screen } from '@testing-library/react';
import { useState } from 'react';
import { expect, it, vi } from 'vitest';
import { JsonSchemaValueEditor } from './JsonSchemaValueEditor';
import type { JsonEntry } from './jsonObjectEditorModel';

const schema = {
  type: 'object',
  additionalProperties: false,
  required: ['amount', 'mode', 'active', 'rows'],
  properties: {
    amount: { type: 'number', minimum: 0 },
    mode: { type: 'string', enum: ['FAST', 'FULL'] },
    active: { type: 'boolean' },
    note: { type: ['string', 'null'] },
    rows: {
      type: 'array',
      maxItems: 2,
      items: {
        type: 'object',
        additionalProperties: false,
        required: ['name'],
        properties: { name: { type: 'string', minLength: 1 } }
      }
    }
  }
};
function Harness({
  initial = '{"amount":9007199254740993,"mode":"FAST","active":false,"rows":[]}',
  definition = schema
}: {
  initial?: string;
  definition?: Record<string, unknown>;
}) {
  const [value, setValue] = useState(initial),
    [draft, setDraft] = useState<JsonEntry>();
  return (
    <>
      <JsonSchemaValueEditor
        label="参数"
        schema={definition}
        value={value}
        onChange={setValue}
        draft={draft}
        onDraftChange={setDraft}
      />
      <output aria-label="提交值">{value}</output>
    </>
  );
}
it('uses declared fields, enum and nested arrays without changing exact number tokens', () => {
  render(<Harness />);
  expect(screen.getByLabelText('参数.amount')).toHaveValue('9007199254740993');
  fireEvent.change(screen.getByLabelText('参数.amount'), {
    target: { value: '9007199254740993.1234567890123456789' }
  });
  fireEvent.click(screen.getByRole('button', { name: '添加 参数.rows 项' }));
  fireEvent.change(screen.getByLabelText('参数.rows[0].name'), {
    target: { value: 'page-1' }
  });
  expect(screen.getByLabelText('提交值')).toHaveTextContent(
    '9007199254740993.1234567890123456789'
  );
  expect(screen.getByLabelText('提交值')).toHaveTextContent('"name":"page-1"');
  expect(
    screen.getByRole('combobox', { name: '参数.mode' })
  ).toBeInTheDocument();
  fireEvent.click(screen.getByRole('button', { name: '添加 参数.note' }));
  fireEvent.click(screen.getByRole('button', { name: '设为 null 参数.note' }));
  expect(screen.getByLabelText('提交值')).toHaveTextContent('"note":null');
});
it('keeps incomplete numeric drafts and reports required/unknown/type errors without deleting values', () => {
  const valid = vi.fn();
  render(
    <JsonSchemaValueEditor
      label="参数"
      schema={schema}
      value='{"amount":"wrong","extra":7}'
      onChange={vi.fn()}
      onValidityChange={valid}
    />
  );
  expect(screen.getByText(/缺少必填字段 mode/)).toBeVisible();
  expect(screen.getAllByText(/未声明字段 extra/)[0]).toBeVisible();
  expect(valid).toHaveBeenLastCalledWith(false);
});
it('restores an invalid number after unmount/remount using the caller draft store', () => {
  const value = '{"amount":1,"mode":"FAST","active":false,"rows":[]}';
  let draft: JsonEntry | undefined;
  const { unmount } = render(
    <JsonSchemaValueEditor
      label="参数"
      schema={schema}
      value={value}
      onChange={vi.fn()}
      onDraftChange={(next) => {
        draft = next;
      }}
    />
  );
  fireEvent.change(screen.getByLabelText('参数.amount'), {
    target: { value: '1e-' }
  });
  expect(draft).toBeDefined();
  unmount();
  render(
    <JsonSchemaValueEditor
      label="参数"
      schema={schema}
      value={value}
      draft={draft}
      onChange={vi.fn()}
    />
  );
  expect(screen.getByLabelText('参数.amount')).toHaveValue('1e-');
});
it('selects a closed oneOf shape explicitly and preserves fields until they are removed', () => {
  const variant = {
    type: 'object',
    properties: { left: { type: 'string' }, right: { type: 'string' } },
    oneOf: [
      {
        type: 'object',
        additionalProperties: false,
        required: ['left'],
        properties: { left: { type: 'string' } }
      },
      {
        type: 'object',
        additionalProperties: false,
        required: ['right'],
        properties: { right: { type: 'string' } }
      }
    ]
  };
  render(<Harness initial='{"right":"kept"}' definition={variant} />);
  expect(screen.getByLabelText('参数.right')).toHaveValue('kept');
  expect(
    screen.getByRole('combobox', { name: '参数 结构' })
  ).toBeInTheDocument();
});
it('preserves an old const but offers an explicit adoption action after a contract change', () => {
  render(
    <Harness
      initial='{"mode":"A"}'
      definition={{
        type: 'object',
        additionalProperties: false,
        required: ['mode'],
        properties: { mode: { type: 'string', const: 'B' } }
      }}
    />
  );
  expect(screen.getByLabelText('提交值')).toHaveTextContent('"mode":"A"');
  fireEvent.click(screen.getByRole('button', { name: '采用声明值 参数.mode' }));
  expect(screen.getByLabelText('提交值')).toHaveTextContent('"mode":"B"');
});
it('selects exact Schema enum tokens and adopts exact numeric const values', async () => {
  const { parseJsonSchemaSource } = await import(
    '../../utils/jsonSchemaSource'
  );
  const { parseJsonSource } = await import('../../utils/jsonSource');
  const definition = parseJsonSchemaSource(
    parseJsonSource(
      '{"type":"object","additionalProperties":false,"required":["amount","ratio"],"properties":{"amount":{"type":"integer","enum":[1,9007199254740993]},"ratio":{"type":"number","const":0.123456789012345678901}}}'
    )
  );
  render(<Harness initial='{"amount":1,"ratio":0}' definition={definition} />);
  fireEvent.mouseDown(screen.getByRole('combobox', { name: '参数.amount' }));
  fireEvent.click(
    await screen.findByText('9007199254740993', {
      selector: '.ant-select-item-option-content'
    })
  );
  fireEvent.click(
    screen.getByRole('button', { name: '采用声明值 参数.ratio' })
  );
  expect(screen.getByLabelText('提交值')).toHaveTextContent(
    '"amount":9007199254740993'
  );
  expect(screen.getByLabelText('提交值')).toHaveTextContent(
    '"ratio":0.123456789012345678901'
  );
});
it('keeps an unfinished numeric draft recoverable when a new contract adds enum or const', () => {
  render(
    <JsonSchemaValueEditor
      label="参数"
      schema={{ type: 'number', enum: [1] }}
      value="1"
      draft={{ type: 'NUMBER', value: '1e-' }}
      onChange={vi.fn()}
    />
  );
  expect(screen.getByRole('alert')).toHaveTextContent('未完成');
});

it('edits a valid numeric union branch without asking to replace its type', () => {
  const valid = vi.fn();
  render(<JsonSchemaValueEditor label="联合参数" schema={{ type: ['string', 'number'] }} value="42" onChange={vi.fn()} onValidityChange={valid} />);
  expect(screen.getByLabelText('联合参数')).toHaveValue('42');
  expect(screen.queryByRole('button', { name: '按 Schema 重新填写 联合参数' })).not.toBeInTheDocument();
  expect(valid).toHaveBeenLastCalledWith(true);
});
