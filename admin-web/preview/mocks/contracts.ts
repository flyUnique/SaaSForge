import type {
  ContractSignerDefinition,
  ContractBusinessSignerPayload,
  EsignFlow
} from '../../../packages/platform-console/src/entities/contract/types';
import { isDevelopmentTenant } from './tenants';
import {
  advance,
  keywordMatches,
  matchesFields,
  MockFailure,
  nextRevision,
  pageOf,
  record,
  type DemoRequest,
  type Fields
} from './runtime';
import type { createFilesDemo } from './files';
import type { Enqueue } from './operations';
import { checkDraftOptions, contractValidationErrors } from './contractValidation';
import { createSigning } from './signing';
import { closeSigningLinks, createSigningInvitations, freezeSigners, signingFlow } from './contractSigning';
import { historyResult } from './history';
import { createContractPreview, renderContract } from './contractPreview';

const now = () => new Date().toISOString();
const versionFields = [
  'versionName',
  'documentTemplateId',
  'documentRevisionId',
  'documentMappingId',
  'variableSchema',
  'signerSchema',
  'signFieldSchema',
  'sampleData',
  'changeSummary'
];

function initialVersion() {
  return {
    id: '3201',
    templateId: '3101',
    versionNo: '1',
    versionName: '标准服务协议',
    status: 'PUBLISHED',
    documentTemplateId: '4101',
    documentRevisionId: '7101',
    documentMappingId: '4201',
    variableSchema: {
      type: 'object',
      properties: { customerName: { type: 'string', title: '客户名称' } },
      required: ['customerName']
    },
    sampleData: { customerName: '演示企业' },
    signerSchema: [
      {
        signerKey: 'OUR_SIDE',
        allowedSignerTypes: ['ORGANIZATION'],
        signerRole: '我方',
        source: 'OUR_SIDE',
        signOrder: 1,
        required: true
      }
    ],
    signFieldSchema: [
      {
        fieldKey: 'OUR_SEAL',
        signerKey: 'OUR_SIDE',
        actionsBySignerType: { ORGANIZATION: 'ORG_SEAL' },
        positionType: 'COORDINATE',
        pageNo: 1,
        x: '72',
        y: '72',
        width: '120',
        height: '48',
        coordinateOrigin: 'PDF_BOTTOM_LEFT',
        sealPurpose: 'COMPANY_SEAL'
      }
    ],
    validationStatus: 'VALID',
    validationErrors: [],
    changeSummary: '标准签署条款',
    // First draft starts at zero, then save, validate and publish each advance the row.
    rowVersionNo: '3',
    signingPolicy: {
      id: '3501',
      signMode: 'SEQUENTIAL',
      signDeadlineDays: 7,
      allowRuntimeSelection: true,
      versionNo: '0'
    },
    signingOptions: {
      entities: [{ id: '1', signingEntityId: '1101', defaultOption: true }],
      signers: [{ id: '2', signingAuthorizationId: '1251', defaultOption: true }],
      seals: [{ id: '3', sealProfileId: '1301', defaultOption: true }]
    },
    publishedAt: now(),
    createdAt: now(),
    updatedAt: now()
  };
}

export function contractHeading({ templateCode, templateName, bizScene, description }: Fields) {
  return { templateCode, templateName, bizScene, description: description ?? null };
}

/** Templates, signing identities and eSign bindings are maintained by the App. */
export function createContractApplication(appId: string) {
  const signing = createSigning();
  let sequence = 3300;
  const next = () => String(++sequence);
  const templates: Fields[] = [
    {
      id: '3101',
      templateCode: 'SERVICE',
      templateName: '服务协议',
      bizScene: 'SERVICE',
      description: '标准服务签署流程',
      status: 'ACTIVE',
      currentPublishedVersionId: '3201',
      versionNo: '1',
      createdAt: now(),
      updatedAt: now()
    }
  ];
  const original: Fields = initialVersion();
  const originalTitle = String(templates[0].templateName);
  const versions: Fields[] = [
    {
      ...initialVersion(),
      id: '3202',
      versionNo: '2',
      versionName: '服务协议修订',
      rowVersionNo: '1',
      status: 'DRAFT',
      validationStatus: 'NOT_VALIDATED',
      publishedAt: undefined
    },
    original
  ];
  // Historical instances predate directory edits, even when their tenant is first visited later.
  const sample = structuredClone({
    template: templates[0],
    version: original,
    entity: signing.directory.entities[0],
    signer: signing.directory.signers[0],
    sealProfileId: signing.directory.seals[0].id
  });
  const headings = new Map([[String(original.id), contractHeading(templates[0])]]);
  // Installation reserves a business version but keeps its candidate out of the ordinary version list.
  const reserved = new Map<string, number>();
  function nextBusinessVersion(templateId: string) {
    return String(
      Math.max(
        reserved.get(templateId) ?? 0,
        ...versions.filter((v) => v.templateId === templateId).map((v) => Number(v.versionNo))
      ) + 1
    );
  }
  return {
    appId,
    templates,
    versions,
    signing,
    original,
    originalTitle,
    sample,
    next,
    headings,
    reserved,
    nextBusinessVersion
  };
}

