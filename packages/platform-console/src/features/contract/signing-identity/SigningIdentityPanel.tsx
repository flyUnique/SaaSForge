import { capacityLabel } from '../../../entities/contract/labels';
import { selectableSigningIdentities } from './selectableSigningIdentities';
import { providerRefs, useBindingCheck, useProviderBindingPage } from './useProviderBindings';
import { useSelectableSigningIdentities } from './useSelectableSigningIdentities';
import { ResponsiveTable } from '../../../shared/ui/DataTableShell/ResponsiveTable';
import { useDatePickerText } from '../../../shared/hooks/useDatePickerText';
import { captureOverlayOpener } from '../../../shared/hooks/useOverlayFocusRestore';
import { useEditorInteraction } from '../../../shared/hooks/useEditorInteraction';
import { useSubmissionLock } from '../../../shared/hooks/useSubmissionLock';
import { useRequestEpoch } from '../../../shared/hooks/useRequestEpoch';
import { usePageFeedback } from '../../../shared/design/usePageFeedback';
import { ConfirmationError, useConfirmAction } from '../../../shared/design/useFeedback';
import { PlusOutlined, ReloadOutlined, SafetyCertificateOutlined } from '@ant-design/icons';
import { Alert, Button, Card, DatePicker, Form, Input, Modal, Space, Tag, Typography, Select } from 'antd';
import { isoInstantNanos } from '../../../shared/utils/isoInstant';
import { parseIsoInstant, parseLocalDateTime } from '../../../shared/utils/dateTime';
import type { ColumnsType } from 'antd/es/table';
import { forwardRef, useCallback, useEffect, useMemo, useRef, useState, type AriaAttributes, type ComponentRef } from 'react';

import type {
  ContractSigningCapacity,
  ContractSigningIdentityCatalog,
  EsignProviderSealBinding,
  EsignProviderSubjectBinding,
  SealProfile,
  SignerProfile,
  SigningAuthorization,
  SigningEntity
} from '../../../entities/contract/types';
import {
  checkProviderReadiness,
  createSealProfile,
  createSignerProfile,
  createSigningAuthorization,
  createSigningEntity,
  disableSealProfile,
  disableSignerProfile,
  disableSigningAuthorization,
  disableSigningEntity,
  listProviderSealBindings,
  listProviderSubjectBindings,
  listSigningIdentities,
  updateSealProfile,
  updateSignerProfile,
  updateSigningAuthorization,
  updateSigningEntity,
  upsertProviderSealBinding,
  upsertProviderSubjectBinding
} from '../../../shared/api/contractApi';
import { PermissionGate } from '../../permissions/PermissionGate';
import { usePermission } from '../../permissions/usePermission';

const emptyCatalog: ContractSigningIdentityCatalog = {
  entities: [], signers: [], authorizations: [], seals: []
};

type CreateMode = 'entity' | 'signerProfile' | 'authorization' | 'seal' | 'binding' | null;
type EditTarget =
  | { kind: 'entity'; record: SigningEntity }
  | { kind: 'signerProfile'; record: SignerProfile }
  | { kind: 'authorization'; record: SigningAuthorization }
  | { kind: 'seal'; record: SealProfile }
  | { kind: 'subjectBinding'; record: EsignProviderSubjectBinding }
  | { kind: 'sealBinding'; record: EsignProviderSealBinding };
type EditorMode = Exclude<CreateMode, null> | EditTarget['kind'];
type BoundProviderId = { mask?: string };
type BindingSlotState = {
  unavailable?: string;
  seals?: SealProfile[];
  signingEntityId?: string;
  signerProfileId?: string;
  sealProfileId?: string;
  entity?: BoundProviderId;
  signer?: BoundProviderId;
  seal?: BoundProviderId;
  checking?: boolean;
  retry?: () => void;
};
type CreateValues = {
  entityCode?: string;
  entityName?: string;
  registrationNo?: string;
  jurisdiction?: string;
  registeredAddress?: string;
  signingEntityId?: string;
  signerProfileId?: string;
  signerCode?: string;
  signerName?: string;
  mobile?: string;
  email?: string;
  capacity?: ContractSigningCapacity;
  effectiveFrom?: string;
  effectiveTo?: string;
  signingEntityDisplayName?: string;
  sealCode?: string;
  sealName?: string;
  purpose?: string;
  subjectId?: string;
  sealProfileId?: string;
  providerAccountId?: string;
  providerOrganizationId?: string;
  providerSealId?: string;
};

