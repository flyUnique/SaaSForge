import { act, cleanup, fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { DesignProvider } from '../../../shared/design/DesignProvider';
import { ContractInstancePanel } from './ContractInstancePanel';

const api = vi.hoisted(() => ({
  listContractInstances: vi.fn(), getContractInstance: vi.fn(), getLatestEsignFlowByBusinessRef: vi.fn(),
  startContractSigning: vi.fn(), cancelContractInstance: vi.fn(), retryContractGeneration: vi.fn()
}));
vi.mock('../../../shared/api/contractApi', () => api);
vi.mock('../../permissions/usePermission', () => ({ usePermissionRequirement: () => true }));

const row = { id: '9007199254740993', versionNo: '7', status: 'GENERATED', contractNo: 'C-25', bizType: 'Order',
  bizId: '55', updatedAt: '2026-10-10 10:00:00', signingEntitySnapshot: {}, signerSnapshot: [] };
const result = { items: [row], total: 1, pageNo: 1, pageSize: 20, totalPages: 1, hasNext: false };
function open() { return render(<DesignProvider><ContractInstancePanel /></DesignProvider>); }

beforeEach(() => {
  vi.resetAllMocks();
  api.listContractInstances.mockResolvedValue(result);
});
afterEach(() => {
  cleanup();
  vi.unstubAllGlobals();
});

describe('ContractInstancePanel', () => {
  it.each([320, 390])('exposes the contract card and keyboard scrolling after switching to a table at %i px', async width => {
    vi.stubGlobal('innerWidth', width);
    open();
    expect(await screen.findByText('已生成')).toBeVisible();
    const table = screen.getByRole('region', { name: '合同实例列表' });
    const card = within(table).getByRole('article', { name: /C-25/ });
    expect(within(card).getByRole('button', { name: '查看合同 C-25' })).toBeEnabled();
    fireEvent.click(within(table).getByRole('button', { name: '切换为表格视图' }));
    const scroll = within(table).getByRole('group', { name: /左右方向键/ });
    expect(scroll).toHaveAttribute('tabindex', '0');
    fireEvent.keyDown(scroll, { key: 'ArrowRight' });
    expect(scroll.scrollLeft).toBeGreaterThan(0);
  });

  it('retries a failed list and clears the actual filter query', async () => {
    api.listContractInstances.mockRejectedValueOnce(new Error('读取失败'));
    open();
    fireEvent.click(await screen.findByRole('button', { name: /重\s*试/ }));
    expect(await screen.findByText('C-25')).toBeVisible();
    fireEvent.change(screen.getByLabelText('合同编号'), { target: { value: 'C-25' } });
    fireEvent.click(screen.getByRole('button', { name: /查\s*询/ }));
    await waitFor(() => expect(api.listContractInstances).toHaveBeenLastCalledWith(expect.objectContaining({ contractNo: 'C-25' })));
    fireEvent.click(screen.getByRole('button', { name: /重\s*置/ }));
    await waitFor(() => expect(api.listContractInstances).toHaveBeenLastCalledWith({ pageNo: 1, pageSize: 20 }));
    expect(screen.getByLabelText('合同编号')).toHaveValue('');
  });

  it.each([
    ['发起签署', '确认发起签署', 'startContractSigning', 'SIGNING', '签署中'],
    ['取消合同', '确认取消合同', 'cancelContractInstance', 'CANCELLED', '已取消']
  ] as const)('requires confirmation and locks concurrent %s submissions', async (label, confirm, action, status, localized) => {
    let finish!: () => void;
    api[action].mockReturnValueOnce(new Promise(resolve => { finish = () => resolve({ ...row, status, versionNo: '8' }); }));
    open();
    fireEvent.click(await screen.findByRole('button', { name: label }));
    expect(api[action]).not.toHaveBeenCalled();
    fireEvent.click(await screen.findByRole('button', { name: '暂不操作' }));
    await waitFor(() => expect(screen.queryByRole('dialog')).toBeNull());
    expect(api[action]).not.toHaveBeenCalled();
    fireEvent.click(screen.getByRole('button', { name: label }));
    const submit = await screen.findByRole('button', { name: confirm });
    fireEvent.click(submit);
    fireEvent.click(submit);
    await waitFor(() => expect(api[action]).toHaveBeenCalledOnce());
    expect(api[action]).toHaveBeenCalledWith(row.id, row.versionNo);
    await act(async () => finish());
    expect(await screen.findByText(localized)).toBeVisible();
  });

  it('keeps an uncertain outcome visible and does not retry a write in the confirmation', async () => {
    api.startContractSigning.mockRejectedValueOnce(new Error('网络超时'));
    open();
    fireEvent.click(await screen.findByRole('button', { name: '发起签署' }));
    fireEvent.click(await screen.findByRole('button', { name: '确认发起签署' }));
    await waitFor(() => expect(screen.getByText(/网络超时.*刷新/)).toBeVisible());
    expect(screen.getByRole('button', { name: '确认发起签署' })).toBeDisabled();
    fireEvent.click(screen.getByRole('button', { name: '暂不操作' }));
    await waitFor(() => expect(api.listContractInstances).toHaveBeenCalledTimes(2));
    expect(api.startContractSigning).toHaveBeenCalledOnce();
  });

  it('preserves contract details after a flow failure and retries without claiming no flow exists', async () => {
    api.getContractInstance.mockResolvedValue(row);
    api.getLatestEsignFlowByBusinessRef.mockRejectedValueOnce(new Error('签署查询异常'))
      .mockResolvedValueOnce({ status: 'SIGN_URL_READY', signMode: 'PARALLEL', signers: [] });
    open();
    fireEvent.click(await screen.findByRole('button', { name: '查看合同 C-25' }));
    expect(await screen.findByText('签署查询异常')).toBeInTheDocument();
    expect(screen.getByText('签署主体')).toBeInTheDocument();
    expect(screen.queryByText(/尚未创建 eSign/)).toBeNull();
    fireEvent.click(screen.getByRole('button', { name: '重试签署流程' }));
    expect(await screen.findByText('签署链接已就绪')).toBeVisible();
  });

  it('disposes an unanswered confirmation when the contract panel closes', async () => {
    const view = open();
    fireEvent.click(await screen.findByRole('button', { name: '取消合同' }));
    expect(await screen.findByRole('button', { name: '确认取消合同' })).toBeEnabled();
    view.rerender(<DesignProvider><div>其他页面</div></DesignProvider>);
    await waitFor(() => expect(screen.queryByRole('dialog')).toBeNull());
    expect(api.cancelContractInstance).not.toHaveBeenCalled();
  });

  it('does not reopen a closed detail or fetch its signing flow when a late read completes', async () => {
    let finish!: () => void;
    api.getContractInstance.mockReturnValueOnce(new Promise(resolve => { finish = () => resolve(row); }));
    open();
    fireEvent.click(await screen.findByRole('button', { name: '查看合同 C-25' }));
    const dialog = await screen.findByRole('dialog');
    fireEvent.click(within(dialog).getAllByRole('button', { name: /Close|关\s*闭/i })[0]);
    await act(async () => finish());
    await waitFor(() => expect(screen.queryByRole('dialog')).toBeNull());
    expect(api.getLatestEsignFlowByBusinessRef).not.toHaveBeenCalled();
  });
});
