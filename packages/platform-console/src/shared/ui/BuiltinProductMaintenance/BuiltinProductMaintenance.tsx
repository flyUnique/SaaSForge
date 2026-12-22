import {
  DeleteOutlined,
  DownloadOutlined,
  FilePdfOutlined
} from '@ant-design/icons';
import { Button, Modal, Space, Typography } from 'antd';
import type { ModalProps } from 'antd';
import type { ReactNode } from 'react';

import './BuiltinProductMaintenance.css';

export type BuiltinProductModalProps = Omit<ModalProps, 'title' | 'children'> & {
  readonly title: ReactNode;
  readonly subtitle?: ReactNode;
  readonly children: ReactNode;
};

export function BuiltinProductModal({
  title,
  subtitle,
  children,
  className,
  cancelText = '取消',
  cancelButtonProps,
  destroyOnHidden = true,
  okButtonProps,
  okText,
  width = 920,
  styles,
  ...props
}: BuiltinProductModalProps) {
  const cancelAriaLabel = typeof cancelText === 'string' ? cancelText : undefined;
  const okAriaLabel = typeof okText === 'string' ? okText : undefined;
  return (
    <Modal
      {...props}
      cancelButtonProps={{
        'aria-label': cancelAriaLabel,
        ...cancelButtonProps
      }}
      cancelText={cancelText}
      className={joinClassNames('builtin-product-modal', className)}
      destroyOnHidden={destroyOnHidden}
      okButtonProps={{
        'aria-label': okAriaLabel,
        ...okButtonProps
      }}
      okText={okText}
      title={(
        <div className="builtin-product-modal__title-block">
          <div className="builtin-product-modal__title">{title}</div>
          {subtitle && <div className="builtin-product-modal__subtitle">{subtitle}</div>}
        </div>
      )}
      width={width}
      styles={{
        ...styles,
        body: {
          maxHeight: 'calc(100vh - 220px)',
          overflowY: 'auto',
          ...styles?.body
        }
      }}
    >
      {children}
    </Modal>
  );
}

export type BuiltinProductNodeCardProps = {
  readonly index?: number;
  readonly title: ReactNode;
  readonly owner?: ReactNode;
  readonly status?: ReactNode;
  readonly children: ReactNode;
  readonly className?: string;
};

export function BuiltinProductNodeCard({
  index,
  title,
  owner,
  status,
  children,
  className
}: BuiltinProductNodeCardProps) {
  return (
    <section className={joinClassNames('builtin-product-node-card', className)}>
      <div className="builtin-product-node-card__head">
        <div className="builtin-product-node-card__title-row">
          {index != null && <span className="builtin-product-node-card__index">{index}</span>}
          <Typography.Text className="builtin-product-node-card__title" strong>{title}</Typography.Text>
        </div>
        <div className="builtin-product-node-card__meta">
          {owner && <span className="builtin-product-node-card__owner">责任方 · {owner}</span>}
          {status && <div className="builtin-product-node-card__status">{status}</div>}
        </div>
      </div>
      <div className="builtin-product-node-card__body">{children}</div>
    </section>
  );
}

export type BuiltinProductSectionProps = {
  readonly title?: ReactNode;
  readonly extra?: ReactNode;
  readonly children: ReactNode;
  readonly className?: string;
};

export function BuiltinProductSection({
  title,
  extra,
  children,
  className
}: BuiltinProductSectionProps) {
  return (
    <section className={joinClassNames('builtin-product-section', className)}>
      {(title || extra) && (
        <div className="builtin-product-section__head">
          {title && <Typography.Text className="builtin-product-section__title" strong>{title}</Typography.Text>}
          {extra && <div className="builtin-product-section__extra">{extra}</div>}
        </div>
      )}
      <div className="builtin-product-section__body">{children}</div>
    </section>
  );
}

export type BuiltinProductFieldGridProps = {
  readonly children: ReactNode;
  readonly className?: string;
};

export function BuiltinProductFieldGrid({
  children,
  className
}: BuiltinProductFieldGridProps) {
  return <div className={joinClassNames('builtin-product-field-grid', className)}>{children}</div>;
}

export type BuiltinProductFileRowProps = {
  readonly filename: ReactNode;
  readonly extra?: ReactNode;
  readonly downloadLabel?: string;
  readonly removeLabel?: string;
  readonly downloadDisabled?: boolean;
  readonly downloadLoading?: boolean;
  readonly onDownload?: () => void;
  readonly onRemove?: () => void;
};

export function BuiltinProductFileRow({
  filename,
  extra,
  downloadLabel,
  removeLabel,
  downloadDisabled,
  downloadLoading,
  onDownload,
  onRemove
}: BuiltinProductFileRowProps) {
  const normalizedFilename = typeof filename === 'string' ? filename : undefined;
  return (
    <div className="builtin-product-file-row">
      <Space className="builtin-product-file-row__main" size={8}>
        <FilePdfOutlined className="builtin-product-file-row__icon" />
        <Typography.Text className="builtin-product-file-row__name">{filename}</Typography.Text>
        {extra && <span className="builtin-product-file-row__extra">{extra}</span>}
      </Space>
      <Space className="builtin-product-file-row__actions" size={0}>
        {onDownload && (
          <Button
            aria-label={downloadLabel ?? (normalizedFilename ? `下载 ${normalizedFilename}` : '下载文件')}
            disabled={downloadDisabled}
            icon={<DownloadOutlined />}
            loading={downloadLoading}
            size="small"
            type="text"
            onClick={onDownload}
          />
        )}
        {onRemove && (
          <Button
            aria-label={removeLabel ?? (normalizedFilename ? `删除 ${normalizedFilename}` : '删除文件')}
            danger
            icon={<DeleteOutlined />}
            size="small"
            type="text"
            onClick={onRemove}
          />
        )}
      </Space>
    </div>
  );
}

export type BuiltinProductUploadBoxProps = {
  readonly description?: ReactNode;
  readonly children: ReactNode;
  readonly className?: string;
};

export function BuiltinProductUploadBox({
  description,
  children,
  className
}: BuiltinProductUploadBoxProps) {
  return (
    <div className={joinClassNames('builtin-product-upload-box', className)}>
      {description && <span className="builtin-product-upload-box__description">{description}</span>}
      <div className="builtin-product-upload-box__action">{children}</div>
    </div>
  );
}

function joinClassNames(...values: Array<string | undefined>) {
  return values.filter(Boolean).join(' ');
}