export function SigningIdentityPanel() {
  const saveCreateLock = useSubmissionLock();
  const requests = useRequestEpoch();
  const { message, feedbackError } = usePageFeedback();
  const confirmAction = useConfirmAction();
  const [form] = Form.useForm<CreateValues>();
  const restoreEditor = useRef<ReturnType<typeof captureOverlayOpener>>();
  const sectionTitles = useRef<Partial<Record<EditTarget['kind'], HTMLElement | null>>>({});
  const readyButton = useRef<HTMLButtonElement>(null);
  const entitySelect = useRef<ComponentRef<typeof Select>>(null);
  const [catalog, setCatalog] = useState(emptyCatalog);
  const [selectedEntityId, setSelectedEntityId] = useState('');
  const [selectedAuthorizationId, setSelectedAuthorizationId] = useState('');
  const [selectedSealId, setSelectedSealId] = useState('');
  const [createMode, setCreateMode] = useState<CreateMode>(null);
  const [editTarget, setEditTarget] = useState<EditTarget>();
  const [loading, setLoading] = useState(true);
  const [saving, setSaving] = useState(false);
  const [error, setError] = useState<string>();
  const [readiness, setReadiness] = useState<{ ready: boolean; messages: string[] }>();
  const [checkingReadiness, setCheckingReadiness] = useState(false);
  const canReadProviderBindings = usePermission(['esign:provider-binding:read']);

  const [confirmedSubjects, setConfirmedSubjects] = useState<EsignProviderSubjectBinding[]>([]);
  const subjects = useProviderBindingPage(canReadProviderBindings, listProviderSubjectBindings, '供应商主体绑定加载失败');
  const providerSeals = useProviderBindingPage(canReadProviderBindings, listProviderSealBindings, '供应商印章绑定加载失败');
  const { reload: reloadSubjects } = subjects;
  const { reload: reloadSeals } = providerSeals;

  const load = useCallback(async (origin: 'initial' | 'page' | 'dialog' = 'page') => {
    const isCurrent = requests.begin('load');
    requests.invalidate('readiness');
    setReadiness(undefined);
    setCheckingReadiness(false);
    // A pending dialog already blocks the page. Keep its opener mounted while refreshing the rows.
    if (origin === 'page') setLoading(true);
    setError(undefined);
    try {
      const [identities] = await Promise.all([
        listSigningIdentities(),
        origin !== 'initial' && reloadSubjects(),
        origin !== 'initial' && reloadSeals()
      ]);
      if (!isCurrent()) return;
      setCatalog(identities);
      setSelectedEntityId((current) => identities.entities.some((entity) => entity.id === current && entity.status === 'ACTIVE')
        ? current
        : identities.entities.find((entity) => entity.status === 'ACTIVE')?.id ?? '');
    } catch (reason) {
      if (!isCurrent()) return;
      setError(reason instanceof Error ? reason.message : '签署身份加载失败');
    } finally {
      if (isCurrent()) setLoading(false);
    }
  }, [requests, reloadSubjects, reloadSeals]);

  useEffect(() => { void load('initial'); }, [load]);

  const selectable = useSelectableSigningIdentities(catalog);
  const authorizations = useMemo(() => selectable.authorizations.filter(
    (authorization) => authorization.signingEntityId === selectedEntityId
  ), [selectable.authorizations, selectedEntityId]);
  const seals = useMemo(() => selectable.seals.filter(
    (seal) => seal.signingEntityId === selectedEntityId
  ), [selectable.seals, selectedEntityId]);

  useEffect(() => {
    if (!authorizations.length && readyButton.current === document.activeElement) {
      entitySelect.current?.focus();
    }
    setSelectedAuthorizationId((current) => authorizations.some((item) => item.id === current)
      ? current
      : authorizations[0]?.id ?? '');
    setSelectedSealId((current) => seals.some((item) => item.id === current)
      ? current
      : seals[0]?.id ?? '');
  }, [authorizations, seals]);

  useEffect(() => {
    requests.invalidate('readiness');
    setReadiness(undefined);
    setCheckingReadiness(false);
  }, [requests, catalog, selectedEntityId, selectedAuthorizationId, selectedSealId]);

  const signerById = useMemo(
    () => new Map(catalog.signers.map((signer) => [signer.id, signer])),
    [catalog.signers]
  );
  const entityById = useMemo(
    () => new Map(catalog.entities.map((entity) => [entity.id, entity])),
    [catalog.entities]
  );
  const bindingSigningEntityId = Form.useWatch('signingEntityId', form);
  const bindingSignerProfileId = Form.useWatch('signerProfileId', form);
  const bindingSealProfileId = Form.useWatch('sealProfileId', form);
  const configuring = createMode === 'binding';
  const entityId = configuring ? formValueId(bindingSigningEntityId ?? form.getFieldValue('signingEntityId')) : undefined;
  const signerId = configuring ? formValueId(bindingSignerProfileId ?? form.getFieldValue('signerProfileId')) : undefined;
  const stampId = configuring ? formValueId(bindingSealProfileId ?? form.getFieldValue('sealProfileId')) : undefined;
  const check = useBindingCheck(configuring && canReadProviderBindings, entityId, signerId, stampId);
  const bindingSlots: BindingSlotState = {};
  if (configuring) {
    bindingSlots.signingEntityId = entityId;
    bindingSlots.signerProfileId = signerId;
    bindingSlots.sealProfileId = stampId;
    bindingSlots.seals = selectable.seals.filter((seal) => seal.signingEntityId === entityId);
    if (!selectable.entities.length) bindingSlots.unavailable = '请先新增签署主体，再配置绑定。';
    else if (!selectable.signers.length) bindingSlots.unavailable = '请先新增签署人，再配置绑定。';
    else if (entityId && !bindingSlots.seals.length) bindingSlots.unavailable = '请先新增印章，或切换到已有印章的签署主体。';
    bindingSlots.checking = check.pending;
    if (check.failed) bindingSlots.retry = check.retry;
    // With write-only access, only receipts from this dialog can prove a completed step.
    const records = canReadProviderBindings ? subjects.table.dataSource : confirmedSubjects;
    const organization = entityId && activeSubjectBinding(records, 'SIGNING_ENTITY', entityId);
    const account = signerId && activeSubjectBinding(records, 'SIGNER_PROFILE', signerId);
    if (canReadProviderBindings ? check.bound?.entity : organization) {
      bindingSlots.entity = { mask: organization ? organization.providerOrganizationIdMasked : undefined };
    }
    if (canReadProviderBindings ? check.bound?.signer : account) {
      bindingSlots.signer = { mask: account ? account.providerAccountIdMasked : undefined };
    }
    if (check.bound?.seal && stampId) {
      bindingSlots.seal = { mask: activeSealBinding(providerSeals.table.dataSource, stampId)?.providerSealIdMasked };
    }
  }
  const fullyBound = Boolean(bindingSlots.entity && bindingSlots.signer && bindingSlots.seal);
  const bindingBlocked = check.pending || check.failed || Boolean(bindingSlots.unavailable) || fullyBound;

  function changeFields(changed: Partial<CreateValues>) {
    modalEditor1.markDirty();
    if (createMode !== 'binding') return;
    modalEditor1.setError(undefined);
    if ('signingEntityId' in changed) form.resetFields(['sealProfileId', 'providerOrganizationId', 'providerSealId']);
    if ('signerProfileId' in changed) form.resetFields(['providerAccountId']);
    if ('sealProfileId' in changed) form.resetFields(['providerSealId']);
  }

  async function saveCreate(isCurrent: () => boolean) {
    return saveCreateLock.run(async () => {
    if (bindingBlocked) return;
    const values = await form.validateFields();
    if (!isCurrent()) return;
    setSaving(true);
    try {
      if (editTarget?.kind === 'entity') {
        await updateSigningEntity({
          id: editTarget.record.id,
          versionNo: editTarget.record.versionNo,
          entityCode: String(values.entityCode),
          entityName: String(values.entityName),
          registrationNo: values.registrationNo,
          jurisdiction: values.jurisdiction,
          registeredAddress: values.registeredAddress
        });
      } else if (editTarget?.kind === 'signerProfile') {
        await updateSignerProfile({
          id: editTarget.record.id,
          versionNo: editTarget.record.versionNo,
          signerCode: String(values.signerCode),
          signerName: String(values.signerName),
          mobile: values.mobile,
          email: values.email
        });
      } else if (editTarget?.kind === 'authorization') {
        await updateSigningAuthorization({
          id: editTarget.record.id,
          versionNo: editTarget.record.versionNo,
          capacity: values.capacity ?? editTarget.record.capacity,
          effectiveFrom: optionalText(values.effectiveFrom),
          effectiveTo: optionalText(values.effectiveTo)
        });
      } else if (editTarget?.kind === 'seal') {
        await updateSealProfile({
          id: editTarget.record.id,
          versionNo: editTarget.record.versionNo,
          sealCode: String(values.sealCode),
          sealName: String(values.sealName),
          purpose: values.purpose
        });
      } else if (editTarget?.kind === 'subjectBinding') {
        await upsertProviderSubjectBinding({
          id: editTarget.record.id,
          versionNo: editTarget.record.versionNo,
          provider: editTarget.record.provider,
          subjectType: editTarget.record.subjectType,
          subjectId: editTarget.record.subjectId,
          providerAccountId: editTarget.record.subjectType === 'SIGNER_PROFILE' ? values.providerAccountId?.trim() || undefined : undefined,
          providerOrganizationId: editTarget.record.subjectType === 'SIGNING_ENTITY' ? values.providerOrganizationId?.trim() || undefined : undefined,
          status: editTarget.record.status
        });
      } else if (editTarget?.kind === 'sealBinding') {
        await upsertProviderSealBinding({
          id: editTarget.record.id,
          versionNo: editTarget.record.versionNo,
          provider: editTarget.record.provider,
          sealProfileId: editTarget.record.sealProfileId,
          providerSealId: values.providerSealId?.trim() || undefined,
          status: editTarget.record.status
        });
      } else if (createMode === 'entity') {
        await createSigningEntity({
          entityCode: String(values.entityCode), entityName: String(values.entityName),
          registrationNo: values.registrationNo, jurisdiction: values.jurisdiction,
          registeredAddress: values.registeredAddress
        });
      } else if (createMode === 'signerProfile') {
        await createSignerProfile({
          signerCode: String(values.signerCode), signerName: String(values.signerName),
          mobile: values.mobile, email: values.email
        });
      } else if (createMode === 'authorization') {
        await createSigningAuthorization({
          signingEntityId: String(values.signingEntityId),
          signerProfileId: String(values.signerProfileId),
          capacity: values.capacity ?? 'OPERATOR',
          effectiveFrom: optionalText(values.effectiveFrom),
          effectiveTo: optionalText(values.effectiveTo)
        });
      } else if (createMode === 'seal') {
        await createSealProfile({
          signingEntityId: values.signingEntityId,
          sealCode: String(values.sealCode), sealName: String(values.sealName), purpose: values.purpose
        });
      } else if (createMode === 'binding') {
        const signingEntityId = String(values.signingEntityId);
        const signerProfileId = String(values.signerProfileId);
        const sealProfileId = String(values.sealProfileId);
        if (!selectable.seals.some((seal) => seal.id === sealProfileId && seal.signingEntityId === signingEntityId)) {
          modalEditor1.reportFieldError(form, 'sealProfileId', '请选择该主体下已启用的印章');
          return;
        }
        const { entity: entityBinding, signer: signerBinding, seal: sealBinding } = bindingSlots;
        if (!entityBinding) {
          const saved = await upsertProviderSubjectBinding({
            provider: 'ESIGNBAO',
            subjectType: 'SIGNING_ENTITY',
            subjectId: signingEntityId,
            providerAccountId: undefined,
            providerOrganizationId: String(values.providerOrganizationId),
            status: 'ACTIVE'
          });
          if (!isCurrent()) return;
          if (!canReadProviderBindings) setConfirmedSubjects((current) => [...current, saved]);
        }
        if (!signerBinding) {
          const saved = await upsertProviderSubjectBinding({
            provider: 'ESIGNBAO',
            subjectType: 'SIGNER_PROFILE',
            subjectId: signerProfileId,
            providerAccountId: String(values.providerAccountId),
            providerOrganizationId: undefined,
            status: 'ACTIVE'
          });
          if (!isCurrent()) return;
          if (!canReadProviderBindings) setConfirmedSubjects((current) => [...current, saved]);
        }
        if (!sealBinding) {
          await upsertProviderSealBinding({
            provider: 'ESIGNBAO',
            sealProfileId,
            providerSealId: String(values.providerSealId),
            status: 'ACTIVE'
          });
        }
      }
      if (!isCurrent()) return;
      await load('dialog');
      if (!isCurrent()) return;
      message.success('签署配置已保存');
      setCreateMode(null);
      setEditTarget(undefined);
      form.resetFields();
    } catch (reason) {
      if (!isCurrent()) return;
      modalEditor1.setError(reason instanceof Error ? reason.message : '签署配置保存失败');
      if (createMode === 'binding' && canReadProviderBindings) {
        // Each binding is committed separately. Even a failed response can follow a successful write.
        requests.invalidate('readiness');
        setCheckingReadiness(false);
        setReadiness(undefined);
        check.retry();
        void reloadSubjects();
        void reloadSeals();
      }
    } finally {
      setSaving(false);
    }

    });
  }

  async function verifyReadiness() {
    const isCurrent = requests.begin('readiness');
    const authorization = selectableSigningIdentities(catalog).authorizations.find(
      (item) => item.id === selectedAuthorizationId && item.signingEntityId === selectedEntityId
    );
    if (!authorization || !selectedEntityId || !selectedSealId) {
      setReadiness({ ready: false, messages: ['请选择完整的主体、签署授权与印章'] });
      return;
    }
    setCheckingReadiness(true);
    setReadiness(undefined);
    try {
      const result = await checkProviderReadiness(providerRefs(selectedEntityId, authorization.signerProfileId, selectedSealId));
      if (!isCurrent()) return;
      setReadiness({ ready: result.ready, messages: result.errors.map(({ slot, message }) => {
        const label = slot === 'organization' ? '签署主体' : slot === 'account' ? '签署人' : slot === 'seal' ? '印章' : '';
        return label && message === `provider ${slot} binding is unavailable` ? label + '缺少启用的供应商绑定' : message;
      }) });
    } catch (reason) {
      if (!isCurrent()) return;
      setReadiness({ ready: false, messages: [reason instanceof Error ? reason.message : '就绪检查失败'] });
    } finally {
      if (isCurrent()) setCheckingReadiness(false);
    }
  }

  const entityColumns: ColumnsType<SigningEntity> = [
    { title: '主体编码', dataIndex: 'entityCode' },
    { title: '主体名称', dataIndex: 'entityName' },
    { title: '注册地', dataIndex: 'jurisdiction', render: optionalValue },
    { title: '登记号', dataIndex: 'registrationNoMasked', render: optionalValue },
    { title: '状态', dataIndex: 'status', render: statusTag },
    { title: '操作', key: 'actions', render: (_, record) => identityActions('entity', record) }
  ];
  const signerColumns: ColumnsType<SignerProfile> = [
    { title: '签署人编码', dataIndex: 'signerCode' },
    { title: '签署人姓名', dataIndex: 'signerName' },
    { title: '手机号', dataIndex: 'mobileMasked', render: optionalValue },
    { title: '邮箱', dataIndex: 'emailMasked', render: optionalValue },
    { title: '状态', dataIndex: 'status', render: statusTag },
    { title: '操作', key: 'actions', render: (_, record) => identityActions('signerProfile', record) }
  ];
  const authorizationColumns: ColumnsType<SigningAuthorization> = [
    { title: '签署主体', dataIndex: 'signingEntityId', render: (id: string) => entityById.get(id)?.entityName ?? id },
    { title: '签署人', dataIndex: 'signerProfileId', render: (id: string) => signerById.get(id)?.signerName ?? id },
    { title: '身份', dataIndex: 'capacity', render: capacityLabel },
    { title: '状态', dataIndex: 'authorizationStatus', render: statusTag },
    { title: '操作', key: 'actions', render: (_, record) => identityActions('authorization', record) }
  ];
  const sealColumns: ColumnsType<SealProfile> = [
    { title: '签署主体', dataIndex: 'signingEntityId', render: (id: string) => entityById.get(id)?.entityName ?? id },
    { title: '印章编码', dataIndex: 'sealCode' },
    { title: '印章名称', dataIndex: 'sealName' },
    { title: '用途', dataIndex: 'purpose', render: optionalValue },
    { title: '状态', dataIndex: 'status', render: statusTag },
    { title: '操作', key: 'actions', render: (_, record) => identityActions('seal', record) }
  ];

  function sectionTitle(kind: EditTarget['kind'], label: string) {
    return (
      <Typography.Title level={5} tabIndex={-1} ref={(node) => { sectionTitles.current[kind] = node; }}>
        {label}
      </Typography.Title>
    );
  }

  const modalEditor1 = useEditorInteraction({ open: Boolean(createMode !== null || Boolean(editTarget)), busy: saving, onClose: () => { setCreateMode(null); setEditTarget(undefined); form.resetFields(); } });

  const recovered = fullyBound && Boolean(modalEditor1.error);
  const { markClean } = modalEditor1;
  useEffect(() => {
    if (recovered) markClean();
  }, [recovered, markClean]);

  return <>{feedbackError}{(
    <Space direction="vertical" size={16} style={{ width: '100%' }}>
      {error ? <Alert type="error" showIcon message={error} /> : null}
      <Card
        title="签署身份"
        extra={<Button icon={<ReloadOutlined aria-hidden />} onClick={() => void load()}>刷新</Button>}
        loading={loading}
      >
        <Space wrap>
          <PermissionGate permissions={['contract:signing-identity:manage']}>
            <Button icon={<PlusOutlined aria-hidden />} onClick={(event) => openCreate('entity', event.currentTarget)}>新增主体</Button>
          </PermissionGate>
          <PermissionGate permissions={['contract:signing-identity:manage']}>
            <Button icon={<PlusOutlined aria-hidden />} onClick={(event) => openCreate('signerProfile', event.currentTarget)}>新增签署人</Button>
          </PermissionGate>
          <PermissionGate permissions={['contract:signing-identity:manage']}>
            <Button icon={<PlusOutlined aria-hidden />} onClick={(event) => openCreate('authorization', event.currentTarget)}>新增授权</Button>
          </PermissionGate>
          <PermissionGate permissions={['contract:signing-identity:manage']}>
            <Button icon={<PlusOutlined aria-hidden />} onClick={(event) => openCreate('seal', event.currentTarget)}>新增印章</Button>
          </PermissionGate>
        </Space>
        {sectionTitle('entity', '主体')}
        <ResponsiveTable
          recordLayout={{ title: 'entityName', status: 'status', fields: ['entityCode', 'jurisdiction'] }}
          scroll={{ x: 'max-content' }} rowKey="id" size="small" pagination={false} dataSource={catalog.entities} columns={entityColumns} />
        {sectionTitle('signerProfile', '签署人档案')}
        <ResponsiveTable
          recordLayout={{ title: 'signerName', status: 'status', fields: ['signerCode', 'mobileMasked'] }}
          scroll={{ x: 'max-content' }} rowKey="id" size="small" pagination={false} dataSource={catalog.signers} columns={signerColumns} />
        {sectionTitle('authorization', '签署人授权')}
        <ResponsiveTable
          recordLayout={{ title: 'signingEntityId', showTitleLabel: true, status: 'authorizationStatus' }}
          scroll={{ x: 'max-content' }} rowKey="id" size="small" pagination={false} dataSource={catalog.authorizations} columns={authorizationColumns} />
        {sectionTitle('seal', '印章')}
        <ResponsiveTable
          recordLayout={{ title: 'sealName', status: 'status', fields: ['sealCode', 'purpose'] }}
          scroll={{ x: 'max-content' }} rowKey="id" size="small" pagination={false} dataSource={catalog.seals} columns={sealColumns} />
      </Card>

      <Card title="签署配置联动与 eSign 就绪检查">
        <Space wrap align="end">
          <div><Typography.Text>签署主体</Typography.Text><br />
            <Select ref={entitySelect} showSearch optionFilterProp="label" style={{ width: 220, maxWidth: '100%' }} placeholder={loading ? '正在加载签署主体' : catalog.entities.some((item) => item.status === 'ACTIVE') ? '请选择签署主体' : '暂无启用的签署主体'} notFoundContent="暂无可用选项" aria-label="签署主体" loading={loading} disabled={loading || !catalog.entities.some((item) => item.status === 'ACTIVE')} value={selectedEntityId || undefined} onChange={(value: string) => setSelectedEntityId(value)}>
              {catalog.entities.filter((item) => item.status === 'ACTIVE').map((item) => (
                <Select.Option label={item.entityName} key={item.id} value={item.id}>{item.entityName}</Select.Option>
              ))}
            </Select>
          </div>
          <div><Typography.Text>签署人授权</Typography.Text><br />
            <Select showSearch optionFilterProp="label" style={{ width: 220, maxWidth: '100%' }} placeholder={loading ? '正在加载授权' : !selectedEntityId ? '请先选择签署主体' : authorizations.length ? '请选择签署人授权' : '该主体暂无有效授权'} notFoundContent="暂无可用选项" aria-label="签署人授权" loading={loading} disabled={loading || authorizations.length === 0} value={selectedAuthorizationId || undefined} onChange={(value: string) => setSelectedAuthorizationId(value)}>
              {authorizations.map((item) => (
                <Select.Option label={[signerById.get(item.signerProfileId)?.signerName ?? item.signerProfileId, "（", capacityLabel(item.capacity), "）"].join('')} key={item.id} value={item.id}>
                  {signerById.get(item.signerProfileId)?.signerName ?? item.signerProfileId}（{capacityLabel(item.capacity)}）
                </Select.Option>
              ))}
            </Select>
          </div>
          <div><Typography.Text>印章</Typography.Text><br />
            <Select showSearch optionFilterProp="label" style={{ width: 220, maxWidth: '100%' }} placeholder={loading ? '正在加载印章' : !selectedEntityId ? '请先选择签署主体' : seals.length ? '请选择印章' : '该主体暂无可用印章'} notFoundContent="暂无可用选项" aria-label="印章" loading={loading} disabled={loading || seals.length === 0} value={selectedSealId || undefined} onChange={(value: string) => setSelectedSealId(value)}>
              {seals.map((item) => <Select.Option label={item.sealName} key={item.id} value={item.id}>{item.sealName}</Select.Option>)}
            </Select>
          </div>
          <PermissionGate permissions={['esign:provider-binding:read']}>
            <Button ref={readyButton} icon={<SafetyCertificateOutlined aria-hidden />} loading={checkingReadiness} disabled={loading || !selectedEntityId || !selectedAuthorizationId || !selectedSealId} onClick={() => void verifyReadiness()}>检查就绪状态</Button>
          </PermissionGate>
          <PermissionGate permissions={['esign:provider-binding:manage']}>
            <Button onClick={(event) => openCreate('binding', event.currentTarget)}>配置 eSign 绑定</Button>
          </PermissionGate>
        </Space>
        {readiness ? (
          <Alert
            style={{ marginTop: 16 }}
            type={readiness.ready ? 'success' : 'error'}
            message={readiness.ready ? 'eSign 配置已就绪' : 'eSign 配置未就绪'}
            description={readiness.messages.join('；') || undefined}
            showIcon
          />
        ) : null}
        <section aria-label="供应商主体绑定">
          {sectionTitle('subjectBinding', '供应商主体绑定（只显示脱敏值）')}
          {subjects.error && <Alert type="warning" showIcon message={subjects.error}
            action={<Button onClick={() => void subjects.reload()}>重试</Button>} />}
          <ResponsiveTable
            recordLayout={{ title: 'subjectType', status: 'status' }}
            scroll={{ x: 'max-content' }}
            rowKey="id" size="small" {...subjects.table}
            columns={[
              { title: '类型', dataIndex: 'subjectType' }, { title: '业务引用', dataIndex: 'subjectId' },
              { title: '账号', dataIndex: 'providerAccountIdMasked', render: optionalValue },
              { title: '机构', dataIndex: 'providerOrganizationIdMasked', render: optionalValue },
              { title: '状态', dataIndex: 'status', render: statusTag },
              { title: '操作', key: 'actions', render: (_, record) => providerBindingActions('subjectBinding', record) }
            ]}
          />
        </section>
        <section aria-label="供应商印章绑定">
          {sectionTitle('sealBinding', '供应商印章绑定（只显示脱敏值）')}
          {providerSeals.error && <Alert type="warning" showIcon message={providerSeals.error}
            action={<Button onClick={() => void providerSeals.reload()}>重试</Button>} />}
          <ResponsiveTable
            recordLayout={{ title: 'sealProfileId', showTitleLabel: true, status: 'status' }}
            scroll={{ x: 'max-content' }}
            rowKey="id" size="small" {...providerSeals.table}
            columns={[
              { title: '业务印章', dataIndex: 'sealProfileId' },
              { title: '供应商印章', dataIndex: 'providerSealIdMasked', render: optionalValue },
              { title: '状态', dataIndex: 'status', render: statusTag },
              { title: '操作', key: 'actions', render: (_, record) => providerBindingActions('sealBinding', record) }
            ]}
          />
        </section>
      </Card>

      <Modal maskClosable={!modalEditor1.pending} keyboard={!modalEditor1.pending} closable={!modalEditor1.pending} cancelButtonProps={{ ...({}), disabled: modalEditor1.pending }}
        open={createMode !== null || Boolean(editTarget)}
        title={editorTitle(editTarget?.kind ?? createMode)}
        onCancel={() => void modalEditor1.close()}
        afterClose={() => { restoreEditor.current?.(); restoreEditor.current = undefined; }}
        onOk={() => void modalEditor1.submit(async (isCurrent) => { await saveCreate(isCurrent); }, form)}
        cancelText={recovered ? '关闭' : undefined}
        okButtonProps={{ disabled: bindingBlocked }}
        confirmLoading={modalEditor1.pending}
        destroyOnHidden
      >
        {recovered ? (
          <Alert type="warning" showIcon message="未收到正常的保存结果，已查到全部绑定，请核对脱敏标识。" />
        ) : !modalEditor1.pending && modalEditor1.error && (
          <ConfirmationError message={modalEditor1.error} description={configuring && !canReadProviderBindings
            ? '当前账号无法核对绑定，部分操作可能已生效。请先联系有查看权限的人员确认。' : undefined} />
        )}
        <Form disabled={modalEditor1.pending} scrollToFirstError={{ focus: true }} onValuesChange={changeFields} form={form} layout="vertical">
          {editorFields(editTarget?.kind ?? createMode, selectable, editTarget, bindingSlots, modalEditor1.pending)}
        </Form>
      </Modal>
    </Space>
  )}</>;

  function openCreate(mode: Exclude<CreateMode, null>, trigger: HTMLElement) {
    setConfirmedSubjects([]);
    restoreEditor.current = captureOverlayOpener(trigger);
    form.resetFields();
    const authorization = authorizations.find((item) => item.id === selectedAuthorizationId);
    const fallbackAuthorization = authorizations[0];
    const signerProfileId = authorization?.signerProfileId
      ?? fallbackAuthorization?.signerProfileId
      ?? catalog.signers.find((item) => item.status === 'ACTIVE')?.id;
    const sealProfileId = seals.some((item) => item.id === selectedSealId)
      ? selectedSealId
      : seals[0]?.id;
    form.setFieldsValue({
      signingEntityId: selectedEntityId,
      signerProfileId,
      sealProfileId,
      capacity: 'OPERATOR'
    });
    setCreateMode(mode);
  }

  function openEdit(target: EditTarget, trigger: HTMLElement) {
    restoreEditor.current = captureOverlayOpener(trigger, () => sectionTitles.current[target.kind]);
    setCreateMode(null);
    setEditTarget(target);
    form.resetFields();
    if (target.kind === 'entity') form.setFieldsValue({
      entityCode: target.record.entityCode,
      entityName: target.record.entityName,
      jurisdiction: target.record.jurisdiction
    });
    if (target.kind === 'signerProfile') form.setFieldsValue({
      signerCode: target.record.signerCode,
      signerName: target.record.signerName
    });
    if (target.kind === 'authorization') form.setFieldsValue({
      capacity: target.record.capacity,
      effectiveFrom: target.record.effectiveFrom,
      effectiveTo: target.record.effectiveTo
    });
    if (target.kind === 'seal') form.setFieldsValue({
      signingEntityId: target.record.signingEntityId,
      signingEntityDisplayName: entityDisplayName(target.record.signingEntityId),
      sealCode: target.record.sealCode,
      sealName: target.record.sealName,
      purpose: target.record.purpose
    });
  }

  function entityDisplayName(entityId: string) {
    const entity = entityById.get(entityId);
    return entity ? entityOptionLabel(entity) : entityId;
  }

  function identityActions(kind: 'entity', record: SigningEntity): React.ReactNode;
  function identityActions(kind: 'signerProfile', record: SignerProfile): React.ReactNode;
  function identityActions(kind: 'authorization', record: SigningAuthorization): React.ReactNode;
  function identityActions(kind: 'seal', record: SealProfile): React.ReactNode;
  function identityActions(
    kind: 'entity' | 'signerProfile' | 'authorization' | 'seal',
    record: SigningEntity | SignerProfile | SigningAuthorization | SealProfile
  ) {
    const disabled = 'status' in record
      ? record.status === 'DISABLED'
      : record.authorizationStatus === 'DISABLED';
    return (
      <PermissionGate permissions={['contract:signing-identity:manage']}>
        <Space wrap>
          <Button size="small" disabled={disabled} onClick={(event) => openEdit({ kind, record } as EditTarget, event.currentTarget)}>编辑</Button>
          <Button
            size="small"
            danger
            disabled={disabled}
            aria-label={`停用${identityKindLabel(kind)} ${identityRecordLabel(record)}`}
            onClick={() => confirmDisableIdentity(kind, record)}
          >停用</Button>
        </Space>
      </PermissionGate>
    );
  }

  function providerBindingActions(
    kind: 'subjectBinding' | 'sealBinding',
    record: EsignProviderSubjectBinding | EsignProviderSealBinding
  ) {
    const available = 'sealProfileId' in record
      ? catalog.seals.some((seal) => seal.id === record.sealProfileId && seal.status === 'ACTIVE')
      : (record.subjectType === 'SIGNING_ENTITY' ? entityById : signerById).get(record.subjectId)?.status === 'ACTIVE';
    return (
      <PermissionGate permissions={['esign:provider-binding:manage']}>
        <Space wrap>
          {!available && <Typography.Text type="secondary">关联身份已停用</Typography.Text>}
          <Button
            size="small"
            disabled={!available}
            aria-label={`编辑 eSign ${kind === 'subjectBinding' ? '主体' : '印章'}绑定 ${
              kind === 'subjectBinding'
                ? (record as EsignProviderSubjectBinding).subjectId
                : (record as EsignProviderSealBinding).sealProfileId
            }`}
            onClick={(event) => openEdit({ kind, record } as EditTarget, event.currentTarget)}
          >编辑</Button>
          <Button
            size="small"
            danger
            disabled={!available || record.status === 'DISABLED'}
            onClick={() => confirmDisableBinding(kind, record)}
          >停用</Button>
        </Space>
      </PermissionGate>
    );
  }

  function confirmDisableIdentity(
    kind: 'entity' | 'signerProfile' | 'authorization' | 'seal',
    record: SigningEntity | SignerProfile | SigningAuthorization | SealProfile
  ) {
    confirmAction({
      title: `确认停用${identityKindLabel(kind)}？`,
      content: '历史合同快照不受影响；新合同不能再选择该配置。',
      okText: '确认停用',
      returnFocusTo: () => sectionTitles.current[kind],
      danger: true,
      onConfirm: async () => {
        if (kind === 'entity') await disableSigningEntity(record.id, record.versionNo);
        else if (kind === 'signerProfile') await disableSignerProfile(record.id, record.versionNo);
        else if (kind === 'authorization') await disableSigningAuthorization(record.id, record.versionNo);
        else await disableSealProfile(record.id, record.versionNo);
        message.success('签署配置已停用');
        await load('dialog');
      }
    });
  }

  function confirmDisableBinding(
    kind: 'subjectBinding' | 'sealBinding',
    record: EsignProviderSubjectBinding | EsignProviderSealBinding
  ) {
    confirmAction({
      title: '确认停用 eSign 绑定？',
      content: '停用后使用该业务身份的新签署流程将无法通过就绪检查。',
      okText: '确认停用',
      returnFocusTo: () => sectionTitles.current[kind],
      danger: true,
      onConfirm: async () => {
        if (kind === 'subjectBinding') {
          const subject = record as EsignProviderSubjectBinding;
          await upsertProviderSubjectBinding({ ...subject, status: 'DISABLED' });
        } else {
          const seal = record as EsignProviderSealBinding;
          await upsertProviderSealBinding({ ...seal, status: 'DISABLED' });
        }
        await load('dialog');
      }
    });
  }
}

