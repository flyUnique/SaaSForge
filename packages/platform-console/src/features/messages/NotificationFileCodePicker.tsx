import { ResponsiveTable } from '../../shared/ui/DataTableShell/ResponsiveTable';
import type { NotificationFileSelection } from './messageManagementTypes';
export type { NotificationFileSelection } from './messageManagementTypes';
import { usePageFeedback } from '../../shared/design/usePageFeedback';

import { FolderOpenOutlined, UploadOutlined } from '@ant-design/icons';
import { Alert, Button, Empty, Image, Input, Modal, Space, Tag, Typography} from 'antd';
import type { ColumnsType } from 'antd/es/table';
import { useEffect, useRef, useState } from 'react';
import { useRequestEpoch } from '../../shared/hooks/useRequestEpoch';
import { useSubmissionLock } from '../../shared/hooks/useSubmissionLock';

import {
  createFileAccessUrl,
  directUploadFile,
  getFileByCode,
  listFilesByBizRef,
  type FileAsset
} from '../../shared/api/fileApi';


export type PendingNotificationFile = {
  file: File;
  filename: string;
  contentType: string;
};

type NotificationFileCodePickerProps = {
  id?: string;
  value?: NotificationFileSelection;
  onChange?: (value: NotificationFileSelection) => void;
  bizType: string;
  bizId?: string;
  bizRole: string;
  filePurpose: string;
  accept?: string;
  uploadLabel: string;
  selectLabel: string;
  manualLabel: string;
  uploadDisabledReason?: string;
  disabled?: boolean;
  previewImage?: boolean;
  previewSlot?: { index: number; update: (index: number, url?: string) => void };
};

