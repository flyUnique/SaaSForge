import { formatDateTime } from '../../shared/utils/dateTime';
import { keepRequiredOnCombobox } from '../../shared/design/keepRequiredOnCombobox';
import { usePageFeedback } from '../../shared/design/usePageFeedback';
import { useEditorInteraction } from '../../shared/hooks/useEditorInteraction';
import { useSubmissionLock } from '../../shared/hooks/useSubmissionLock';
import { usePageRequest } from '../../shared/hooks/usePageRequest';
import { ConsolePageHeader } from '../../shared/design/ConsolePageHeader';
import {
  templateScopes,
  WorkflowTemplateFilterBar,
  type WorkflowTemplateFilters
} from '../../features/workflow-lists/WorkflowTemplateFilterBar';
import { workflowTemplateWriteDigests } from '../../shared/api/workflowTemplateApi';
import { WorkflowStartButton } from '../../features/workflow-start/WorkflowStartButton';
import { MetadataVersionsAction } from '../../features/metadata-change/MetadataVersionsAction';
import {
  ImportOutlined,
  PlusOutlined,
  UploadOutlined
} from '@ant-design/icons';
import { Alert, Button, Form, Input, Modal, Select, Space, Typography, Upload } from 'antd';
import type { ColumnsType } from 'antd/es/table';
import type { UploadProps } from 'antd';
import { useEffect, useMemo, useState } from 'react';
import { useLocation, useNavigate } from 'react-router-dom';

import { WorkflowTemplateListActions } from '../../features/workflow-lists/WorkflowTemplateListActions';
import { copyWorkflowTemplateAsDraft } from '../../features/workflow-lists/copyWorkflowTemplateAsDraft';
import { readWorkflowListOption, readWorkflowListPage, useWorkflowListLocation } from '../../features/workflow-lists/workflowListQuery';
import { PermissionGate } from '../../features/permissions/PermissionGate';
import type {
  WorkflowNodeType,
  WorkflowTemplateDraftInput,
  WorkflowTemplateNode,
  WorkflowTemplateStatus,
  WorkflowTemplateScope,
  WorkflowTemplateSummary
} from '../../entities/workflow/types';
import { defaultPortsForNodeType } from '../../features/workflow-designer/workflowGraphMapper';
import {
  buildWorkflowTemplateExportPayload,
  parseWorkflowTemplateImportPayload,
  serializeWorkflowTemplateExportPayload,
  WORKFLOW_TEMPLATE_EXPORT_FORMAT
} from '../../features/workflow-designer/workflowTemplateImportExport';
import {
  archiveWorkflowTemplate,
  createWorkflowTemplateDraft,
  getWorkflowTemplate,
  listWorkflowTemplates,
  publishWorkflowTemplate
} from '../../shared/api/workflowTemplateApi';
import { usePaginationState } from '../../shared/hooks/usePaginationState';
import { DataTableShell } from '../../shared/ui/DataTableShell/DataTableShell';
import { StatusTag } from '../../shared/ui/StatusTag/StatusTag';

type CreateWorkflowTemplateFormValues = {
  metadataScope: WorkflowTemplateScope;
  flowCode: string;
  flowName: string;
};

type WorkflowTemplateRow = WorkflowTemplateSummary & {
  id: string;
};

const latestVersionLabels: Record<WorkflowTemplateStatus, string> = {
  DRAFT: '最新草稿',
  PUBLISHED: '最新发布',
  ARCHIVED: '最新归档'
};

const statusTones: Record<WorkflowTemplateStatus, 'success' | 'processing' | 'warning' | 'default'> = {
  DRAFT: 'processing',
  PUBLISHED: 'success',
  ARCHIVED: 'default'
};

