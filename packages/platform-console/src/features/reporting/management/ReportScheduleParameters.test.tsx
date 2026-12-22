import { act, cleanup, fireEvent, screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { afterEach, describe, expect, it, vi } from 'vitest';

import type { ReportVersionDetail } from '../../../entities/reporting/definitionTypes';
import { renderWithDesign } from '../../../test-support/renderWithDesign';
import { createEmptyReportDefinition } from '../resource-center/ReportCreateModal';
import { ReportScheduleDrawer } from './ReportScheduleDrawer';
import { useScheduleParameters, type ScheduleParameterLoader } from './useScheduleParameters';

function version(id: string, field = 'region'): ReportVersionDetail {
  return {
    id: '202', reportDefinitionId: id, revisionNo: 3, versionNo: '2', status: 'PUBLISHED', validation: null,
    createdAt: '', updatedAt: '', definitionContentDigest: 'test',
    definition: { ...createEmptyReportDefinition('汇总'), parameters: [
      { parameterKey: field, valueType: 'TEXT', required: true },
      { parameterKey: 'limit', valueType: 'NUMBER', required: false, defaultValue: { type: 'NUMBER', value: 200 } }
    ] }
  };
}

function Fields({ id, load }: { id: string; load: ScheduleParameterLoader }) {
  const editor = useScheduleParameters({ reportId: id, versionId: '202', load, disabled: false, onEdit: () => undefined });
  return <>{editor.fields}</>;
}

describe('report parameters in the schedule editor', () => {
  afterEach(cleanup);

  it('validates the selected version, focuses the missing value and leaves untouched defaults implicit', async () => {
    const user = userEvent.setup();
    const onSubmit = vi.fn().mockResolvedValue(undefined);
    const load = vi.fn().mockResolvedValue(version('101'));
    renderWithDesign(<ReportScheduleDrawer open reportDefinitionId="101" loadParameters={load} onSubmit={onSubmit} onClose={vi.fn()} />);
    const field = await screen.findByRole('textbox', { name: 'region' });
    expect(screen.getByRole('spinbutton', { name: 'limit' })).toHaveValue('200');
    fireEvent.change(screen.getByLabelText('计划名称'), { target: { value: '每日区域汇总' } });
    const save = screen.getByRole('button', { name: /保\s*存/ });
    await user.click(save);
    await waitFor(() => expect(field).toHaveFocus());
    expect(onSubmit).not.toHaveBeenCalled();
    await user.type(field, '华中');
    await user.click(save);
    await waitFor(() => expect(onSubmit).toHaveBeenCalledWith('101', expect.objectContaining({
      parameters: { region: { type: 'TEXT', value: '华中' } }
    })));
  });

  it('keeps edits scoped to their version and ignores a delayed response for another report', async () => {
    let resolve!: (response: ReportVersionDetail) => void;
    const load = vi.fn<Parameters<ScheduleParameterLoader>, ReturnType<ScheduleParameterLoader>>()
      .mockImplementationOnce(() => new Promise<ReportVersionDetail>(done => { resolve = done; }))
      .mockResolvedValueOnce(version('102', 'city'))
      .mockResolvedValueOnce(version('101'))
      .mockResolvedValueOnce(version('102', 'city'));
    const view = renderWithDesign(<Fields id="101" load={load} />);
    view.rerender(<Fields id="102" load={load} />);
    const city = await screen.findByLabelText('city');
    fireEvent.change(city, { target: { value: '上海' } });
    await act(async () => resolve(version('101')));
    expect(screen.queryByLabelText('region')).toBeNull();
    expect(city).toHaveValue('上海');
    view.rerender(<Fields id="101" load={load} />);
    expect(await screen.findByLabelText('region')).toHaveValue('');
    view.rerender(<Fields id="102" load={load} />);
    expect(await screen.findByLabelText('city')).toHaveValue('上海');
    expect(load).toHaveBeenCalledWith('102', '202');
  });

  it('rejects the wrong version and offers retry without showing its fields', async () => {
    const load = vi.fn().mockResolvedValueOnce({ ...version('101', 'foreign'), id: '999' }).mockResolvedValueOnce(version('101'));
    renderWithDesign(<Fields id="101" load={load} />);
    expect(await screen.findByText(/未能读取参数定义/)).toBeVisible();
    expect(screen.queryByLabelText('foreign')).toBeNull();
    await userEvent.click(screen.getByRole('button', { name: /重\s*试/ }));
    expect(await screen.findByLabelText('region')).toBeVisible();
  });
});
