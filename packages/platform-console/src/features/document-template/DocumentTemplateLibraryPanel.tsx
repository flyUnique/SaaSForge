import { ActionPopconfirm } from '../../shared/design/ActionPopconfirm';
import { ResponsiveTable } from '../../shared/ui/DataTableShell/ResponsiveTable';
import { DraftNavigationGuard } from '../../shared/hooks/useDraftNavigationGuard';
import { useDialogTarget } from '../../shared/hooks/useDialogTarget';
import { useEditorInteraction } from '../../shared/hooks/useEditorInteraction';
import { focusDialogButton } from '../../shared/utils/overlayFocus';
import { captureOverlayOpener } from '../../shared/hooks/useOverlayFocusRestore';
import { useSubmissionLock } from '../../shared/hooks/useSubmissionLock';
import { useRequestEpoch } from '../../shared/hooks/useRequestEpoch';
import { ConfirmationError, useFeedback } from '../../shared/design/useFeedback';
import { ConsolePageHeader } from '../../shared/design/ConsolePageHeader';
import { DataTableShell } from '../../shared/ui/DataTableShell/DataTableShell';
import {
  DeleteOutlined,
  EditOutlined,
  PlusOutlined,
  ReloadOutlined,
  StopOutlined,
  UploadOutlined
} from '@ant-design/icons';
import { Alert, Button, Form, Input, Modal, Select, Space, Tag, Typography, Upload } from 'antd';
import type { ColumnsType } from 'antd/es/table';
import { useCallback, useEffect, useRef, useState } from 'react';

import { PermissionGate } from '../permissions/PermissionGate';
import { MetadataVersionsAction } from '../metadata-change/MetadataVersionsAction';
import { documentCodeError, trimDocumentText } from './documentCode';
import { validateDocumentTemplateFile } from './templateFileValidation';
import {
  createDocumentTemplate,
  createDocumentTemplateMapping,
  deleteDocumentTemplate,
  deleteDocumentTemplateMapping,
  listDocumentTemplates,
  replaceDocumentTemplateFile,
  retireDocumentTemplate,
  updateDocumentTemplate,
  updateDocumentTemplateMapping
} from '../../shared/api/documentTemplateApi';
import type {
  DocumentTemplate,
  DocumentTemplateMapping,
  DocumentTemplateMappingDefinition,
  DocumentTemplateStatus,
  DocumentTemplateType,
  SaveDocumentTemplatePayload
} from '../../shared/api/documentTemplateApi';
import { ApiError } from '../../shared/api/httpClient';
import { JsonValueEditor } from '../../shared/ui/JsonEditor/JsonValueEditor';
import { hasMixedJsonArray } from '../../shared/ui/JsonEditor/jsonObjectEditorModel';

const TEMPLATE_MANAGE_PERMISSION = 'document:template:manage';
const TEMPLATE_DELETE_PERMISSION = 'document:template:delete';
const TEMPLATE_FILE_TYPES = '.docx,application/vnd.openxmlformats-officedocument.wordprocessingml.document,application/pdf';
const EMPTY_MAPPING: DocumentTemplateMappingDefinition = { fields: [] };

type TemplateFormValues = {
  templateCode: string;
  templateVersion: string;
  templateName: string;
  templateType: DocumentTemplateType;
  status: DocumentTemplateStatus;
};

type MappingFormValues = {
  mappingCode: string;
  mappingName: string;
  status: 'DRAFT' | 'ACTIVE' | 'RETIRED';
};

type ObjectDraft = { value: Record<string, unknown>; error?: string };

