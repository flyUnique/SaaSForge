import { ActionPopconfirm } from '../../shared/design/ActionPopconfirm';
import { Alert, Button, Checkbox, Empty, Input, Tag } from 'antd';
import { useEffect, useLayoutEffect, useRef, useState } from 'react';
import { focusDrawerResult } from '../../shared/utils/overlayFocus';
import type {
  AgentStudioCapabilityBinding, AgentStudioResourceCatalog, AgentStudioSkillBinding, AgentStudioSkillResource
} from '../../entities/agent-studio/types';
import { listAgentStudioResources } from '../../shared/api/agentApi';

export async function loadStudioResources(definitionId: string, ids: string[], signal: AbortSignal) {
  const first = await listAgentStudioResources(definitionId, { skillReleaseIds: ids.slice(0, 100) }, signal);
  const boundSkills = [...first.boundSkills];
  for (let start = 100; start < ids.length; start += 100) {
    const batch = await listAgentStudioResources(definitionId, {
      skillKeyword: '', skillReleaseIds: ids.slice(start, start + 100)
    }, signal);
    boundSkills.push(...batch.boundSkills);
  }
  return { ...first, boundSkills };
}

type PanelProps<T> = {
  definitionId: string;
  resources: AgentStudioResourceCatalog;
  bindings: T[];
  onChange: (bindings: T[]) => void;
  disabled: boolean;
};

function useResourceQuery(definitionId: string) {
  const request = useRef<AbortController>();
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState<string>();
  useEffect(() => () => request.current?.abort(), []);

  async function load(query: Parameters<typeof listAgentStudioResources>[1], apply: (next: AgentStudioResourceCatalog) => void) {
    request.current?.abort();
    const controller = new AbortController();
    request.current = controller;
    setLoading(true);
    setError(undefined);
    try {
      const next = await listAgentStudioResources(definitionId, query, controller.signal);
      if (!controller.signal.aborted) apply(next);
    } catch (caught) {
      if (!controller.signal.aborted) setError(caught instanceof Error ? caught.message : '请重试');
    } finally {
      if (!controller.signal.aborted) setLoading(false);
    }
  }
  return { load, loading, error };
}

function useBindingRemoval() {
  const list = useRef<HTMLDivElement>(null);
  const removing = useRef<HTMLElement>();
  useLayoutEffect(() => {
    const trigger = removing.current;
    if (!trigger) return;
    removing.current = undefined;
    if (trigger.isConnected || !list.current) return;
    const next = list.current.querySelector<HTMLElement>('[data-unbind]:enabled')
      ?? list.current.querySelector<HTMLElement>('input:enabled, button:enabled')
      ?? list.current;
    focusDrawerResult(next, trigger);
  });
  return { list, removing };
}

export function AgentToolsPanel({ definitionId, resources, bindings, onChange, disabled }: PanelProps<AgentStudioCapabilityBinding>) {
  const [page, setPage] = useState(resources);
  const { list, removing } = useBindingRemoval();
  const { load, loading, error } = useResourceQuery(definitionId);
  const selected = new Set(bindings.map(item => item.capabilityVersionId));
  const visible = new Set(page.capabilities.map(item => item.capabilityVersionId));
  const remove = (id: string) => onChange(bindings.filter(item => item.capabilityVersionId !== id));
  return <div ref={list} className="agent-studio-resource-list" role="group" aria-label="工具绑定" tabIndex={-1}>
    {bindings.filter(item => !visible.has(item.capabilityVersionId)).map(item => (
      <div key={item.capabilityVersionId} className="agent-studio-resource-item">
        <Tag>已绑定</Tag>
        <span><strong>{item.capabilityRef.capabilityCode} · v{item.capabilityRef.capabilityVersion}</strong><small>当前列表未显示</small></span>
        <Button size="small" disabled={disabled} aria-label={`移除 ${item.capabilityRef.capabilityCode} v${item.capabilityRef.capabilityVersion}`} data-unbind
          onClick={event => { removing.current = event.currentTarget; remove(item.capabilityVersionId); }}>移除</Button>
      </div>
    ))}
    {page.capabilities.length ? page.capabilities.map(item => (
      <label key={item.capabilityVersionId} className="agent-studio-resource-item">
        <Checkbox disabled={disabled} checked={selected.has(item.capabilityVersionId)}
          onChange={event => event.target.checked ? onChange([...bindings, {
            capabilityVersionId: item.capabilityVersionId,
            capabilityRef: { capabilityCode: item.capabilityCode, capabilityVersion: item.capabilityVersion },
            riskLevel: item.riskLevel, minimumApprovalMode: item.minimumApprovalMode
          }]) : remove(item.capabilityVersionId)} />
        <span><strong>{item.capabilityCode}</strong><small>v{item.capabilityVersion} · {item.executionTarget}</small></span>
        <Tag color={item.riskLevel === 'READ_ONLY' ? 'green' : 'gold'}>{item.riskLevel}</Tag>
      </label>
    )) : <Empty description="当前范围没有可用工具" />}
    {error && <Alert type="error" message="加载工具失败" description={error} />}
    {page.nextCapabilityVersionId && <Button loading={loading} onClick={() => void load(
      { afterCapabilityVersionId: page.nextCapabilityVersionId },
      next => setPage({ ...next, capabilities: [...page.capabilities, ...next.capabilities] })
    )}>加载更多工具</Button>}
  </div>;
}

