import { PlayCircleOutlined } from '@ant-design/icons';
import { Alert, Button, Card, Input, Space, Typography, type InputRef } from 'antd';
import { useContext, useEffect, useId, useRef, useState } from 'react';
import type { ContractBusinessSignerPayload, ContractSignerType } from '../../../entities/contract/types';
import { restoreOverlayFocus } from '../../../shared/utils/overlayFocus';
import { ContractDebugSigningInstructions } from './debugSigningInstructions';

export type DebugBusinessSignerDraft = {
  signerKey: string;
  signerRole: string;
  signerType: ContractSignerType;
  name: string;
  mobile?: string;
  email?: string;
  organizationName?: string;
  refType?: string;
  refId?: string;
};

type Field = 'name' | 'organizationName' | 'mobile' | 'email';
type Issue = { index: number; field: Field; message: string };

function validate(signers: ContractBusinessSignerPayload[], accountError: string): Issue | undefined {
  for (const [index, signer] of signers.entries()) {
    if (!signer.name)
      return {
        index,
        field: 'name',
        message: '请填写调试运行时业务相对方签署人姓名。'
      };
    if (signer.signerType === 'ORGANIZATION' && !signer.organizationName)
      return {
        index,
        field: 'organizationName',
        message: '请填写调试运行时业务相对方机构名称。'
      };
    if ((!signer.mobile && !signer.email) || isPlaceholderDebugAccount(signer.mobile))
      return { index, field: 'mobile', message: accountError };
    if (isPlaceholderDebugAccount(signer.email)) return { index, field: 'email', message: accountError };
  }
}

function debugBusinessSignerPayload(draft: DebugBusinessSignerDraft): ContractBusinessSignerPayload {
  const base = {
    signerKey: draft.signerKey,
    signerType: draft.signerType,
    name: draft.name.trim(),
    mobile: trimOptional(draft.mobile),
    email: trimOptional(draft.email),
    refType: draft.refType,
    refId: draft.refId
  };
  return draft.signerType === 'ORGANIZATION'
    ? { ...base, organizationName: trimOptional(draft.organizationName) }
    : base;
}

function isPlaceholderDebugAccount(value?: string) {
  const normalized = value?.trim().toLowerCase();
  return (
    normalized === 'partner@example.com' ||
    normalized === 'debug-signer@example.com' ||
    normalized === '+85290000000' ||
    normalized === '85290000000'
  );
}

function trimOptional(value?: string) {
  const trimmed = value?.trim();
  return trimmed ? trimmed : undefined;
}

type Props = {
  signers: DebugBusinessSignerDraft[];
  creating: boolean;
  onEdit: (index: number, patch: Partial<DebugBusinessSignerDraft>) => void;
  onSubmit: (signers: ContractBusinessSignerPayload[]) => void;
};

export function ContractDebugSigners({ signers, creating, onEdit, onSubmit }: Props) {
  const instructions = useContext(ContractDebugSigningInstructions);
  const [issue, setIssue] = useState<Issue>();
  const invalid = useRef<InputRef>(null);
  const errorId = useId();
  useEffect(() => {
    if (issue) restoreOverlayFocus(() => invalid.current?.input);
  }, [issue]);

  function submit() {
    const inputs = signers.map(debugBusinessSignerPayload);
    const error = validate(inputs, instructions.accountError);
    setIssue(error);
    if (!error) onSubmit(inputs);
  }

  function input(index: number, field: Field, label: string, placeholder: string) {
    const signer = signers[index];
    const error = issue?.index === index && issue.field === field ? issue.message : undefined;
    return (
      <div>
        <Input
          ref={error ? invalid : undefined}
          aria-label={signer.signerRole + label}
          aria-invalid={error ? true : undefined}
          aria-describedby={error ? errorId : undefined}
          status={error ? 'error' : undefined}
          addonBefore={label}
          value={signer[field]}
          placeholder={placeholder}
          disabled={creating}
          onChange={(event) => {
            // An empty account is reported on mobile, but an email also satisfies it.
            const alternative = field === 'email' && issue?.field === 'mobile' && !signer.mobile?.trim();
            if (issue?.index === index && (issue.field === field || alternative)) setIssue(undefined);
            onEdit(index, { [field]: event.target.value });
          }}
        />
        {error && (
          <Typography.Text type="danger" role="alert" id={errorId}>
            {error}
          </Typography.Text>
        )}
      </div>
    );
  }

  return (
    <Space direction="vertical" size={16} style={{ width: '100%' }}>
      {signers.length === 0 ? (
        <Typography.Text type="secondary">当前模板没有业务相对方签署人，可直接开始调试。</Typography.Text>
      ) : (
        <Alert
          type="warning"
          showIcon
          message={instructions.accountTitle}
          description={instructions.accountDescription}
        />
      )}
      {signers.map((signer, index) => (
        <Card key={signer.signerKey} size="small" title={`${signer.signerRole}（${signer.signerKey}）`}>
          <Space direction="vertical" size={12} style={{ width: '100%' }}>
            {input(index, 'name', '姓名', instructions.namePlaceholder)}
            {signer.signerType === 'ORGANIZATION' &&
              input(index, 'organizationName', '机构名称', instructions.organizationPlaceholder)}
            {input(index, 'mobile', '手机号', '手机号或邮箱至少填一项')}
            {input(index, 'email', '邮箱', '手机号或邮箱至少填一项')}
            <Typography.Text type="secondary">
              eSign 个人签署人使用手机号或邮箱识别；机构签署人还需要机构名称，并由该账号作为经办人。
            </Typography.Text>
          </Space>
        </Card>
      ))}
      <Button
        type="primary"
        icon={<PlayCircleOutlined />}
        aria-label="开始调试签署"
        loading={creating}
        onClick={submit}
      >
        开始调试签署
      </Button>
    </Space>
  );
}