export type ContractApplication = ReturnType<typeof createContractApplication>;

export function createContracts(
  tenantId: string,
  application: ContractApplication,
  files: ReturnType<typeof createFilesDemo>,
  enqueue: Enqueue
) {
  const { appId, templates, versions, signing, original, originalTitle, next } = application;
  const previews = createContractPreview(tenantId, appId, files, enqueue);
  let preparing: Promise<void> | undefined;
  async function withOriginal<T>(id: string, read: () => T) {
    if (id === original.templateId && !original.previewInputHash) {
      preparing ??= previews
        .publishedSnapshot(original, originalTitle)
        .then((snapshot) => {
          Object.assign(original, snapshot);
        })
        .finally(() => {
          preparing = undefined;
        });
      await preparing;
    }
    return read();
  }
  const byTemplate = (id: unknown) => versions.filter((item) => item.templateId === id);
  function publish(template: Fields, selected: Fields) {
    if (
      !['VALIDATED', 'RETIRED'].includes(String(selected.status)) ||
      selected.validationStatus !== 'VALID' ||
      !selected.previewInputHash
    )
      throw new MockFailure('请先完成校验');
    const errors = contractValidationErrors(selected, signing.directory);
    if (errors.length) throw new MockFailure(errors.join('；'));
    for (const version of byTemplate(template.id)) {
      if (version.status === 'PUBLISHED') {
        version.status = 'RETIRED';
        version.rowVersionNo = nextRevision(String(version.rowVersionNo));
        version.updatedAt = now();
      }
    }
    Object.assign(selected, {
      status: 'PUBLISHED',
      publishedAt: now(),
      updatedAt: now(),
      rowVersionNo: nextRevision(String(selected.rowVersionNo))
    });
    Object.assign(template, {
      currentPublishedVersionId: selected.id,
      status: 'ACTIVE',
      updatedAt: now(),
      versionNo: nextRevision(String(template.versionNo))
    });
    if (!application.headings.has(String(selected.id)))
      application.headings.set(String(selected.id), contractHeading(template));
    return selected;
  }
  function history(request: DemoRequest, template: Fields) {
    const historyRows = () =>
      byTemplate(template.id).map((row) => ({
        id: String(row.id),
        versionNo: row.id + ':' + row.rowVersionNo,
        revisionNo: Number(row.versionNo),
        native: true,
        changedAt: String(row.updatedAt),
        effective:
          template.status === 'ACTIVE' && template.currentPublishedVersionId === row.id && row.status === 'PUBLISHED',
        status: String(row.status),
        snapshot: Object.fromEntries(
          [...versionFields, 'signingPolicy', 'signingOptions'].map((field) => [field, row[field] ?? null])
        ),
        actions: [
          {
            action: 'PUBLISH',
            label: '发布',
            available: row.status === 'VALIDATED',
            reason: row.status === 'VALIDATED' ? undefined : '请先在合同模板中完成预览与校验'
          },
          {
            action: 'ACTIVATE',
            label: '恢复生效',
            available: row.status === 'RETIRED',
            reason: row.status === 'RETIRED' ? undefined : '仅已退役的历史版本可恢复生效'
          }
        ],
        apply: () => publish(template, row)
      }));
    return historyResult(request, historyRows, { scope: 'APP', appId });
  }
  function changes(request: DemoRequest, template: Fields, versionId: string, action: string, jobId: string) {
    const { method, body, params } = request;
    const list = byTemplate(template.id);
    if (!versionId && method === 'GET') return pageOf(list, params);
    if (!versionId && method === 'POST') {
      const versionNo = application.nextBusinessVersion(String(template.id));
      const source = list.find((item) => item.id === template.currentPublishedVersionId) ?? list[0];
      const base = source
        ? structuredClone(source)
        : {
            variableSchema: {},
            sampleData: {},
            signerSchema: [],
            signFieldSchema: [],
            signingOptions: { entities: [], signers: [], seals: [] }
          };
      const item = {
        ...base,
        ...body,
        id: next(),
        templateId: template.id,
        versionNo,
        rowVersionNo: source ? '1' : '0',
        // Creation notes for an empty first draft belong to the change log.
        changeSummary: source ? body.changeSummary : undefined,
        status: 'DRAFT',
        validationStatus: 'NOT_VALIDATED',
        validationErrors: [],
        previewedAt: undefined,
        previewPageCount: undefined,
        previewInputHash: undefined,
        previewPdfChecksum: undefined,
        publishedAt: undefined,
        createdAt: now(),
        updatedAt: now()
      };
      versions.unshift(item);
      return item;
    }
    const version = record(list, (row) => row.id === versionId);
    if (action === 'preview-jobs') {
      if (method === 'POST') return previews.submit(version, body, String(template.templateName));
      if (method === 'GET') return record(previews.jobs, (row) => row.jobId === jobId && row.versionId === versionId);
    }
    const rowVersionNo = advance(String(version.rowVersionNo), body.versionNo);
    if (action === 'publish' || action === 'restore') return publish(template, version);
    if (version.status === 'PUBLISHED' || version.status === 'RETIRED')
      throw new MockFailure('已发布的合同版本不可编辑');
    if (method === 'DELETE') {
      if (version.status !== 'DRAFT') throw new MockFailure('仅可删除草稿版本');
      versions.splice(versions.indexOf(version), 1);
      return null;
    }
    if (action === 'validate') {
      if (!version.previewInputHash) throw new MockFailure('请生成 PDF 预览并保存草稿后再校验');
      const errors = contractValidationErrors(version, signing.directory);
      const valid = !errors.length;
      Object.assign(version, {
        rowVersionNo,
        status: valid ? 'VALIDATED' : 'DRAFT',
        validationErrors: errors,
        validationStatus: valid ? 'VALID' : 'INVALID',
        updatedAt: now()
      });
      return { valid, errors };
    }
    if (method !== 'PUT') return;
    const options = (rows: unknown) => (rows as Fields[]).map((row) => ({ ...row, id: next() }));
    checkDraftOptions(body);
    const preview = previews.proof(versionId, body);
    if (preview) {
      Object.assign(version, {
        previewPdfChecksum: preview.pdfChecksum,
        previewPageCount: preview.pageCount,
        previewInputHash: preview.inputHash,
        previewedAt: now()
      });
    }
    for (const key of versionFields) version[key] = body[key];
    return Object.assign(version, {
      rowVersionNo,
      updatedAt: now(),
      status: 'DRAFT',
      validationStatus: 'NOT_VALIDATED',
      validationErrors: [],
      signingPolicy: {
        id: next(),
        versionNo: '0',
        signMode: body.signMode,
        signDeadlineDays: body.signDeadlineDays,
        allowRuntimeSelection: body.allowRuntimeSelection
      },
      signingOptions: {
        entities: options(body.entityOptions),
        signers: options(body.signerOptions),
        seals: options(body.sealOptions)
      }
    });
  }
  const invitations = createSigningInvitations(files);
  const instances = createInstances(tenantId, files, enqueue, application, invitations);
  function handle(request: DemoRequest) {
    const { path, method, body, params } = request;
    const [, area, resource, id, op, versionId, action, jobId] = path.split('/');
    if (area === 'metadata-changes' && resource === 'CONTRACT_TEMPLATE')
      return withOriginal(id, () =>
        history(
          request,
          record(templates, (row) => row.id === id)
        )
      );
    if ((resource === 'instances' && area === 'contracts') || path === '/esign/flows/latest') return instances(request);
    if (area !== 'contracts' || resource !== 'templates') return signing.handle(request);
    if (!id && method === 'GET') return pageOf(templates, params);
    if ((!id && method === 'POST') || (method === 'PUT' && !op)) {
      const templateName = String(body.templateName ?? '').trim();
      const bizScene = String(body.bizScene ?? '').trim();
      if (!templateName || !bizScene) throw new MockFailure('请填写模板名称和业务场景');
      const fields = { templateName, bizScene, description: String(body.description ?? '').trim() || undefined };
      if (id) {
        const template = record(templates, (item) => item.id === id);
        const versionNo = advance(String(template.versionNo), body.versionNo);
        return Object.assign(template, fields, { versionNo, updatedAt: now() });
      }
      const templateCode = String(body.templateCode ?? '')
        .trim()
        .toUpperCase();
      if (!/^[A-Z0-9][A-Z0-9_-]{1,78}[A-Z0-9]$/.test(templateCode))
        throw new MockFailure('模板编码应为 3 至 80 位字母、数字、下划线或短横线，首尾为字母或数字');
      if (templates.some((row) => row.templateCode === templateCode)) throw new MockFailure('合同模板编码已存在');
      const item = {
        ...fields,
        templateCode,
        id: next(),
        status: 'DRAFT',
        createdAt: now(),
        updatedAt: now(),
        versionNo: '0'
      };
      templates.unshift(item);
      return item;
    }
    const template = record(templates, (item) => item.id === id);
    if (op === 'versions') return withOriginal(id, () => changes(request, template, versionId, action, jobId));
    const versionNo = advance(String(template.versionNo), body.versionNo);
    if (method === 'DELETE') {
      if (template.status !== 'DISABLED') throw new MockFailure('仅可删除已停用的合同模板');
      const owned = byTemplate(template.id);
      if (
        template.currentPublishedVersionId ||
        owned.some((row) => row.status === 'PUBLISHED' || row.status === 'RETIRED')
      )
        throw new MockFailure('已有发布版本，无法删除');
      for (const row of owned) versions.splice(versions.indexOf(row), 1);
      templates.splice(templates.indexOf(template), 1);
      return null;
    }
    if (op === 'disable' || op === 'enable') {
      const status = op === 'disable' ? 'DISABLED' : template.currentPublishedVersionId ? 'ACTIVE' : 'DRAFT';
      return Object.assign(template, { status, versionNo, updatedAt: now() });
    }
  }
  const referencesMapping = (templateId: string, mappingId: string) =>
    versions.some((version) => version.documentTemplateId === templateId && version.documentMappingId === mappingId);
  return {
    handle,
    close: invitations.close,
    referencesMapping,
    publish,
    publishedSnapshot: previews.publishedSnapshot
  };
}