export function WorkflowTemplatesPage() {
  const handleCreateTemplateLock = useSubmissionLock();
  const handlePublishLock = useSubmissionLock();
  const { message, feedbackError } = usePageFeedback();
  const navigate = useNavigate();
  const location = useLocation();
  const searchParams = new URLSearchParams(location.search);
  const [form] = Form.useForm<WorkflowTemplateFilters>();
  const [createForm] = Form.useForm<CreateWorkflowTemplateFormValues>();
  const [filters, setFilters] = useState<WorkflowTemplateFilters>(() => ({
    metadataScope: readWorkflowListOption(searchParams, 'metadataScope', ['APP', 'TENANT'] as const) ?? 'APP',
    keyword: searchParams.get('keyword')?.trim() || undefined,
    flowMode: readWorkflowListOption(searchParams, 'flowMode', ['GRAPH'] as const),
    status: readWorkflowListOption(searchParams, 'status', ['DRAFT', 'PUBLISHED', 'ARCHIVED'] as const)
  }));
  const [mutatingKey, setMutatingKey] = useState<string | null>(null);
  const [createModalOpen, setCreateModalOpen] = useState(false);
  const [creating, setCreating] = useState(false);
  const [importModalOpen, setImportModalOpen] = useState(false);
  const [importPayloadText, setImportPayloadText] = useState('');
  const [importing, setImporting] = useState(false);
  const { pageQuery, setPage: setPageNo, onTablePageChange } = usePaginationState(readWorkflowListPage(searchParams));
  const returnTo = useWorkflowListLocation('/platform/workflow-templates', filters, pageQuery);

  const query = useMemo(() => ({ ...pageQuery, ...filters }), [pageQuery, filters]);
  const { page, loading, error: listError, reload: loadTemplates } = usePageRequest(
    true, listWorkflowTemplates, query, '工作流模板加载失败', setPageNo
  );

  useEffect(() => {
    if (!createModalOpen) {
      return;
    }
    createForm.resetFields();
    createForm.setFieldsValue({ metadataScope: filters.metadataScope });
  }, [createForm, createModalOpen, filters.metadataScope]);

  const columns: ColumnsType<WorkflowTemplateRow> = [
    {
      title: '模板',
      key: 'template',
      width: 280,
      render: (_, item) => (
        <Space direction="vertical" size={2}>
          <Typography.Text strong>{item.flowName || item.flowCode}</Typography.Text>
          <Typography.Text type="secondary" copyable={{ text: item.flowCode, tooltips: ['复制模板编码', '已复制'] }}>{item.flowCode}</Typography.Text>
        </Space>
      )
    },
    {
      title: '最新版本',
      key: 'latestVersion',
      width: 155,
      render: (_, item) => (
        <StatusTag tone={statusTones[item.latestStatus]}>
          {`${latestVersionLabels[item.latestStatus]} v${item.latestVersion}`}
        </StatusTag>
      )
    },
    {
      title: '当前发布版',
      dataIndex: 'publishedVersion',
      width: 135,
      render: (version?: number) => version ? `已发布 v${version}` : <Typography.Text type="secondary">尚未发布</Typography.Text>
    },
    {
      title: '更新时间',
      dataIndex: 'updatedAt',
      width: 190,
      render: (updatedAt?: string) => formatDateTime(updatedAt)
    },
    {
      title: '操作',
      key: 'actions',
      fixed: 'right',
      width: 308,
      render: (_, item) => (
        <Space size={4} wrap>
        {item.publishedVersion && <WorkflowStartButton template={item} />}
        <MetadataVersionsAction identity={{ scope: item.metadataScope, resourceType: 'WORKFLOW_TEMPLATE', resourceKey: item.flowCode }} label="版本历史" onPublished={() => void loadTemplates()} />
        <WorkflowTemplateListActions
          template={item}
          designerPath={designerPath(item)}
          returnTo={returnTo}
          busy={mutatingKey?.startsWith(`${item.flowCode}:${item.latestVersion}:`) ?? false}
          onCopy={() => handleCopyDraft(item)}
          onExport={() => handleExport(item)}
          onPublish={() => handlePublish(item)}
          onArchive={() => handleArchive(item)}
        /></Space>
      )
    }
  ];

  function handleSearch(values: WorkflowTemplateFilters) {
    setFilters(values);
    setPageNo(1);
  }

  function handleReset() {
    form.setFieldsValue({ metadataScope: filters.metadataScope, keyword: '', status: undefined });
    setFilters({ metadataScope: filters.metadataScope });
    setPageNo(1);
  }


  function openCreateModal() {
    setCreateModalOpen(true);
  }

  function closeCreateModal() {
    setCreateModalOpen(false);
  }

  async function handleCreateTemplate() {
    return handleCreateTemplateLock.run(async () => {
    const values = await createForm.validateFields();
    const flowCode = values.flowCode.trim();
    const flowName = values.flowName.trim();
    setCreating(true);
    try {
      const draft = await createWorkflowTemplateDraft(
        flowCode,
        buildInitialTemplateDraft(flowName, values.metadataScope)
      );
      message.success('工作流模板草稿已创建');
      closeCreateModal();
      navigate(versionDesignerPath(draft.flowCode, draft.version, draft.metadataScope), { state: { returnTo } });
    } catch (failure) {
      message.error('工作流模板创建失败');

      throw failure;
    } finally {
      setCreating(false);
    }

    });
  }

  async function handlePublish(item: WorkflowTemplateSummary) {
    return handlePublishLock.run(async () => {
      setMutatingKey(mutationKey(item, 'publish'));
      try {
        const detail = await getWorkflowTemplate(item.flowCode, item.latestVersion, item.metadataScope);
        await publishWorkflowTemplate(item.flowCode, item.latestVersion, item.metadataScope, workflowTemplateWriteDigests(detail));
        message.success('工作流模板已发布');
        await loadTemplates();
      } finally {
        setMutatingKey(null);
      }
    });
  }

  async function handleArchive(item: WorkflowTemplateSummary) {
    setMutatingKey(mutationKey(item, 'archive'));
    try {
      await archiveWorkflowTemplate(item.flowCode, item.latestVersion, item.metadataScope);
      message.success('工作流模板已归档');
      await loadTemplates();
    } finally {
      setMutatingKey(null);
    }
  }

  async function handleCopyDraft(item: WorkflowTemplateSummary) {
    setMutatingKey(mutationKey(item, 'copy'));
    try {
      const draft = await copyWorkflowTemplateAsDraft(item);
      message.success('已复制为新草稿');
      navigate(versionDesignerPath(draft.flowCode, draft.version, draft.metadataScope), { state: { returnTo } });
    } finally {
      setMutatingKey(null);
    }
  }

  async function handleExport(item: WorkflowTemplateSummary) {
    setMutatingKey(mutationKey(item, 'export'));
    try {
      const detail = await getWorkflowTemplate(item.flowCode, item.latestVersion, item.metadataScope);
      const payload = buildWorkflowTemplateExportPayload(detail);
      downloadJsonFile(
        `${item.flowCode}-v${item.latestVersion}.workflow-template.json`,
        serializeWorkflowTemplateExportPayload(payload)
      );
      message.success('工作流模板已导出');
    } catch {
      message.error('工作流模板导出失败');
    } finally {
      setMutatingKey(null);
    }
  }

  async function handleImportTemplate() {
    let parsed: ReturnType<typeof parseWorkflowTemplateImportPayload>;
    try {
      parsed = parseWorkflowTemplateImportPayload(importPayloadText);
    } catch {
      message.error('模板 JSON 无效');
      return;
    }
    setImporting(true);
    try {
      const draft = await createWorkflowTemplateDraft(parsed.flowCode, parsed.template);
      message.success('已导入为新草稿');
      closeImportModal();
      navigate(versionDesignerPath(draft.flowCode, draft.version, draft.metadataScope), { state: { returnTo } });
    } catch {
      message.error('工作流模板导入失败');
    } finally {
      setImporting(false);
    }
  }

  function closeImportModal() {
    setImportModalOpen(false);
    setImportPayloadText('');
  }

  const importUploadProps: UploadProps = {
    accept: '.json,application/json',
    maxCount: 1,
    beforeUpload: (file) => {
      void file.text().then(setImportPayloadText).catch(() => {
        message.error('模板文件读取失败');
      });
      return false;
    }
  };

  const createEditor = useEditorInteraction({
    open: createModalOpen, busy: creating, onClose: closeCreateModal
  });

  return (
    <Space direction="vertical" size={16} style={{ width: '100%' }}>
      <ConsolePageHeader
        title="工作流模板"
        primaryAction={
          <PermissionGate permissions={['workflow:template:edit']}>
            <Space wrap>
              <Button type="primary" icon={<PlusOutlined />} onClick={openCreateModal}>新增模板</Button>
              <Button icon={<ImportOutlined />} onClick={() => setImportModalOpen(true)}>导入模板</Button>
            </Space>
          </PermissionGate>
        }
      />
      {feedbackError}
      <WorkflowTemplateFilterBar form={form} applied={filters} onSearch={handleSearch} onReset={handleReset} />
      <DataTableShell
        recordLayout={{ title: 'template', status: 'latestVersion' }}
        error={listError}
        onRetry={loadTemplates}
        ariaLabel="工作流模板"
        hasActiveFilters={Boolean(filters.keyword || filters.flowMode || filters.status)}
        onClearFilters={handleReset}
        emptyText="暂无工作流模板"
        columns={columns}
        dataSource={page.items.map((item) => ({ ...item, id: `${item.metadataScope}:${item.flowCode}` }))}
        loading={loading}
        pagination={{
          pageNo: page.pageNo,
          pageSize: page.pageSize,
          total: page.total,
          onChange: onTablePageChange
        }}
        scrollX={1060}
      />
      <Modal maskClosable={!createEditor.pending} keyboard={!createEditor.pending} closable={!createEditor.pending} cancelButtonProps={{ ...({}), disabled: createEditor.pending }}
        title="新增工作流模板"
        open={createModalOpen}
        okText="创建草稿"
        cancelText="取消"
        confirmLoading={createEditor.pending}
        onOk={() => void createEditor.submit(async () => { await handleCreateTemplate(); }, createForm)}
        onCancel={() => void createEditor.close()}
        destroyOnHidden
      >
      {createEditor.error && <Alert type="error" showIcon message={createEditor.error} />}
        <Form disabled={createEditor.pending} scrollToFirstError={{ focus: true }} onValuesChange={createEditor.markDirty}
          form={createForm}
          layout="vertical"
        >
          <Form.Item name="metadataScope" label="范围" rules={[{ required: true, message: '请选择模板范围' }]}><Select ref={keepRequiredOnCombobox} aria-label="新模板范围" options={templateScopes} /></Form.Item>
          <Form.Item
            name="flowCode"
            label="模板编码"
            extra="模板编码在所选范围内独立管理版本。"
            rules={[{
              validator: (_, value: unknown) => {
                const flowCode = typeof value === 'string' ? value.trim() : '';
                if (!flowCode) {
                  return Promise.reject(new Error('请输入模板编码'));
                }
                if (!/^[A-Za-z][A-Za-z0-9_-]{1,79}$/.test(flowCode)) {
                  return Promise.reject(new Error('模板编码需以字母开头，仅支持字母、数字、下划线和中划线'));
                }
                return Promise.resolve();
              }
            }]}
          >
            <Input placeholder="例如 review-flow" />
          </Form.Item>
          <Form.Item
            name="flowName"
            label="模板名称"
            rules={[{
              validator: (_, value: unknown) => {
                const flowName = typeof value === 'string' ? value.trim() : '';
                if (!flowName) {
                  return Promise.reject(new Error('请输入模板名称'));
                }
                if (flowName.length > 80) {
                  return Promise.reject(new Error('模板名称不能超过 80 个字符'));
                }
                return Promise.resolve();
              }
            }]}
          >
            <Input placeholder="例如 通用审核" />
          </Form.Item>
        </Form>
      </Modal>
      <Modal
        title="导入工作流模板"
        open={importModalOpen}
        okText="导入为草稿"
        cancelText="取消"
        confirmLoading={importing}
        onOk={() => void handleImportTemplate()}
        onCancel={closeImportModal}
        destroyOnHidden
      >
        <Space direction="vertical" size={12} style={{ width: '100%' }}>
          <Upload {...importUploadProps}>
            <Button icon={<UploadOutlined />}>选择 JSON 文件</Button>
          </Upload>
          <Form scrollToFirstError={{ focus: true }} layout="vertical">
            <Form.Item label="模板 JSON" required>
              <Input.TextArea
                aria-label="模板 JSON"
                value={importPayloadText}
                onChange={(event) => setImportPayloadText(event.target.value)}
                rows={12}
                placeholder={`粘贴 ${WORKFLOW_TEMPLATE_EXPORT_FORMAT} 导出 JSON`}
              />
            </Form.Item>
          </Form>
        </Space>
      </Modal>
    </Space>
  );
}

