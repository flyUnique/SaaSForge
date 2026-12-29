import { Alert, Button, Select, Space, type RefSelectProps } from 'antd';
import { forwardRef, useEffect, useImperativeHandle, useRef, useState, type Ref } from 'react';

import type { AgentSkillDetail, AgentSkillSummary } from '../../entities/agent/types';
import { getAgentSkill } from '../../shared/api/agentApi';
import { useFormListFocus } from '../../shared/hooks/useFormListFocus';
import { SkillDetailDrawer } from './SkillDetailDrawer';

export type SkillRefValue = { skillCode: string; releaseNo: number };

export type SkillRefListHandle = { validate: () => boolean };

export const SkillRefList = forwardRef<SkillRefListHandle, {
  value: SkillRefValue[]; onChange: (value: SkillRefValue[]) => void;
  skills: AgentSkillSummary[]; disabled?: boolean;
}>(function SkillRefList({ value, onChange, skills, disabled = false }, ref) {
  const focus = useFormListFocus();
  const missing = value.find(item => item.skillCode && !item.releaseNo);
  const versionRef = useRef<RefSelectProps>(null);
  const [invalid, setInvalid] = useState<SkillRefValue>();
  useImperativeHandle(ref, () => ({
    validate() {
      setInvalid(missing);
      if (missing) versionRef.current?.focus();
      return !missing;
    }
  }), [missing]);
  return <Space direction="vertical" size={8} style={{ width: '100%' }}>
    {value.map((item, index) => <SkillRefRow key={index} rowRef={focus.bind(index)} item={item} index={index} skills={skills} disabled={disabled}
      versionRef={item === missing ? versionRef : undefined} invalid={item === invalid}
      onChange={(next) => onChange(value.map((old, i) => i === index ? next : old))}
      onRemove={() => { focus.removing(index, value.length); onChange(value.filter((_, i) => i !== index)); }} />)}
    <Button key="add" ref={focus.bind('add')} disabled={disabled} onClick={() => {
      focus.adding(value.length);
      onChange([...value, { skillCode: '', releaseNo: 0 }]);
    }}>添加 Skill</Button>
  </Space>;
});

function SkillRefRow({ rowRef, item, index, skills, disabled, versionRef, invalid, onChange, onRemove }: {
  rowRef: Ref<HTMLDivElement>; versionRef?: Ref<RefSelectProps>; invalid: boolean;
  item: SkillRefValue; index: number; skills: AgentSkillSummary[]; disabled: boolean;
  onChange: (value: SkillRefValue) => void; onRemove: () => void;
}) {
  const definitionId = skills.find((skill) => skill.skillCode === item.skillCode)?.definitionId;
  const [detail, setDetail] = useState<AgentSkillDetail>();
  const [error, setError] = useState<string>();
  const [preview, setPreview] = useState(false);
  useEffect(() => {
    let stale = false;
    setDetail(undefined); setError(undefined); setPreview(false);
    if (definitionId) void getAgentSkill(definitionId).then((result) => { if (!stale) setDetail(result); })
      .catch((caught: unknown) => { if (!stale) setError(caught instanceof Error ? caught.message : 'Skill 版本加载失败'); });
    return () => { stale = true; };
  }, [definitionId]);
  const releases = detail?.releases.filter((release) => release.status === 'ACTIVE') ?? [];
  const selected = detail?.releases.find((release) => release.releaseNo === item.releaseNo);
  return <Space direction="vertical" style={{ width: '100%' }}>
    <div ref={rowRef} style={{ display: 'flex', gap: 8, flexWrap: 'wrap' }}>
      <Select aria-label={`Skill ${index + 1}`} value={item.skillCode || undefined} style={{ flex: '1 1 200px', minWidth: 0 }} disabled={disabled}
        placeholder="选择 Skill" showSearch options={skills.filter((skill) => skill.lastReleaseNo > 0).map((skill) => ({ value: skill.skillCode, label: skill.skillCode }))}
        onChange={(skillCode) => onChange({ skillCode, releaseNo: 0 })} />
      <Select ref={versionRef} status={invalid ? 'error' : undefined} aria-invalid={invalid}
        aria-label={`Skill 版本 ${index + 1}`} value={item.releaseNo || undefined} style={{ flex: '0 1 120px', minWidth: 0 }} disabled={disabled}
        placeholder="ACTIVE 版本" options={releases.map((release) => ({ value: release.releaseNo, label: `r${release.releaseNo}` }))}
        onChange={(releaseNo) => onChange({ ...item, releaseNo })} />
      <Space wrap>
        <Button disabled={!selected} onClick={() => setPreview(true)}>预览 Skill</Button>
        <Button aria-label={`移除 Skill ${index + 1}`} disabled={disabled} onClick={onRemove}>移除</Button>
      </Space>
    </div>
    {error ? <Alert type="error" message={error} /> : null}
    {invalid && <Alert type="error" message="请选择 Skill 版本" />}
    {detail && releases.length === 0 ? <Alert type="warning" message="此 Skill 暂无 ACTIVE 版本" /> : null}
    {selected && selected.status !== 'ACTIVE' ? <Alert type="warning" message="引用版本已停用，请重新选择 ACTIVE 版本" /> : null}
    {preview && selected && selected.definitionId === definitionId && (
      <SkillDetailDrawer open definitionId={definitionId} initialReleaseId={selected.releaseId}
        allowManagement={false} onClose={() => setPreview(false)} />
    )}
  </Space>;
}
