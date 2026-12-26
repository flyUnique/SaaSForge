import { cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { App } from 'antd';
import { afterEach, describe, expect, it, vi } from 'vitest';
import { SandboxInteractionPanel } from './SandboxInteractionPanel';
const api = vi.hoisted(() => ({
  startSandboxProcess: vi.fn(),
  sandboxProcessAction: vi.fn(),
  sandboxFileAction: vi.fn(),
  sandboxPortAction: vi.fn(),
  getSandboxOperationResult: vi.fn()
}));
vi.mock('../../shared/api/sandboxApi', () => api);

describe('sandbox interactive console', () => {
  afterEach(() => {
    cleanup();
    vi.clearAllMocks();
  });
  it.each(['TERMINATED', 'EXPIRED', 'FAILED'] as const)(
    'guides %s instances to a new sandbox without suggesting recovery',
    (status) => {
      render(<App><SandboxInteractionPanel sandboxId="7001" active canExecute={false}
        status={status} onOperation={() => {}} /></App>);

      expect(screen.getByRole('alert')).toHaveTextContent(/新建实例/);
      expect(screen.getByRole('alert')).toHaveTextContent(/历史操作结果仍可查看/);
      expect(screen.getByRole('alert')).not.toHaveTextContent(/请先恢复|等待/);
      expect(screen.getByRole('button', { name: '启动进程' })).toBeDisabled();
    }
  );

  it('suggests recovery only for a paused instance', () => {
    render(<App><SandboxInteractionPanel sandboxId="7001" active canExecute={false}
      status="PAUSED" onOperation={() => {}} /></App>);

    expect(screen.getByRole('alert')).toHaveTextContent(/已暂停.*恢复/);
    expect(screen.getByRole('alert')).not.toHaveTextContent(/等待|新建实例/);
    expect(screen.getByRole('button', { name: '启动进程' })).toBeDisabled();
  });

  it.each(['REQUESTED', 'PROVISIONING', 'PAUSING', 'RESUMING', 'ROTATING', 'TERMINATING'] as const)(
    'suggests waiting for %s without promising that it will become ready',
    (status) => {
      render(<App><SandboxInteractionPanel sandboxId="7001" active canExecute={false}
        status={status} onOperation={() => {}} /></App>);

      expect(screen.getByRole('alert')).toHaveTextContent(/请等待状态更新/);
      expect(screen.getByRole('alert')).not.toHaveTextContent(/请先恢复|实例就绪/);
      expect(screen.getByRole('button', { name: '启动进程' })).toBeDisabled();
    }
  );

  it('keeps an unknown non-executable state neutral instead of recommending recovery', () => {
    render(<App><SandboxInteractionPanel sandboxId="7001" active canExecute={false}
      onOperation={() => {}} /></App>);

    expect(screen.getByRole('alert')).toHaveTextContent(/历史操作结果仍可查看/);
    expect(screen.getByRole('alert')).not.toHaveTextContent(/恢复|等待/);
  });

  it('removes the status notice when a resumed instance can execute again', () => {
    const { rerender } = render(<App><SandboxInteractionPanel sandboxId="7001" active canExecute={false}
      status="PAUSED" onOperation={() => {}} /></App>);
    expect(screen.getByRole('button', { name: '启动进程' })).toBeDisabled();

    rerender(<App><SandboxInteractionPanel sandboxId="7001" active canExecute
      status="RUNNING" onOperation={() => {}} /></App>);

    expect(screen.queryByRole('alert')).not.toBeInTheDocument();
    expect(screen.getByRole('button', { name: '启动进程' })).toBeEnabled();
  });

  it('explains permanent output truncation instead of promising missing bytes later', async () => {
    api.sandboxProcessAction.mockResolvedValue({ operationId: '9030' });
    api.getSandboxOperationResult.mockResolvedValue({
      operation: { operationId: '9030', status: 'SUCCEEDED' },
      result: {
        payloadKind: 'PROCESS_ATTACHMENT',
        payload: {
          stdoutBase64: btoa('kept'),
          stderrBase64: '',
          nextCursor: '4:0',
          eof: true,
          truncated: true,
          gap: false
        }
      }
    });
    render(
      <App>
        <SandboxInteractionPanel
          sandboxId="7001"
          active
          onOperation={() => {}}
        />
      </App>
    );
    const user = userEvent.setup();
    await user.type(screen.getByLabelText('进程 ID'), '8001');
    await user.click(screen.getByRole('button', { name: '读取输出' }));
    expect(await screen.findByText(/达到上限并永久截断/)).toBeInTheDocument();
    expect(screen.getByLabelText('标准输出')).toHaveTextContent('kept');
  });
  it('submits executable and argument array without shell concatenation', async () => {
    api.startSandboxProcess.mockResolvedValue({
      processId: '8001',
      operationId: '9001'
    });
    api.getSandboxOperationResult.mockResolvedValue({
      operation: { operationId: '9001', status: 'SUCCEEDED' },
      result: { payloadKind: 'PROCESS', payload: {} }
    });
    render(
      <App>
        <SandboxInteractionPanel
          sandboxId="7001"
          active
          onOperation={() => {}}
        />
      </App>
    );
    const user = userEvent.setup();
    await user.type(screen.getByLabelText('可执行程序'), '/bin/echo');
    await user.type(
      screen.getByLabelText('参数（每行一个）'),
      'hello world\n$(touch nope)'
    );
    await user.click(screen.getByRole('button', { name: '启动进程' }));
    await waitFor(() =>
      expect(api.startSandboxProcess).toHaveBeenCalledWith(
        '7001',
        expect.objectContaining({
          executable: '/bin/echo',
          args: ['hello world', '$(touch nope)'],
          cwd: '.'
        })
      )
    );
    expect(await screen.findByText('当前进程：8001')).toBeInTheDocument();
  });

  it('does not turn a partial file preview into full replacement content', async () => {
    api.sandboxFileAction.mockResolvedValue({ operationId: '9020' });
    api.getSandboxOperationResult.mockResolvedValue({
      operation: { operationId: '9020', status: 'SUCCEEDED' },
      result: {
        payloadKind: 'FILE_READ',
        payload: { bytesBase64: btoa('partial'), offset: '0', eof: false }
      }
    });
    render(
      <App>
        <SandboxInteractionPanel
          sandboxId="7001"
          active
          onOperation={() => {}}
        />
      </App>
    );
    const user = userEvent.setup();
    await user.click(screen.getByRole('tab', { name: '文件' }));
    expect(screen.getByLabelText('文件路径')).toHaveValue('.');
    await user.click(screen.getByLabelText('文件操作'));
    await user.click(screen.getByText('读取文件'));
    fireEvent.change(screen.getByLabelText('文件路径'), { target: { value: 'partial.txt' } });
    await user.click(screen.getByRole('button', { name: '执行文件操作' }));
    expect(await screen.findByText(/仅为文件分块预览/)).toBeInTheDocument();
    expect(screen.getByLabelText('文件编辑内容')).toHaveValue('');
    expect(screen.getByLabelText('文件结果')).toHaveTextContent('partial');
  });

  it('shows proxied HTML as inert response text', async () => {
    api.sandboxPortAction.mockResolvedValue({ operationId: '9010' });
    api.getSandboxOperationResult.mockResolvedValue({
      operation: { operationId: '9010', status: 'SUCCEEDED' },
      result: {
        payloadKind: 'PORT_HTTP',
        payload: {
          statusCode: 200,
          headers: { 'content-type': 'text/html' },
          bodyBase64: 'PGIxPmhlbGxvPC9iMT4='
        }
      }
    });
    const { container } = render(
      <App>
        <SandboxInteractionPanel
          sandboxId="7001"
          active
          onOperation={() => {}}
        />
      </App>
    );
    const user = userEvent.setup();
    await user.click(screen.getByRole('tab', { name: '端口访问' }));
    await user.type(screen.getByLabelText('端口租约 ID'), 'lease-one');
    await user.click(screen.getByRole('button', { name: '访问端口' }));
    expect(await screen.findByText('<b1>hello</b1>')).toBeInTheDocument();
    expect(container.querySelector('b1')).toBeNull();
  });

  it('exposes an HTTP port using the canonical backend protocol and selects its lease', async () => {
    api.sandboxPortAction.mockResolvedValue({ operationId: '9011' });
    api.getSandboxOperationResult.mockResolvedValue({
      operation: { operationId: '9011', status: 'SUCCEEDED' },
      result: { payloadKind: 'PORT_LEASE', payload: { leaseId: 'lease-http' } }
    });
    render(<App><SandboxInteractionPanel sandboxId="7001" active onOperation={() => {}} /></App>);
    const user = userEvent.setup();
    await user.click(screen.getByRole('tab', { name: '端口访问' }));
    await user.click(screen.getByRole('button', { name: '暴露端口' }));
    await waitFor(() => expect(api.sandboxPortAction).toHaveBeenCalledWith('7001', expect.objectContaining({
      action: 'EXPOSE', protocol: 'http', port: 8080
    })));
    await waitFor(() => expect(screen.getByLabelText('端口租约 ID')).toHaveValue('lease-http'));
  });

  it('validates the selected process and byte limits before offering any command', async () => {
    render(<App><SandboxInteractionPanel sandboxId="7001" active onOperation={() => {}} /></App>);
    const id = screen.getByLabelText('进程 ID');
    const offset = screen.getByLabelText('输入字节偏移');
    const input = screen.getByLabelText('标准输入');
    const send = screen.getByRole('button', { name: '发送输入' });
    await userEvent.click(screen.getByRole('switch', { name: '交互终端' }));
    for (const value of ['0', 'xyz', '9223372036854775808']) {
      fireEvent.change(id, { target: { value } });
      expect(id).toHaveAttribute('aria-invalid', 'true');
      for (const name of ['读取输出', '检查进程', '终止进程', '调整终端', '关闭输入', '中断进程']) {
        expect(screen.getByRole('button', { name })).toBeDisabled();
      }
    }
    fireEvent.change(id, { target: { value: '9223372036854775807' } });
    fireEvent.change(input, { target: { value: '字'.repeat(21845) + 'a' } });
    expect(send).toBeEnabled();
    fireEvent.change(input, { target: { value: '字'.repeat(21846) } });
    expect(send).toBeDisabled();
    expect(input).toHaveAttribute('aria-invalid', 'true');
    fireEvent.change(input, { target: { value: '你好' } });
    fireEvent.change(offset, { target: { value: '9223372036854775808' } });
    expect(send).toBeDisabled();
    expect(offset).toHaveAttribute('aria-invalid', 'true');
    fireEvent.change(offset, { target: { value: '0' } });
    expect(send).toBeEnabled();
    expect(api.sandboxProcessAction).not.toHaveBeenCalled();
  });

  it('updates terminal controls immediately and resets input offsets for another process', async () => {
    render(
      <App>
        <SandboxInteractionPanel
          sandboxId="7001"
          active
          onOperation={() => {}}
        />
      </App>
    );
    const user = userEvent.setup();
    await user.type(screen.getByLabelText('进程 ID'), '8001');
    const resize = screen.getByRole('button', { name: '调整终端' });
    expect(resize).toBeDisabled();
    await user.click(screen.getByRole('switch', { name: '交互终端' }));
    expect(resize).toBeEnabled();
    await user.clear(screen.getByLabelText('输入字节偏移'));
    await user.type(screen.getByLabelText('输入字节偏移'), '123');
    await user.type(screen.getByLabelText('标准输入'), 'pending input');
    await user.clear(screen.getByLabelText('进程 ID'));
    await user.type(screen.getByLabelText('进程 ID'), '8002');
    expect(screen.getByLabelText('输入字节偏移')).toHaveValue('0');
    expect(screen.getByLabelText('标准输入')).toHaveValue('');
  });
});
