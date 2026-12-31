import { requiredAgentTags, normalizeAgentTags } from './agentTagRules';
import { agentAliasError } from '../../entities/agent/alias';
import { validateForm } from '../../shared/utils/formValidation';
import { DraftNavigationGuard } from '../../shared/hooks/useDraftNavigationGuard';
import { useEditorInteraction } from '../../shared/hooks/useEditorInteraction';
import { useAgentPickerRetry } from './useAgentPickerRetry';
import { useSubmissionLock } from '../../shared/hooks/useSubmissionLock';
import type { ReactNode } from 'react';
import { Alert, Button, Collapse, Form, Input, InputNumber, Select, Space, Typography } from 'antd';
import { useCallback, useEffect, useMemo, useRef, useState } from 'react';

import type {
  AgentAlias,
  CreateAgentReleaseRequest,
  CreateAgentDefinitionRequest,
  PutAgentAliasRequest,
  AgentCapability,
  AgentDataClassification,
  AgentDefinitionSummary,
  AgentMetadataScope,
  AgentModelProfile,
  AgentReleaseDetail,
  AgentSkillSummary
} from '../../entities/agent/types';
import {
  createAgentDefinition,
  createAgentDefinitionRelease,
  getAgentDefinition,
  putAgentReleaseAlias,
  publishAgentDefinitionRelease
} from '../../shared/api/agentApi';
import { ApiError } from '../../shared/api/httpClient';
import {
  JsonObjectEditor,
  type JsonObjectEditorHandle
} from '../../shared/ui/JsonEditor/JsonObjectEditor';
import { normalizeTextBudget, validTextBudget } from '../../entities/agent/budget';
import { parseBudgetInput, positiveIntegerBudgetRule, textBudgetFields, textBudgetRule } from './agentBudgetFormRules';
import {
  approvalModeLabels,
  classificationLabels,
  enumOptions,
  riskLabels,
  scopeLabels
} from './agentEnumLabels';
import { CapabilityRefList, type CapabilityRefValue } from './CapabilityRefList';
import { CreateWizardShell, type WizardClose } from './CreateWizardShell';
import { isAgentMutationRejected } from './mutationOutcome';
import { buildCreateReleaseRequest } from './releaseRequest';
import { SkillRefList, type SkillRefListHandle, type SkillRefValue } from './SkillRefList';

export type AgentCreateDrawerMode = 'create' | 'release' | 'alias';

export type AgentCreateDrawerProps = {
  open: boolean;
  mode: AgentCreateDrawerMode;
  definition?: AgentDefinitionSummary;
  modelProfiles: AgentModelProfile[];
  capabilities: AgentCapability[];
  skills: AgentSkillSummary[];
  canPublish?: boolean;
  referencesFooter?: ReactNode;
  onScopeChange?: (metadataScope: AgentMetadataScope) => void;
  onClose: WizardClose;
  onCreated: () => Promise<void>;
};

type DefinitionFormValues = {
  metadataScope: AgentMetadataScope;
  code: string;
  name: string;
  description?: string;
};

type ReleaseFormValues = {
  systemInstruction: string;
  modelProfileCode: string;
  inputMessageClassification: AgentDataClassification;
  outputMessageClassification: AgentDataClassification;
  maxModelTurns: number;
  maxToolCalls: number;
  maxWriteActions: number;
  maxWallClockMillis: string;
  maxInputTokens: string;
  maxOutputTokens: string;
  maxOutputBytes: string;
  minimumRiskLevel: ReleaseRequestMinimumRisk;
  minimumApprovalMode: ReleaseRequestApproval;
  audiences: string[];
};

type ReleaseRequestMinimumRisk = Parameters<typeof buildCreateReleaseRequest>[0]['minimumRiskLevel'];
type ReleaseRequestApproval = Parameters<typeof buildCreateReleaseRequest>[0]['minimumApprovalMode'];

type AliasFormValues = {
  aliasCode: string;
  releaseId: string;
};