export function DocumentTemplateLibraryPanel() {
  const replacementLock = useSubmissionLock();
  const picker = useRef<HTMLInputElement>(null);
  const mappingOpener = useRef<ReturnType<typeof captureOverlayOpener>>();
  const mappingFooter = useRef<HTMLDivElement>(null);
  const target = useRef<DocumentTemplate>();
  const [replacementError, setReplacementError] = useState<{ id: string; message: string }>();
  const handleDeleteLock = useSubmissionLock();
  const handleDeleteMappingLock = useSubmissionLock();
  const requests = useRequestEpoch();
  const { message } = useFeedback();
  const [templates, setTemplates] = useState<DocumentTemplate[]>([]);
  const [loading, setLoading] = useState(true);
  const [listError, setListError] = useState<string>();
  const [saving, setSaving] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const templateDialog = useDialogTarget<DocumentTemplate | 'new'>();
  const creating = templateDialog.value === 'new';
  const editingTemplate = templateDialog.value === 'new' ? undefined : templateDialog.value;
  const templateFileButton = useRef<HTMLButtonElement>(null);
  const [selectedFile, setSelectedFile] = useState<File | null>(null);
  const mappingDialog = useDialogTarget<{
    template: DocumentTemplate;
    mapping: DocumentTemplateMapping | null;
  }>();
  const editingMapping = mappingDialog.value;
  const mappingManager = useDialogTarget<DocumentTemplate>();
  const mappingManagerTemplate = mappingManager.value;
  const [templateForm] = Form.useForm<TemplateFormValues>();
  const [mappingForm] = Form.useForm<MappingFormValues>();
  const configurationFields = useRef<HTMLDivElement>(null);
  const mappingFields = useRef<HTMLDivElement>(null);
  const [invalidFields, setInvalidFields] = useState<HTMLDivElement | null>(null);
  const configurationDraft = useRef<ObjectDraft>({ value: {} });
  const mappingDraft = useRef<ObjectDraft>({ value: EMPTY_MAPPING });

  const loadTemplates = useCallback(async () => {
    const isCurrent = requests.begin('loadTemplates');
    setLoading(true);
    setListError(undefined);
    setReplacementError(undefined);
    setError(null);
    try {
      const response = await listDocumentTemplates();
      if (!isCurrent()) return;
      setTemplates(response);
    } catch (reason) {
      if (!isCurrent()) return;
      setListError(errorMessage(reason, '文档模板列表加载失败'));
    } finally {
      if (isCurrent()) setLoading(false);
    }
  }, [requests]);

  useEffect(() => {
    void loadTemplates();
  }, [loadTemplates]);

  const fileBusy = saving || loading || replacementLock.pending;
  const columns: ColumnsType<DocumentTemplate> = [
    {
      title: '模板',
      dataIndex: 'templateName',
      render: (_, template) => (
        <Space direction="vertical" size={2}>
          <Space size={8}>
            <Typography.Text strong>{template.templateName}</Typography.Text>
            <Tag color={template.draftRevisionId ? 'gold' : template.status === 'ACTIVE' ? 'green' : template.status === 'RETIRED' ? 'default' : 'blue'}>
              {template.draftRevisionId && template.status !== 'DRAFT' ? '发布后' : ''}{statusLabel(template.status)}
            </Tag>
            {template.draftRevisionId && <Tag color="orange">有待发布修改</Tag>}
          </Space>
          <Typography.Text type="secondary">
            {template.templateCode} / {template.templateVersion}
          </Typography.Text>
        </Space>
      )
    },
    {
      title: '类型',
      dataIndex: 'templateType',
      width: 130,
      render: (value: DocumentTemplateType) => typeLabel(value)
    },
    {
      title: '当前文件',
      dataIndex: 'currentFile',
      render: (_, template) => template.currentFile ? (
        <Space direction="vertical" size={2}>
          <Typography.Text>{template.currentFile.filename}</Typography.Text>
          <Typography.Text type="secondary">{template.currentFile.fileCode}</Typography.Text>
        </Space>
      ) : (
        <Typography.Text type="secondary">当前租户无可见文件</Typography.Text>
      )
    },
    {
      title: '字段映射',
      dataIndex: 'mappings',
      width: 220,
      render: (_, template) => (
        <PermissionGate permissions={[TEMPLATE_MANAGE_PERMISSION]}>
          {(allowed) => (
            <Space direction="vertical" size={4}>
              {primaryMapping(template.mappings) ? (
                <>
                  <Typography.Text>{primaryMapping(template.mappings)?.mappingName}</Typography.Text>
                  <Typography.Text type="secondary">{mappingCountText(template.mappings.length)}</Typography.Text>
                </>
              ) : (
                <Typography.Text type="secondary">暂无映射</Typography.Text>
              )}
              {allowed ? (
                <Button
                  type="link"
                  size="small"
                  aria-label={`管理映射 ${template.templateName}`}
                  key="manage-mapping"
                  onClick={event => {
                    mappingOpener.current = captureOverlayOpener(event.currentTarget);
                    mappingManager.show(template);
                  }}
                >
                  管理映射
                </Button>
              ) : null}
            </Space>
          )}
        </PermissionGate>
      )
    },
    {
      title: '操作',
      key: 'actions',
      width: 320,
      render: (_, template) => (
        <Space wrap size={8}>
          <PermissionGate permissions={[TEMPLATE_MANAGE_PERMISSION]}>
            <Button icon={<EditOutlined aria-hidden />} disabled={fileBusy} onClick={() => openTemplateModal(template)}>
              编辑
            </Button>
            <Button
              icon={<UploadOutlined />}
              aria-label={`替换文件 ${template.templateName}`}
              disabled={fileBusy}
              onClick={() => {
                target.current = template;
                picker.current?.click();
              }}
            >
              替换文件
            </Button>
            {template.status !== 'RETIRED' && (
              <ActionPopconfirm
                title="保存停用草稿？发布后停止使用该模板。"
                okText="确定"
                cancelText="取消"
                onConfirm={() => handleRetire(template)}
              >
                <Button disabled={fileBusy} icon={<StopOutlined aria-hidden />}>停用</Button>
              </ActionPopconfirm>
            )}
          </PermissionGate>
          {replacementError?.id === template.id && (
            <Alert type="error" showIcon message={replacementError.message} />
          )}
          <MetadataVersionsAction identity={{ scope: 'APP', appId: template.appId, resourceType: 'DOCUMENT_TEMPLATE', resourceKey: template.id }}
            label="版本与发布" onPublished={() => { void loadTemplates(); }} />
          {template.status === 'RETIRED' && !template.draftRevisionId && !template.publishedRevisionId && (
            <PermissionGate permissions={[TEMPLATE_DELETE_PERMISSION]}>
              <ActionPopconfirm
                title="仅无业务关联时可删除，确认删除？"
                okText="确定"
                cancelText="取消"
                onConfirm={() => handleDelete(template)}
              >
                <Button danger disabled={fileBusy} icon={<DeleteOutlined aria-hidden />}>删除</Button>
              </ActionPopconfirm>
            </PermissionGate>
          )}
        </Space>
      )
    }
  ];

  function openCreateModal() {
    setError(null);
    templateDialog.show('new');
    setSelectedFile(null);
    configurationDraft.current = { value: {} };
  }

  function openTemplateModal(template: DocumentTemplate) {
    setError(null);
    templateDialog.show(template);
    setSelectedFile(null);
    configurationDraft.current = { value: template.configPayload ?? {} };
  }

  function openMappingModal(template: DocumentTemplate, mapping: DocumentTemplateMapping | null) {
    setError(null);
    mappingManager.handoff();
    mappingDialog.show({ template, mapping });
    mappingDraft.current = { value: mapping?.definition ?? EMPTY_MAPPING };
  }

  async function handleTemplateSubmit() {
    if (!templateDialog.open) return;
    setError(null);
    const values = await templateForm.validateFields();
    const { value: configPayload, error: configurationError } = configurationDraft.current;
    if (configurationError) {
      setInvalidFields(configurationFields.current);
      return;
    }
    if (creating && !selectedFile) {
      setError('请选择文档模板文件');
      return;
    }
    const templateCode = trimDocumentText(values.templateCode);
    const templateVersion = trimDocumentText(values.templateVersion);
    const codeError = documentCodeError(templateCode);
    if (codeError || templates.some(item => item.id !== editingTemplate?.id &&
      item.templateCode === templateCode && item.templateVersion === templateVersion)) {
      templateEditor.reportFieldError(templateForm, 'templateCode', codeError ?? '模板编码和版本已存在');
      return;
    }
    if (editingTemplate && editingTemplate.templateType !== values.templateType) {
      templateEditor.reportFieldError(templateForm, 'templateType', '请通过替换文件更改模板类型');
      return;
    }
    if (creating && selectedFile && (values.templateType === 'PDF_ACROFORM') !== (selectedFile.type === 'application/pdf')) {
      templateEditor.reportFieldError(templateForm, 'templateType', '文件与模板类型不匹配');
      return;
    }
    setSaving(true);
    try {
      const payload: SaveDocumentTemplatePayload = {
        versionNo: editingTemplate?.versionNo,
        templateCode,
        templateVersion,
        templateName: values.templateName,
        templateType: values.templateType,
        status: values.status,
        configPayload
      };
      if (creating && selectedFile) {
        await createDocumentTemplate(payload, selectedFile);
        message.success('文档模板草稿已创建，发布后生效');
      } else if (editingTemplate) {
        await updateDocumentTemplate(editingTemplate.id, payload);
        message.success('文档模板草稿已保存，发布后生效');
      }
      templateDialog.close();
      await loadTemplates();
    } catch (reason) {
      setError(errorMessage(reason, '文档模板保存失败'));
    } finally {
      setSaving(false);
    }
  }

  async function handleMappingSubmit() {
    if (!mappingDialog.open || !editingMapping) {
      return;
    }
    setError(null);
    const values = await mappingForm.validateFields();
    const mappingCode = trimDocumentText(values.mappingCode);
    const codeError = documentCodeError(mappingCode);
    if (codeError || editingMapping.template.mappings.some(item =>
      item.id !== editingMapping.mapping?.id && item.mappingCode === mappingCode)) {
      mappingEditor.reportFieldError(mappingForm, 'mappingCode', codeError ?? '字段映射编码重复');
      return;
    }
    let definition: DocumentTemplateMappingDefinition;
    if (mappingDraft.current.error) {
      setInvalidFields(mappingFields.current);
      return;
    }
    try {
      definition = validateMappingDefinition(mappingDraft.current.value);
    } catch (reason) {
      setError(reason instanceof Error ? reason.message : '字段映射 JSON 格式错误');
      return;
    }
    setSaving(true);
    try {
      if (editingMapping.mapping) {
        const updatedTemplate = await updateDocumentTemplateMapping(editingMapping.template.id, editingMapping.mapping.id, {
          versionNo: editingMapping.mapping.versionNo,
          mappingCode,
          mappingName: values.mappingName,
          status: values.status,
          definition
        });
        replaceTemplate(mergeMappingResponse(editingMapping.template, updatedTemplate));
        message.success('字段映射草稿已保存，与模板一起发布后生效');
      } else {
        const updatedTemplate = await createDocumentTemplateMapping(editingMapping.template.id, {
          mappingCode,
          mappingName: values.mappingName,
          status: values.status,
          definition
        });
        replaceTemplate(mergeMappingResponse(editingMapping.template, updatedTemplate));
        message.success('字段映射草稿已创建，与模板一起发布后生效');
      }
      mappingDialog.close();
    } catch (reason) {
      setError(errorMessage(reason, '字段映射保存失败'));
    } finally {
      setSaving(false);
    }
  }

  function replaceSelectedFile(input: HTMLInputElement) {
    const template = target.current;
    const file = input.files?.[0];
    target.current = undefined;
    input.value = '';
    if (!template || !file || fileBusy || replacementLock.isLocked()) return;
    const fileError = validateDocumentTemplateFile(file);
    if (fileError) {
      setReplacementError({ id: template.id, message: fileError });
      return;
    }
    const current = requests.begin('replaceFile');
    setReplacementError(undefined);
    setError(null);
    void replacementLock.run(async () => {
      try {
        await replaceDocumentTemplateFile(template.id, template.versionNo, file);
        if (!current()) return;
        message.success('模板草稿文件已替换，已发布文件继续保留');
        await loadTemplates();
      } catch (reason) {
        if (current()) setReplacementError({
          id: template.id,
          message: errorMessage(reason, '文档模板文件替换失败，请重新选择文件')
        });
      }
    });
  }

  async function handleRetire(template: DocumentTemplate) {
    setSaving(true);
    setError(null);
    try {
      await retireDocumentTemplate(template.id, template.versionNo);
      message.success('停用草稿已保存，发布后生效');
      await loadTemplates();
    } catch (reason) {
      setError(errorMessage(reason, '文档模板停用失败'));
    } finally {
      setSaving(false);
    }
  }

  async function handleDelete(template: DocumentTemplate) {
    return handleDeleteLock.run(async () => {
    setSaving(true);
    setError(null);
    try {
      await deleteDocumentTemplate(template.id, template.versionNo, 'delete retired document template');
      message.success('文档模板已删除');
      await loadTemplates();
    } catch (reason) {
      setError(errorMessage(reason, '文档模板删除失败'));
    } finally {
      setSaving(false);
    }

    });
  }

  async function handleDeleteMapping() {
    return handleDeleteMappingLock.run(async () => {
    if (!mappingDialog.open || !editingMapping?.mapping) {
      return;
    }
    setSaving(true);
    setError(null);
    try {
      await deleteDocumentTemplateMapping(
        editingMapping.template.id,
        editingMapping.mapping.id,
        editingMapping.mapping.versionNo
      );
      message.success('字段映射已删除');
      // A mapping removal advances the template revision. The DELETE response has no new version.
      await loadTemplates();
      mappingDialog.close();
    } catch (reason) {
      setError(errorMessage(reason, '字段映射删除失败', 'mapping'));
    } finally {
      setSaving(false);
    }

    });
  }

  const templateOpen = templateDialog.open;
  const templateEditor = useEditorInteraction({
    open: templateOpen,
    busy: saving,
    onClose: () => {
      templateDialog.close();
      setSelectedFile(null);
      setError(null);
    }
  });
  const mappingEditor = useEditorInteraction({
    open: mappingDialog.open,
    busy: saving,
    onClose: () => {
      mappingDialog.close();
      setError(null);
    }
  });

  // Nested JSON rows are not registered Form fields. Wait for the submit lock to release.
  useEffect(() => {
    if (!invalidFields || templateEditor.pending || mappingEditor.pending) return;
    setInvalidFields(null);
    const field = invalidFields.querySelector<HTMLElement>('input[aria-invalid="true"], textarea[aria-invalid="true"]');
    const source = field?.closest('details');
    if (source) source.open = true;
    field?.focus();
  }, [invalidFields, templateEditor.pending, mappingEditor.pending]);

  return (
    <Space direction="vertical" size={12} style={{ width: '100%' }}>
      <ConsolePageHeader title="文档模板"
        description="维护合同、业务单据等通用文档模板及字段映射；合同签署参数仍在合同模板中配置。模板文件与字段映射一起发布。保存修改生成草稿，运行时继续使用已发布版本。"
        primaryAction={<Space wrap>
          <Button icon={<ReloadOutlined aria-hidden />} onClick={loadTemplates} disabled={saving || replacementLock.pending} loading={loading}>
            刷新
          </Button>
          <PermissionGate permissions={[TEMPLATE_MANAGE_PERMISSION]}>
            <input
              ref={picker}
              type="file"
              hidden
              aria-label="选择替换的模板文件"
              accept={TEMPLATE_FILE_TYPES}
              disabled={fileBusy}
              onChange={event => replaceSelectedFile(event.currentTarget)}
            />
            <Button type="primary" icon={<PlusOutlined aria-hidden />} disabled={fileBusy} onClick={openCreateModal}>
              新增模板
            </Button>
          </PermissionGate>
        </Space>} />
      {error && !templateOpen && !editingMapping && <Alert type="error" message={error} showIcon />}
      <DataTableShell
        recordLayout={{ title: 'templateName', fields: ['templateType', 'currentFile'] }}
        ariaLabel="文档模板列表"
        columns={columns}
        dataSource={templates}
        loading={fileBusy}
        error={listError}
        onRetry={loadTemplates}
        scrollX={1100}
      />

      <Modal maskClosable={!templateEditor.pending} keyboard={!templateEditor.pending} closable={!templateEditor.pending} cancelButtonProps={{ disabled: templateEditor.pending }}
        title={creating ? '新增文档模板' : '编辑文档模板'}
        open={templateOpen}
        afterClose={templateDialog.afterClose}
        onCancel={() => void templateEditor.close()}
        onOk={() => void templateEditor.submit(async () => { await handleTemplateSubmit(); }, templateForm)}
        okText="确定"
        cancelText="取消"
        confirmLoading={templateEditor.pending}
        destroyOnHidden
      >
        <DraftNavigationGuard blocked={templateEditor.dirty} pending={templateEditor.pending} />
        {templateOpen && !templateEditor.pending && (templateEditor.error || error) &&
          <ConfirmationError message={templateEditor.error ?? error} />}
        <Form<TemplateFormValues> form={templateForm} layout="vertical" clearOnDestroy
          disabled={templateEditor.pending} scrollToFirstError={{ focus: true }} onValuesChange={templateEditor.markDirty}
          initialValues={{
            templateCode: editingTemplate?.templateCode ?? '',
            templateVersion: editingTemplate?.templateVersion ?? 'v1',
            templateName: editingTemplate?.templateName ?? '',
            templateType: editingTemplate?.templateType ?? 'DOCX_TEXT',
            status: editingTemplate?.status ?? 'ACTIVE'
          }}>
          {editingTemplate?.publishedRevisionId && <Alert type="info" message="首次发布后模板编码和模板版本固定；需要另一标识时请新增模板。名称和内容仍可编辑后发布。" />}
          <Form.Item name="templateCode" label="模板编码" rules={[{ required: true, whitespace: true, message: '请输入模板编码' }]}>
            <Input disabled={templateEditor.pending || Boolean(editingTemplate?.publishedRevisionId)} />
          </Form.Item>
          <Form.Item name="templateVersion" label="模板版本" rules={[{ required: true, whitespace: true, message: '请输入模板版本' }]}>
            <Input disabled={templateEditor.pending || Boolean(editingTemplate?.publishedRevisionId)} />
          </Form.Item>
          <Form.Item name="templateName" label="模板名称" rules={[{ required: true, whitespace: true, message: '请输入模板名称' }]}>
            <Input />
          </Form.Item>
          <Form.Item name="templateType" label="模板类型" rules={[{ required: true }]}>
            <Select style={{ width: '100%' }} placeholder="请选择" notFoundContent="暂无可选项"
              options={[
                { label: 'DOCX 文本模板', value: 'DOCX_TEXT' },
                { label: 'PDF 表单模板', value: 'PDF_ACROFORM' }
              ]}
            />
          </Form.Item>
          <Form.Item name="status" label="发布后的状态" rules={[{ required: true }]}>
            <Select style={{ width: '100%' }} placeholder="请选择" notFoundContent="暂无可选项"
              options={[
                { label: '草稿', value: 'DRAFT' },
                { label: '启用', value: 'ACTIVE' },
                { label: '停用', value: 'RETIRED' }
              ]}
            />
          </Form.Item>
          {creating && (
            <Form.Item label="模板文件" required extra="支持 DOCX / PDF，文件最大 16 MiB。">
              <Upload
                accept={TEMPLATE_FILE_TYPES}
                maxCount={1}
                disabled={templateEditor.pending}
                beforeUpload={(file) => {
                  if (templateEditor.isLocked()) return Upload.LIST_IGNORE;
                  const fileError = validateDocumentTemplateFile(file);
                  if (fileError) {
                    setError(fileError);
                    return Upload.LIST_IGNORE;
                  }
                  setError(null);
                  templateEditor.markDirty();
                  setSelectedFile(file);
                  return false;
                }}
                onRemove={() => {
                  if (templateEditor.isLocked()) return false;
                  templateEditor.markDirty();
                  setSelectedFile(null);
                  focusDialogButton(templateFileButton.current);
                }}
              >
                <Button ref={templateFileButton} icon={<UploadOutlined aria-hidden />}>选择 DOCX / PDF</Button>
              </Upload>
            </Form.Item>
          )}
          {(creating || editingTemplate) && <Form.Item label="配置 JSON">
            <div ref={configurationFields}>
              <DocumentObjectEditor label="配置" value={editingTemplate?.configPayload} draft={configurationDraft.current}
                disabled={templateEditor.pending} onEdit={templateEditor.markDirty} />
            </div>
          </Form.Item>}
        </Form>
      </Modal>

      <Modal maskClosable={!mappingEditor.pending} keyboard={!mappingEditor.pending} closable={!mappingEditor.pending} cancelButtonProps={{ disabled: mappingEditor.pending }}
        title={editingMapping?.mapping ? '编辑字段映射' : '新增字段映射'}
        open={mappingDialog.open}
        focusTriggerAfterClose={false}
        afterClose={() => {
          // Chrome can keep focus inside the closing modal until the next paint.
          const focused = document.activeElement;
          if (focused instanceof HTMLElement && mappingFooter.current?.closest('[role="dialog"]')?.contains(focused)) {
            focused.blur();
          }
          mappingDialog.afterClose();
          mappingOpener.current?.();
        }}
        onCancel={() => void mappingEditor.close()}
        onOk={() => void mappingEditor.submit(async () => { await handleMappingSubmit(); }, mappingForm)}
        okText="确定"
        cancelText="取消"
        confirmLoading={mappingEditor.pending}
        destroyOnHidden
        footer={(_, { OkBtn, CancelBtn }) => (
          <Space ref={mappingFooter}>
            {editingMapping?.mapping && (
              <PermissionGate permissions={[TEMPLATE_MANAGE_PERMISSION]}>
                <ActionPopconfirm
                  title="确认删除该字段映射？"
                  okText="确定"
                  cancelText="取消"
                  onConfirm={handleDeleteMapping}
                >
                  <Button danger>删除映射</Button>
                </ActionPopconfirm>
              </PermissionGate>
            )}
            <CancelBtn />
            <OkBtn />
          </Space>
        )}
      >
        <DraftNavigationGuard blocked={mappingEditor.dirty} pending={mappingEditor.pending} />
        {editingMapping && !mappingEditor.pending && (mappingEditor.error || error) &&
          <ConfirmationError message={mappingEditor.error ?? error} />}
        <Form<MappingFormValues> name="documentMapping" form={mappingForm} layout="vertical" clearOnDestroy
          disabled={mappingEditor.pending} scrollToFirstError={{ focus: true }} onValuesChange={mappingEditor.markDirty}
          initialValues={{
            mappingCode: editingMapping?.mapping?.mappingCode ?? 'default',
            mappingName: editingMapping?.mapping?.mappingName ?? '默认字段映射',
            status: editingMapping?.mapping?.status ?? 'ACTIVE'
          }}>
          <Form.Item name="mappingCode" label="映射编码" rules={[{ required: true, whitespace: true, message: '请输入映射编码' }]}>
            <Input />
          </Form.Item>
          <Form.Item name="mappingName" label="映射名称" rules={[{ required: true, whitespace: true, message: '请输入映射名称' }]}>
            <Input />
          </Form.Item>
          <Form.Item name="status" label="发布后的状态" rules={[{ required: true }]}>
            <Select style={{ width: '100%' }} placeholder="请选择" notFoundContent="暂无可选项"
              options={[
                { label: '草稿', value: 'DRAFT' },
                { label: '启用', value: 'ACTIVE' },
                { label: '停用', value: 'RETIRED' }
              ]}
            />
          </Form.Item>
          {editingMapping && <Form.Item label="字段映射 JSON" required>
            <div ref={mappingFields}>
              <DocumentObjectEditor label="字段映射" value={editingMapping.mapping?.definition ?? EMPTY_MAPPING}
                draft={mappingDraft.current} disabled={mappingEditor.pending} onEdit={mappingEditor.markDirty} />
            </div>
          </Form.Item>}
        </Form>
      </Modal>

      <Modal
        title={mappingManagerTemplate ? `管理字段映射 - ${mappingManagerTemplate.templateName}` : '管理字段映射'}
        open={mappingManager.open}
        focusTriggerAfterClose={mappingManager.focusTriggerAfterClose}
        onCancel={mappingManager.close}
        afterClose={mappingManager.afterClose}
        footer={null}
        destroyOnHidden
        width={720}
      >
        {mappingManagerTemplate ? (
          <Space direction="vertical" size={12} style={{ width: '100%' }}>
            <Typography.Text type="secondary">
              同一文档模板可保留多套映射；合同模板选择时通常只使用其中一套业务映射。
            </Typography.Text>
            <Button
              type="primary"
              icon={<PlusOutlined />}
              aria-label="新增映射"
              onClick={() => openMappingModal(mappingManagerTemplate, null)}
            >
              新增映射
            </Button>
            <ResponsiveTable
              recordLayout={{ title: 'mapping', status: 'status' }}
              rowKey="id"
              size="small"
              pagination={false}
              dataSource={mappingManagerTemplate.mappings}
              locale={{ emptyText: '暂无映射，可新增' }}
              columns={[
                {
                  title: '映射', key: 'mapping',
                  render: (_, mapping) => (
                    <Space direction="vertical" size={2}>
                      <Typography.Text>{mapping.mappingName}</Typography.Text>
                      <Typography.Text type="secondary">{mapping.mappingCode}</Typography.Text>
                    </Space>
                  )
                },
                {
                  title: '状态',
                  dataIndex: 'status',
                  width: 100,
                  render: (value: DocumentTemplateMapping['status']) => mappingStatusLabel(value)
                },
                {
                  title: '字段数', key: 'fieldCount',
                  width: 90,
                  render: (_, mapping) => mapping.definition.fields.length
                },
                {
                  title: '操作', key: 'actions',
                  width: 100,
                  render: (_, mapping) => (
                    <Button
                      size="small"
                      aria-label={`编辑映射 ${mapping.mappingName}`}
                      onClick={() => openMappingModal(mappingManagerTemplate, mapping)}
                    >
                      编辑
                    </Button>
                  )
                }
              ]}
            />
          </Space>
        ) : null}
      </Modal>
    </Space>
  );

  function replaceTemplate(updatedTemplate: DocumentTemplate) {
    setTemplates((current) => current.map((template) => (
      template.id === updatedTemplate.id ? updatedTemplate : template
    )));
  }

}