function editorFields(
  mode: EditorMode | null,
  catalog: ContractSigningIdentityCatalog,
  target: EditTarget | undefined,
  bindingSlots: BindingSlotState,
  disabled: boolean
) {
  const editing = Boolean(target);
  if (mode === 'entity') {
    return <>
      <Form.Item name="entityCode" label="主体编码" rules={[{ required: true }]}><Input /></Form.Item>
      <Form.Item name="entityName" label="主体名称" rules={[{ required: true }]}><Input /></Form.Item>
      <Form.Item name="registrationNo" label="登记号"><Input placeholder={editing ? '留空则保留原值' : undefined} /></Form.Item>
      <Form.Item name="jurisdiction" label="注册地"><Input /></Form.Item>
      <Form.Item name="registeredAddress" label="注册地址"><Input.TextArea placeholder={editing ? '留空则保留原值' : undefined} /></Form.Item>
    </>;
  }
  if (mode === 'signerProfile') {
    return <>
      <Form.Item name="signerCode" label="签署人编码" rules={[{ required: true }]}><Input /></Form.Item>
      <Form.Item name="signerName" label="签署人姓名" rules={[{ required: true }]}><Input /></Form.Item>
      <Form.Item name="mobile" label="手机号"><Input placeholder={editing ? '留空则保留原值' : undefined} /></Form.Item>
      <Form.Item name="email" label="邮箱"><Input placeholder={editing ? '留空则保留原值' : undefined} /></Form.Item>
    </>;
  }
  if (mode === 'authorization') {
    return <>
      {!editing ? <>
        {entityField(catalog, false, disabled)}
        <Form.Item name="signerProfileId" label="签署人档案" rules={[{ required: true }]}>
          <Select showSearch optionFilterProp="label" aria-label="签署人档案" style={{ width: 220, maxWidth: '100%' }} placeholder="请选择签署人档案" notFoundContent="暂无可用选项" disabled={disabled}>{catalog.signers.filter((item) => item.status === 'ACTIVE').map((item) => (
            <Select.Option label={item.signerName} key={item.id} value={item.id}>{item.signerName}</Select.Option>
          ))}</Select>
        </Form.Item>
      </> : null}
      <Form.Item name="capacity" label="授权身份" rules={[{ required: true }]}>
        <Select showSearch optionFilterProp="label" aria-label="授权身份" style={{ width: 220, maxWidth: '100%' }} placeholder="请选择授权身份" notFoundContent="暂无可用选项" disabled={disabled}>{['OPERATOR', 'LEGAL_REPRESENTATIVE', 'AUTHORIZED_REPRESENTATIVE'].map((value) => (
          <Select.Option label={capacityLabel(value)} key={value} value={value}>{capacityLabel(value)}</Select.Option>
        ))}</Select>
      </Form.Item>
      <Form.Item name="effectiveFrom" label="生效时间" rules={[{ validator: validateAuthorizationTime }]}>
        <AuthorizationDatePicker aria-label="生效时间" disabled={disabled} />
      </Form.Item>
      <Form.Item name="effectiveTo" label="失效时间" dependencies={['effectiveFrom']} rules={[
        { validator: validateAuthorizationTime },
        ({ getFieldValue }) => ({
          async validator(_, value: unknown) {
            const from = isoInstantNanos(getFieldValue('effectiveFrom'));
            const to = isoInstantNanos(value);
            if (from !== null && to !== null && from >= to) throw new Error('失效时间必须晚于生效时间');
          }
        })
      ]}>
        <AuthorizationDatePicker aria-label="失效时间" disabled={disabled} />
      </Form.Item>
    </>;
  }
  if (mode === 'seal') {
    return <>
      {entityField(catalog, editing, disabled)}
      <Form.Item name="sealCode" label="印章编码" rules={[{ required: true }]}><Input /></Form.Item>
      <Form.Item name="sealName" label="印章名称" rules={[{ required: true }]}><Input /></Form.Item>
      <Form.Item name="purpose" label="用途" rules={[{ required: true, whitespace: true, message: '请输入用途' }]}><Input /></Form.Item>
    </>;
  }
  if (mode === 'binding') {
    const seals = bindingSlots.seals ?? [];
    return <>
      <Alert
        type={bindingSlots.unavailable ? 'warning' : 'info'}
        showIcon
        message={bindingSlots.unavailable ?? '一次配置当前签署组合的 e签宝标识。供应商标识仅保存在 eSign 绑定中。'}
      />
      <Form.Item name="signingEntityId" label="签署主体" rules={[{ required: true, message: '请选择签署主体' }]}>
        <Select showSearch optionFilterProp="label" aria-label="签署主体" style={{ width: 220, maxWidth: '100%' }} placeholder="请选择签署主体" notFoundContent="暂无可用选项" disabled={disabled || !catalog.entities.length}>{catalog.entities.map((item) => (
          <Select.Option label={entityOptionLabel(item)} key={item.id} value={item.id}>{entityOptionLabel(item)}</Select.Option>
        ))}</Select>
      </Form.Item>
      <Form.Item name="signerProfileId" label="签署人" rules={[{ required: true, message: '请选择签署人' }]}>
        <Select showSearch optionFilterProp="label" aria-label="签署人" style={{ width: 220, maxWidth: '100%' }} placeholder="请选择签署人" notFoundContent="暂无可用选项" disabled={disabled || !catalog.signers.length}>{catalog.signers.map((item) => (
          <Select.Option label={signerOptionLabel(item)} key={item.id} value={item.id}>{signerOptionLabel(item)}</Select.Option>
        ))}</Select>
      </Form.Item>
      <Form.Item name="sealProfileId" label="印章" rules={[{ required: true, message: '请选择印章' }]}>
        <Select showSearch optionFilterProp="label" aria-label="印章" style={{ width: 220, maxWidth: '100%' }}
          placeholder={!bindingSlots.signingEntityId ? '请先选择签署主体' : seals.length ? '请选择印章' : '该主体暂无可用印章'}
          notFoundContent="暂无可用选项" disabled={disabled || seals.length === 0}>{seals.map((item) => (
          <Select.Option label={sealOptionLabel(item, catalog)} key={item.id} value={item.id}>{sealOptionLabel(item, catalog)}</Select.Option>
        ))}</Select>
      </Form.Item>
      <BindingFields slots={bindingSlots} disabled={disabled} />
    </>;
  }
  if (mode === 'subjectBinding' || mode === 'sealBinding') {
    return <>
      <Alert type="info" showIcon message="脱敏值不会回填；留空表示保留当前供应商标识。" />
      {target?.kind === 'subjectBinding' ? target.record.subjectType === 'SIGNER_PROFILE' ? (
        <Form.Item name="providerAccountId" label="供应商账号 ID"><Input /></Form.Item>
      ) : (
        <Form.Item name="providerOrganizationId" label="供应商机构 ID"><Input /></Form.Item>
      ) : <Form.Item name="providerSealId" label="供应商印章 ID"><Input /></Form.Item>}
    </>;
  }
  return null;
}

