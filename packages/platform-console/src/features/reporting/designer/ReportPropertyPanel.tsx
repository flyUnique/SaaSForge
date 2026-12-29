import { CopyableText } from '../../../shared/design/CopyableText';
import { Alert, Button, Collapse, ColorPicker, Empty, Input, InputNumber, Select, Switch, Typography } from 'antd';
import { useEffect, useRef, useState, type ReactNode } from 'react';

import type { ReportCellDefinition, ReportCellStyle, ReportResultSlotDefinition } from '../../../entities/reporting/definitionTypes';
import { valueTypeLabels } from '../parameters/parameterLabels';
import { reportCellBorderOptions, reportCellFillOptions } from './reportCellStyleOptions';

const cellLabels = {
  LABEL: '标签', VALUE: '固定值', BINDING: '数据绑定', FORMULA: '公式计算', PLACEHOLDER: '占位单元格'
} satisfies Record<ReportCellDefinition['kind'], string>;

export function ReportPropertyPanel({
  cell,
  formula,
  resultSlots,
  onStyleChange,
  repeatRegionEditor
}: {
  cell?: ReportCellDefinition;
  formula: string;
  resultSlots: ReportResultSlotDefinition[];
  onStyleChange?: (patch: Partial<ReportCellStyle>) => void;
  repeatRegionEditor?: ReactNode;
}) {
  if (!cell) return <><Empty image={Empty.PRESENTED_IMAGE_SIMPLE} description="在画布中输入内容或应用格式后，可在此编辑属性。" />{repeatRegionEditor}</>;
  const scalarSlots = resultSlots.filter(slot => slot.type === 'SCALAR' && slot.cellKey === cell.cellKey);
  return <>
    <dl className="report-property-summary">
      <dt>单元格键</dt><dd><CopyableText label="单元格键" value={cell.cellKey} /></dd>
      <dt>绑定</dt><dd>{cellLabels[cell.kind]} · {cell.valueType === 'TABLE' ? '表格' : valueTypeLabels[cell.valueType]}</dd>
      {formula && <><dt>公式</dt><dd>{formula}</dd></>}
      <dt>结果槽</dt><dd>{scalarSlots.length ? scalarSlots.map(slot => slot.slotKey).join('、') : '未绑定'}</dd>
      {!onStyleChange && <>
        <dt>样式</dt><dd>{reportCellFillOptions.find(option => option.value === cell.style.fill)?.label} · {reportCellBorderOptions.find(option => option.value === cell.style.border)?.label}</dd>
        <dt>格式</dt><dd>{cell.style.numberFormat ?? cell.style.dateFormat ?? '常规'}</dd>
      </>}
    </dl>
    {onStyleChange && <CellStyleEditor key={cell.cellKey} style={cell.style} onStyleChange={onStyleChange} />}
    {repeatRegionEditor}
  </>;
}

