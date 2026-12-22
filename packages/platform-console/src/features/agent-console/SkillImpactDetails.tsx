import { Alert } from 'antd';
import type { AgentSkillRetirementImpact } from '../../entities/agent/types';
import { impactPageCount } from '../../shared/api/agentImpactPage';
import { stateLabels } from './agentEnumLabels';
import { ImpactPagination } from './ImpactPagination';

const kind = {
  AGENT_RELEASE: 'Agent 版本', AGENT_SKILL_RELEASE: 'Skill 版本', AGENT_ALIAS: '别名', AGENT_DRAFT: '草稿',
  AGENT_RUN: '执行', AGENT_APPROVAL: '审批', AGENT_SESSION: '会话', METADATA_INSTALLATION: '安装',
  AGENT_POLICY: '策略', AGENT_TOOL_CALL: '工具调用'
};

export function impactSummary({ total, blockingTotal, inFlightTotal, status }: AgentSkillRetirementImpact) {
  return total === '0' ? '未发现可见关联' : `可见关联 ${total} 项，阻断${status === 'STAGED' ? '废弃' : '普通停用'} ${blockingTotal} 项，在途 ${inFlightTotal} 项`;
}

export function SkillImpactSummary({ impact }: { impact: AgentSkillRetirementImpact }) {
  const { canRetire, hasOtherBlockers } = impact;
  const staged = impact.status === 'STAGED';
  const allowed = staged ? impact.canAbandon : canRetire;
  return <Alert type={allowed && !hasOtherBlockers && impact.blockingTotal === '0' ? 'info' : 'warning'} showIcon
    message={allowed ? impactSummary(impact) : staged ? '暂时无法废弃' : '暂时无法停用'}
    description={(!allowed || hasOtherBlockers) && <>
      {!allowed && <p>{impactSummary(impact)}</p>}
      {hasOtherBlockers && <p>还有其他阻断项，部分详情不可见。</p>}
      {!allowed && <div>请先切换版本引用或等待相关执行结束，再重新检查。</div>}
    </>} />;
}

export function SkillImpactDetails({ impact, onPage, busy }: {
  impact: AgentSkillRetirementImpact; onPage: (page: number) => void; busy: boolean;
}) {
  const { pageNo, pageSize, references, total, status } = impact;
  return <>
    <ImpactPagination pageNo={pageNo} totalPages={impactPageCount(total, pageSize)} disabled={busy} onPage={onPage} />
    {references.length > 0 && <ul style={{ paddingInlineStart: 18, overflowWrap: 'anywhere' }}>
      {references.map(ref => <li key={`${ref.resourceType}-${ref.metadataScope}-${ref.versionId}`}>
        {kind[ref.resourceType]} · {ref.metadataScope === 'APP' ? '应用' : '租户'} · {ref.resourceCode} · ID {ref.versionId}
        <div>{ref.depth === 1 ? '直接关联' : `间接关联（第 ${ref.depth} 层）`} · {stateLabels[ref.status] ?? ref.status}
          {ref.inFlight && ' · 在途'}{ref.blocking && (status === 'STAGED' ? ' · 阻断废弃' : ' · 阻断普通停用')}</div>
      </li>)}
    </ul>}
  </>;
}