function BindingFields({ slots, disabled }: { slots: BindingSlotState; disabled: boolean }) {
  const group = useRef<HTMLDivElement>(null);
  useEffect(() => {
    const root = group.current;
    if (disabled || slots.checking || !root || root.ownerDocument.activeElement !== root) return;
    root.querySelector<HTMLElement>('input:enabled, button:enabled')?.focus();
  }, [disabled, slots.checking, slots.retry]);

  function retry() {
    group.current?.focus({ preventScroll: true });
    slots.retry?.();
  }

  return (
    <div role="group" aria-label="供应商标识" tabIndex={-1} ref={group}>
      {slots.checking ? <Typography.Text role="status">正在检查当前组合的绑定…</Typography.Text>
        : slots.retry ? (
          <Alert type="error" showIcon message="无法确认当前组合的绑定，请重试。"
            action={<Button onClick={retry}>重新检查绑定</Button>} />
        ) : providerIdFields(slots)}
    </div>
  );
}

function providerIdFields(bindingSlots: BindingSlotState) {
  return <>
    {!bindingSlots.signingEntityId ? null : bindingSlots.entity
      ? boundProviderMessage('签署主体', bindingSlots.entity)
      : (
        <Form.Item
          name="providerOrganizationId"
          label="e签宝机构 ID"
          rules={[{ required: true, whitespace: true, message: '请输入 e签宝机构 ID' }]}
        ><Input /></Form.Item>
      )}
    {!bindingSlots.signerProfileId ? null : bindingSlots.signer
      ? boundProviderMessage('签署人', bindingSlots.signer)
      : (
        <Form.Item
          name="providerAccountId"
          label="e签宝账号 ID"
          rules={[{ required: true, whitespace: true, message: '请输入 e签宝账号 ID' }]}
        ><Input /></Form.Item>
      )}
    {!bindingSlots.sealProfileId ? null : bindingSlots.seal
      ? boundProviderMessage('印章', bindingSlots.seal)
      : (
        <Form.Item
          name="providerSealId"
          label="e签宝印章 ID"
          rules={[{ required: true, whitespace: true, message: '请输入 e签宝印章 ID' }]}
        ><Input /></Form.Item>
      )}
    {bindingSlots.entity && bindingSlots.signer && bindingSlots.seal ? (
      <Alert type="success" showIcon message="当前组合已完成 eSign 绑定" />
    ) : null}
  </>;
}

