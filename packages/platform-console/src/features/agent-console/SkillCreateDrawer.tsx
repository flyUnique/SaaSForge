import type { ReactNode } from 'react';
import { Form, Input, Select, Space, Typography } from 'antd';
import { useEffect, useRef, useState } from 'react';

import type {
  CreateAgentSkillReleaseRequest,
  AgentCapability,
  AgentMetadataScope,
  AgentSkillSummary
} from '../../entities/agent/types';
import { createAgentSkillDefinition, createAgentSkillRelease } from '../../shared/api/agentApi';
import { DraftNavigationGuard } from '../../shared/hooks/useDraftNavigationGuard';
import { useEditorInteraction } from '../../shared/hooks/useEditorInteraction';
import { useSubmissionLock } from '../../shared/hooks/useSubmissionLock';
import { validateForm } from '../../shared/utils/formValidation';
import { enumOptions, scopeLabels } from './agentEnumLabels';
import { CapabilityRefList, type CapabilityRefValue } from './CapabilityRefList';
import { CreateWizardShell, type WizardClose } from './CreateWizardShell';
import { createIdempotencyKey } from './createIdempotencyKey';
import { isAgentMutationRejected } from './mutationOutcome';
import { SkillRefList, type SkillRefListHandle, type SkillRefValue } from './SkillRefList';
import { SkillApplicabilityEditor, type SkillApplicability } from './SkillApplicabilityEditor';
import {
  SkillExternalReferenceEditor,
  validateSkillExternalReferences,
  type SkillExternalReferenceDraft
} from './SkillExternalReferenceEditor';

export type SkillCreateDrawerMode = 'create' | 'release';

export type SkillCreateDrawerProps = {
  open: boolean;
  mode: SkillCreateDrawerMode;
  skill?: AgentSkillSummary;
  capabilities: AgentCapability[];
  skills: AgentSkillSummary[];
  referencesFooter?: ReactNode;
  allowApp?: boolean;
  onScopeChange?: (metadataScope: AgentMetadataScope) => void;
  onClose: WizardClose;
  onCreated: () => Promise<void>;
};

const STEPS = ['基本信息', '正文与引用'];