function bindingFor(item: AgentStudioSkillResource): AgentStudioSkillBinding {
  return {
    skillReleaseId: item.releaseId,
    skillRef: { skillCode: item.skillCode, releaseNo: item.releaseNo },
    contentHash: item.contentHash
  };
}

export function AgentSkillsPanel({ definitionId, resources, bindings, onChange, disabled }: PanelProps<AgentStudioSkillBinding>) {
  const [page, setPage] = useState(resources);
  const { list, removing } = useBindingRemoval();
  const [keyword, setKeyword] = useState('');
  const { load, loading, error } = useResourceQuery(definitionId);
  const selected = new Map(bindings.map(item => [item.skillRef.skillCode, item]));
  const visible = new Set(page.skills.map(item => item.releaseId));
  const known = new Map(page.boundSkills.map(item => [item.releaseId, item]));
  const remove = (id: string) => onChange(bindings.filter(item => item.skillReleaseId !== id));
  function search(value: string, afterSkillDefinitionId?: string) {
    const skillKeyword = value.trim();
    void load({ skillKeyword, afterSkillDefinitionId }, next => {
      const boundSkills = new Map(page.boundSkills.map(item => [item.releaseId, item]));
      for (const item of page.skills) boundSkills.set(item.releaseId, item);
      setKeyword(skillKeyword);
      setPage({ ...next, boundSkills: [...boundSkills.values()], skills: afterSkillDefinitionId ? [...page.skills, ...next.skills] : next.skills });
    });
  }
  return <div ref={list} className="agent-studio-resource-list" role="group" aria-label="技能绑定" tabIndex={-1}>
    <Input.Search aria-label="搜索技能" placeholder="按技能名称或编码搜索" allowClear onSearch={value => search(value)} loading={loading} />
    {error && <Alert type="error" message="加载技能失败，已保留上次结果" description={error} />}
    {bindings.filter(item => !visible.has(item.skillReleaseId)).map(item => {
      const exact = known.get(item.skillReleaseId);
      const verified = exact?.available && exact.contentHash === item.contentHash && exact.releaseNo === item.skillRef.releaseNo
        && exact.skillCode === item.skillRef.skillCode;
      return <div key={item.skillReleaseId} className="agent-studio-resource-item">
        <Tag color={verified ? 'green' : 'gold'}>已固定</Tag>
        <span><strong>{item.skillRef.skillCode} · v{item.skillRef.releaseNo}</strong>
          <small>{verified ? '可用' : exact ? '该版本不可用或内容已变化' : '无法核实该版本，请检查权限和发布状态'}</small></span>
        <Button size="small" disabled={disabled} aria-label={`移除 ${item.skillRef.skillCode} v${item.skillRef.releaseNo}`} data-unbind
          onClick={event => { removing.current = event.currentTarget; remove(item.skillReleaseId); }}>移除</Button>
      </div>;
    })}
    {page.skills.length ? page.skills.map(item => {
      const current = selected.get(item.skillCode);
      const info = <span><strong>{item.skillName}</strong><small>{item.skillCode} · v{item.releaseNo} · {item.metadataScope}</small></span>;
      if (current && current.skillReleaseId !== item.releaseId) return <div key={item.releaseId} className="agent-studio-resource-item">
        <Tag>可选</Tag>{info}
        <ActionPopconfirm okText="确认切换" cancelText="保持原版本" title={`将 ${item.skillCode} 从 v${current.skillRef.releaseNo} 改为 v${item.releaseNo}？`} disabled={disabled}
          onConfirm={() => onChange(bindings.map(entry => entry === current ? bindingFor(item) : entry))}>
          <Button size="small" disabled={disabled}>改用 v{item.releaseNo}</Button>
        </ActionPopconfirm>
      </div>;
      return <label key={item.releaseId} className="agent-studio-resource-item">
        <Checkbox disabled={disabled} checked={Boolean(current)}
          onChange={event => event.target.checked ? onChange([...bindings, bindingFor(item)]) : remove(item.releaseId)} />
        {info}
        {current && <Tag color={current.contentHash === item.contentHash ? 'green' : 'gold'}>
          {current.contentHash === item.contentHash ? '已固定' : '内容已变化'}
        </Tag>}
      </label>;
    }) : <Empty description={keyword ? '没有匹配的技能' : '当前范围没有可用技能'} />}
    {page.nextSkillDefinitionId && <Button loading={loading} onClick={() => search(keyword, page.nextSkillDefinitionId)}>加载更多技能</Button>}
  </div>;
}
