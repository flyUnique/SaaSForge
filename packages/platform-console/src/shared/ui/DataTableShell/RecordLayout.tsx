import { DownOutlined, UpOutlined } from '@ant-design/icons';
import { Button } from 'antd';
import type { ColumnsType, ColumnType } from 'antd/es/table';
import { Fragment, isValidElement, useId, useState, type ReactNode } from 'react';

/** Existing column keys (or simple dataIndex values), in order of importance on narrow screens. */
export type RecordLayout = {
  title: string;
  status?: string;
  fields?: readonly string[];
  actions?: readonly string[];
  showTitleLabel?: boolean;
  /** At intermediate widths, put related fields under the first field in each group. */
  groups?: readonly (readonly string[])[];
};

/** A feature with its own compact row can retain it and still use the same table controls. */
export type RecordPresentation<T> = RecordLayout | ((row: T) => ReactNode);

type Field<T> = { column: ColumnType<T>; key: string; label: ReactNode };

function cell<T extends object>({ column }: Field<T>, row: T, index: number): ReactNode {
  const key = column.dataIndex;
  const value: unknown = typeof key === 'string' || typeof key === 'number' ? Reflect.get(row, key) : row;
  if (column.render) {
    const rendered = column.render(value, row, index);
    // A renderer may deliberately hide a value. Never substitute the raw value in this branch.
    if (rendered && typeof rendered === 'object' && !isValidElement(rendered) && 'children' in rendered) return rendered.children;
    return rendered as ReactNode;
  }
  return typeof value === 'string' || typeof value === 'number' || isValidElement(value) ? value : '—';
}

/** Only flat read/action lists opt in. Sorted, grouped, merged and editable tables retain their table UI. */
function visibleFields<T extends object>(columns: ColumnsType<T>) {
  const columnsByKey = new Map<string, Field<T>>();
  for (const [index, column] of columns.entries()) {
    if (column.hidden) continue;
    if ('children' in column || column.onCell || column.sorter || column.filters || column.filterDropdown ||
      column.responsive || Array.isArray(column.dataIndex) || typeof column.title === 'function') return;
    const key = String(column.key ?? column.dataIndex ?? index);
    if (columnsByKey.has(key)) return;
    columnsByKey.set(key, { column, key, label: column.title });
  }
  return columnsByKey;
}

export function recordColumn<T extends object>(columns: ColumnsType<T>, layout: RecordPresentation<T>): ColumnType<T> | undefined {
  if (typeof layout === 'function') return { key: 'record', render: (_, row) => layout(row) };
  const columnsByKey = visibleFields(columns);
  if (!columnsByKey) return;
  const take = (key: string) => {
    const field = columnsByKey.get(key);
    columnsByKey.delete(key);
    return field;
  };
  const title = take(layout.title);
  if (!title) return;
  const status = layout.status ? take(layout.status) : undefined;
  const actions = (layout.actions ?? ['actions']).map(take).filter((field): field is Field<T> => field !== undefined);
  const fields = layout.fields?.map(take).filter((field): field is Field<T> => field !== undefined);
  const rest = [...columnsByKey.values()];
  return {
    key: 'record',
    render: (_, row, index) => <RecordCard
      title={cell(title, row, index)} label={layout.showTitleLabel ? title.label : undefined}
      status={status && cell(status, row, index)}
      actions={actions.map(field => <Fragment key={field.key}>{cell(field, row, index)}</Fragment>)}
      details={fields && rest.length ? () => <RecordFields fields={rest} row={row} index={index} /> : undefined}
    >
      <RecordFields fields={fields ?? rest} row={row} index={index} />
    </RecordCard>
  };
}

function RecordFields<T extends object>({ fields, row, index }: {
  fields: Field<T>[]; row: T; index: number;
}) {
  if (!fields.length) return null;
  return <dl className="record-card__fields">
    {fields.map(field => <div key={field.key}>
      <dt>{field.label}</dt>
      <dd>{cell(field, row, index)}</dd>
    </div>)}
  </dl>;
}

function RecordCard({ title, label, status, children, details, actions }: {
  title: ReactNode; label?: ReactNode; status: ReactNode; children: ReactNode;
  details?: () => ReactNode; actions: ReactNode;
}) {
  const [expanded, setExpanded] = useState(false);
  const titleId = useId();
  const detailsId = useId();
  return <article aria-labelledby={titleId} className="record-card">
    <header>
      <div id={titleId} className="record-card__title">{label && <span>{label} </span>}{title}</div>
      {status && <div className="record-card__status">{status}</div>}
    </header>
    {children}
    {details && <div id={detailsId} hidden={!expanded}>{expanded && details()}</div>}
    <footer>
      {details && <Button className="record-card__more" type="text" size="small" aria-expanded={expanded}
        aria-controls={detailsId} icon={expanded ? <UpOutlined aria-hidden /> : <DownOutlined aria-hidden />}
        onClick={() => setExpanded(value => !value)}>
        {expanded ? '收起字段' : '更多字段'}
      </Button>}
      <div className="record-card__actions">{actions}</div>
    </footer>
  </article>;
}

/** Preserve all visible values and original cell renderers. Unspecified and dynamic columns stay independent. */
export function groupedColumns<T extends object>(columns: ColumnsType<T>, groups: NonNullable<RecordLayout['groups']>) {
  const fields = visibleFields(columns);
  if (!fields) return;
  const siblings = new Map<string, Field<T>[]>();
  const used = new Set<string>();
  for (const group of groups) {
    const members: Field<T>[] = [];
    for (const key of group) {
      const field = fields.get(key);
      if (!field) continue;
      if (used.has(key)) return;
      members.push(field);
      used.add(key);
    }
    if (members.length > 1) for (const member of members) siblings.set(member.key, members);
  }
  if (!siblings.size) return;
  const result: ColumnsType<T> = [];
  const processed = new Set<string>();
  for (const field of fields.values()) {
    if (processed.has(field.key)) continue;
    const members = siblings.get(field.key) ?? [field];
    const [main, ...additional] = members;
    for (const member of members) processed.add(member.key);
    const weight = Math.max(...members.map(({ column }) => columnWeight(column)));
    result.push({
      key: main.key, title: main.label, align: main.column.align,
      width: weight,
      render: (_, row, index) => additional.length ? <div className="table-field-group">
        <div>{cell(main, row, index)}</div>
        {additional.map(item => <div className="table-field-group__secondary" key={item.key}>
          <span>{item.label}</span> {cell(item, row, index)}
        </div>)}
      </div> : cell(main, row, index)
    });
  }
  return result;
}

function columnWeight(column: { width?: number | string }) {
  const width = typeof column.width === 'number' ? column.width : 160;
  return Math.min(280, Math.max(84, width));
}

/** Convert preferred pixel widths proportionally when the whole table almost fits. */
export function fitColumns<T extends object>(columns: ColumnsType<T>): ColumnsType<T> {
  const visible = columns.filter(column => !column.hidden);
  const sum = visible.reduce((total, column) => total + columnWeight(column), 0);
  return visible.map(column => ({
    ...column,
    fixed: undefined,
    ellipsis: false,
    width: `${(columnWeight(column) / sum) * 100}%`
  }));
}
