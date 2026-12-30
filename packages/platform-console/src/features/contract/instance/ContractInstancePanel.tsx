import { CopyableText } from '../../../shared/design/CopyableText';
import {
  esignSignerName, isFailedSigningAttempt, isSignedButArchivePending, providerSmsNoticeText, statusLabels, statusTag
} from '../contractPresentation';
import { DataTableShell } from '../../../shared/ui/DataTableShell/DataTableShell';
import { FilterPanel } from '../../../shared/design/FilterPanel';
import { useConfirmAction } from '../../../shared/design/useFeedback';
import { useSubmissionLock } from '../../../shared/hooks/useSubmissionLock';
import { formatDateTime } from '../../../shared/utils/dateTime';
import { contractInstanceStatuses } from '../../../entities/contract/types';
import { DetailDrawer as Drawer } from '../../../shared/design/DetailDrawer';
import { usePageFeedback } from '../../../shared/design/usePageFeedback';

import { FileSearchOutlined, ReloadOutlined } from '@ant-design/icons';
import { Alert, Button, Card, Collapse, Descriptions, Form, Input, Select, Space, Spin, Col, Row, Tag, Typography } from 'antd';
import type { ColumnsType } from 'antd/es/table';
import { useCallback, useEffect, useRef, useState } from 'react';

import type { ContractInstance, ContractInstanceStatus, EsignFlow } from '../../../entities/contract/types';
import {
  cancelContractInstance,
  getContractInstance,
  getLatestEsignFlowByBusinessRef,
  listContractInstances,
  retryContractGeneration,
  startContractSigning
} from '../../../shared/api/contractApi';
import { createFileAccessUrl } from '../../../shared/api/fileApi';
import { ApiError } from '../../../shared/api/httpClient';
import type { PageResult } from '../../../shared/api/pageTypes';
import { usePaginationState } from '../../../shared/hooks/usePaginationState';
import { PermissionGate } from '../../permissions/PermissionGate';

type Filters = { contractNo?: string; bizType?: string; bizId?: string; status?: ContractInstanceStatus };

