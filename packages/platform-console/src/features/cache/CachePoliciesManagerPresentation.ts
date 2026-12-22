import type { CacheSaveResult } from '../../entities/cache/types';
import type { MetadataVersionPresentation } from '../../entities/metadata-change/types';

const modeLabels: Record<string, string> = {
  OFF: '关闭缓存（OFF）', LOCAL: '本地缓存（LOCAL）', REDIS: 'Redis 缓存（REDIS）', TIERED: '本地 + Redis 分层缓存（TIERED）'
};
export function cacheModeLabel(mode: string): string {
  return modeLabels[mode] ?? mode;
}

function withUnit(value: unknown, unit: string): string {
  if ((typeof value === 'number' && Number.isFinite(value)) || (typeof value === 'string' && /^\d+$/.test(value))) {
    return `${String(value).replace(/\B(?=(\d{3})+(?!\d))/g, ',')} ${unit}`;
  }
  return value == null ? '（未设置）' : String(value);
}
function milliseconds(value: unknown): string {
  return typeof value === 'number' && Number.isFinite(value) ? `${value / 1000} 秒` : withUnit(value, '毫秒');
}

export const cachePolicyVersionPresentation: MetadataVersionPresentation = {
  resourceLabel: '缓存策略',
  fields: [
    { path: '/mode', label: '缓存模式', formatValue: value => cacheModeLabel(String(value)) },
    { path: '/localTtlMs', label: '本地缓存有效期（L1 TTL）', formatValue: milliseconds },
    { path: '/redisTtlMs', label: 'Redis 有效期（L2 TTL）', formatValue: milliseconds },
    { path: '/negativeTtlMs', label: '空结果缓存有效期', formatValue: milliseconds },
    { path: '/maximumEntries', label: '最多缓存条数', formatValue: value => withUnit(value, '条') },
    { path: '/maximumWeightBytes', label: '本地缓存容量', formatValue: value => withUnit(value, '字节') },
    { path: '/maximumEntryBytes', label: '单条内容上限', formatValue: value => withUnit(value, '字节') },
    { path: '/allowSourceFallback', label: 'Redis 故障时允许回源', formatValue: value => value === true ? '允许' : value === false ? '不允许' : '（未设置）' }
  ]
};

export function cacheSaveConfirmation(result: CacheSaveResult) {
  return result.configurationStatus === 'DRAFT'
    ? '草稿已保存，发布后生效'
    : `已保存修订 ${result.savedRevision}，当前节点已生效`;
}