function primaryMapping(mappings: DocumentTemplateMapping[]) {
  const activeMappings = mappings.filter((mapping) => mapping.status === 'ACTIVE');
  return activeMappings.find(hasMappedFields)
    ?? mappings.find(hasMappedFields)
    ?? activeMappings[0]
    ?? mappings[0]
    ?? null;
}

function hasMappedFields(mapping: DocumentTemplateMapping) {
  return mapping.definition.fields.length > 0;
}

function mappingCountText(count: number) {
  return count > 1 ? `共 ${count} 个映射，列表仅显示主映射` : `共 ${count} 个映射`;
}

function DocumentObjectEditor({ label, value, draft, disabled, onEdit }: {
  label: string;
  value?: Record<string, unknown>;
  draft: ObjectDraft;
  disabled: boolean;
  onEdit: () => void;
}) {
  function storeValue(next: unknown) {
    if (!next || typeof next !== 'object' || Array.isArray(next)) throw new Error(`${label}必须是 JSON 对象`);
    draft.value = next as Record<string, unknown>;
  }

  function storeValidity(_entry: unknown, error?: string) {
    draft.error = error;
    onEdit();
  }

  function recordValidity(valid: boolean, error?: string) {
    draft.error = valid ? undefined : (error ?? `${label}格式错误`);
  }

  // Keep mixed arrays and keys the default object editor would normalize.
  if (hasMixedJsonArray(value) || hasNonCanonicalKeys(value)) {
    return <JsonValueEditor mode="source" label={label} value={JSON.stringify(value)} disabled={disabled}
      sourceSummary={`导入或查看 ${label} JSON 源码`}
      onChange={source => storeValue(JSON.parse(source))} onDraftChange={storeValidity} onValidityChange={recordValidity} />;
  }
  return <JsonValueEditor kind="object" label={label} value={value} disabled={disabled}
    onChange={storeValue} onDraftChange={storeValidity} onValidityChange={recordValidity} />;
}

