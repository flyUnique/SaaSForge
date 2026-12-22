import { Space, Tag, Tooltip } from 'antd';
import type { PublicationStatus } from '../../shared/api/metadataReleaseApi';

const presentation: Record<PublicationStatus, { label: string; color: string; description: string }> = {
  NOT_INSTALLED: { label: '尚未生效', color: 'default', description: '完成依赖配置和安装后，再配置生效范围或正式应用。' },
  INSTALLED: { label: '安装就绪', color: 'default', description: '查看灰度生效状态需要相应权限。' },
  PENDING_APPLICATION: { label: '待正式应用', color: 'gold', description: '资源已安装，验收后可应用为本地稳定版本。' },
  PENDING_ACTIVATION: { label: '待启用', color: 'gold', description: '这次安装的候选版本尚未启用。' },
  ROUTE_ACTIVE: {label:'路由已生效',color:'processing',description:'新请求按已激活的版本策略选择；已受理请求保持原绑定。'},
  PAUSED: { label: '已停止放量', color: 'orange', description: '已暂停候选版本；新请求使用稳定基线，无基线时保持未启用。' },
  STABLE_BASELINE: { label: '稳定基线', color: 'blue', description: '这次安装的版本作为当前放量策略的稳定基线。' },
  ROLLED_BACK: { label: '已回滚', color: 'orange', description: '这次安装的候选版本已从生效策略回滚。' },
  SUPERSEDED: { label: '放量已结束', color: 'default', description: '原放量记录保留为历史，当前策略已不再选用此候选版本。' },
  FORMAL_APPLIED: { label: '已正式应用', color: 'success', description: '这次发布已完成正式应用，资源已转为可独立维护的本地版本。' },
  FORMAL_REVERTED: { label: '正式应用已撤回', color: 'orange', description: '这次正式应用已撤回；旧安装的灰度流程保持结束。' }
};

export function ReleasePublicationStatus({ status, pendingRevision }: { status?: PublicationStatus; pendingRevision?: boolean }) {
  const display = status ? presentation[status] : undefined;
  return <Space size={4} wrap>
    <Tooltip title={display?.description ?? '发布状态暂不可用，请刷新后重试。'}>
      <Tag color={display?.color ?? 'default'}>{display?.label ?? '状态暂不可用'}</Tag>
    </Tooltip>
    {pendingRevision && <Tooltip title="新修订已保存但尚未启用；这里显示的仍是当前生效状态。"><Tag>有待启用修订</Tag></Tooltip>}
  </Space>;
}
