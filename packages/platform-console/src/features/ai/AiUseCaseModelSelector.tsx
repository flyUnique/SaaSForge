import { SaveOutlined } from '@ant-design/icons';
import { Alert, Button, Descriptions, Select, Space, Typography } from 'antd';
import { useEffect, useState, type AriaAttributes } from 'react';
import type { AiModelProfileSummary, AiUseCaseDetail } from '../../entities/ai/types';
import { updateAiUseCaseModelProfile } from '../../shared/api/aiUseCaseApi';
import { useRequestEpoch } from '../../shared/hooks/useRequestEpoch';
import { useSubmissionLock } from '../../shared/hooks/useSubmissionLock';

type Props = {
  useCaseCode: string;
  currentProfileCode: string;
  versionNo: string;
  profiles: AiModelProfileSummary[];
  loading: boolean;
  catalogError?: string;
  canWrite: boolean;
  disabled: boolean;
  onSaved: (detail: AiUseCaseDetail) => void;
  onDirtyChange: (dirty: boolean) => void;
  onPendingChange: (pending: boolean) => void;
  onRetryCatalog: () => void;
};

const modalityLabels = { TEXT: '文本', IMAGE: '图片', AUDIO: '音频' };

/** Model configuration has its own save boundary; prompt drafts retain their unsaved inputs. */
export function AiUseCaseModelSelector({ useCaseCode, currentProfileCode, versionNo, profiles, loading,
  catalogError, canWrite, disabled, onSaved, onDirtyChange, onPendingChange, onRetryCatalog }: Props) {
  const [selectedCode, setSelectedCode] = useState(currentProfileCode);
  const [error, setError] = useState<string>();
  const lock = useSubmissionLock();
  const requests = useRequestEpoch();
  const selected = profiles.find(profile => profile.code === selectedCode);
  const unavailable = !loading && !catalogError && !selected;

  useEffect(() => {
    setSelectedCode(currentProfileCode);
    setError(undefined);
    onDirtyChange(false);
  }, [currentProfileCode, useCaseCode, onDirtyChange]);
  useEffect(() => {
    onPendingChange(lock.pending);
    return () => onPendingChange(false);
  }, [lock.pending, onPendingChange]);

  async function save() {
    if (!canWrite || disabled || loading || catalogError || !selected || selectedCode === currentProfileCode) return;
    await lock.run(async () => {
      const isCurrent = requests.begin('save');
      setError(undefined);
      try {
        const next = await updateAiUseCaseModelProfile(useCaseCode, selectedCode, versionNo);
        if (!isCurrent()) return;
        onDirtyChange(false);
        onSaved(next);
      } catch (failure) {
        if (isCurrent()) setError(failure instanceof Error ? failure.message : '模型保存失败，请重试。');
      }
    });
  }

  return <Space direction="vertical" size={12} style={{ width: '100%' }}>
    <Typography.Title level={5} style={{ margin: 0 }}>模型配置</Typography.Title>
    <Typography.Text type="secondary">保存模型后用于当前租户的后续调用；提示词草稿单独保存和激活。</Typography.Text>
    {catalogError && <Alert type="error" showIcon message={catalogError}
      action={<Button disabled={disabled || lock.pending} onClick={onRetryCatalog}>重试模型目录</Button>} />}
    <AiModelProfileSelect value={selectedCode} profiles={profiles} loading={loading} catalogError={catalogError}
      disabled={!canWrite || disabled || lock.pending}
      onChange={value => { setSelectedCode(value); setError(undefined); onDirtyChange(value !== currentProfileCode); }} />
    {!loading && !catalogError && profiles.length === 0 && <Alert type="info" showIcon
      message="暂无可选模型，请由管理员在模型管理中新增或启用模型后刷新。" />}
    {unavailable && profiles.length > 0 && <Alert type="warning" showIcon message="当前选择的模型档案已不可用，请重新选择。" />}
    {selected && !loading && !catalogError && <Descriptions size="small" column={{ xs: 1, sm: 2 }} bordered>
      <Descriptions.Item label="模型">{selected.modelName}</Descriptions.Item>
      <Descriptions.Item label="输入能力">{selected.inputModalities.map(value => modalityLabels[value]).join('、')}</Descriptions.Item>
      <Descriptions.Item label="档案编码">{selected.code}</Descriptions.Item>
      <Descriptions.Item label="最大输入 Token">{selected.maxInputTokens.toLocaleString()}</Descriptions.Item>
      <Descriptions.Item label="最大输出 Token">{selected.maxOutputTokens.toLocaleString()}</Descriptions.Item>
    </Descriptions>}
    {error && <Alert type="error" showIcon message={error} description="选择已保留。版本冲突时请关闭并重新打开详情，取得最新配置后重试。" />}
    {canWrite && <Button icon={<SaveOutlined aria-hidden />} loading={lock.pending} onClick={() => void save()}
      disabled={disabled || loading || Boolean(catalogError) || !selected || selectedCode === currentProfileCode}>保存模型</Button>}
  </Space>;
}

type ModelProfileSelectProps = Pick<AriaAttributes, 'aria-required' | 'aria-invalid' | 'aria-describedby'> & {
  value?: string; onChange?: (value: string) => void; profiles: AiModelProfileSummary[];
  loading: boolean; catalogError?: string; disabled?: boolean; id?: string;
};

/** Registered model directory selection, shared by independent model saves and prompt draft forms. */
export function AiModelProfileSelect({ value, onChange, profiles, loading, catalogError, disabled, ...field }: ModelProfileSelectProps) {
  const options = profiles.map(profile => ({ value: profile.code,
    label: `${profile.modelName} · ${profile.code}`, disabled: false }));
  if (value && !profiles.some(profile => profile.code === value)) options.unshift({ value,
    label: loading || catalogError ? value : `${value}（不可用）`, disabled: true });
  return <Select {...field} aria-label="选择模型" value={value} showSearch optionFilterProp="label"
    placeholder="搜索模型名称或模型编码" loading={loading} style={{ width: '100%' }}
    disabled={disabled || loading || Boolean(catalogError) || profiles.length === 0}
    options={options} notFoundContent="没有匹配的模型" onChange={onChange} />;
}
