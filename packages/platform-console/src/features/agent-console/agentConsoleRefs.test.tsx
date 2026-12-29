import { act, cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react';
import { createRef, useState } from 'react';
import { afterEach, describe, expect, it, vi } from 'vitest';

import type { AgentCapability, AgentSkillSummary } from '../../entities/agent/types';
import { CapabilityRefList, type CapabilityRefValue } from './CapabilityRefList';
import { SkillRefList, type SkillRefListHandle, type SkillRefValue } from './SkillRefList';

const api = vi.hoisted(() => ({ getAgentSkill: vi.fn() }));
vi.mock('../../shared/api/agentApi', () => api);
afterEach(() => { cleanup(); vi.clearAllMocks(); });

function CapabilityHost({ capabilities }: { capabilities: AgentCapability[] }) {
  const [value, setValue] = useState<CapabilityRefValue[]>([]);
  return <CapabilityRefList value={value} onChange={setValue} capabilities={capabilities} />;
}

function SkillHost({ skills }: { skills: AgentSkillSummary[] }) {
  const [value, setValue] = useState<SkillRefValue[]>([]);
  return <SkillRefList value={value} onChange={setValue} skills={skills} />;
}

describe('agent console ref lists', () => {
  it.each(['能力', 'Skill'])('keeps %s reference changes on an editable row or the add button', (label) => {
    render(label === '能力' ? <CapabilityHost capabilities={[]} /> : <SkillHost skills={[]} />);
    const add = screen.getByRole('button', { name: label === '能力' ? '添加能力' : '添加 Skill' });
    const field = (index: number) => screen.getByRole('combobox', { name: `${label} ${index}` });
    const remove = (index: number) => screen.getByRole('button', { name: `${label === '能力' ? '移除能力' : '移除 Skill'} ${index}` });
    fireEvent.click(add);
    expect(field(1)).toHaveFocus();
    fireEvent.click(add);
    expect(field(2)).toHaveFocus();
    fireEvent.click(remove(1));
    expect(field(1)).toHaveFocus();
    fireEvent.click(remove(1));
    expect(add).toHaveFocus();
  });

  it('adds a catalog capability as code plus version', () => {
    render(
      <CapabilityHost
        capabilities={[{
          capabilityVersionId: '5001',
          metadataScope: 'TENANT',
          capabilityCode: 'saasforge.sandbox.run-code',
          capabilityVersion: 1,
          executionTarget: 'SANDBOX',
          status: 'ACTIVE',
          dataClassification: 'INTERNAL',
          requiredPermissions: [],
          allowedPrincipalTypes: ['SYS_USER'],
          allowedAuthenticationMethods: ['BEARER'],
          audiences: [],
          riskLevel: 'READ_ONLY',
          minimumApprovalMode: 'NONE',
          idempotencyMode: 'IDEMPOTENT',
          timeoutMillis: '30000',
          maxInputBytes: '4096',
          maxOutputBytes: '65536'
        }]}
      />
    );
    fireEvent.click(screen.getByRole('button', { name: '添加能力' }));
    fireEvent.mouseDown(screen.getByRole('combobox', { name: '能力 1' }));
    fireEvent.click(screen.getByText('saasforge.sandbox.run-code / v1'));
    expect(screen.getByRole('combobox', { name: '能力 1' }).closest('.ant-select')).toHaveTextContent('saasforge.sandbox.run-code / v1');
  });

  it('focuses the first missing release and clears its error when the row changes', () => {
    const ref = createRef<SkillRefListHandle>();
    const rows = [{ skillCode: '', releaseNo: 0 }, { skillCode: 'audit', releaseNo: 0 }];
    const list = (value: SkillRefValue[]) => <SkillRefList ref={ref} value={value} onChange={vi.fn()} skills={[]} />;
    const { rerender } = render(list(rows));
    act(() => { expect(ref.current?.validate()).toBe(false); });
    const version = screen.getByRole('combobox', { name: 'Skill 版本 2' });
    expect(version).toHaveFocus();
    expect(version).toHaveAttribute('aria-invalid', 'true');
    expect(screen.getByText('请选择 Skill 版本')).toBeVisible();
    rerender(list([rows[0], { ...rows[1], releaseNo: 3 }]));
    expect(screen.queryByText('请选择 Skill 版本')).not.toBeInTheDocument();
    act(() => { expect(ref.current?.validate()).toBe(true); });
  });

  it('offers exact ACTIVE releases rather than the latest staged version', async () => {
    api.getAgentSkill.mockResolvedValue({ releases: [{ releaseId: '20', releaseNo: 1, status: 'ACTIVE' }, { releaseId: '21', releaseNo: 2, status: 'STAGED' }] });
    render(
      <SkillHost
        skills={[
          {
            definitionId: '1',
            metadataScope: 'TENANT',
            skillCode: 'draft-only',
            skillName: 'Draft',
            status: 'ACTIVE',
            lastReleaseNo: 0,
            versionNo: '1',
            createdAt: '2026-08-29T08:00:00Z',
            updatedAt: '2026-08-29T08:00:00Z'
          },
          {
            definitionId: '2',
            metadataScope: 'TENANT',
            skillCode: 'workflow-basics',
            skillName: 'Workflow Basics',
            status: 'ACTIVE',
            lastReleaseNo: 2,
            versionNo: '1',
            createdAt: '2026-08-29T08:00:00Z',
            updatedAt: '2026-08-29T08:00:00Z'
          }
        ]}
      />
    );
    fireEvent.click(screen.getByRole('button', { name: '添加 Skill' }));
    fireEvent.mouseDown(screen.getByRole('combobox', { name: 'Skill 1' }));
    expect(screen.queryByText('draft-only / r0')).not.toBeInTheDocument();
    fireEvent.click(screen.getByText('workflow-basics', { selector: '.ant-select-item-option-content' }));
    await waitFor(() => expect(api.getAgentSkill).toHaveBeenCalledWith('2'));
    fireEvent.mouseDown(screen.getByRole('combobox', { name: 'Skill 版本 1' }));
    expect(screen.queryByText('r2')).not.toBeInTheDocument();
    fireEvent.click(screen.getByText('r1', { selector: '.ant-select-item-option-content' }));
    expect(screen.getByRole('combobox', { name: 'Skill 版本 1' }).closest('.ant-select')).toHaveTextContent('r1');
  });
});