function CellStyleEditor({
  style,
  onStyleChange
}: {
  style: ReportCellStyle;
  onStyleChange: (patch: Partial<ReportCellStyle>) => void;
}) {
  const [numberFormat, setNumberFormat] = useState(style.numberFormat ?? '');
  const [dateFormat, setDateFormat] = useState(style.dateFormat ?? '');
  const [formatError, setFormatError] = useState<string>();
  const committed = useRef({ numberFormat: style.numberFormat ?? '', dateFormat: style.dateFormat ?? '' });

  useEffect(() => {
    committed.current.numberFormat = style.numberFormat ?? '';
    setNumberFormat(committed.current.numberFormat);
  }, [style.numberFormat]);

  useEffect(() => {
    committed.current.dateFormat = style.dateFormat ?? '';
    setDateFormat(committed.current.dateFormat);
  }, [style.dateFormat]);

  function commitFormat(type: 'numberFormat' | 'dateFormat') {
    const value = (type === 'numberFormat' ? numberFormat : dateFormat).trim();
    if (type === 'numberFormat') {
      setNumberFormat(value);
    } else {
      setDateFormat(value);
    }
    const validationError = validateFormat(value);
    if (validationError !== undefined) {
      setFormatError(validationError);
      return;
    }
    setFormatError(undefined);
    if (value === committed.current[type]) return;
    committed.current[type] = value;
    onStyleChange({ [type]: value || null });
  }

  return (
    <section className="report-style-editor" aria-label="单元格样式">
      <Typography.Text strong>单元格样式</Typography.Text>
      <StyleRow label="字体">
        <div className="report-style-font">
          <InputNumber aria-label="字号" size="small" placeholder="默认" min={8} max={48} precision={0} value={style.fontSize}
            onChange={value => onStyleChange({ fontSize: value == null ? null : Math.round(value) })} />
          <ColorPicker value={style.fontColor ?? '#1f2329'} disabledAlpha onChange={color => onStyleChange({ fontColor: color.toHexString() })}>
            <Button size="small" aria-label="字体颜色"><i style={{ backgroundColor: style.fontColor ?? '#1f2329' }} />字体颜色</Button>
          </ColorPicker>
        </div>
      </StyleRow>
      <StyleRow label="填充">
        <Select showSearch optionFilterProp="label" aria-label="属性填充色" size="small"
          notFoundContent="暂无可用选项" value={style.fill} options={reportCellFillOptions}
          onChange={(fill: ReportCellStyle['fill']) => onStyleChange({ fill })} />
      </StyleRow>
      <StyleRow label="边框">
        <Select showSearch optionFilterProp="label" aria-label="属性边框" size="small"
          notFoundContent="暂无可用选项" value={style.border} options={reportCellBorderOptions}
          onChange={(border: ReportCellStyle['border']) => onStyleChange({ border })} />
      </StyleRow>
      <Collapse size="small" ghost items={[{
        key: 'sides', label: '单独设置四边', children: (['Top', 'Right', 'Bottom', 'Left'] as const).map((side, index) => {
          const label = ['上', '右', '下', '左'][index];
          return <StyleRow label={label} key={side}>
            <Select showSearch optionFilterProp="label" notFoundContent="暂无可用选项" aria-label={`${label}边框`}
              size="small" allowClear value={style[`border${side}`] ?? undefined}
              placeholder="继承边框" options={reportCellBorderOptions}
              onChange={(border: ReportCellStyle['border']) => onStyleChange({ [`border${side}`]: border ?? null })} />
          </StyleRow>;
        })
      }]} />
      <StyleRow label="数字">
        <Input aria-label="数字格式" size="small" value={numberFormat} placeholder="例如 #,##0.00"
          onChange={event => setNumberFormat(event.target.value)}
          onPressEnter={event => event.currentTarget.blur()} onBlur={() => commitFormat('numberFormat')} />
      </StyleRow>
      <StyleRow label="日期">
        <Input aria-label="日期格式" size="small" value={dateFormat} placeholder="例如 yyyy-MM-dd"
          onChange={event => setDateFormat(event.target.value)}
          onPressEnter={event => event.currentTarget.blur()} onBlur={() => commitFormat('dateFormat')} />
      </StyleRow>
      {formatError && <Alert type="error" showIcon message={formatError} />}
      <div className="report-style-visibility">显示单元格<Switch aria-label="显示单元格" size="small"
        checked={style.visible} onChange={visible => onStyleChange({ visible })} /></div>
    </section>
  );
}

function StyleRow({ label, children }: { label: string; children: ReactNode }) {
  return <div className="report-style-row"><span className="report-style-label">{label}</span>{children}</div>;
}

const DATE_TIME_TOKENS = new Set(['H', 'HH', 'h', 'hh', 'K', 'KK', 'k', 'kk', 'm', 'mm', 's', 'ss']);

function validateFormat(value: string): string | undefined {
  if (value.length > 128) return '格式最多可包含 128 个字符。';
  if (value.includes('<') || value.includes('>') || containsUriScheme(value) || /\b(url|expression|var)\s*\(/i.test(value)) {
    return '格式不能包含危险标记；请移除 <、>、URI、url()、expression() 或 var()。';
  }
  return undefined;
}

function containsUriScheme(value: string): boolean {
  for (const match of value.matchAll(/(?<![a-z0-9+.-])([a-z][a-z0-9+.-]*):/gi)) {
    const token = match[1];
    if (token === undefined || !isTimePatternSeparator(value, token, (match.index ?? 0) + match[0].length)) return true;
  }
  return false;
}

function isTimePatternSeparator(value: string, token: string, tokenStart: number): boolean {
  if (!DATE_TIME_TOKENS.has(token)) return false;
  let tokenEnd = tokenStart;
  while (tokenEnd < value.length && /[A-Za-z]/.test(value[tokenEnd] ?? '')) tokenEnd += 1;
  return DATE_TIME_TOKENS.has(value.slice(tokenStart, tokenEnd));
}
