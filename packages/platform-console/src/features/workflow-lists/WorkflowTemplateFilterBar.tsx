import { SearchOutlined } from '@ant-design/icons';
import { Button, Form, Input, Select, Space, type FormInstance } from 'antd';
import type { ListWorkflowTemplatesQuery } from '../../shared/api/workflowTemplateApi';
import type { PageQuery } from '../../shared/api/pageTypes';
import type { WorkflowTemplateStatus } from '../../entities/workflow/types';
import { FilterPanel } from '../../shared/design/FilterPanel';
import { keepRequiredOnCombobox } from '../../shared/design/keepRequiredOnCombobox';

export type WorkflowTemplateFilters = Omit<ListWorkflowTemplatesQuery, keyof PageQuery>;

const statuses: Record<WorkflowTemplateStatus, string> = {
  DRAFT: '草稿',
  PUBLISHED: '已发布',
  ARCHIVED: '已归档'
};

export const templateScopes = [
  { value: 'APP', label: '应用共享' },
  { value: 'TENANT', label: '当前租户' }
];

export function WorkflowTemplateFilterBar({ form, applied, onSearch, onReset }: {
  form: FormInstance<WorkflowTemplateFilters>;
  applied: WorkflowTemplateFilters;
  onSearch: (next: WorkflowTemplateFilters) => void;
  onReset: () => void;
}) {
  return (
    <FilterPanel
      label={applied.metadataScope === 'APP' ? '筛选条件 · 应用共享' : '筛选条件 · 当前租户'}
      applied={{
        关键词: applied.keyword,
        状态: applied.status && statuses[applied.status],
        模式: applied.flowMode && '图工作流'
      }}
      onClear={onReset}
    >
      <Form
        scrollToFirstError={{ focus: true }}
        form={form}
        layout="inline"
        initialValues={applied}
        onFinish={values => onSearch({
          metadataScope: values.metadataScope,
          keyword: values.keyword?.trim() || undefined,
          status: values.status,
          flowMode: applied.flowMode
        })}
      >
        <Form.Item name="metadataScope" label="范围" rules={[{ required: true, message: '请选择模板范围' }]}>
          <Select ref={keepRequiredOnCombobox} aria-label="模板范围" style={{ width: 140 }} options={templateScopes} />
        </Form.Item>
        <Form.Item name="keyword" label="模板">
          <Input aria-label="模板编码 / 名称" allowClear prefix={<SearchOutlined />} placeholder="模板编码 / 名称" />
        </Form.Item>
        <Form.Item name="status" label="状态">
          <Select aria-label="模板状态" allowClear placeholder="全部状态" style={{ width: 120 }}
            options={Object.entries(statuses).map(([value, label]) => ({ value, label }))} />
        </Form.Item>
        <Space size={8} wrap>
          <Button htmlType="submit" type="primary" icon={<SearchOutlined aria-hidden />}>查询</Button>
          <Button onClick={onReset}>重置</Button>
        </Space>
      </Form>
    </FilterPanel>
  );
}
