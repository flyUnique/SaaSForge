import { DownOutlined, SearchOutlined, UpOutlined } from '@ant-design/icons';
import { Button, Input, Tooltip, type InputRef } from 'antd';
import { useDeferredValue, useEffect, useMemo, useRef, useState } from 'react';

import { formatReportScalar } from './formatReportScalar';
import type { ProjectedSheet } from './snapshotWorkbookProjection';

export type WorkbookMatch = { rowIndex: number; columnIndex: number };

function findCells(sheet: ProjectedSheet | undefined, query: string) {
  const matches: WorkbookMatch[] = [];
  if (!sheet || !query) return matches;
  sheet.rows.forEach((row, rowIndex) => {
    for (const cell of row.cells) {
      if (cell.style.visible === false || !cell.value) continue;
      if (formatReportScalar(cell.value, cell.style).text.toLowerCase().includes(query)) {
        matches.push({ rowIndex, columnIndex: cell.columnIndex });
      }
    }
  });
  return matches;
}

export function useWorkbookSearch(sheet: ProjectedSheet | undefined, sheetId = sheet?.sheetKey) {
  const input = useRef<InputRef>(null);
  const [text, setText] = useState('');
  const [cursor, setCursor] = useState(0);
  const query = useDeferredValue(text.trim().toLowerCase());
  const matches = useMemo(() => findCells(sheet, query), [sheet, query]);
  // Enter is also a new seek when there is just one result and the user
  // has scrolled away. Keep the same match object on ordinary rerenders.
  const { current, match } = useMemo(() => {
    const count = matches.length;
    if (!count) return { current: 0, match: undefined };
    const current = ((cursor % count) + count) % count;
    return { current, match: { ...matches[current] } };
  }, [cursor, matches]);

  useEffect(() => { setCursor(0); setText(''); }, [sheetId]);

  function move(direction: number) {
    if (matches.length) setCursor(index => index + direction);
  }

  const controls = sheet && sheet.rows.length > 0 && <div role="search" className="workbook-search" aria-label="工作表内查找">
    <Input ref={input} allowClear prefix={<SearchOutlined aria-hidden />} value={text}
      aria-label="查找当前页单元格" placeholder="查找当前页内容"
      onChange={event => { setText(event.target.value); setCursor(0); }}
      onKeyDown={event => {
        if (event.nativeEvent.isComposing) return;
        if (event.key === 'Enter') {
          event.preventDefault();
          move(event.shiftKey ? -1 : 1);
        } else if (event.key === 'Escape' && text) {
          event.stopPropagation();
          setText('');
        }
      }} />
    {query && <>
      <span role="status">{matches.length ? `${current + 1} / ${matches.length}` : '无匹配'}</span>
      <Tooltip title="上一个 (Shift + Enter)">
        <Button aria-label="上一个匹配" icon={<UpOutlined />} disabled={matches.length < 2} onClick={() => move(-1)} />
      </Tooltip>
      <Tooltip title="下一个 (Enter)">
        <Button aria-label="下一个匹配" icon={<DownOutlined />} disabled={matches.length < 2} onClick={() => move(1)} />
      </Tooltip>
    </>}
  </div>;

  return { input, match, controls };
}
