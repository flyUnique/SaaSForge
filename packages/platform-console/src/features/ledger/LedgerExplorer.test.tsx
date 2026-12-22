import { act, fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import { describe, expect, it, vi } from 'vitest';
import { LedgerExplorer } from './LedgerExplorer';
import type { LedgerGateway, LedgerPage } from './types';
import { definition, lineage, page } from './ledgerFixtures.test-support';

function gateway(): LedgerGateway {
  return { catalog: vi.fn().mockResolvedValue([definition]), query: vi.fn().mockResolvedValue(page()), view: vi.fn().mockResolvedValue(page()), drill: vi.fn(), lineage: vi.fn().mockResolvedValue(lineage) };
}
async function query() { fireEvent.click(await screen.findByRole('button', { name: '查询台账' })); }

describe('LedgerExplorer', () => {
  it('renders an empty catalog without submitting a query', async () => {
    const api = gateway(); vi.mocked(api.catalog).mockResolvedValue([]);
    render(<LedgerExplorer gateway={api} />);
    expect(await screen.findByText('暂无可用台账')).toBeInTheDocument();
    expect(api.query).not.toHaveBeenCalled();
  });

  it('retains decimal precision and renders null/mixed-unit totals without adding amounts', async () => {
    render(<LedgerExplorer gateway={gateway()} />); await query();
    expect(await screen.findByText('9007199254740993.123456789')).toBeInTheDocument();
    const table = screen.getByRole('table');
    expect(within(table).getAllByText('—').length).toBeGreaterThan(0);
    expect(within(table).getByText('合计')).toBeInTheDocument();
    expect(screen.getByText('不同单位的金额不合并；无可用合计时显示 —。')).toBeInTheDocument();
  });


  it('preserves the current grouping column when the result is empty', async () => {
    const api = gateway(); vi.mocked(api.query).mockResolvedValue(page({ rows: [], total: '0' }));
    render(<LedgerExplorer gateway={api} />); await query();
    expect(await screen.findByText('当前条件下暂无数据')).toBeInTheDocument();
    expect(screen.getByRole('columnheader', { name: '币种' })).toBeInTheDocument();
    expect(screen.getByRole('button', { name: '下一页' })).toBeDisabled();
  });

  it('can retry catalog loading and ignores a replaced gateway catalog response', async () => {
    const old = gateway(); let finish!: (value: typeof definition[]) => void;
    vi.mocked(old.catalog).mockImplementation(() => new Promise<typeof definition[]>(resolve => { finish = resolve; }));
    const view = render(<LedgerExplorer gateway={old} />);
    const next = gateway(); vi.mocked(next.catalog).mockRejectedValueOnce(new Error('unavailable')).mockResolvedValueOnce([]);
    view.rerender(<LedgerExplorer gateway={next} />);
    fireEvent.click(await screen.findByRole('button', { name: '重试目录' }));
    expect(await screen.findByText('暂无可用台账')).toBeInTheDocument();
    await act(async () => { finish([definition]); });
    expect(screen.queryByRole('button', { name: '查询台账' })).not.toBeInTheDocument();
  });

  it('keeps required unit grouping and forwards exact typed parameters', async () => {
    const api = gateway(); render(<LedgerExplorer gateway={api} />);
    const input = await screen.findByLabelText('minimum');
    fireEvent.change(input, { target: { value: '9007199254740993.123456789' } });
    expect(screen.getByLabelText('币种')).toBeChecked();
    expect(screen.getByLabelText('币种')).toBeDisabled();
    fireEvent.click(screen.getByLabelText('类别'));
    await query();
    await waitFor(() => expect(api.query).toHaveBeenCalledTimes(1));
    expect(vi.mocked(api.query).mock.calls[0]).toEqual(['sample', expect.objectContaining({ version: '1', groupBy: ['currency'], parameters: { minimum: { type: 'NUMBER', value: '9007199254740993.123456789' } } })]);
  });


  it('restores unit dimensions when enabling grouping from direct detail mode', async () => {
    const api = gateway(); render(<LedgerExplorer gateway={api} />);
    fireEvent.click(await screen.findByRole('button', { name: '直接查看明细' }));
    await query(); await waitFor(() => expect(api.query).toHaveBeenCalledTimes(1));
    expect(vi.mocked(api.query).mock.calls[0][1].groupBy).toEqual([]);
    fireEvent.click(screen.getByLabelText('类别'));
    await query(); await waitFor(() => expect(api.query).toHaveBeenCalledTimes(2));
    expect(vi.mocked(api.query).mock.calls[1][1].groupBy).toEqual(['currency', 'category']);
  });

  it('initializes NULL parameter declarations with an explicit null value', async () => {
    const api = gateway(); vi.mocked(api.catalog).mockResolvedValue([{ ...definition, parameters: [{ key: 'empty', type: 'NULL' }] }]);
    render(<LedgerExplorer gateway={api} />); await query();
    await waitFor(() => expect(api.query).toHaveBeenCalledTimes(1));
    expect(vi.mocked(api.query).mock.calls[0][1].parameters).toEqual({ empty: { type: 'NULL' } });
  });

  it('rejects malformed decimals before querying', async () => {
    const api = gateway(); render(<LedgerExplorer gateway={api} />);
    fireEvent.change(await screen.findByLabelText('minimum'), { target: { value: '1,234' } });
    await query(); expect(await screen.findByText('minimum：请输入有效数字')).toBeInTheDocument();
    expect(api.query).not.toHaveBeenCalled();
  });

  it('reuses the exact uncertain query and idempotency key for retry', async () => {
    const api = gateway(); vi.mocked(api.query).mockRejectedValueOnce(new Error('disconnected'));
    render(<LedgerExplorer gateway={api} />); await query();
    fireEvent.click(await screen.findByRole('button', { name: '重试查询' }));
    expect(await screen.findByText('HKD')).toBeInTheDocument();
    const calls = vi.mocked(api.query).mock.calls;
    expect(calls[0][1].idempotencyKey).toBeTruthy(); expect(calls[1]).toEqual(calls[0]);
    await query(); await waitFor(() => expect(api.query).toHaveBeenCalledTimes(3));
    expect(vi.mocked(api.query).mock.calls[2][1].idempotencyKey).not.toBe(calls[0][1].idempotencyKey);
  });

  it('drills, paginates and restores the parent page through breadcrumbs', async () => {
    const api = gateway();
    const child = page({ viewId: 'child', path: [{ type: 'TEXT', value: 'HKD' }], rows: [{ key: 'child-a', values: { category: { type: 'TEXT', value: '服务' } }, metrics: {}, drillable: false, traceable: true }] });
    vi.mocked(api.drill).mockResolvedValue(child);
    vi.mocked(api.view).mockImplementation(async (id, no) => id === 'child' ? { ...child, pageNo: no, rows: [{ ...child.rows[0], key: 'child-b', values: { category: { type: 'TEXT', value: '商品' } } }] } : page());
    render(<LedgerExplorer gateway={api} />); await query();
    fireEvent.click(await screen.findByRole('button', { name: '下钻' }));
    expect(await screen.findByText('服务')).toBeInTheDocument(); expect(api.drill).toHaveBeenCalledWith('90071992547409931', 'row-a');
    fireEvent.click(screen.getByRole('button', { name: '下一页' }));
    expect(await screen.findByText('商品')).toBeInTheDocument(); expect(api.view).toHaveBeenCalledWith('child', 2, 1);
    fireEvent.click(screen.getByRole('button', { name: '全部' }));
    expect(await screen.findByRole('button', { name: '下钻' })).toBeInTheDocument(); expect(api.view).toHaveBeenCalledWith('90071992547409931', 1, 1);
  });

  it('shows authorized lineage in a closable panel and has no file access links', async () => {
    const api = gateway(); vi.mocked(api.query).mockResolvedValue(page({ rows: [{ ...page().rows[0], drillable: false, traceable: true }] }));
    render(<LedgerExplorer gateway={api} />); await query();
    fireEvent.click(await screen.findByRole('button', { name: '查看来源' }));
    expect(await screen.findByText('已核实来源')).toBeInTheDocument(); expect(api.lineage).toHaveBeenCalledWith('90071992547409931', 'row-a');
    expect(within(screen.getByRole('dialog')).queryByRole('link')).not.toBeInTheDocument();
    fireEvent.click(screen.getByRole('button', { name: '关闭来源' }));
    await waitFor(() => expect(screen.queryByRole('dialog')).not.toBeInTheDocument());
  });

  it('hides previous data when filters change and ignores a late query response', async () => {
    const api = gateway(); let finish!: (value: LedgerPage) => void;
    vi.mocked(api.query).mockImplementationOnce(() => new Promise<LedgerPage>(resolve => { finish = resolve; }));
    render(<LedgerExplorer gateway={api} />); await query();
    fireEvent.change(screen.getByLabelText('minimum'), { target: { value: '2' } });
    await act(async () => { finish(page()); });
    expect(screen.queryByText('HKD')).not.toBeInTheDocument();
    await query(); expect(await screen.findByText('HKD')).toBeInTheDocument();
    fireEvent.change(screen.getByLabelText('minimum'), { target: { value: '3' } });
    expect(screen.queryByText('HKD')).not.toBeInTheDocument();
  });

  it('ignores late lineage results after gateway replacement', async () => {
    const old = gateway(); let finish!: (value: typeof lineage) => void;
    vi.mocked(old.query).mockResolvedValue(page({ rows: [{ ...page().rows[0], traceable: true }] }));
    vi.mocked(old.lineage).mockImplementation(() => new Promise<typeof lineage>(resolve => { finish = resolve; }));
    const view = render(<LedgerExplorer gateway={old} />); await query();
    fireEvent.click(await screen.findByRole('button', { name: '查看来源' }));
    const next = gateway(); vi.mocked(next.catalog).mockResolvedValue([]);
    view.rerender(<LedgerExplorer gateway={next} />);
    expect(await screen.findByText('暂无可用台账')).toBeInTheDocument();
    await act(async () => { finish(lineage); });
    expect(screen.queryByText('已核实来源')).not.toBeInTheDocument();
  });
});