export function ContractInstancePanel() {
  const { message, feedbackError } = usePageFeedback();
  const [filterForm] = Form.useForm<Filters>();
  const [page, setPage] = useState<PageResult<ContractInstance>>({
    items: [], total: 0, pageNo: 1, pageSize: 20, totalPages: 0, hasNext: false
  });
  const [selected, setSelected] = useState<ContractInstance>();
  const [selectedEsignFlow, setSelectedEsignFlow] = useState<EsignFlow>();
  const [filters, setFilters] = useState<Filters>({});
  const [loading, setLoading] = useState(true);
  const confirmAction = useConfirmAction();
  const submission = useSubmissionLock();
  const saving = submission.pending;
  const [detailError, setDetailError] = useState<string>();
  const [flowError, setFlowError] = useState<string>();
  const opener = useRef<HTMLElement>();
  const [detailLoading, setDetailLoading] = useState(false);
  const [error, setError] = useState<string>();
  const listRequestRef = useRef(0);
  const detailRequestRef = useRef(0);
  const { pageQuery, setPage: setPageNo, onTablePageChange } = usePaginationState();

  const load = useCallback(async () => {
    const requestId = ++listRequestRef.current;
    setLoading(true);
    setError(undefined);
    try {
      const result = await listContractInstances({ ...pageQuery, ...filters });
      if (listRequestRef.current === requestId) setPage(result);
    } catch (reason) {
      if (listRequestRef.current === requestId) setError(errorText(reason, '合同实例加载失败'));
    } finally {
      if (listRequestRef.current === requestId) setLoading(false);
    }
  }, [filters, pageQuery]);

  useEffect(() => { void load(); }, [load]);
  useEffect(() => () => {
    listRequestRef.current += 1;
    detailRequestRef.current += 1;
  }, []);

  function action(kind: 'start' | 'cancel' | 'retry', contract: ContractInstance) {
    if (loading || detailLoading || selected) return;
    const request = listRequestRef.current;
    const current = () => listRequestRef.current === request;
    return submission.run(async () => {
      if (!current()) return;
      const label = kind === 'start' ? '发起签署' : kind === 'cancel' ? '取消合同' : '重试生成';
      const effect = kind === 'start' ? '将按冻结的签署人和签署策略发起电子签署。'
        : kind === 'cancel' ? '取消后无法在本合同上继续签署。' : '将重新提交合同文件生成任务。';
      let failed = false;
      const accepted = await confirmAction({
        title: '确认' + label + '？',
        content: <Space direction="vertical">
          <span>合同编号 {contract.contractNo}</span>
          <span>业务引用 {contract.bizType} / {contract.bizId}</span>
          <span>{effect}</span>
        </Space>,
        okText: '确认' + label,
        cancelText: '暂不操作',
        danger: kind === 'cancel',
        canRetry: () => false,
        getErrorMessage: reason => errorText(reason, '合同操作未确认') + '。关闭后将刷新列表，请先核对结果。',
        onConfirm: async () => {
          if (!current()) throw new Error('列表已更新，请重新选择合同');
          try {
            const submit = kind === 'start' ? startContractSigning : kind === 'cancel' ? cancelContractInstance : retryContractGeneration;
            const next = await submit(contract.id, contract.versionNo);
            if (!current()) return;
            setPage(previous => ({ ...previous, items: previous.items.map(item => item.id === next.id ? next : item) }));
            void message.success(`合同 ${contract.contractNo} · ${statusLabels[next.status]}`);
          } catch (reason) {
            failed = true;
            throw reason;
          }
        }
      });
      if (current() && (failed || (accepted && filters.status))) await load();
    });
  }

  async function openFile(contract: ContractInstance, fileCode: string) {
    const preview = window.open('about:blank', '_blank');
    try {
      const access = await createFileAccessUrl(fileCode, {
        action: 'PREVIEW', bizType: 'CONTRACT_INSTANCE', bizId: contract.id
      });
      if (preview) preview.location.href = access.url;
      else window.open(access.url, '_blank');
    } catch (reason) {
      preview?.close();
      message.error(errorText(reason, '合同文件预览失败'));
    }
  }

  async function openDetail(contract: ContractInstance) {
    if (submission.isLocked() || loading) return;
    const requestId = ++detailRequestRef.current;
    setDetailError(undefined);
    setFlowError(undefined);
    setSelected(contract);
    setSelectedEsignFlow(undefined);
    setDetailLoading(true);
    try {
      const detail = await getContractInstance(contract.id);
      if (detailRequestRef.current !== requestId) return;
      let esignFlow: EsignFlow | undefined;
      try {
        esignFlow = await loadLatestEsignFlow(detail.id);
      } catch (reason) {
        if (detailRequestRef.current === requestId) setFlowError(errorText(reason, '签署流程加载失败'));
      }
      if (detailRequestRef.current === requestId) {
        setSelected(detail);
        setSelectedEsignFlow(esignFlow);
      }
    } catch (reason) {
      if (detailRequestRef.current === requestId) setDetailError(errorText(reason, '合同详情加载失败'));
    } finally {
      if (detailRequestRef.current === requestId) setDetailLoading(false);
    }
  }

  function closeDetail() {
    detailRequestRef.current += 1;
    setDetailError(undefined);
    setFlowError(undefined);
    setSelected(undefined);
    setSelectedEsignFlow(undefined);
    setDetailLoading(false);
  }

  async function loadLatestEsignFlow(instanceId: string) {
    try {
      return await getLatestEsignFlowByBusinessRef('CONTRACT_INSTANCE', instanceId);
    } catch (reason) {
      if (reason instanceof ApiError && reason.status === 404) {
        return undefined;
      }
      throw reason;
    }
  }

  const columns: ColumnsType<ContractInstance> = [
    { title: '合同编号', dataIndex: 'contractNo' },
    { title: '业务类型', dataIndex: 'bizType' },
    { title: '业务引用', dataIndex: 'bizId' },
    { title: '状态', dataIndex: 'status', render: (_, contract) => instanceStatusTag(contract) },
    { title: '更新时间', dataIndex: 'updatedAt', render: formatDateTime },
    {
      title: '操作', key: 'actions',
      render: (_, contract) => (
        <Space wrap>
          <Button
            disabled={saving || loading} icon={<FileSearchOutlined />}
            aria-label={`查看合同 ${contract.contractNo}`}
            onClick={event => { opener.current = event.currentTarget; void openDetail(contract); }}
          >查看</Button>
          {contract.status === 'GENERATED' ? (
            <PermissionGate permissions={['contract:instance:start-signing']}>
              <Button disabled={saving || loading || Boolean(selected)} onClick={() => void action('start', contract)}>发起签署</Button>
            </PermissionGate>
          ) : null}
          {['PREPARING', 'GENERATED', 'SIGNING'].includes(contract.status) ? (
            <PermissionGate permissions={['contract:instance:cancel']}>
              <Button danger disabled={saving || loading || Boolean(selected)} onClick={() => void action('cancel', contract)}>取消合同</Button>
            </PermissionGate>
          ) : null}
          {contract.status === 'FAILED' ? (
            <PermissionGate permissions={['contract:instance:create']}>
              <Button disabled={saving || loading || Boolean(selected)} onClick={() => void action('retry', contract)}>重试生成</Button>
            </PermissionGate>
          ) : null}
        </Space>
      )
    }
  ];

  function resetFilters() {
    filterForm.resetFields();
    setPageNo(1);
    setFilters({});
  }

  return <>
    {feedbackError}
    <Space direction="vertical" size={12} style={{ width: '100%' }}>
      <FilterPanel label="筛选合同实例" applied={{
        合同编号: filters.contractNo, 业务类型: filters.bizType, 业务引用: filters.bizId,
        状态: filters.status && statusLabels[filters.status]
      }} onClear={resetFilters} disabled={saving}>
        <Form scrollToFirstError={{ focus: true }} form={filterForm} layout="vertical" disabled={saving} onFinish={values => {
          setPageNo(1);
          setFilters(values);
        }}>
          <Row gutter={12}>
            <Col xs={24} sm={12} lg={6}><Form.Item name="contractNo" label="合同编号"><Input allowClear /></Form.Item></Col>
            <Col xs={24} sm={12} lg={6}><Form.Item name="bizType" label="业务类型"><Input allowClear /></Form.Item></Col>
            <Col xs={24} sm={12} lg={6}><Form.Item name="bizId" label="业务引用"><Input allowClear /></Form.Item></Col>
            <Col xs={24} sm={12} lg={6}><Form.Item name="status" label="状态">
              <Select showSearch optionFilterProp="label" allowClear options={contractInstanceStatuses.map(value => ({ value, label: statusLabels[value] }))} />
            </Form.Item></Col>
          </Row>
          <Space wrap>
            <Button type="primary" htmlType="submit">查询</Button>
            <Button onClick={resetFilters}>重置</Button>
          </Space>
        </Form>
      </FilterPanel>
      <DataTableShell
        recordLayout={{ title: 'contractNo', status: 'status', fields: ['bizType', 'bizId', 'updatedAt'] }}
        title="实例列表" ariaLabel="合同实例列表" columns={columns} dataSource={page.items}
        loading={loading} error={error} onRetry={() => void load()}
        emptyText="暂无合同实例" hasActiveFilters={Object.values(filters).some(Boolean)} onClearFilters={resetFilters}
        toolbar={<Button icon={<ReloadOutlined aria-hidden />} disabled={saving} loading={loading} onClick={() => void load()}>刷新</Button>}
        pagination={{ pageNo: page.pageNo, pageSize: page.pageSize, total: page.total, onChange: onTablePageChange }} />
    </Space>

    <Drawer
      open={Boolean(selected)} onClose={closeDetail} width={736} returnFocusTo={() => opener.current}
      title={selected ? `合同 ${selected.contractNo}` : '合同详情'}
    >
      {detailError && selected && <Alert type="error" message={detailError} showIcon
        action={<Button onClick={() => void openDetail(selected)}>重试</Button>} />}
      <Spin spinning={detailLoading}>{selected && !detailLoading && !detailError ? contractDetail(selected, selectedEsignFlow) : null}</Spin>
    </Drawer>
  </>;

  function contractDetail(contract: ContractInstance, esignFlow?: EsignFlow) {
    const entityName = contract.signingEntitySnapshot.entityName;
    const signerName = contract.signerSnapshot.find(signer => signer.source === 'OUR_SIDE')?.signerName;
    return (
      <Space direction="vertical" size={16} style={{ width: '100%' }}>
        <Alert type="info" showIcon message="合同实例为签约时冻结快照，不允许修改签署主体、签署人或签署区域。" />
        {isSignedButArchivePending(contract) ? (
          <Alert
            type="warning"
            showIcon
            message="签署已完成，签后文件归档中"
            description="双方已经完成签署；签后 PDF 仍在归档，归档完成后会出现“查看已签合同”。归档失败不影响合同签署完成，可检查 eSign 归档任务后重试。"
          />
        ) : null}
        <Descriptions bordered column={{ xs: 1, sm: 2 }} size="small">
          <Descriptions.Item label="合同编号">{contract.contractNo}</Descriptions.Item>
          <Descriptions.Item label="状态">{instanceStatusTag(contract)}</Descriptions.Item>
          <Descriptions.Item label="业务引用">{contract.bizType} / {contract.bizId}</Descriptions.Item>
          <Descriptions.Item label="模板版本">{contract.templateId} / {contract.templateVersionId}</Descriptions.Item>
          <Descriptions.Item label="签署主体"><SnapshotIdentity label="签署主体 ID" id={contract.signingEntityId} name={entityName} /></Descriptions.Item>
          <Descriptions.Item label="我方签署人"><SnapshotIdentity label="我方签署人 ID" id={contract.signerProfileId} name={signerName} /></Descriptions.Item>
          <Descriptions.Item label="最近签署状态">
            {contract.latestSigningAttempt ? statusLabels[contract.latestSigningAttempt.status] : '尚未发起'}
          </Descriptions.Item>
        </Descriptions>
        <Space wrap>
          {contract.generatedFileCode ? <Button onClick={() => void openFile(contract, contract.generatedFileCode!)}>查看生成合同</Button> : null}
          {contract.signedFileCode ? <Button type="primary" onClick={() => void openFile(contract, contract.signedFileCode!)}>查看已签合同</Button> : null}
        </Space>
        {flowError ? <Alert type="warning" showIcon message={flowError}
          action={<Button onClick={() => void openDetail(contract)}>重试签署流程</Button>} /> : esignFlowDetail(esignFlow)}
        <Collapse size="small" items={[
          { key: 'entity', label: '签约时主体', children: <Snapshot value={contract.signingEntitySnapshot} /> },
          { key: 'signers', label: '签约时签署人', children: <Snapshot value={contract.signerSnapshot} /> },
          { key: 'policy', label: '签署策略', children: <Snapshot value={contract.signingPolicySnapshot} /> },
          { key: 'fields', label: '签署区域', children: <Snapshot value={contract.signFieldSnapshot} /> },
          { key: 'variables', label: '业务变量', children: <Snapshot value={contract.variableSnapshot} /> }
        ]} />
        <Typography.Text type="secondary">供应商内部流程 ID 与回调报文由 eSign 运行时留存；本页仅按合同实例关联展示当前签署入口与签署人状态。</Typography.Text>
      </Space>
    );
  }

  function esignFlowDetail(flow?: EsignFlow) {
    if (!flow) {
      return (
        <Card size="small" title="eSign 签署入口">
          <Typography.Text type="secondary">尚未创建 eSign 签署流程。</Typography.Text>
        </Card>
      );
    }
    const signers = [...flow.signers].sort((left, right) => (left.signOrder ?? 0) - (right.signOrder ?? 0));
    return (
      <Card size="small" title="eSign 签署入口">
        <Space direction="vertical" size={12} style={{ width: '100%' }}>
          <Descriptions bordered column={{ xs: 1, sm: 2 }} size="small">
            <Descriptions.Item label="eSign 状态">{statusTag(flow.status)}</Descriptions.Item>
            <Descriptions.Item label="签署模式">{flow.signMode === 'PARALLEL' ? '并行签署' : flow.signMode === 'SEQUENTIAL' ? '顺序签署' : '—'}</Descriptions.Item>
          </Descriptions>
          {signers.length === 0 ? (
            <Typography.Text type="secondary">暂无签署人运行时数据。</Typography.Text>
          ) : signers.map((signer) => (
            <Card key={signer.signerId} size="small" title={`${signer.signerRole}（${signer.signerKey}）`}>
              <Space direction="vertical" size={8} style={{ width: '100%' }}>
                <Descriptions bordered column={{ xs: 1, sm: 2 }} size="small">
                  <Descriptions.Item label="签署人">{esignSignerName(signer)}</Descriptions.Item>
                  <Descriptions.Item label="签署状态">{statusTag(signer.status)}</Descriptions.Item>
                  <Descriptions.Item label="通知状态">
                    {providerSmsNoticeText(signer.providerSmsNoticeStatus)}
                  </Descriptions.Item>
                  <Descriptions.Item label="链接有效期">{formatDateTime(signer.signUrlExpiresAt)}</Descriptions.Item>
                </Descriptions>
                {signer.providerSmsNoticeFailureReason ? (
                  <Typography.Text type="danger">{signer.providerSmsNoticeFailureReason}</Typography.Text>
                ) : null}
                {signer.signUrl ? (
                  <Button href={signer.signUrl} target="_blank" rel="noopener noreferrer">
                    打开签署链接
                  </Button>
                ) : (
                  <Typography.Text type="secondary">
                    暂无签署链接；顺序签时，后续签署人通常会在前序签署完成后生成入口。
                  </Typography.Text>
                )}
              </Space>
            </Card>
          ))}
        </Space>
      </Card>
    );
  }
}

function Snapshot({ value }: { value: unknown }) {
  return <pre style={{ margin: 0, whiteSpace: 'pre-wrap', overflowWrap: 'anywhere' }}>{JSON.stringify(value, null, 2)}</pre>;
}

function SnapshotIdentity({ id, name, label }: { id: string; name: unknown; label: string }) {
  return <Space size={4} wrap>
    {typeof name === 'string' && name ? <Typography.Text>{name}</Typography.Text> : null}
    <CopyableText type="secondary" label={label} value={id}>ID {id}</CopyableText>
  </Space>;
}

function instanceStatusTag(contract: ContractInstance) {
  if (contract.status === 'GENERATED' && isFailedSigningAttempt(contract.latestSigningAttempt?.status)) {
    return <Tag color="red">签署失败（可重试）</Tag>;
  }
  return statusTag(contract.status);
}

function errorText(reason: unknown, fallback: string) { return reason instanceof Error ? reason.message : fallback; }