export function NotificationFileCodePicker({
  id,
  value,
  onChange,
  bizType,
  bizId,
  bizRole,
  filePurpose,
  accept,
  uploadLabel,
  selectLabel,
  manualLabel,
  uploadDisabledReason,
  disabled,
  previewSlot,
  previewImage = false
}: NotificationFileCodePickerProps) {
  const { message, feedbackError, clearError } = usePageFeedback();
  const requests = useRequestEpoch();
  const upload = useSubmissionLock();
  const fileInputRef = useRef<HTMLInputElement>(null);
  const [manualCode, setManualCode] = useState(value?.fileCode ?? '');
  const [selectOpen, setSelectOpen] = useState(false);
  const [selectLoading, setSelectLoading] = useState(false);
  const [selectError, setSelectError] = useState(false);
  const [lookupLoading, setLookupLoading] = useState(false);
  const [files, setFiles] = useState<FileAsset[]>([]);
  const [localFile, setLocalFile] = useState<FileAsset | undefined>(value?.file);
  const [localPendingFile, setLocalPendingFile] = useState<File | undefined>(value?.pendingFile);
  const [previewUrl, setPreviewUrl] = useState<string>();
  const [previewError, setPreviewError] = useState(false);

  useEffect(() => {
    if (!disabled) return;
    requests.invalidate('lookup');
    requests.invalidate('files');
    requests.invalidate('upload');
    setSelectOpen(false);
    setLookupLoading(false);
  }, [disabled, requests]);

  useEffect(() => {
    requests.invalidate('upload');
    requests.invalidate('lookup');
    requests.invalidate('files');
    setSelectOpen(false);
    setFiles([]);
    setSelectLoading(false);
    setSelectError(false);
    setLookupLoading(false);
  }, [bizId, bizType, bizRole, filePurpose, requests]);

  useEffect(() => {
    setManualCode(value?.fileCode ?? '');
  }, [value?.fileCode]);

  useEffect(() => {
    setLocalFile(value?.file);
    setLocalPendingFile(value?.pendingFile);
  }, [value?.file, value?.pendingFile]);

  const currentFile = value?.file ?? localFile;
  const pendingFile = value?.pendingFile ?? localPendingFile;
  const currentFileCode = value?.fileCode ?? currentFile?.fileCode;
  const previewFilename = pendingFile?.name ?? currentFile?.originalFilename ?? currentFileCode;

  useEffect(() => {
    let cancelled = false;
    setPreviewUrl(undefined);
    setPreviewError(false);
    if (!previewImage) {
      return undefined;
    }
    if (pendingFile) {
      if (!isImageContentType(pendingFile.type)) {
        return undefined;
      }
      if (typeof URL.createObjectURL !== 'function') {
        setPreviewError(true);
        return undefined;
      }
      const objectUrl = URL.createObjectURL(pendingFile);
      setPreviewUrl(objectUrl);
      return () => URL.revokeObjectURL(objectUrl);
    }
    if (!currentFileCode) {
      return undefined;
    }
    if (currentFile?.contentType && !isImageContentType(currentFile.contentType)) {
      return undefined;
    }
    if (!bizId) {
      setPreviewError(true);
      return undefined;
    }
    void createFileAccessUrl(currentFileCode, {
      action: 'PREVIEW',
      bizType,
      bizId
    })
      .then((result) => {
        if (cancelled) {
          return;
        }
        if (!isImageContentType(result.contentType)) {
          setPreviewError(true);
          return;
        }
        setPreviewUrl(result.url);
      })
      .catch(() => {
        if (!cancelled) {
          setPreviewError(true);
        }
      });
    return () => {
      cancelled = true;
    };
  }, [bizId, bizType, currentFile?.contentType, currentFileCode, pendingFile, previewImage]);

  const previewIndex = previewSlot?.index;
  const updatePreview = previewSlot?.update;
  useEffect(() => {
    if (!previewUrl || previewIndex === undefined || !updatePreview) return;
    updatePreview(previewIndex, previewUrl);
    return () => updatePreview(previewIndex);
  }, [previewIndex, updatePreview, previewUrl]);

  async function handleLocalFileChange(event: React.ChangeEvent<HTMLInputElement>) {
    const file = event.target.files?.[0];
    event.target.value = '';
    if (!file) {
      return;
    }
    if (disabled || upload.isLocked()) return;
    clearError();
    requests.invalidate('lookup');
    requests.invalidate('files');
    setLookupLoading(false);
    setSelectOpen(false);
    if (!bizId) {
      setManualCode('');
      setLocalFile(undefined);
      setLocalPendingFile(file);
      onChange?.({ pendingFile: file });
      return;
    }
    await upload.run(async () => {
    const isCurrent = requests.begin('upload');
    try {
      const uploaded = await directUploadFile(file, {
        filePurpose,
        bizType,
        bizId,
        bizRole,
        visibility: 'INTERNAL',
        sensitivityLevel: 'INTERNAL'
      });
      if (!isCurrent()) return;
      setManualCode(uploaded.fileCode);
      onChange?.({
        fileCode: uploaded.fileCode,
        file: uploaded
      });
      setLocalFile(uploaded);
      setLocalPendingFile(undefined);
      message.success('文件已上传');
    } catch {
      if (isCurrent()) message.error('文件上传失败');
    }
    });
  }

  async function openSelectModal() {
    if (!bizId) {
      message.warning(uploadDisabledReason ?? '保存后才能选择已有文件');
      return;
    }
    const isCurrent = requests.begin('files');
    setSelectOpen(true);
    setSelectLoading(true);
    setSelectError(false);
    try {
      const result = await listFilesByBizRef({ bizType, bizId, bizRole });
      if (isCurrent()) setFiles(result);
    } catch {
      if (isCurrent()) setSelectError(true);
    } finally {
      if (isCurrent()) setSelectLoading(false);
    }
  }

  async function lookupManualCode(code: string) {
    if (disabled || upload.isLocked()) return;
    clearError();
    const isCurrent = requests.begin('lookup');
    const trimmed = code.trim();
    if (!trimmed) {
      setManualCode('');
      setLocalFile(undefined);
      setLocalPendingFile(undefined);
      onChange?.({});
      return;
    }
    setLookupLoading(true);
    try {
      const file = await getFileByCode(trimmed);
      if (!isCurrent()) return;
      setManualCode(file.fileCode);
      setLocalFile(file);
      setLocalPendingFile(undefined);
      onChange?.({
        fileCode: file.fileCode,
        file
      });
    } catch {
      if (isCurrent()) message.error('文件编码不存在或无权访问');
    } finally {
      if (isCurrent()) setLookupLoading(false);
    }
  }

  function handleManualCodeChange(nextCode: string) {
    clearError();
    requests.invalidate('lookup');
    setLookupLoading(false);
    setManualCode(nextCode);
    if (nextCode.trim() !== currentFile?.fileCode) {
      setLocalFile(undefined);
    }
    setLocalPendingFile(undefined);
    onChange?.({
      fileCode: nextCode.trim() || undefined
    });
  }

  function selectFile(file: FileAsset) {
    if (disabled || upload.isLocked()) return;
    clearError();
    requests.invalidate('lookup');
    setLookupLoading(false);
    setManualCode(file.fileCode);
    setLocalFile(file);
    setLocalPendingFile(undefined);
    onChange?.({
      fileCode: file.fileCode,
      file
    });
    setSelectOpen(false);
  }

  const columns: ColumnsType<FileAsset> = [
    {
      title: '文件名',
      dataIndex: 'originalFilename',
      ellipsis: true
    },
    {
      title: '文件编码',
      dataIndex: 'fileCode',
      ellipsis: true
    },
    {
      title: '类型',
      dataIndex: 'contentType',
      width: 160
    },
    {
      title: '大小',
      dataIndex: 'sizeBytes',
      width: 120,
      render: (sizeBytes: number) => formatFileSize(sizeBytes)
    },
    {
      title: '操作',
      key: 'actions',
      width: 100,
      render: (_, file) => (
        <Button
          size="small"
          type="link"
          disabled={disabled || upload.pending}
          aria-label={`选择 ${file.originalFilename}`}
          onClick={() => selectFile(file)}
        >
          选择
        </Button>
      )
    }
  ];

  return <>{feedbackError}{(
    <Space direction="vertical" size={8} style={{ width: '100%' }}>
      <Space size={8} wrap>
        <Button
          icon={<UploadOutlined />}
          aria-label={uploadLabel}
          loading={upload.pending}
          disabled={disabled}
          onClick={() => fileInputRef.current?.click()}
        >
          {uploadLabel}
        </Button>
        <input
          ref={fileInputRef}
          type="file"
          tabIndex={-1}
          accept={accept}
          disabled={disabled || upload.pending}
          aria-label={`${uploadLabel}文件选择`}
          onChange={handleLocalFileChange}
          style={{
            position: 'absolute',
            width: 1,
            height: 1,
            opacity: 0,
            pointerEvents: 'none'
          }}
        />
        <Button
          icon={<FolderOpenOutlined />}
          aria-label={selectLabel}
          disabled={disabled || upload.pending || !bizId}
          onClick={() => void openSelectModal()}
        >
          {selectLabel}
        </Button>
      </Space>
      <Input.Search
        id={id}
        allowClear
        value={manualCode}
        aria-label={manualLabel}
        placeholder="输入或粘贴 fileCode"
        enterButton="查询文件"
        loading={lookupLoading}
        disabled={disabled || upload.pending}
        onChange={(event) => handleManualCodeChange(event.target.value)}
        onPressEnter={event => event.preventDefault()}
        onSearch={(code) => void lookupManualCode(code)}
      />
      {previewUrl && !previewError && previewFilename ? (
        <Image
          width={96}
          height={96}
          style={{ objectFit: 'contain' }}
          src={previewUrl}
          alt={`预览 ${previewFilename}`}
          onError={() => {
            setPreviewUrl(undefined);
            setPreviewError(true);
          }}
        />
      ) : null}
      {previewImage && previewError ? (
        <Typography.Text type="secondary">无法预览图片</Typography.Text>
      ) : null}
      {pendingFile ? (
        <FileSummary
          filename={pendingFile.name}
          contentType={pendingFile.type || 'application/octet-stream'}
          sizeBytes={pendingFile.size}
          pending
        />
      ) : currentFile ? (
        <FileSummary
          filename={currentFile.originalFilename}
          fileCode={currentFile.fileCode}
          contentType={currentFile.contentType}
          sizeBytes={currentFile.sizeBytes}
        />
      ) : currentFileCode ? (
        <Typography.Text type="secondary">文件编码：{currentFileCode}</Typography.Text>
      ) : null}
      <Modal
        title={selectLabel}
        open={selectOpen}
        width={760}
        footer={null}
        destroyOnHidden
        onCancel={() => { requests.invalidate('files'); setSelectOpen(false); }}
      >
        {selectError ? <Alert type="error" showIcon message="文件列表加载失败"
          action={<Button aria-label="重试" onClick={() => void openSelectModal()}>重试</Button>} /> : <ResponsiveTable<FileAsset> recordLayout={{ title: 'originalFilename', fields: ['fileCode', 'contentType', 'sizeBytes'] }}
          rowKey="fileCode"
          size="small"
          loading={selectLoading}
          pagination={false}
          scroll={{ x: 600 }}
          columns={columns}
          dataSource={files}
          locale={{
            emptyText: <Empty description="暂无已绑定文件" />
          }}
        />}
      </Modal>
    </Space>
  )}</>;
}

function FileSummary({
  filename,
  fileCode,
  contentType,
  sizeBytes,
  pending
}: {
  filename: string;
  fileCode?: string;
  contentType: string;
  sizeBytes: number;
  pending?: boolean;
}) {
  return (
    <Space size={8} wrap>
      <Typography.Text strong>{filename}</Typography.Text>
      {fileCode ? <Typography.Text code>{fileCode}</Typography.Text> : null}
      <Tag>{contentType}</Tag>
      <Typography.Text type="secondary">{formatFileSize(sizeBytes)}</Typography.Text>
      {pending ? <Tag color="gold">保存后上传</Tag> : null}
    </Space>
  );
}

function formatFileSize(sizeBytes: number) {
  if (!Number.isFinite(sizeBytes) || sizeBytes <= 0) {
    return '0 B';
  }
  if (sizeBytes < 1024) {
    return `${sizeBytes} B`;
  }
  if (sizeBytes < 1024 * 1024) {
    return `${(sizeBytes / 1024).toFixed(1)} KB`;
  }
  return `${(sizeBytes / (1024 * 1024)).toFixed(1)} MB`;
}

function isImageContentType(contentType?: string) {
  return typeof contentType === 'string' && contentType.toLowerCase().startsWith('image/');
}