const STEPS = ['基本信息', '模型与指令', '能力与 Skill', '限额与分级', '绑定 Alias'];
const DEFAULT_OUTPUT_SCHEMA: Record<string, unknown> = { type: 'object' };

export function AgentCreateDrawer({
  open,
  mode,
  definition,
  modelProfiles,
  capabilities,
  skills,
  onClose,
  referencesFooter,
  onScopeChange,
  canPublish = false,
  onCreated
}: AgentCreateDrawerProps) {
  const submitDefinitionLock = useSubmissionLock();
  const submitReleaseLock = useSubmissionLock();
  const submitAliasLock = useSubmissionLock();
  const [definitionForm] = Form.useForm<DefinitionFormValues>();
  const [releaseForm] = Form.useForm<ReleaseFormValues>();
  const [aliasForm] = Form.useForm<AliasFormValues>();
  const outputSchemaRef = useRef<JsonObjectEditorHandle>(null);
  const minCurrent = mode === 'create' ? 0 : mode === 'release' ? 1 : 4;
  const [current, setCurrent] = useState(minCurrent);
  const [advancedOpen, setAdvancedOpen] = useState(false);
  const [error, setError] = useState<string>();
  const [submitting, setSubmitting] = useState(false);
  const [createdDefinition, setCreatedDefinition] = useState<AgentDefinitionSummary>();
  const [createdRelease, setCreatedRelease] = useState<AgentReleaseDetail>();
  const [aliasContext, setAliasContext] = useState<{
    releases: AgentReleaseDetail[];
    aliases: AgentAlias[];
    error?: string;
  }>();
  const [capabilityRefs, setCapabilityRefs] = useState<CapabilityRefValue[]>([]);
  const skillRefList = useRef<SkillRefListHandle>(null);
  const [skillRefs, setSkillRefs] = useState<SkillRefValue[]>([]);
  const [outputSchema, setOutputSchema] = useState<Record<string, unknown>>(DEFAULT_OUTPUT_SCHEMA);
  const [definitionUnknown, setDefinitionUnknown] = useState(false);
  const definitionRequest = useRef<CreateAgentDefinitionRequest>();
  const releaseRequest = useRef<CreateAgentReleaseRequest>();
  const selectedCode = Form.useWatch('aliasCode', aliasForm);
  const selectedAlias = aliasContext?.aliases.find(alias => alias.aliasCode === selectedCode?.trim());
  const needsAlias = mode === 'alias' || canPublish;
  const aliasBlocked = current === 4 && needsAlias && !aliasContext?.releases.length;
  const aliasRequest = useRef<{ code: string; request: PutAgentAliasRequest }>();
  const aliasSaved = useRef(false);
  const session = useRef('');
  const aliasContextGeneration = useRef(0);
  const definitionLocked = submitting || Boolean(createdDefinition || definitionRequest.current);
  const releaseLocked = submitting || Boolean(createdRelease || releaseRequest.current);
  const editor = useEditorInteraction({
    open,
    identity: `${mode}:${definition?.definitionId ?? 'new'}`,
    busy: submitting,
    onClose: () => onClose({
      refresh: Boolean(definitionRequest.current || releaseRequest.current || aliasRequest.current)
    })
  });

  const title = mode === 'alias' ? '绑定 Alias' : mode === 'release' ? '新建 Release' : '创建 Agent';

  const modelOptions = useMemo(
    () => modelProfiles.map((profile) => ({ value: profile.code, label: profile.code })),
    [modelProfiles]
  );

  const loadAliasContext = useCallback(async (definitionId: string, selectedReleaseId?: string) => {
    const generation = ++aliasContextGeneration.current;
    setAliasContext(undefined);
    aliasForm.setFieldValue('releaseId', undefined);
    try {
      const detail = await getAgentDefinition(definitionId);
      if (generation !== aliasContextGeneration.current) return;
      setCreatedDefinition(detail.definition);
      const releases = detail.releases.filter(release => release.status === 'ACTIVE');
      setAliasContext({ releases, aliases: detail.aliases });
      // Never silently redirect a newly published binding to a different release.
      const target = selectedReleaseId ? releases.find(item => item.releaseId === selectedReleaseId) : releases[0];
      if (target) aliasForm.setFieldValue('releaseId', target.releaseId);
      return true;
    } catch (caught) {
      if (generation === aliasContextGeneration.current) {
        setAliasContext({ releases: [], aliases: [], error: errorMessage(caught, 'Release 列表加载失败') });
      }
    }
  }, [aliasForm]);
  const aliasDefinition = createdDefinition ?? definition;
  const releasePicker = useAgentPickerRetry(
    open && current === 4 ? aliasDefinition?.definitionId : undefined,
    !!aliasContext,
    () => {
      if (aliasDefinition) {
        setError(undefined);
        void loadAliasContext(aliasDefinition.definitionId, createdRelease?.releaseId);
      }
    }
  );

  useEffect(() => {
    if (!open) {
      aliasContextGeneration.current++;
      session.current = '';
      return;
    }
    const identity = `${mode}:${definition?.definitionId ?? 'new'}`;
    if (session.current === identity) return;
    session.current = identity;
    aliasContextGeneration.current++;
    setDefinitionUnknown(false);
    setAdvancedOpen(false);
    definitionRequest.current = undefined;
    releaseRequest.current = undefined;
    aliasRequest.current = undefined;
    aliasSaved.current = false;
    setAliasContext(undefined);
    setError(undefined);
    setSubmitting(false);
    setCapabilityRefs([]);
    setSkillRefs([]);
    setOutputSchema(DEFAULT_OUTPUT_SCHEMA);
    aliasForm.setFieldsValue({ aliasCode: 'prod', releaseId: '' });
    setCreatedRelease(undefined);
    if (mode === 'create') {
      definitionForm.setFieldsValue({
        metadataScope: definition?.metadataScope ?? 'TENANT',
        code: '',
        name: '',
        description: ''
      });
      releaseForm.setFieldsValue(defaultReleaseValues(modelProfiles[0]?.code));
      setCurrent(0);
      setCreatedDefinition(undefined);
      return;
    }
    if (mode === 'release') {
      releaseForm.setFieldsValue(defaultReleaseValues(modelProfiles[0]?.code));
    }
    setCreatedDefinition(definition);
    setCurrent(minCurrent);
    if (mode === 'alias' && definition) {
      void loadAliasContext(definition.definitionId);
    }
  }, [aliasForm, definition, definitionForm, loadAliasContext, minCurrent, mode, modelProfiles, open, releaseForm]);

  useEffect(() => {
    if (!open || mode === 'alias' || releaseRequest.current || modelProfiles.length === 0) return;
    const selected = releaseForm.getFieldValue('modelProfileCode');
    if (!modelProfiles.some((profile) => profile.code === selected)) releaseForm.setFieldValue('modelProfileCode', modelProfiles[0].code);
  }, [open, mode, modelProfiles, releaseForm]);

  async function handleNext() {
    setError(undefined);
    if (current === 0) {
      await submitDefinition();
      return;
    }
    if (current === 1 && !releaseLocked && !releaseForm.getFieldValue('systemInstruction')?.trim()) {
      editor.reportFieldError(releaseForm, 'systemInstruction', '请填写系统指令');
      return;
    }
    if (current === 2 && !releaseLocked && skillRefList.current?.validate() === false) return;
    if (current < 3) {
      setCurrent(current + 1);
      return;
    }
    if (current === 3) {
      await submitRelease();
      return;
    }
    await submitAlias();
  }

  async function submitDefinition() {
    return submitDefinitionLock.run(async () => {
    if (createdDefinition) {
      setCurrent(1);
      return;
    }
    const values = definitionRequest.current ?? await validateForm(definitionForm);
    if (!values) {
      return;
    }
    setSubmitting(true);
    try {
      definitionRequest.current ??= normalizeOptionalText(values);
      const detail = await createAgentDefinition(definitionRequest.current);
      editor.markClean();
      setCreatedDefinition(detail.definition);
      setCurrent(1);
    } catch (caught) {
      const rejected = isAgentMutationRejected(caught);
      if (rejected) definitionRequest.current = undefined;
      else setDefinitionUnknown(true);
      setError(rejected ? errorMessage(caught, 'Agent 定义创建失败') : `${errorMessage(caught, '创建响应丢失')}。创建结果未知，请在定义列表核对当前编码；找到后从该定义继续新建 Release。`);
    } finally {
      setSubmitting(false);
    }

    });
  }

  async function submitRelease() {
    return submitReleaseLock.run(async () => {
    if (createdRelease) {
      setSubmitting(true);
      try { await publishAndAdvance(createdRelease); }
      catch (caught) { setError(errorMessage(caught, 'Release 发布失败')); }
      finally { setSubmitting(false); }
      return;
    }
    const activeDefinition = createdDefinition ?? definition;
    if (!activeDefinition) {
      setError('缺少 Agent Definition');
      return;
    }
    const values = {
      ...defaultReleaseValues(modelProfiles[0]?.code),
      ...releaseForm.getFieldsValue(true)
    };
    if (!values.systemInstruction?.trim() || !values.modelProfileCode) {
      setError('请填写模型与系统指令');
      setCurrent(1);
      return;
    }
    if (!releaseRequest.current) {
      if (textBudgetFields.some(({ name }) => !validTextBudget(values[name]))) setAdvancedOpen(true);
      if (!await validateForm(releaseForm)) return;
    }
    let schema = outputSchema;
    try {
      schema = outputSchemaRef.current?.validate() ?? outputSchema;
    } catch (caught) {
      setAdvancedOpen(true);
      setError(errorMessage(caught, '输出 Schema 无效'));
      return;
    }
    setSubmitting(true);
    let committed = false;
    try {
      releaseRequest.current ??= buildCreateReleaseRequest({
          metadataScope: activeDefinition.metadataScope,
          systemInstruction: values.systemInstruction,
          modelProfileCode: values.modelProfileCode,
          inputMessageClassification: values.inputMessageClassification,
          outputMessageClassification: values.outputMessageClassification,
          outputSchema: schema,
          capabilityRefs,
          skillRefs,
          audiences: normalizeAgentTags(values.audiences),
          maxModelTurns: values.maxModelTurns,
          maxToolCalls: values.maxToolCalls,
          maxWriteActions: values.maxWriteActions,
          maxWallClockMillis: values.maxWallClockMillis,
          maxInputTokens: values.maxInputTokens,
          maxOutputTokens: values.maxOutputTokens,
          maxOutputBytes: values.maxOutputBytes,
          minimumRiskLevel: values.minimumRiskLevel,
          minimumApprovalMode: values.minimumApprovalMode
        });
      const release = await createAgentDefinitionRelease(activeDefinition.definitionId, releaseRequest.current);
      committed = true;
      editor.markClean();
      setCreatedRelease(release);
      await publishAndAdvance(release);
    } catch (caught) {
      if (!committed && isAgentMutationRejected(caught)) releaseRequest.current = undefined;
      setError(errorMessage(caught, 'Agent Release 创建失败'));
    } finally {
      setSubmitting(false);
    }

    });
  }

  async function publishAndAdvance(release: AgentReleaseDetail) {
    if (!canPublish) { setCurrent(4); return; }
    let active = release;
    if (active.status !== 'ACTIVE') {
      // A previous publish may have committed even when its response was lost.
      if (createdRelease) {
        const context = await getAgentDefinition(release.definitionId);
        active = context.releases.find((item) => item.releaseId === release.releaseId) ?? release;
      }
      if (active.status !== 'ACTIVE') active = await publishAgentDefinitionRelease(release.definitionId, release.releaseId, {
        metadataScope: release.metadataScope, expectedVersionNo: active.versionNo
      });
    }
    setCreatedRelease(active);
    await loadAliasContext(release.definitionId, active.releaseId);
    setCurrent(4);
  }

  async function submitAlias() {
    return submitAliasLock.run(async () => {
    if (!canPublish && mode !== 'alias') { await skipAlias(); return; }
    if (aliasSaved.current) { await skipAlias(); return; }
    const activeDefinition = createdDefinition ?? definition;
    const values = aliasRequest.current
      ? { aliasCode: aliasRequest.current.code, releaseId: aliasRequest.current.request.releaseId }
      : await validateForm(aliasForm);
    if (!activeDefinition || !values) return;
    if (!aliasContext?.releases.some(release => release.releaseId === values.releaseId)) {
      setError('请选择已发布的 ACTIVE Release'); return;
    }
    const code = values.aliasCode.trim();
    aliasRequest.current ??= { code, request: {
      metadataScope: activeDefinition.metadataScope, releaseId: values.releaseId,
      expectedVersionNo: aliasContext.aliases.find((alias) => alias.aliasCode === code)?.versionNo ?? '0'
    } };
    setSubmitting(true);
    try {
      await putAgentReleaseAlias(activeDefinition.definitionId, aliasRequest.current.code, aliasRequest.current.request);
      aliasSaved.current = true;
      editor.markClean();
      await onCreated();
      onClose();
    } catch (caught) {
      if (caught instanceof ApiError && (caught.status === 409 || caught.code?.includes('CONFLICT'))) {
        aliasRequest.current = undefined;
        if (await loadAliasContext(activeDefinition.definitionId, values.releaseId)) {
          setError('Alias 已被修改，已重新加载当前版本。请重新选择并确认绑定。');
        }
      } else {
        if (!aliasSaved.current && isAgentMutationRejected(caught)) aliasRequest.current = undefined;
        setError(errorMessage(caught, 'Agent Alias 保存失败'));
      }
    } finally { setSubmitting(false); }

    });
  }

  async function skipAlias() {
    setSubmitting(true);
    try {
      await onCreated();
      onClose();
    } catch (caught) {
      setError(errorMessage(caught, '列表刷新失败，保存结果已保留'));
    } finally {
      setSubmitting(false);
    }
  }

  return (
    <CreateWizardShell
      title={title}
      open={open}
      steps={STEPS}
      current={current}
      definitionSaved={mode === 'create' && !definitionUnknown && !createdRelease ? Boolean(createdDefinition) : undefined}
      submitting={submitting}
      error={error}
      nextDisabled={definitionUnknown || aliasBlocked}
      showSkip={current === 4 && mode !== 'alias' && Boolean(createdRelease)}
      onClose={() => void editor.close()}
      onBack={current > minCurrent ? () => setCurrent(current - 1) : undefined}
      onNext={() => void handleNext()}
      onSkip={() => void skipAlias()}
    >
      <DraftNavigationGuard blocked={editor.dirty} pending={editor.pending} />
      {createdRelease?.status === 'ACTIVE' && (
        <Typography.Text type="secondary" role="status">Release 已发布。关闭后仍可从列表绑定 Alias。</Typography.Text>
      )}
      {mode === 'create' ? (
        <div style={{ display: current === 0 ? 'block' : 'none' }}>
          <Form scrollToFirstError={{ focus: true }} form={definitionForm} layout="vertical" disabled={definitionLocked} onValuesChange={(values: Partial<DefinitionFormValues>) => { editor.markDirty(); if (values.metadataScope) onScopeChange?.(values.metadataScope); }} initialValues={{ metadataScope: 'TENANT' }}>
            <Form.Item label="范围" name="metadataScope" rules={[{ required: true }]}>
              <Select options={enumOptions(scopeLabels)} />
            </Form.Item>
            <Form.Item label="编码" name="code" rules={[{ required: true, whitespace: true }]}>
              <Input placeholder="support-agent" />
            </Form.Item>
            <Form.Item label="名称" name="name" rules={[{ required: true, whitespace: true }]}>
              <Input />
            </Form.Item>
            <Form.Item label="描述" name="description">
              <Input.TextArea autoSize={{ minRows: 2, maxRows: 4 }} />
            </Form.Item>
          </Form>
        </div>
      ) : null}
      {mode !== 'alias' ? (
        <Form
          onValuesChange={editor.markDirty}
          scrollToFirstError={{ focus: true }} form={releaseForm}
          layout="vertical"
          disabled={releaseLocked}
          initialValues={defaultReleaseValues(modelProfiles[0]?.code)}
        >
          <div style={{ display: current === 1 ? 'block' : 'none' }}>
            <Form.Item label="Model Profile" name="modelProfileCode" rules={[{ required: true }]}>
              <Select options={modelOptions} showSearch />
            </Form.Item>
            <Form.Item label="系统指令" name="systemInstruction" rules={[{ required: true, whitespace: true }]}>
              <Input.TextArea autoSize={{ minRows: 6, maxRows: 12 }} />
            </Form.Item>
          </div>
          <div style={{ display: current === 2 ? 'block' : 'none' }}>
            <Space direction="vertical" size={16} style={{ width: '100%' }}>
              <div>
                <Typography.Text>能力引用</Typography.Text>
                <CapabilityRefList
                  value={capabilityRefs}
                  onChange={(value) => { editor.markDirty(); setCapabilityRefs(value); }}
                  capabilities={capabilities}
                  disabled={releaseLocked}
                />
              </div>
              <div>
                <Typography.Text>Skill 引用</Typography.Text>
                <SkillRefList ref={skillRefList}
                  value={skillRefs}
                  onChange={(value) => { editor.markDirty(); setSkillRefs(value); }}
                  skills={skills.filter((skill) => (createdDefinition ?? definition)?.metadataScope !== 'APP' || skill.metadataScope === 'APP')}
                  disabled={releaseLocked}
                />
              </div>
              {referencesFooter}
            </Space>
          </div>
          <div style={{ display: current === 3 ? 'block' : 'none' }}>
            <Form.Item label="输入分级" name="inputMessageClassification" rules={[{ required: true }]}>
              <Select options={enumOptions(classificationLabels)} />
            </Form.Item>
            <Form.Item label="输出分级" name="outputMessageClassification" rules={[{ required: true }]}>
              <Select options={enumOptions(classificationLabels)} />
            </Form.Item>
            <Form.Item label="最大模型轮次" name="maxModelTurns" rules={[positiveIntegerBudgetRule]}>
              <InputNumber min={1} changeOnBlur={false} style={{ width: '100%' }} onInput={(value) => releaseForm.setFields([{ name: 'maxModelTurns', value: parseBudgetInput(value) }])} />
            </Form.Item>
            <Form.Item label="最大工具调用数" name="maxToolCalls" rules={[positiveIntegerBudgetRule]}>
              <InputNumber min={1} changeOnBlur={false} style={{ width: '100%' }} onInput={(value) => releaseForm.setFields([{ name: 'maxToolCalls', value: parseBudgetInput(value) }])} />
            </Form.Item>
            <Form.Item label="最大写操作" name="maxWriteActions" rules={[positiveIntegerBudgetRule]}>
              <InputNumber min={1} changeOnBlur={false} style={{ width: '100%' }} onInput={(value) => releaseForm.setFields([{ name: 'maxWriteActions', value: parseBudgetInput(value) }])} />
            </Form.Item>
            <Form.Item label="风险下限" name="minimumRiskLevel" rules={[{ required: true }]}>
              <Select options={enumOptions(riskLabels)} />
            </Form.Item>
            <Form.Item label="审批模式下限" name="minimumApprovalMode" rules={[{ required: true }]}>
              <Select options={enumOptions(approvalModeLabels)} />
            </Form.Item>
            <Form.Item label="受众" name="audiences" rules={[requiredAgentTags('受众')]}>
              <Select mode="tags" tokenSeparators={[',']} />
            </Form.Item>
            <Collapse
              activeKey={advancedOpen ? ['advanced'] : []}
              onChange={keys => setAdvancedOpen(keys.includes('advanced'))}
              items={[{
                key: 'advanced',
                label: '高级',
                forceRender: true,
                children: (
                  <Space direction="vertical" size={12} style={{ width: '100%' }}>
                    {textBudgetFields.map(({ name, label }) => (
                      <Form.Item key={name} name={name} label={label} normalize={normalizeTextBudget} rules={[textBudgetRule]}>
                        <Input inputMode="numeric" />
                      </Form.Item>
                    ))}
                    <Typography.Text>输出 Schema</Typography.Text>
                    <JsonObjectEditor
                      ref={outputSchemaRef}
                      value={outputSchema}
                      onChange={setOutputSchema}
                      onEdit={editor.markDirty}
                      addButtonLabel="新增字段"
                      emptyText="默认 object schema"
                      ariaLabelPrefix="输出 Schema"
                      disabled={releaseLocked}
                    />
                  </Space>
                )
              }]}
            />
          </div>
        </Form>
      ) : null}
      <div style={{ display: current === 4 ? 'block' : 'none' }}>
        {!canPublish && mode !== 'alias' ? <Alert type="success" message="已保存待发布版本；需要发布权限的管理员发布后才能绑定 Alias。" /> : null}
        <Form onValuesChange={editor.markDirty} scrollToFirstError={{ focus: true }} form={aliasForm} layout="vertical" disabled={submitting || Boolean(aliasRequest.current) || (!canPublish && mode !== 'alias')} initialValues={{ aliasCode: 'prod' }}>
          {selectedAlias?.status === 'DISABLED' && <Alert type="warning" showIcon
            message="该别名已停用，改绑后仍会保持停用。"
            description="如需恢复访问，请在「资源与版本」中检查新目标并单独启用该别名。" />}
          <Form.Item label="Alias Code" name="aliasCode" required rules={[{
            validator: async (_, value: string | undefined) => {
              const error = agentAliasError(value);
              if (error) throw new Error(error);
            }
          }]}>
            <Input />
          </Form.Item>
          <div ref={releasePicker.field}>
            <Form.Item label="Release" name="releaseId" rules={[{ required: true, message: '请选择已发布的 ACTIVE Release' }]}>
              <Select
                aria-label="Release"
                loading={needsAlias && !aliasContext}
                disabled={aliasBlocked || !needsAlias || submitting || Boolean(aliasRequest.current)}
                options={aliasContext?.releases.map(release => ({
                  value: release.releaseId,
                  label: `${release.releaseId} / #${release.releaseNo}`
                }))}
              />
            </Form.Item>
            {aliasBlocked && (aliasContext
              ? <Alert type={aliasContext.error ? 'error' : 'info'} showIcon
                  message={aliasContext.error || '没有可绑定的已发布版本，请先发布版本。'}
                  action={<Button onClick={releasePicker.retry}>重试读取发布版本</Button>} />
              : <span role="status">正在读取发布版本…</span>)}
          </div>
        </Form>
      </div>
    </CreateWizardShell>
  );
}

function defaultReleaseValues(modelProfileCode: string | undefined): ReleaseFormValues {
  return {
    systemInstruction: '你是受控的业务 Agent。只能根据授权能力执行任务，遇到写操作或高风险能力时等待审批。',
    modelProfileCode: modelProfileCode ?? 'structured-default',
    inputMessageClassification: 'CONFIDENTIAL',
    outputMessageClassification: 'INTERNAL',
    maxModelTurns: 4,
    maxToolCalls: 8,
    maxWriteActions: 1,
    maxWallClockMillis: '300000',
    maxInputTokens: '16000',
    maxOutputTokens: '2000',
    maxOutputBytes: '65536',
    minimumRiskLevel: 'READ_ONLY',
    minimumApprovalMode: 'NONE',
    audiences: ['agent-runtime']
  };
}

function normalizeOptionalText<T extends Record<string, unknown>>(values: T): T {
  return Object.fromEntries(
    Object.entries(values).map(([key, value]) => [
      key,
      typeof value === 'string' && value.trim() === '' ? undefined : value
    ])
  ) as T;
}

function errorMessage(error: unknown, fallback: string) {
  return error instanceof Error && error.message ? error.message : fallback;
}
