import { cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { App as AntdApp } from 'antd';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { AiUseCaseCreationAction } from './AiUseCaseCreationAction';

const api = vi.hoisted(() => ({ createAiUseCase: vi.fn() }));
vi.mock('../../shared/api/aiUseCaseApi', () => api);
const profile = { code: 'registered', providerCode: 'provider', modelName: 'Model', inputModalities: ['TEXT'] as Array<'TEXT'>,
  maxInputTokens: 8000, maxOutputTokens: 2000 };
const detail = { useCaseCode: 'brand-new', sharedTemplates: [], tenantTemplates: [] };
function show(props = {}) {
  const onCreated = vi.fn();
  render(<AntdApp><AiUseCaseCreationAction profiles={[profile]} loading={false} canWrite canCreateApp
    onCreated={onCreated} {...props} /></AntdApp>);
  return onCreated;
}
async function fill() {
  await userEvent.click(screen.getByRole('button', { name: /新建用例/ }));
  fireEvent.change(screen.getByLabelText('用例编码'), { target: { value: 'brand-new' } });
  await userEvent.click(screen.getByRole('combobox', { name: '选择模型' }));
  await userEvent.click(await screen.findByText('Model · registered', { selector: '.ant-select-item-option-content' }));
  fireEvent.change(screen.getByLabelText('系统提示词'), { target: { value: 'System {{name}}' } });
  fireEvent.change(screen.getByLabelText('用户提示词'), { target: { value: 'Input {{name}}' } });
  fireEvent.change(screen.getByLabelText('temperature'), { target: { value: '0.123456789012345678' } });
}
describe('AI ordinary first creation action', () => {
  beforeEach(() => { api.createAiUseCase.mockResolvedValue(detail); });
  afterEach(() => { cleanup(); vi.clearAllMocks(); });
  it('associates one required message with the model picker until a registered model is selected', async () => {
    show();
    await userEvent.click(screen.getByRole('button', { name: /新建用例/ }));
    await userEvent.click(screen.getByRole('button', { name: '创建草稿' }));
    const model = screen.getByRole('combobox', { name: '选择模型' });
    await screen.findByText('请选择已注册模型');
    expect(model).toHaveAttribute('aria-required', 'true');
    expect(model).toHaveAttribute('aria-invalid', 'true');
    expect(model).toHaveAccessibleDescription('请选择已注册模型');
    await userEvent.click(model);
    await userEvent.click(await screen.findByText('Model · registered', { selector: '.ant-select-item-option-content' }));
    await waitFor(() => expect(model).not.toHaveAttribute('aria-invalid', 'true'));
    expect(model).not.toHaveAttribute('aria-describedby');
    expect(api.createAiUseCase).not.toHaveBeenCalled();
  });
  it('creates a first tenant draft and returns it to ordinary editing', async () => {
    const onCreated = show(); await fill(); await userEvent.click(screen.getByRole('button', { name: '创建草稿' }));
    await waitFor(() => expect(api.createAiUseCase).toHaveBeenCalledWith(expect.objectContaining({ ownerScope: 'TENANT', useCaseCode: 'brand-new',
      modelProfileCode: 'registered', systemPromptTemplate: 'System {{name}}', userPromptTemplate: 'Input {{name}}',
      variableSchemaJson: '{}', outputJsonSchema: '{}', temperature: '0.123456789012345678', maxOutputTokens: 200 })));
    expect(onCreated).toHaveBeenCalledWith(detail, 'TENANT');
    expect(screen.queryByRole('dialog', { name: '新建 AI 用例' })).not.toBeInTheDocument();
  });
  it('allows administrative authors to explicitly create App shared configuration', async () => {
    const onCreated = show(); await fill(); await userEvent.click(screen.getByLabelText('作用域'));
    await userEvent.click(await screen.findByText('App 共享', { selector: '.ant-select-item-option-content' }));
    await userEvent.click(screen.getByRole('button', { name: '创建草稿' }));
    await waitFor(() => expect(onCreated).toHaveBeenCalledWith(detail, 'APP'));
  });
  it('keeps input on failure and suppresses repeated submission while pending', async () => {
    let reject!: (failure: Error) => void;
    api.createAiUseCase.mockReturnValue(new Promise((_, fail) => { reject = fail; }));
    show(); await fill(); const submit = screen.getByRole('button', { name: '创建草稿' });
    await userEvent.dblClick(submit); await waitFor(() => expect(api.createAiUseCase).toHaveBeenCalledTimes(1));
    expect(screen.getByRole('button', { name: /^关\s*闭$/ })).toBeDisabled();
    reject(new Error('duplicate')); expect(await screen.findByText('duplicate')).toBeInTheDocument();
    expect(screen.getByLabelText('用例编码')).toHaveValue('brand-new');
    expect(screen.getByLabelText('系统提示词')).toHaveValue('System {{name}}');
  });
  it('does not offer App ownership outside administrative scope or writes without permission', async () => {
    show({ canCreateApp: false }); await fill(); await userEvent.click(screen.getByLabelText('作用域'));
    expect(screen.queryByText('App 共享', { selector: '.ant-select-item-option-content' })).not.toBeInTheDocument();
    cleanup(); show({ canWrite: false }); expect(screen.queryByRole('button', { name: /新建用例/ })).not.toBeInTheDocument();
  });
  it('blocks unknown model catalogs and invalid JSON schemas before creating', async () => {
    show(); await fill(); fireEvent.change(screen.getByLabelText('变量 Schema JSON'), { target: { value: '[]' } });
    await userEvent.click(screen.getByRole('button', { name: '创建草稿' }));
    expect(await screen.findByText('请输入 JSON 对象')).toBeInTheDocument(); expect(api.createAiUseCase).not.toHaveBeenCalled();
    cleanup(); show({ profiles: [], catalogError: 'catalog unavailable' });
    await userEvent.click(screen.getByRole('button', { name: /新建用例/ }));
    expect(screen.getByRole('button', { name: '创建草稿' })).toBeDisabled();
  });
});