function entityField(catalog: ContractSigningIdentityCatalog, editing: boolean, disabled: boolean) {
  if (editing) {
    return (
      <>
        <Form.Item noStyle name="signingEntityId" rules={[{ required: true }]}>
          <Input type="hidden" />
        </Form.Item>
        <Form.Item name="signingEntityDisplayName" label="签署主体">
          <Input disabled />
        </Form.Item>
      </>
    );
  }
  return (
    <Form.Item name="signingEntityId" label="签署主体" rules={[{ required: true }]}>
      <Select showSearch optionFilterProp="label" aria-label="签署主体" style={{ width: 220, maxWidth: '100%' }} placeholder="请选择签署主体" notFoundContent="暂无可用选项" disabled={disabled}>{catalog.entities.map((item) => <Select.Option label={item.entityName} key={item.id} value={item.id}>{item.entityName}</Select.Option>)}</Select>
    </Form.Item>
  );
}

function activeSubjectBinding(
  bindings: EsignProviderSubjectBinding[],
  subjectType: EsignProviderSubjectBinding['subjectType'],
  subjectId: string
) {
  return bindings.find((item) => item.status === 'ACTIVE'
    && item.subjectType === subjectType
    && item.subjectId === subjectId);
}

function activeSealBinding(bindings: EsignProviderSealBinding[], sealProfileId: string) {
  return bindings.find((item) => item.status === 'ACTIVE' && item.sealProfileId === sealProfileId);
}

