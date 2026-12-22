import { Space, Typography } from 'antd';
import type { FileParseFlowSummary } from '../../../shared/api/fileParsingToolFlowApi';

const purposes = {
  STAGE: '阶段执行',
  INITIAL_EXTRACT: '初始提取',
  REPAIR: '修复提取',
  RULE_REPLAY: '规则重放'
};

/** Render the persisted owner; ROOT and repair UNIT remain separate identities. */
export function FileParseFlowOwnerSummary({
  owner
}: {
  owner: FileParseFlowSummary['owner'];
}) {
  return (
    <Space
      direction="vertical"
      size={0}
      style={{ maxWidth: '100%', overflowWrap: 'anywhere' }}
    >
      <Typography.Text>
        {owner.owningStage}
        {owner.ownerKind === 'PRODUCTION_STAGE' ? (
          <>
            {' · 阶段执行'}
            {owner.projectionGroupId
              ? ` · 文档组 ${owner.projectionGroupId}`
              : ''}
          </>
        ) : (
          <>
            {` · ${purposes[owner.purpose]}`}
            {owner.ownerKind === 'DEBUG_CASE'
              ? ` · Case ${owner.runCaseId} · ${owner.side} · ROOT ${owner.rootCode}`
              : ` · ROOT ${owner.originalRootUnitId} · UNIT ${owner.unitId}`}
            {owner.repairRoundCode !== null
              ? ` · 修复轮次 ${owner.repairRoundCode}`
              : ''}
          </>
        )}
      </Typography.Text>
      {owner.ownerKind !== 'PRODUCTION_STAGE' &&
      owner.repairSourceDigest !== null ? (
        <Typography.Text type="secondary">
          修复来源摘要 {owner.repairSourceDigest}
        </Typography.Text>
      ) : null}
    </Space>
  );
}
