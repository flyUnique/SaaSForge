import { DetailDrawer as Drawer } from '../../shared/design/DetailDrawer';
import { Alert, Button, Space, Steps, Typography } from 'antd';
import type { ReactNode } from 'react';

/** A cancelled wizard can still have saved a definition or a release in an earlier step. */
export type WizardClose = (options?: { refresh: boolean }) => void;

export type CreateWizardShellProps = {
  title: string;
  open: boolean;
  steps: string[];
  current: number;
  definitionSaved?: boolean;
  submitting?: boolean;
  nextLoading?: boolean;
  error?: string;
  nextText?: string;
  finishText?: string;
  skipText?: string;
  showSkip?: boolean;
  nextDisabled?: boolean;
  onClose: () => void;
  onBack?: () => void;
  onNext: () => void;
  onSkip?: () => void;
  children: ReactNode;
};

export function CreateWizardShell({
  title,
  open,
  steps,
  current,
  definitionSaved,
  submitting = false,
  nextLoading = submitting,
  error,
  nextText = '下一步',
  finishText = '完成',
  skipText = '跳过',
  showSkip = false,
  nextDisabled = false,
  onClose,
  onBack,
  onNext,
  onSkip,
  children
}: CreateWizardShellProps) {
  const lastStep = current >= steps.length - 1;
  const primaryText = lastStep ? finishText : nextText;

  return (
    <Drawer
      title={title}
      open={open}
      closable={!submitting}
      maskClosable={!submitting}
      keyboard={!submitting}
      width={840}
      onClose={onClose}
      destroyOnHidden
      footer={
        <Space>
          {current > 0 && onBack ? (
            <Button autoInsertSpace={false} onClick={onBack} disabled={submitting}>上一步</Button>
          ) : null}
          {showSkip && onSkip ? (
            <Button autoInsertSpace={false} onClick={onSkip} disabled={submitting}>{skipText}</Button>
          ) : null}
          <Button autoInsertSpace={false} onClick={onClose} disabled={submitting}>取消</Button>
          <Button type="primary" autoInsertSpace={false} aria-label={primaryText} aria-busy={nextLoading}
            aria-disabled={nextDisabled || submitting} onClick={onNext} loading={nextLoading}
            disabled={nextDisabled || (submitting && !nextLoading)}>
            {primaryText}
          </Button>
        </Space>
      }
    >
      <Space direction="vertical" size={16} style={{ width: '100%' }}>
        <Steps
          size="small"
          current={current}
          items={steps.map((step) => ({ title: step }))}
        />
        {definitionSaved !== undefined && (
          <Typography.Text type="secondary" role="status">
            {definitionSaved
              ? '基本信息已保存，返回上一步仅可查看。退出后可从列表继续新建 Release。'
              : '下一步将保存基本信息。退出后，已保存的定义仍会保留。'}
          </Typography.Text>
        )}
        {error ? <Alert type="error" showIcon message={error} /> : null}
        {children}
      </Space>
    </Drawer>
  );
}