function designerPath(item: WorkflowTemplateSummary) {
  return versionDesignerPath(item.flowCode, item.latestVersion, item.metadataScope);
}

function versionDesignerPath(flowCode: string, version: number, metadataScope: WorkflowTemplateScope) {
  return `/platform/workflow-templates/${encodeURIComponent(flowCode)}/versions/${version}/designer?metadataScope=${metadataScope}`;
}

function buildInitialTemplateDraft(flowName: string, metadataScope: WorkflowTemplateScope): WorkflowTemplateDraftInput {
  return {
    metadataScope,
    flowName,
    flowMode: 'GRAPH',
    nodes: [
      buildInitialTemplateNode('start', '开始', 'START', 10),
      buildInitialTemplateNode('end', '结束', 'END', 20)
    ],
    graphDefinition: {
      edges: [{ edgeKey: 'start-end', sourceNodeKey: 'start', sourcePort: 'success', targetNodeKey: 'end', inputMapping: {} }],
      limits: {},
      designerPayload: {
        nodes: {
          start: { x: 96, y: 160, width: 180, height: 80 },
          end: { x: 400, y: 160, width: 180, height: 80 }
        }
      }
    }
  };
}

function buildInitialTemplateNode(
  nodeKey: string,
  nodeName: string,
  nodeType: WorkflowNodeType,
  sortNo: number
): WorkflowTemplateNode {
  return {
    nodeKey,
    nodeType,
    nodeName,
    ownerType: 'PLATFORM',
    viewCode: nodeKey,
    sortNo,
    required: true,
    nextRules: {},
    actionSchema: {},
    config: {},
    extension: {
      ports: defaultPortsForNodeType(nodeType).map((port) => ({ ...port }))
    }
  };
}

function mutationKey(item: WorkflowTemplateSummary, action: 'publish' | 'archive' | 'copy' | 'export') {
  return `${item.flowCode}:${item.latestVersion}:${action}`;
}


function downloadJsonFile(filename: string, content: string) {
  const blob = new Blob([content], { type: 'application/json;charset=utf-8' });
  const url = URL.createObjectURL(blob);
  const link = document.createElement('a');
  link.href = url;
  link.download = filename;
  document.body.appendChild(link);
  link.click();
  link.remove();
  URL.revokeObjectURL(url);
}
