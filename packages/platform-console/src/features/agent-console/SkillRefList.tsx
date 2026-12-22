import { Alert, Button, Select, Space } from 'antd';
import { useEffect, useState } from 'react';

import type { AgentSkillDetail, AgentSkillSummary } from '../../entities/agent/types';
import { getAgentSkill } from '../../shared/api/agentApi';
import { SkillDetailDrawer } from './SkillDetailDrawer';

export type SkillRefValue = { skillCode: string; releaseNo: number };

export function SkillRefList({ value, onChange, skills, disabled = false }: {
  value: SkillRefValue[]; onChange: (value: SkillRefValue[]) => void;
  skills: AgentSkillSummary[]; disabled?: boolean;
}) {
  return <Space direction="vertical" size={8} style={{ width: '100%' }}>
    {value.map((item, index) => <SkillRefRow key={index} item={item} index={index} skills={skills} disabled={disabled}
      onChange={(next) => onChange(value.map((old, i) => i === index ? next : old))}
      onRemove={() => onChange(value.filter((_, i) => i !== index))} />)}
    <Button disabled={disabled} onClick={() => onChange([...value, { skillCode: '', releaseNo: 0 }])}>添加 Skill</Button>
  </Space>;
}

function SkillRefRow({ item, index, skills, disabled, onChange, onRemove }: {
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
  return <Space direction="vertical">
    <Space wrap>
      <Select aria-label={`Skill ${index + 1}`} value={item.skillCode || undefined} style={{ minWidth: 220 }} disabled={disabled}
        placeholder="选择 Skill" showSearch options={skills.filter((skill) => skill.lastReleaseNo > 0).map((skill) => ({ value: skill.skillCode, label: skill.skillCode }))}
        onChange={(skillCode) => onChange({ skillCode, releaseNo: 0 })} />
      <Select aria-label={`Skill 版本 ${index + 1}`} value={item.releaseNo || undefined} style={{ minWidth: 120 }} disabled={disabled}
        placeholder="ACTIVE 版本" options={releases.map((release) => ({ value: release.releaseNo, label: `r${release.releaseNo}` }))}
        onChange={(releaseNo) => onChange({ ...item, releaseNo })} />
      <Button disabled={!selected} onClick={() => setPreview(true)}>预览 Skill</Button>
      <Button aria-label={`移除 Skill ${index + 1}`} disabled={disabled} onClick={onRemove}>移除</Button>
    </Space>
    {error ? <Alert type="error" message={error} /> : null}
    {detail && releases.length === 0 ? <Alert type="warning" message="此 Skill 暂无 ACTIVE 版本" /> : null}
    {selected && selected.status !== 'ACTIVE' ? <Alert type="warning" message="引用版本已停用，请重新选择 ACTIVE 版本" /> : null}
    {preview && selected && selected.definitionId === definitionId && (
      <SkillDetailDrawer open definitionId={definitionId} initialReleaseId={selected.releaseId}
        allowManagement={false} onClose={() => setPreview(false)} />
    )}
  </Space>;
}