function createInstances(
  tenantId: string,
  files: ReturnType<typeof createFilesDemo>,
  enqueue: Enqueue,
  application: ContractApplication,
  invitations: ReturnType<typeof createSigningInvitations>
) {
  // Generation is controlled by the contract instance. The task drawer only receives its display fields.
  function generated(contractInstanceId: string, generatedFileCode: string) {
    const task = enqueue('contract_generate', 'CONTRACT_INSTANCE', contractInstanceId, {
      contractInstanceId,
      generatedFileCode
    });
    return Object.assign(task, {
      ownerManaged: true,
      triggerMode: 'SCHEDULED',
      priority: 0,
      idempotencyKey: 'contract-generate:' + contractInstanceId,
      payload: { contractInstanceId }
    });
  }
  const { signing, templates, versions, sample } = application;
  let sequence = 6000;
  const next = () => String(++sequence);
  const list: Fields[] = [];
  const receipts = new Map<string, Fields>();
  const flows = new Map<string, EsignFlow>();
  function startSigning(item: Fields) {
    const id = String(item.id);
    const flow = signingFlow(item, next);
    flows.set(id, flow);
    if (!signing.canSign(item)) {
      Object.assign(flow, { status: 'FAILED', lastError: '缺少启用的供应商绑定' });
      Object.assign(item, {
        status: 'GENERATED',
        latestSigningAttempt: { status: 'FAILED', failureReason: flow.lastError }
      });
      return;
    }
    invitations.invite(item, flow);
    Object.assign(item, { status: 'SIGNING', latestSigningAttempt: { status: 'SIGNING' } });
  }
  function resolveSelection(body: Fields) {
    const template = record(
      templates,
      (row) => row.templateCode === body.contractTemplateCode && row.status === 'ACTIVE'
    );
    const version = record(versions, (row) => row.id === template.currentPublishedVersionId);
    return { template, version, ...signing.resolveSigningOptions(version, body) };
  }
  function create(body: Fields, status = 'GENERATED', selection = resolveSelection(body)) {
    const { template, version, entity, signer, sealProfileId } = selection;
    const id = next();
    const item = {
      id,
      bizType: body.bizType,
      bizId: body.bizId,
      contractNo: 'CT-' + id,
      templateId: template.id,
      templateName: template.templateName,
      templateVersionId: version.id,
      status,
      signingEntityId: entity.id,
      signerProfileId: signer.id,
      sealProfileId,
      variableSnapshot: structuredClone(body.variables as Fields),
      signingEntitySnapshot: structuredClone(entity),
      signerSnapshot: freezeSigners(
        version.signerSchema as ContractSignerDefinition[],
        (body.businessSigners ?? []) as ContractBusinessSignerPayload[],
        entity,
        signer
      ),
      signingPolicySnapshot: structuredClone(version.signingPolicy ?? {}),
      signFieldSnapshot: structuredClone(version.signFieldSchema ?? []),
      createdAt: now(),
      updatedAt: now(),
      versionNo: '1',
      generatedFileCode: status === 'FAILED' ? undefined : 'generated-' + id
    };
    const title = String(template.templateName);
    files.add('generated-' + id, item.contractNo + '.pdf', () => renderContract(title, item.variableSnapshot));
    list.unshift(item);
    return item;
  }
  const sampleCount = isDevelopmentTenant(tenantId) ? 22 : 2;
  for (let i = 1; i <= sampleCount; i++) {
    const status = i % 4 === 1 ? 'FAILED' : 'GENERATED';
    create(
      {
        bizType: 'SERVICE',
        bizId: String(200 + i),
        contractTemplateCode: 'SERVICE',
        variables: { customerName: i <= 2 ? '演示企业' : '演示企业 ' + i }
      },
      status,
      sample
    );
  }
  return ({ path, params, method, body }: DemoRequest) => {
    invitations.refresh();
    if (path === '/esign/flows/latest') {
      const flow = flows.get(String(params.get('bizId')));
      if (!flow) throw new MockFailure('尚未发起签署', 404);
      return flow;
    }
    const [, , , id, op] = path.split('/');
    if (method === 'GET' && !id)
      return pageOf(
        list.filter(
          (item) =>
            matchesFields(params, item, ['bizType', 'bizId', 'status']) &&
            keywordMatches(params, [String(item.contractNo)], 'contractNo')
        ),
        params
      );
    if (method === 'POST' && !id) {
      const key = String(body.idempotencyKey);
      if (!receipts.has(key)) {
        const item = create(body);
        startSigning(item);
        const { jobId } = generated(item.id, item.generatedFileCode!);
        receipts.set(key, { contractInstanceId: item.id, contractNo: item.contractNo, status: item.status, jobId });
      }
      return receipts.get(key);
    }
    const item = record(list, (row) => row.id === id);
    if (method === 'GET') return item;
    const versionNo = advance(String(item.versionNo), body.versionNo);
    if (op === 'retry-generation' && item.status === 'FAILED') {
      Object.assign(item, { status: 'GENERATED', generatedFileCode: 'generated-' + id });
      generated(id, String(item.generatedFileCode));
    } else if (op === 'start-signing' && item.status === 'GENERATED') {
      startSigning(item);
    } else if (op === 'cancel' && ['PREPARING', 'GENERATED', 'SIGNING'].includes(String(item.status))) {
      const flow = flows.get(id);
      if (flow) {
        Object.assign(flow, { status: 'CANCELLED', cancelledAt: now() });
        closeSigningLinks(flow, 'CANCELLED');
        item.latestSigningAttempt = { status: 'CANCELLED' };
      }
      item.status = 'CANCELLED';
    } else return;
    return Object.assign(item, { versionNo, updatedAt: now() });
  };
}
