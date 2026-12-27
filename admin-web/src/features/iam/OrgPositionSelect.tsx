import { useRequestEpoch } from '@saasforge/platform-console';
import { Alert, Button, Select, type SelectProps } from 'antd';
import { useCallback, useEffect, useState } from 'react';
import { listOrgPositions, type IamPosition } from '../../shared/api/iamApi';

type PositionProps = Pick<SelectProps<string>, 'id' | 'value' | 'onChange' | 'disabled'>;

export function OrgPositionSelect({ orgId, ...props }: PositionProps & { orgId?: string }) {
  return orgId
    ? <PositionOptions key={orgId} orgId={orgId} {...props} />
    : <Select {...props} disabled placeholder="请先选择部门" />;
}

function PositionOptions({ orgId, ...props }: PositionProps & { orgId: string }) {
  const requests = useRequestEpoch();
  const [positions, setPositions] = useState<IamPosition[] | 'loading' | 'error'>('loading');
  const load = useCallback(async () => {
    const isCurrent = requests.begin('positions');
    setPositions('loading');
    try {
      const result = await listOrgPositions(orgId);
      if (isCurrent()) setPositions(result.filter(position => position.orgId === orgId && position.status === 'ACTIVE'));
    } catch {
      if (isCurrent()) setPositions('error');
    }
  }, [orgId, requests]);

  useEffect(() => { void load(); }, [load]);

  return (
    <>
      <Select
        {...props}
        allowClear
        disabled={!Array.isArray(positions) || !positions.length || props.disabled}
        loading={positions === 'loading'}
        options={Array.isArray(positions) ? positions.map(position => ({
          label: position.positionName,
          value: position.positionId
        })) : []}
        placeholder={Array.isArray(positions) && !positions.length ? '暂无可选岗位' : '请选择岗位'}
      />
      {positions === 'error' && (
        <Alert
          type="error"
          showIcon
          message="岗位数据加载失败，可重试或暂不选择岗位。"
          action={<Button size="small" disabled={props.disabled} onClick={() => void load()}>重试</Button>}
        />
      )}
    </>
  );
}
