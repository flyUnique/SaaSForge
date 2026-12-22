import { Alert, Button, Collapse, Descriptions, Empty, Space, Typography } from 'antd';
import { useCallback } from 'react';
import type { FileParseDebugFrozenTarget, FileParseDiagnosticEntry } from '../../../entities/file-parsing/debugTypes';
import { getFileParseProfile, listFileParseProfiles } from '../../../shared/api/fileParsingApi';
import { QueryFeedback } from './GoldenFeedback';
import { diagnosticIdentity } from './goldenResultModel';
import { findSimpleLayoutRule, matchesFrozenVersion } from './goldenRuleModel';
import { useGoldenQuery } from './useGoldenQuery';

type Props = { entry?: FileParseDiagnosticEntry; target?: FileParseDebugFrozenTarget; canReadProfile: boolean; canWriteProfile: boolean; onForbidden?: () => void; onEditDraft?: (profileCode: string, entry?: FileParseDiagnosticEntry) => void };
export function GoldenRulePanel({ entry, target, canReadProfile, canWriteProfile, onForbidden, onEditDraft }: Props) {
  const profiles = useGoldenQuery(canReadProfile && target ? `rule-profiles:${target.profileId}` : null, listFileParseProfiles, onForbidden);
  const profile = profiles.data?.find(item => item.profileId === target?.profileId);
  const profileCode = profile?.profileCode;
  const load = useCallback((signal: AbortSignal) => getFileParseProfile(profileCode!, signal), [profileCode]);
  const detail = useGoldenQuery(profile ? `rule-profile:${profile.profileCode}` : null, load, onForbidden);
  const version = target ? detail.data?.versions.find(item => matchesFrozenVersion(item, target)) : undefined;
  const loadRule = useCallback(async () => version && entry ? findSimpleLayoutRule(version, entry) : null, [version, entry]);
  const rule = useGoldenQuery(version && entry ? `${version.profileVersionId}:${version.rowVersionNo}:${diagnosticIdentity(entry)}` : null, loadRule);
  return <Space direction="vertical" className="golden-full-width" size="middle">
    {entry ? <Descriptions size="small" column={1} items={[
      { key: 'target', label: '提取目标', children: entry.target }, { key: 'path', label: '实际规则', children: entry.rulePath },
      { key: 'location', label: '执行位置', children: entry.location }
    ]} /> : <Empty image={Empty.PRESENTED_IMAGE_SIMPLE} description="选择诊断目标后查看实际规则" />}
    {entry && <Collapse items={[{ key: 'digest', label: '已存规则摘要', children: <Typography.Text code>{entry.ruleDigest}</Typography.Text> }]} />}
    {!canReadProfile && <Alert type="info" message="需要配置读取权限才能查看或编辑 Profile；已存诊断事实仍可读取。" />}
    <QueryFeedback query={profiles} /><QueryFeedback query={detail} />
    {target && detail.data && !version && <Alert type="warning" message="无法还原该运行的冻结配置" description="当前草稿或版本身份已变化，保留已存规则路径与摘要；不会用最新配置替代历史事实。" />}
    {profiles.data && target && !profile && <Alert type="info" message="当前授权目录中没有该 Profile，未尝试其他范围。" />}
    {version && <><Typography.Text type="secondary">原运行配置 · {profile?.displayName} · v{version.versionNo}</Typography.Text><QueryFeedback query={rule} />
      {rule.data && <Descriptions size="small" column={1} items={[{ key: 'anchor', label: '原运行锚点', children: String((rule.data.rule.anchor as Record<string, unknown>).text) }, { key: 'direction', label: '搜索方向', children: String(rule.data.rule.direction ?? 'RIGHT') }]} />}
      <Collapse items={[{ key: 'original', label: '原运行规则内容', children: <pre className="golden-literal">{JSON.stringify(rule.data?.rule ?? version.stageConfig, null, 2)}</pre> }]} />
    </>}
    {canReadProfile && canWriteProfile && target?.side === 'CANDIDATE' && profile && detail.data && onEditDraft && <Button type="primary" onClick={() => onEditDraft(profile.profileCode, entry)}>编辑候选配置草稿</Button>}
    {canReadProfile && target?.side === 'BASELINE' && <Typography.Text type="secondary">基线用于对照；切到候选侧编辑下一次运行的配置。</Typography.Text>}
  </Space>;
}
