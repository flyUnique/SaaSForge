import { cleanup, render, screen } from '@testing-library/react';
import { afterEach, expect, it, vi } from 'vitest';
import { DatePicker, Table } from 'antd';
import dayjs from 'dayjs';
import type { ReactNode } from 'react';
import { AppProviders } from './AppProviders';

vi.mock('../../features/auth/AuthProvider', () => ({ AuthProvider: ({ children }: { children: ReactNode }) => children }));
afterEach(cleanup);

it('uses the same simplified Chinese locale for component copy and application copy', async () => {
  render(<AppProviders><Table columns={[{ title: '名称', dataIndex: 'name' }]} dataSource={[]} pagination={{ total: 60, pageSize: 20, showSizeChanger: true }} /></AppProviders>);
  expect(await screen.findByText('20 条/页')).toBeInTheDocument();
});

it('uses Chinese calendar month and weekday names from the date library', async () => {
  render(<AppProviders><DatePicker open defaultValue={dayjs('2026-10-02')} /></AppProviders>);
  expect(await screen.findByText('10月')).toBeInTheDocument();
  expect(screen.getByText('一')).toBeInTheDocument();
});
