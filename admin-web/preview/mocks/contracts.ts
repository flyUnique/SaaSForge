import { advance, matchesFields, MockFailure, pageOf, record, type DemoRequest, type Fields } from './runtime';
import type { createFilesDemo } from './files';
import type { Enqueue } from './operations';
import { createSigning } from './signing';
import { historyResult } from './history';
import { createContractPreview, renderContract } from './contractPreview';

const now = () => new Date().toISOString();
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
    variableSchema: { customerName: { type: 'STRING', label: '客户名称' } },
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
    rowVersionNo: '1',
    signingPolicy: {
      id: '3501',
      signMode: 'SEQUENTIAL',
      signDeadlineDays: 7,
      allowRuntimeSelection: true,
      versionNo: '1'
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

export function createContracts(files: ReturnType<typeof createFilesDemo>, enqueue: Enqueue) {
  const signing = createSigning();
  const previews = createContractPreview(files, enqueue);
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
  const versions: Fields[] = [
    {
      ...initialVersion(),
      id: '3202',
      versionNo: '2',
      versionName: '服务协议修订',
      status: 'DRAFT',
      validationStatus: 'PENDING',
      publishedAt: undefined
    },
    initialVersion()
  ];
  const byTemplate = (id: unknown) => versions.filter((item) => item.templateId === id);
  function publish(template: Fields, selected: Fields) {
    if (!['VALIDATED', 'RETIRED'].includes(String(selected.status))) throw new MockFailure('请先完成校验');
    for (const version of byTemplate(template.id)) if (version.status === 'PUBLISHED') version.status = 'RETIRED';
    Object.assign(selected, {
      status: 'PUBLISHED',
      publishedAt: now(),
      updatedAt: now(),
      rowVersionNo: String(Number(selected.rowVersionNo) + 1)
    });
    Object.assign(template, {
      currentPublishedVersionId: selected.id,
      status: 'ACTIVE',
      updatedAt: now(),
      versionNo: String(Number(template.versionNo) + 1)
    });
    return selected;
  }
  function history(request: DemoRequest, template: Fields) {
    return historyResult(request, () =>
      byTemplate(template.id).map((row) => ({
        id: String(row.id),
        versionNo: String(row.rowVersionNo),
        revisionNo: Number(row.versionNo),
        effective: row.status === 'PUBLISHED',
        status: String(row.status),
        snapshot: row,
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
      }))
    );
  }
  function changes(request: DemoRequest, template: Fields, versionId: string, action: string, jobId: string) {
    const { method, body, params } = request;
    const list = byTemplate(template.id);
    if (!versionId && method === 'GET') return pageOf(list, params);
    if (!versionId && method === 'POST') {
      const versionNo = String(Math.max(0, ...list.map((item) => Number(item.versionNo))) + 1);
      const base = list[0]
        ? structuredClone(list[0])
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
        rowVersionNo: '1',
        status: 'DRAFT',
        validationStatus: 'PENDING',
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
      if (method === 'POST') return previews.submit(version, body);
      if (method === 'GET') return record(previews.jobs, (row) => row.jobId === jobId && row.versionId === versionId);
    }
    const rowVersionNo = advance(String(version.rowVersionNo), body.versionNo);
    if (action === 'publish' || action === 'restore') return publish(template, version);
    if (version.status === 'PUBLISHED' || version.status === 'RETIRED')
      throw new MockFailure('已发布的合同版本不可编辑');
    if (method === 'DELETE') {
      versions.splice(versions.indexOf(version), 1);
      return null;
    }
    if (action === 'validate') {
      const errors: string[] = [];
      if (!(version.signerSchema as Fields[]).length) errors.push('请选择签署人');
      if (!(version.signFieldSchema as Fields[]).length) errors.push('请设置签署区');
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
    const preview = previews.jobs.find((job) => job.previewId === body.previewId && job.versionId === version.id);
    const fields = [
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
    for (const key of fields) version[key] = body[key];
    return Object.assign(version, {
      rowVersionNo,
      updatedAt: now(),
      status: 'DRAFT',
      validationStatus: 'PENDING',
      validationErrors: [],
      previewPdfChecksum: preview?.pdfChecksum,
      previewPageCount: preview?.pageCount,
      previewInputHash: preview?.inputHash,
      previewedAt: preview ? now() : undefined,
      signingPolicy: {
        id: next(),
        versionNo: rowVersionNo,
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
  const instances = createInstances(files, enqueue, templates, versions, signing.directory);
  return (request: DemoRequest) => {
    const { path, method, body, params } = request;
    const [, area, resource, id, op, versionId, action, jobId] = path.split('/');
    if (area === 'metadata-changes' && resource === 'CONTRACT_TEMPLATE')
      return history(
        request,
        record(templates, (row) => row.id === id)
      );
    if ((resource === 'instances' && area === 'contracts') || path === '/esign/flows/latest') return instances(request);
    if (area !== 'contracts' || resource !== 'templates') return signing.handle(request);
    if (!id && method === 'GET') return pageOf(templates, params);
    if (!id && method === 'POST') {
      if (templates.some((row) => row.templateCode === body.templateCode)) throw new MockFailure('合同模板编码已存在');
      const item = { ...body, id: next(), status: 'DRAFT', createdAt: now(), updatedAt: now(), versionNo: '1' };
      templates.unshift(item);
      return item;
    }
    const template = record(templates, (item) => item.id === id);
    if (op === 'versions') return changes(request, template, versionId, action, jobId);
    const versionNo = advance(String(template.versionNo), body.versionNo);
    if (method === 'DELETE') {
      if (template.currentPublishedVersionId) throw new MockFailure('已有发布版本，无法删除');
      templates.splice(templates.indexOf(template), 1);
      return null;
    }
    if (method === 'PUT') return Object.assign(template, body, { versionNo, updatedAt: now() });
    if (op === 'disable' || op === 'enable')
      return Object.assign(template, { status: op === 'disable' ? 'DISABLED' : 'ACTIVE', versionNo, updatedAt: now() });
  };
}

function createInstances(
  files: ReturnType<typeof createFilesDemo>,
  enqueue: Enqueue,
  templates: Fields[],
  versions: Fields[],
  roles: Record<string, Fields[]>
) {
  let sequence = 6000;
  const next = () => String(++sequence);
  const list: Fields[] = [];
  const receipts = new Map<string, Fields>();
  const flows = new Map<string, Fields>();
  function startSigning(item: Fields) {
    const id = String(item.id);
    const signerId = next();
    const signer = (item.signerSnapshot as Fields[])[0];
    const organizationName = (item.signingEntitySnapshot as Fields).entityName;
    const flow = {
      flowId: next(),
      flowNo: 'ES-' + id,
      provider: 'ESIGNBAO',
      bizType: 'CONTRACT_INSTANCE',
      bizId: id,
      sourceFileCode: item.generatedFileCode,
      status: 'SIGNING',
      signMode: (item.signingPolicySnapshot as Fields).signMode,
      signers: [
        {
          signerId,
          signerKey: signer.signerKey,
          signerType: 'ORGANIZATION',
          signerRole: '我方',
          operatorName: signer.signerName,
          organizationName,
          required: true,
          status: 'PENDING',
          signOrder: 1
        }
      ],
      signFields: (item.signFieldSnapshot as Fields[]).map((field) => ({
        ...field,
        fieldId: next(),
        signerId,
        action: 'ORG_SEAL'
      }))
    };
    flows.set(id, flow);
    Object.assign(item, { status: 'SIGNING', latestSigningAttempt: { status: 'SIGNING' } });
  }
  function create(body: Fields, status = 'GENERATED') {
    const template = record(
      templates,
      (row) => row.templateCode === body.contractTemplateCode && row.status === 'ACTIVE'
    );
    const version = record(versions, (row) => row.id === template.currentPublishedVersionId);
    const entity = record(roles.entities, (row) => row.id === body.signingEntityId);
    const auth = record(roles.authorizations, (row) => row.id === body.signingAuthorizationId);
    const signer = record(roles.signers, (row) => row.id === auth.signerProfileId);
    const id = next();
    const item = {
      id,
      bizType: body.bizType,
      bizId: body.bizId,
      contractNo: 'CT-' + id,
      templateId: template.id,
      templateVersionId: version.id,
      status,
      signingEntityId: entity.id,
      signerProfileId: signer.id,
      sealProfileId: body.sealProfileId,
      variableSnapshot: structuredClone(body.variables as Fields),
      signingEntitySnapshot: structuredClone(entity),
      signerSnapshot: [{ ...signer, source: 'OUR_SIDE', signerKey: 'OUR_SIDE' }],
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
  for (const status of ['FAILED', 'GENERATED'])
    create(
      {
        bizType: 'SERVICE',
        bizId: status === 'FAILED' ? '201' : '202',
        contractTemplateCode: 'SERVICE',
        variables: { customerName: '演示企业' },
        signingEntityId: '1101',
        signingAuthorizationId: '1251',
        sealProfileId: '1301'
      },
      status
    );
  return ({ path, params, method, body }: DemoRequest) => {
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
            String(item.contractNo).includes(params.get('contractNo') ?? '')
        ),
        params
      );
    if (method === 'POST' && !id) {
      const key = String(body.idempotencyKey);
      if (!receipts.has(key)) {
        const item = create(body);
        startSigning(item);
        const { jobId } = enqueue('contract.generate', 'CONTRACT_INSTANCE', item.id, { contractNo: item.contractNo });
        receipts.set(key, { contractInstanceId: item.id, contractNo: item.contractNo, status: item.status, jobId });
      }
      return receipts.get(key);
    }
    const item = record(list, (row) => row.id === id);
    if (method === 'GET') return item;
    const versionNo = advance(String(item.versionNo), body.versionNo);
    if (op === 'retry-generation' && item.status === 'FAILED') {
      Object.assign(item, { status: 'GENERATED', generatedFileCode: 'generated-' + id });
      enqueue('contract.generate', 'CONTRACT_INSTANCE', id, { contractNo: item.contractNo });
    } else if (op === 'start-signing' && item.status === 'GENERATED') {
      startSigning(item);
    } else if (op === 'cancel') {
      const flow = flows.get(id);
      if (flow) {
        Object.assign(flow, { status: 'CANCELLED', cancelledAt: now() });
        item.latestSigningAttempt = { status: 'CANCELLED' };
      }
      item.status = 'CANCELLED';
    } else return;
    return Object.assign(item, { versionNo, updatedAt: now() });
  };
}