function hasNonCanonicalKeys(value: unknown): boolean {
  return Boolean(value && typeof value === 'object' && Object.entries(value).some(
    ([key, child]) => !key || key.trim() !== key || hasNonCanonicalKeys(child)
  ));
}

function validateMappingDefinition(value: Record<string, unknown>): DocumentTemplateMappingDefinition {
  if (!Array.isArray(value.fields)) throw new Error('字段映射的 fields 必须是数组');
  if (value.fields.some(field => !field || typeof field !== 'object' || Array.isArray(field))) {
    throw new Error('字段映射的每一项必须是对象');
  }
  if (Object.keys(value).some(key => key !== 'fields')) throw new Error('字段映射只支持 fields 属性');
  return { fields: value.fields };
}

function typeLabel(value: DocumentTemplateType) {
  return value === 'PDF_ACROFORM' ? 'PDF 表单' : 'DOCX 文本';
}

function statusLabel(value: DocumentTemplateStatus) {
  if (value === 'DRAFT') {
    return '草稿';
  }
  if (value === 'RETIRED') {
    return '停用';
  }
  return '启用';
}

function mappingStatusLabel(value: DocumentTemplateMapping['status']) {
  if (value === 'DRAFT') {
    return '草稿';
  }
  if (value === 'RETIRED') {
    return '停用';
  }
  return '启用';
}

function mergeMappingResponse(previous: DocumentTemplate, updated: DocumentTemplate): DocumentTemplate {
  return {
    ...updated,
    currentFile: updated.currentFile ?? previous.currentFile
  };
}

function errorMessage(reason: unknown, fallback: string, subject: 'template' | 'mapping' = 'template') {
  if (reason instanceof ApiError) {
    if (reason.code === 'DOCUMENT_TEMPLATE_MAPPING_IN_USE') {
      return '该字段映射已被业务引用，不能删除';
    }
    if (reason.code === 'DOCUMENT_TEMPLATE_IN_USE') {
      if (subject === 'mapping') {
        return '该字段映射已被业务引用，不能删除';
      }
      return '该文档模板已被业务引用，不能删除';
    }
    return reason.message || fallback;
  }
  return reason instanceof Error ? reason.message : fallback;
}
