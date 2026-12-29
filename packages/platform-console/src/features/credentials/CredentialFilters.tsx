import { Button, Form, Input, Select, Space } from 'antd';
import { useEffect } from 'react';
import { credentialKindsFor, type Credential, type CredentialRecordScope } from '../../entities/credential/types';
import type { CredentialQuery } from '../../shared/api/credentialApi';
import { FilterPanel } from '../../shared/design/FilterPanel';
import { StatusTag } from '../../shared/ui/StatusTag/StatusTag';
import { credentialKindLabels } from './CredentialEditor';

export type CredentialFilterValues = Pick<CredentialQuery, 'keyword' | 'kind' | 'status'>;

const statusNames: Record<Credential['status'], string> = {
  ACTIVE: '已启用', DISABLED: '已停用', REVOKED: '已撤销'
};

export function renderCredentialStatus(status: Credential['status']) {
  const tone = status === 'ACTIVE' ? 'success' : status === 'REVOKED' ? 'error' : 'default';
  return <StatusTag tone={tone}>{statusNames[status]}</StatusTag>;
}

type Props = {
  scope: CredentialRecordScope;
  applied: CredentialFilterValues;
  onApply: (values: CredentialFilterValues) => void;
};

export function CredentialFilters({ scope, applied, onApply }: Props) {
  const [form] = Form.useForm<CredentialFilterValues>();
  useEffect(() => {
    form.setFieldsValue({ keyword: applied.keyword ?? '', kind: applied.kind, status: applied.status });
  }, [form, applied]);

  const reset = () => onApply({});
  return (
    <FilterPanel applied={{
      关键词: applied.keyword ? true : undefined,
      材料类型: applied.kind && credentialKindLabels[applied.kind],
      状态: applied.status && statusNames[applied.status]
    }} onClear={reset}>
      <Form name={`credentialFilters-${scope}`} form={form} layout="inline" onFinish={values =>
        onApply({ ...values, keyword: values.keyword?.trim() || undefined })}>
        <Form.Item name="keyword">
          <Input aria-label="搜索凭据" placeholder="编码或名称" allowClear />
        </Form.Item>
        <Form.Item name="kind">
          <Select aria-label="按材料类型筛选" placeholder="全部材料类型" allowClear style={{ width: 200 }}
            options={credentialKindsFor(scope).map(value => ({ value, label: credentialKindLabels[value] }))} />
        </Form.Item>
        <Form.Item name="status">
          <Select aria-label="凭据状态" placeholder="全部状态" allowClear style={{ width: 130 }}
            options={Object.entries(statusNames).map(([value, label]) => ({ value, label }))} />
        </Form.Item>
        <Space wrap>
          <Button type="primary" htmlType="submit">查询</Button>
          <Button onClick={reset}>重置</Button>
        </Space>
      </Form>
    </FilterPanel>
  );
}