function boundProviderMessage(label: string, { mask }: BoundProviderId) {
  return (
    <Alert
      style={{ marginBottom: 16 }}
      type="success"
      showIcon
      message={mask ? `${label}已绑定：${mask}` : `${label}已绑定`}
    />
  );
}

function formValueId(value: unknown) {
  if (value === undefined || value === null) return undefined;
  const text = String(value).trim();
  return text || undefined;
}

function entityOptionLabel(entity: SigningEntity) {
  return `${entity.entityName}（${entity.entityCode}）`;
}

function signerOptionLabel(signer: SignerProfile) {
  return `${signer.signerName}（${signer.signerCode}）`;
}

function sealOptionLabel(seal: SealProfile, catalog: ContractSigningIdentityCatalog) {
  const entity = catalog.entities.find((item) => item.id === seal.signingEntityId);
  return `${seal.sealName}（${entity?.entityName ?? seal.signingEntityId} / ${seal.sealCode}）`;
}

function editorTitle(mode: EditorMode | null) {
  return {
    entity: '签署主体', signerProfile: '签署人档案',
    authorization: '签署人授权', seal: '印章', binding: '配置 eSign 绑定',
    subjectBinding: '编辑 eSign 主体绑定', sealBinding: '编辑 eSign 印章绑定'
  }[mode ?? 'entity'];
}

