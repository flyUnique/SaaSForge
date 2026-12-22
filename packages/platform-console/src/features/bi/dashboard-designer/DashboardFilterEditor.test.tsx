import { cleanup, screen } from '@testing-library/react';
import { afterEach, expect, it } from 'vitest';
import { renderWithDesign as render } from '../../../test-support/renderWithDesign';
import { DashboardFilterEditor } from './DashboardFilterEditor';

afterEach(cleanup);

it('shows native filters and exact binding targets, and follows current Widget key changes', () => {
  const decimal = '9007199254740993.123456789012345678901234567890';
  const filters = [
    { filterKey: 'minimum', label: 'Minimum amount', valueType: 'DECIMAL', operator: 'GTE', defaultValue: decimal, required: true },
    { filterKey: 'enabled', label: 'Enabled', valueType: 'BOOLEAN', operator: 'EQ', defaultValue: false, required: false }
  ];
  const bindings = [
    { filterKey: 'minimum', widgetKey: 'original', chartVersionId: '601', dimensionVersionId: '9007199254740993' },
    { filterKey: 'enabled', widgetKey: 'other', chartVersionId: '602', queryParameterName: 'enabled_flag' }
  ];
  const { rerender } = render(<DashboardFilterEditor filters={filters} bindings={bindings} widgetLabels={{ original: 'Original widget', other: 'Other widget' }} />);
  expect(screen.getByText(decimal)).toBeInTheDocument();
  expect(screen.getByText('GTE')).toBeInTheDocument();
  expect(screen.getByText('false')).toBeInTheDocument();
  expect(screen.getByText('是')).toBeInTheDocument();
  expect(screen.getByText('否')).toBeInTheDocument();
  expect(screen.getByText('维度版本 9007199254740993')).toBeInTheDocument();
  expect(screen.getByText('查询参数 enabled_flag')).toBeInTheDocument();
  expect(screen.getByText('Original widget（original）')).toBeInTheDocument();
  expect(screen.queryByText('首期可在发布后通过后端校验管理筛选器绑定')).not.toBeInTheDocument();
  rerender(<DashboardFilterEditor filters={filters} bindings={bindings.map(binding => binding.widgetKey === 'original' ? { ...binding, widgetKey: 'renamed' } : binding)} widgetLabels={{ renamed: 'Renamed widget', other: 'Other widget' }} />);
  expect(screen.getByText('Renamed widget（renamed）')).toBeInTheDocument();
  expect(screen.queryByText('Original widget（original）')).not.toBeInTheDocument();
});

it('distinguishes an unloaded configuration from an actual empty configuration', () => {
  const { rerender } = render(<DashboardFilterEditor filters={[]} bindings={[]} ready={false} />);
  expect(screen.queryByText('暂无筛选器和绑定')).not.toBeInTheDocument();
  rerender(<DashboardFilterEditor filters={[]} bindings={[]} />);
  expect(screen.getByText('暂无筛选器和绑定')).toBeInTheDocument();
});
