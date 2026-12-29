import { Alert, Button, Empty, Input, Modal, Select, Space, Spin, Typography } from 'antd';
import { useEffect, useState } from 'react';
import type { WorkflowTemplateDetail, WorkflowTemplateSummary, WorkflowTemplateScope } from '../../entities/workflow/types';
import { getWorkflowTemplate, listWorkflowTemplates } from '../../shared/api/workflowTemplateApi';
import { ConsolePagination } from '../../shared/design/ConsolePagination';
import { useAuth } from '../auth/AuthProvider';
import { WorkflowFormPreview } from './WorkflowFormPreview';
import { resolveWorkflowFormSchemaSummary } from './workflowFormSchemaSummary';

type FormDefinition = { viewCode: string; form: Record<string, unknown> };
type Props = { onSelect: (definition: FormDefinition) => void; onClose: () => void; container?: HTMLElement };
type Source = { metadataScope: WorkflowTemplateScope; flowCode: string; version: number };

export function WorkflowFormSourcePicker(props: Props) {
  const { sessionVersion } = useAuth();
  return <FormSourcePicker key={sessionVersion} {...props} />;
}

function FormSourcePicker({ onSelect, onClose, container }: Props) {
  const [query, setQuery] = useState<{ metadataScope: WorkflowTemplateScope; keyword: string; pageNo: number }>({ metadataScope: 'APP', keyword: '', pageNo: 1 });
  const [templates, setTemplates] = useState<WorkflowTemplateSummary[]>([]);
  const [total, setTotal] = useState(0);
  const [catalogLoading, setCatalogLoading] = useState(true);
  const [catalogError, setCatalogError] = useState(false);
  const [catalogRetry, setCatalogRetry] = useState(0);
  const [source, setSource] = useState<Source>();
  const [template, setTemplate] = useState<WorkflowTemplateDetail>();
  const [error, setError] = useState(false);
  const loading = Boolean(source && !template && !error);
  const [selectedKey, setSelectedKey] = useState<string>();

  useEffect(() => {
    let active = true;
    setCatalogLoading(true);
    setCatalogError(false);
    // A newer draft must not hide the source's existing published version.
    void listWorkflowTemplates({ ...query, pageSize: 10 }).then(page => {
      if (!active) return;
      setTemplates(page.items);
      setTotal(page.total);
    }).catch(() => {
      if (active) { setTemplates([]); setTotal(0); setCatalogError(true); }
    }).finally(() => { if (active) setCatalogLoading(false); });
    return () => { active = false; };
  }, [query, catalogRetry]);

  useEffect(() => {
    if (!source) return;
    let active = true;
    void getWorkflowTemplate(source.flowCode, source.version, source.metadataScope).then(detail => {
      if (!active) return;
      if (detail.metadataScope !== source.metadataScope || detail.status !== 'PUBLISHED' || detail.flowCode !== source.flowCode || detail.version !== source.version) {
        throw new Error('Published form source changed');
      }
      setTemplate(detail);
    }).catch(() => { if (active) setError(true); });
    return () => { active = false; };
  }, [source]);

  const forms = template?.nodes.filter(node => (!node.nodeType || node.nodeType === 'FORM')
    && node.viewCode && resolveWorkflowFormSchemaSummary(node.config)) ?? [];
  const selected = forms.find(node => node.nodeKey === selectedKey);
  const summary = selected ? resolveWorkflowFormSchemaSummary(selected.config) : undefined;

  function chooseSource(next?: Source) {
    setError(false);
    setTemplate(undefined);
    setSelectedKey(undefined);
    setSource(next);
  }

  return <Modal open centered title="选择已有表单" width={800} getContainer={container} styles={{ body: { maxHeight: '65vh', overflowY: 'auto' } }} onCancel={onClose} footer={[
    <Button key="cancel" onClick={onClose}>取消</Button>,
    <Button key="apply" type="primary" disabled={!selected || loading || error} onClick={() => {
      if (selected && summary) onSelect({ viewCode: selected.viewCode, form: structuredClone(selected.config.form as Record<string, unknown>) });
    }}>使用此表单</Button>
  ]}>
    <Typography.Paragraph type="secondary">从已发布流程选择表单，预览后应用到当前节点。流程中的其他配置会保留。</Typography.Paragraph>
    <div className="workflow-form-source-picker">
      <section aria-label="表单来源流程" className="workflow-form-source-picker__sources">
        <Select aria-label="来源模板范围" value={query.metadataScope} options={[{ value: 'APP', label: '应用共享' }, { value: 'TENANT', label: '当前租户' }]} onChange={metadataScope => {
          chooseSource();
          setTemplates([]);
          setTotal(0);
          setQuery(current => ({ ...current, metadataScope, pageNo: 1 }));
        }} />
        <Input.Search aria-label="搜索来源流程" placeholder="搜索流程名称" allowClear onSearch={keyword => {
          setTemplates([]); setTotal(0); setQuery(current => ({ ...current, keyword: keyword.trim(), pageNo: 1 }));
        }} />
        {catalogError ? <Alert type="error" message="流程目录加载失败。" action={<Button size="small" onClick={() => setCatalogRetry(value => value + 1)}>重试目录</Button>} /> : null}
        {catalogLoading && <Space role="status"><Spin size="small" />正在读取流程目录…</Space>}
        <div className="workflow-form-source-picker__list">
          {!templates.length && !catalogLoading && !catalogError ? <Empty image={Empty.PRESENTED_IMAGE_SIMPLE} description="没有匹配的流程" /> : null}
          {templates.map(item => <button key={item.flowCode} type="button"
            aria-label={`${item.flowName} · ${item.publishedVersion ? `v${item.publishedVersion}` : '尚未发布'}`}
            aria-pressed={source?.flowCode === item.flowCode}
            disabled={!item.publishedVersion || catalogLoading}
            onClick={() => item.publishedVersion && chooseSource({ metadataScope: item.metadataScope, flowCode: item.flowCode, version: item.publishedVersion })}>
            <strong>{item.flowName}</strong>
            <span>{item.publishedVersion ? `已发布 v${item.publishedVersion}` : '尚未发布'}</span>
          </button>)}
        </div>
        <ConsolePagination loading={catalogLoading} simple size="small" current={query.pageNo} pageSize={10} total={total} hideOnSinglePage
          onChange={pageNo => { setTemplates([]); setQuery(current => ({ ...current, pageNo })); }} />
      </section>
      <section aria-label="选择表单与预览" className="workflow-form-source-picker__forms">
        {loading && <Space role="status"><Spin size="small" />正在读取表单…</Space>}
        {error && source && <Alert type="error" message="表单加载失败，请重试。" action={<Button size="small" onClick={() => chooseSource({ ...source })}>重试表单</Button>} />}
        {!source ? <Empty image={Empty.PRESENTED_IMAGE_SIMPLE} description="先选择左侧流程" /> : null}
        {template && !forms.length ? <Empty image={Empty.PRESENTED_IMAGE_SIMPLE} description="此版本没有可复用的表单结构" /> : null}
        <Space wrap size={8}>
          {forms.map(node => <Button key={node.nodeKey} aria-label={`选择 ${node.nodeName}`} type={selectedKey === node.nodeKey ? 'primary' : 'default'} onClick={() => setSelectedKey(node.nodeKey)}>{node.nodeName}</Button>)}
        </Space>
        {summary ? <WorkflowFormPreview form={summary} /> : forms.length ? <Typography.Paragraph type="secondary">选择表单以预览字段</Typography.Paragraph> : null}
      </section>
    </div>
  </Modal>;
}