function optionalValue(value?: string) { return value || '-'; }
function optionalText(value?: string) { return value?.trim() || undefined; }
function identityKindLabel(kind: string) {
  return ({ entity: '签署主体', signerProfile: '签署人档案', authorization: '签署授权', seal: '印章' }[kind] ?? kind);
}
function identityRecordLabel(record: SigningEntity | SignerProfile | SigningAuthorization | SealProfile) {
  if ('entityName' in record) return record.entityName;
  if ('signerName' in record) return record.signerName;
  if ('sealName' in record) return record.sealName;
  return record.id;
}
function statusTag(value: string) { return <Tag color={value === 'ACTIVE' ? 'green' : 'default'}>{value}</Tag>; }

async function validateAuthorizationTime(_: unknown, value: unknown) {
  if (value !== undefined && value !== '' && !parseIsoInstant(value)) throw new Error('请输入有效日期时间');
}

const AuthorizationDatePicker = forwardRef<ComponentRef<typeof DatePicker>, AriaAttributes & {
  value?: string;
  onChange?: (value: string | undefined) => void;
  disabled: boolean;
  id?: string;
  'aria-label': string;
}>(function AuthorizationDatePicker({ value, onChange, disabled, ...input }, ref) {
  const draft = useDatePickerText();
  const date = parseIsoInstant(value);
  const format = 'YYYY-MM-DD HH:mm:ss';
  return <div onInputCapture={draft.capture}><DatePicker {...input} ref={ref} showTime format={format} allowClear
    style={{ width: 220, maxWidth: '100%' }} placeholder="请选择日期时间" disabled={disabled}
    value={date?.isValid() ? date : null} preserveInvalidOnBlur
    onChange={(next) => {
      draft.take();
      onChange?.(next?.toISOString());
    }}
    onBlur={() => {
      const raw = draft.take();
      if (raw === undefined) return;
      // Blurring an unchanged localized display must retain the original ISO value.
      if (raw === (date?.isValid() ? date.format(format) : '')) return;
      const typed = parseLocalDateTime(raw, format);
      onChange?.(raw === '' ? undefined : typed ? typed.toISOString() : raw);
    }} />
    {value && !date && <Space wrap>
      <Typography.Text type="danger" role="alert">未完成输入：{value}</Typography.Text>
      <Button size="small" disabled={disabled} onClick={() => onChange?.(undefined)}>清除{input['aria-label']}</Button>
    </Space>}
  </div>;
});
