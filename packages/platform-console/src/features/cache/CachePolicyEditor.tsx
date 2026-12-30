import { choiceGroupLabel } from '../../shared/design/choiceGroupLabel';
import { IntegerFormItem } from '../../shared/design/IntegerFormItem';
import { ApiError } from '../../shared/api/httpClient';
import { focusDrawerResult } from '../../shared/utils/overlayFocus';
import { cacheSaveConfirmation } from './CachePoliciesManagerPresentation';
import { useRequestEpoch } from '../../shared/hooks/useRequestEpoch';
import { useSubmissionLock } from '../../shared/hooks/useSubmissionLock';
import { Alert, Button, Form, Input, Radio, Space, Switch } from 'antd';
import { useEffect, useRef, useState } from 'react';
import type { CachePolicy, CachePolicyRecord, CacheSaveResult, CacheScene } from '../../entities/cache/types';

type Props = { scene: CacheScene; record?: CachePolicyRecord; expectedVersion?: string; canWrite: boolean;
  onBusyChange?: (busy: boolean) => void; onDirty?: () => void; onSaved?: () => void;
  onSave: (policy: CachePolicy, expectedVersion: string) => Promise<CacheSaveResult> };
export function CachePolicyEditor({ scene, record, expectedVersion, canWrite, onSave, onBusyChange, onDirty, onSaved }: Props) {
  const saveLock = useSubmissionLock();
  const requests = useRequestEpoch();
  const [form] = Form.useForm<CachePolicy>();
  const saving = saveLock.pending;
  const saveButton = useRef<HTMLButtonElement>(null);
  const [notice, setNotice] = useState<{ type: 'success' | 'error' | 'warning'; message: string }>();
  useEffect(() => {
    if (notice && !saving) focusDrawerResult(saveButton.current);
  }, [notice, saving]);
  useEffect(() => { onBusyChange?.(saveLock.pending); return () => onBusyChange?.(false); }, [saveLock.pending, onBusyChange]);
  const initial = record?.policy ?? scene.defaultPolicy;
  async function save(policy: CachePolicy) {
    return saveLock.run(async () => {
      const isCurrent = requests.begin('save');
      setNotice(undefined);
      try {
        const saved = await onSave(policy, expectedVersion ?? record?.versionNo ?? '0');
        if (!isCurrent()) return;
        setNotice(saved.configurationStatus === 'PENDING'
          ? { type: 'warning', message: `已保存修订 ${saved.savedRevision}，当前节点待生效（已应用 ${saved.appliedRevision}）` }
          : { type: 'success', message: cacheSaveConfirmation(saved) });
        onSaved?.();
      } catch (failure) {
        if (!isCurrent()) return;
        const message = failure instanceof ApiError && failure.kind === 'network'
          ? '保存结果未确认，输入已保留。请核对版本历史后再保存。'
          : failure instanceof Error ? failure.message : '保存失败，请重试';
        setNotice({ type: 'error', message });
      }
    });
  }
  return <Space direction="vertical" style={{ width: '100%' }}>
    {scene.exactReadOnlyContent && <Alert type="info" message="每次读取仍检查当前状态和精确版本，仅复用对应修订的正文。发布、写事务和锁定读取直接回源；空结果不缓存，超出单条上限的正文直接返回。" />}
    {!record && <Alert type="info" message={`场景默认：${scene.defaultPolicy.mode}；保存后形成独立策略草稿，发布后生效。`} />}
    <Form scrollToFirstError={{ focus: true }} form={form} initialValues={initial} layout="vertical" onValuesChange={() => { setNotice(undefined); onDirty?.(); }} onFinish={values => void save(values)} disabled={!canWrite || saving}>
      <Form.Item {...choiceGroupLabel} name="mode" label="缓存模式" rules={[{ required: true }]}>
        <Radio.Group {...{ role: 'radiogroup' }} aria-label="缓存模式" options={['OFF', 'LOCAL', 'REDIS', 'TIERED'].map(mode => ({ label: mode, value: mode,
          disabled: !scene.allowedModes.includes(mode as CachePolicy['mode']) || (!scene.redisAvailable && (mode === 'REDIS' || mode === 'TIERED')) }))} />
      </Form.Item>
      <Space align="start" wrap>
        <IntegerFormItem name="localTtlSeconds" label="L1 TTL（秒）" max={scene.maximumTtlSeconds} />
        <IntegerFormItem name="redisTtlSeconds" label="L2 TTL（秒）" max={scene.maximumTtlSeconds} />
        <IntegerFormItem name="negativeTtlSeconds" label="空结果 TTL（秒）" min={0}
          max={scene.allowNegative ? scene.maximumTtlSeconds : 0}
          inputProps={scene.allowNegative ? undefined : { disabled: true }} />
      </Space>
      <Space align="start" wrap>
        <IntegerFormItem name="maximumEntries" label="最多条数" max={scene.maximumEntries} />
        <Form.Item name="maximumWeightBytes" label="本地容量（字节）" rules={[{ validator: (_, value: unknown) => typeof value === 'string' && /^[1-9][0-9]*$/.test(value) && (value.length < scene.maximumWeightBytes.length || (value.length === scene.maximumWeightBytes.length && value <= scene.maximumWeightBytes)) ? Promise.resolve() : Promise.reject(new Error(`请输入不超过 ${scene.maximumWeightBytes} 的正整数`)) }]}><Input inputMode="numeric" /></Form.Item>
        <IntegerFormItem name="maximumEntryBytes" label="单条上限（字节）" max={scene.maximumEntryBytes}
          dependencies={['maximumWeightBytes']} rules={[({ getFieldValue }) => ({
            async validator(_, value?: number) {
              const capacity = getFieldValue('maximumWeightBytes');
              if (value && /^[1-9][0-9]*$/.test(capacity) && value > Number(capacity)) {
                throw new Error('单条上限不能超过本地容量');
              }
            }
          })]} />
      </Space>
      <Form.Item name="allowSourceFallback" label="Redis 故障时允许回源" valuePropName="checked"><Switch /></Form.Item>
      <Space direction="vertical" style={{ width: '100%' }}>
        {notice && <Alert {...notice} showIcon role={notice.type === 'success' ? 'status' : 'alert'} />}
        {canWrite && <Button ref={saveButton} type="primary" htmlType="submit" loading={saving}>保存草稿</Button>}
      </Space>
    </Form>
  </Space>;
}
