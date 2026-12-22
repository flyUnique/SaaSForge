import { ResponsiveTable } from '../../../shared/ui/DataTableShell/ResponsiveTable';
import { Empty, Space, Typography } from 'antd';
import type { ColumnsType } from 'antd/es/table';
import type { BiDashboardFilter, BiDashboardFilterBinding } from '../../../entities/bi/dashboardTypes';

type DashboardFilterEditorProps = {
  filters: BiDashboardFilter[];
  bindings: BiDashboardFilterBinding[];
  widgetLabels?: Record<string, string>;
  ready?: boolean;
};

const filterColumns: ColumnsType<BiDashboardFilter> = [
  { title: '名称', dataIndex: 'label' },
  { title: '筛选器键', dataIndex: 'filterKey' },
  { title: '值类型', dataIndex: 'valueType' },
  { title: '运算符', dataIndex: 'operator' },
  { title: '默认值', dataIndex: 'defaultValue', render: value => value == null ? '—' : value === '' ? '（空字符串）' : String(value) },
  { title: '必填', dataIndex: 'required', render: required => required ? '是' : '否' }
];

export function DashboardFilterEditor({ filters, bindings, widgetLabels = {}, ready = true }: DashboardFilterEditorProps) {
  if (!ready) return <Typography.Text type="secondary">筛选器配置尚未加载</Typography.Text>;
  if (filters.length === 0 && bindings.length === 0) return <Empty description="暂无筛选器和绑定" />;
  const filterByKey = new Map(filters.map(filter => [filter.filterKey, filter]));
  const bindingColumns: ColumnsType<BiDashboardFilterBinding> = [
    { title: '筛选器', dataIndex: 'filterKey', render: key => filterByKey.has(key) ? `${filterByKey.get(key)?.label}（${key}）` : key },
    { title: '组件', dataIndex: 'widgetKey', render: key => widgetLabels[key] && widgetLabels[key] !== key ? `${widgetLabels[key]}（${key}）` : key },
    { title: '图表版本', dataIndex: 'chartVersionId' },
    { title: '绑定目标', key: 'target', render: (_, binding) => binding.dimensionVersionId ? `维度版本 ${binding.dimensionVersionId}` : binding.queryParameterName ? `查询参数 ${binding.queryParameterName}` : '—' }
  ];
  return (
    <Space direction="vertical" size={12} style={{ width: '100%', minWidth: 0 }}>
      {filters.length > 0 && <section aria-label="看板筛选器">
        <Typography.Text strong>筛选器</Typography.Text>
        <ResponsiveTable
          recordLayout={{ title: 'label', fields: ['filterKey', 'operator', 'defaultValue', 'required'] }}
          size="small" rowKey="filterKey" columns={filterColumns} dataSource={filters} pagination={false} scroll={{ x: 'max-content' }} />
      </section>}
      <section aria-label="筛选器绑定关系">
        <Typography.Text strong>绑定关系</Typography.Text>
        {bindings.length > 0
          ? <ResponsiveTable
              recordLayout={{ title: 'filterKey', showTitleLabel: true }}
              size="small" rowKey={binding => `${binding.filterKey}:${binding.widgetKey}:${binding.chartVersionId}:${binding.dimensionVersionId ?? binding.queryParameterName}`} columns={bindingColumns} dataSource={bindings} pagination={false} scroll={{ x: 'max-content' }} />
          : <Typography.Paragraph type="secondary">尚未配置绑定关系</Typography.Paragraph>}
      </section>
    </Space>
  );
}
