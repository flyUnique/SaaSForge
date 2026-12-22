import { cleanup, fireEvent, render, screen } from '@testing-library/react';
import { afterEach, describe, expect, it, vi } from 'vitest';

import { CreateWizardShell } from './CreateWizardShell';

describe('CreateWizardShell', () => {
  afterEach(cleanup);
  it('renders the current step, error, and footer actions', () => {
    const onNext = vi.fn();
    const onSkip = vi.fn();
    const onClose = vi.fn();
    render(
      <CreateWizardShell
        title="创建 Agent"
        open
        steps={['基本信息', '模型与指令', '绑定 Alias']}
        current={2}
        error="Release 已创建，Alias 保存失败"
        showSkip
        skipText="跳过"
        finishText="完成"
        onClose={onClose}
        onBack={vi.fn()}
        onNext={onNext}
        onSkip={onSkip}
      >
        <div>alias-body</div>
      </CreateWizardShell>
    );

    expect(screen.getByText('创建 Agent')).toBeInTheDocument();
    expect(screen.getByText('alias-body')).toBeInTheDocument();
    expect(screen.getByText('Release 已创建，Alias 保存失败')).toBeInTheDocument();
    fireEvent.click(screen.getByRole('button', { name: '完成' }));
    fireEvent.click(screen.getByRole('button', { name: '跳过' }));
    expect(onNext).toHaveBeenCalledTimes(1);
    expect(onSkip).toHaveBeenCalledTimes(1);
  });
  it('does not dismiss a wizard while its mutation is in flight', () => {
    render(<CreateWizardShell title="创建" open steps={['保存']} current={0} submitting onClose={vi.fn()} onNext={vi.fn()}><div>正在保存</div></CreateWizardShell>);
    expect(screen.getByRole('button', { name: '取消' })).toBeDisabled();
    expect(screen.queryByRole('button', { name: '关闭' })).not.toBeInTheDocument();
  });

});