export function SkillCreateDrawer({
  open,
  mode,
  skill,
  capabilities,
  skills,
  onClose,
  referencesFooter,
  allowApp = false,
  onScopeChange,
  onCreated
}: SkillCreateDrawerProps) {
  const [definitionForm] = Form.useForm<{ metadataScope: AgentMetadataScope; code: string; name: string; description?: string }>();
  const [bodyForm] = Form.useForm<{ body: string }>();
  const minCurrent = mode === 'create' ? 0 : 1;
  const [current, setCurrent] = useState(minCurrent);
  const [error, setError] = useState<string>();
  const [submitting, setSubmitting] = useState(false);
  const [createdSkill, setCreatedSkill] = useState<AgentSkillSummary | undefined>(skill);
  const [capabilityRefs, setCapabilityRefs] = useState<CapabilityRefValue[]>([]);
  const skillRefList = useRef<SkillRefListHandle>(null);
  const [skillRefs, setSkillRefs] = useState<SkillRefValue[]>([]);
  const [definitionUnknown, setDefinitionUnknown] = useState(false);
  const [resources, setResources] = useState<SkillExternalReferenceDraft[]>([]);
  const request = useRef<CreateAgentSkillReleaseRequest>();
  const saved = useRef(false);
  const session = useRef('');
  const locked = submitting || Boolean(request.current);
  const [applicability, setApplicability] = useState<SkillApplicability>({});
  const submit = useSubmissionLock();
  const editor = useEditorInteraction({
    open,
    identity: `${mode}:${skill?.definitionId ?? 'new'}`,
    busy: submitting,
    onClose: () => onClose({
      refresh: Boolean((mode === 'create' && createdSkill) || definitionUnknown || request.current)
    })
  });

  useEffect(() => {
    if (!open) {
      if (session.current) { bodyForm.resetFields(); request.current = undefined; }
      session.current = ''; return;
    }
    const identity = `${mode}:${skill?.definitionId ?? 'new'}`;
    if (session.current === identity) return;
    session.current = identity; request.current = undefined; saved.current = false;
    setResources([]); setDefinitionUnknown(false);
    setError(undefined);
    setSubmitting(false);
    setCapabilityRefs([]);
    setSkillRefs([]);
    setApplicability({});
    bodyForm.setFieldsValue({
      body: '## Skill\n\nDescribe how the agent should use this skill.'
    });
    if (mode === 'create') {
      definitionForm.setFieldsValue({ metadataScope: 'TENANT', code: '', name: '', description: '' });
      setCreatedSkill(undefined);
      setCurrent(0);
      return;
    }
    setCreatedSkill(skill);
    setCurrent(1);
  }, [bodyForm, definitionForm, mode, open, skill]);

  async function handleNext() {
    setError(undefined);
    if (!allowApp && (createdSkill?.metadataScope ?? definitionForm.getFieldValue('metadataScope')) === 'APP') {
      setError('只有平台管理员可以维护应用范围的 Skill。');
      return;
    }
    if (current === 0) {
      if (createdSkill) {
        setCurrent(1);
        return;
      }
      const values = await validateForm(definitionForm);
      if (!values) return;
      try {
        setSubmitting(true);
        const detail = await createAgentSkillDefinition(values);
        editor.markClean();
        setCreatedSkill(detail.definition);
        setCurrent(1);
      } catch (caught) {
        const rejected = isAgentMutationRejected(caught);
        if (!rejected) setDefinitionUnknown(true);
        setError(rejected && caught instanceof Error ? caught.message : 'Skill 创建结果未知，请在 Skill 列表核对当前编码；找到后从该定义继续新建 Release。');
      } finally {
        setSubmitting(false);
      }
      return;
    }
    const active = createdSkill ?? skill;
    if (!active) {
      setError('缺少 Skill Definition');
      return;
    }
    const values = await validateForm(bodyForm);
    if (!values) return;
    if (!request.current && skillRefList.current?.validate() === false) return;
    setSubmitting(true);
    try {
      request.current ??= {
        metadataScope: active.metadataScope,
        body: values.body,
        resourceRefs: validateSkillExternalReferences(resources),
        applicability,
        skillRefs: skillRefs.filter((item) => item.skillCode),
        capabilityRefs: capabilityRefs.filter((item) => item.capabilityCode),
        idempotencyKey: createIdempotencyKey('agent-skill-release')
      };
      if (!saved.current) {
        await createAgentSkillRelease(active.definitionId, request.current);
        saved.current = true;
        editor.markClean();
      }
      await onCreated();
      onClose();
    } catch (caught) {
      if (!saved.current && isAgentMutationRejected(caught)) request.current = undefined;
      setError(caught instanceof Error ? caught.message : 'Skill Release 创建失败');
    } finally {
      setSubmitting(false);
    }
  }

  return (
    <CreateWizardShell
      title={mode === 'release' ? '新建 Skill Release' : '创建 Skill'}
      open={open}
      steps={STEPS}
      current={current}
      definitionSaved={mode === 'create' && !definitionUnknown && !saved.current ? Boolean(createdSkill) : undefined}
      submitting={submitting}
      error={error}
      nextDisabled={definitionUnknown}
      onClose={() => void editor.close()}
      onBack={current > minCurrent ? () => setCurrent(current - 1) : undefined}
      onNext={() => void submit.run(handleNext)}
    >
      <DraftNavigationGuard blocked={editor.dirty} pending={editor.pending} />
      {mode === 'create' ? (
        <div style={{ display: current === 0 ? 'block' : 'none' }}>
          <Form scrollToFirstError={{ focus: true }} form={definitionForm} layout="vertical"
            disabled={submitting || definitionUnknown || Boolean(createdSkill)}
            onValuesChange={(values: { metadataScope?: AgentMetadataScope }) => {
              editor.markDirty();
              if (values.metadataScope) onScopeChange?.(values.metadataScope);
            }}
            initialValues={{ metadataScope: 'TENANT' }}>
            <Form.Item label="范围" name="metadataScope" rules={[{ required: true }]}>
              <Select options={enumOptions(scopeLabels).filter(option => allowApp || option.value === 'TENANT')} />
            </Form.Item>
            <Form.Item label="编码" name="code" rules={[{ required: true }]}>
              <Input />
            </Form.Item>
            <Form.Item label="名称" name="name" rules={[{ required: true }]}>
              <Input />
            </Form.Item>
            <Form.Item label="描述" name="description">
              <Input.TextArea autoSize={{ minRows: 2, maxRows: 4 }} />
            </Form.Item>
          </Form>
        </div>
      ) : null}
      <div style={{ display: current === 1 ? 'block' : 'none' }}>
        <Form scrollToFirstError={{ focus: true }} form={bodyForm} disabled={locked} onValuesChange={editor.markDirty}
          layout="vertical" initialValues={{ body: '## Skill\n\nDescribe how the agent should use this skill.' }}>
          <Form.Item label="Skill Body" name="body" rules={[{ required: true, whitespace: true, message: '请填写 Skill Body' }]}>
            <Input.TextArea autoSize={{ minRows: 8, maxRows: 16 }} />
          </Form.Item>
        </Form>
        <Space direction="vertical" size={16} style={{ width: '100%' }}>
          <div>
            <Typography.Text>能力引用</Typography.Text>
            <CapabilityRefList value={capabilityRefs} onChange={(value) => { editor.markDirty(); setCapabilityRefs(value); }} capabilities={capabilities} disabled={locked} />
          </div>
          <div>
            <Typography.Text>Skill 引用</Typography.Text>
            <SkillRefList ref={skillRefList} value={skillRefs} onChange={(value) => { editor.markDirty(); setSkillRefs(value); }}
              skills={skills.filter((candidate) => (createdSkill ?? skill)?.metadataScope !== 'APP' || candidate.metadataScope === 'APP')} disabled={locked} />
          </div>
          {referencesFooter}
          <SkillExternalReferenceEditor value={resources} onChange={(value) => { editor.markDirty(); setResources(value); }} disabled={locked} />
          <SkillApplicabilityEditor value={applicability} onChange={(value) => { editor.markDirty(); setApplicability(value); }} disabled={locked} />
        </Space>
      </div>
    </CreateWizardShell>
  );
}
