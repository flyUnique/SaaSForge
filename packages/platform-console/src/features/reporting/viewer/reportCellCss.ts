import type { CSSProperties } from 'react';
import type { ReportCellStyle } from '../../../entities/reporting/definitionTypes';

export function reportCellCss(style: ReportCellStyle, gridlines = true): CSSProperties {
  const result: CSSProperties = {};
  if (style.fontSize != null && Number.isInteger(style.fontSize) && style.fontSize >= 8 && style.fontSize <= 48) result.fontSize = `${style.fontSize}pt`;
  if (style.fontColor && /^#[0-9a-f]{6}$/i.test(style.fontColor)) result.color = style.fontColor;
  for (const side of ['Top', 'Right', 'Bottom', 'Left'] as const) {
    const explicit = style[`border${side}`];
    if (explicit == null && (gridlines || (style.border && style.border !== 'NONE'))) continue;
    const value = explicit ?? style.border ?? 'NONE';
    result[`border${side}`] = value === 'NONE' ? '0 none' : `${{ THIN: 1, MEDIUM: 2, THICK: 3 }[value]}px solid #8c8c8c`;
  }
  return result;
}
