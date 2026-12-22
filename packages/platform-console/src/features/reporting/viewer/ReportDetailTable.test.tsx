import { fireEvent, screen } from '@testing-library/react';
import { expect, it } from 'vitest';
import { renderWithDesign } from '../../../test-support/renderWithDesign';
import { ReportDetailTable } from './ReportDetailTable';

it('scrolls an overflowing report by half a viewport without taking keys from children or shortcuts', () => {
  renderWithDesign(<ReportDetailTable label="汇总表格" schema={['区域']} rows={[
    { values: { 区域: { type: 'TEXT', value: '华北' } } }
  ]} />);
  const table = screen.getByRole('region', { name: '汇总表格' });
  Object.defineProperty(table, 'clientWidth', { value: 268 });
  Object.defineProperty(table, 'scrollWidth', { value: 620, configurable: true });
  table.focus();
  expect(fireEvent.keyDown(table, { key: 'ArrowRight' })).toBe(false);
  expect(table.scrollLeft).toBe(134);
  expect(fireEvent.keyDown(table, { key: 'ArrowLeft', altKey: true })).toBe(true);
  expect(fireEvent.keyDown(screen.getByText('华北'), { key: 'ArrowLeft' })).toBe(true);
  expect(fireEvent.keyDown(table, { key: 'ArrowDown' })).toBe(true);
  expect(table.scrollLeft).toBe(134);
  expect(fireEvent.keyDown(table, { key: 'ArrowLeft' })).toBe(false);
  expect(table.scrollLeft).toBe(0);
  Object.defineProperty(table, 'scrollWidth', { value: 268 });
  expect(fireEvent.keyDown(table, { key: 'ArrowRight' })).toBe(true);
  expect(table.scrollLeft).toBe(0);
});
