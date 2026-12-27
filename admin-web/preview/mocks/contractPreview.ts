import { PDFDocument } from 'pdf-lib';
import type {
  ContractSignFieldDefinition,
  ContractTemplatePreviewErrorCode,
  ContractTemplatePreviewJob,
  ContractTemplatePreviewKeywordMatch,
  ContractTemplatePreviewResolvedField,
  EsignFlowSigner
} from '../../../packages/platform-console/src/entities/contract/types';
import { formatPdfDecimal } from '../../../packages/platform-console/src/features/contract/template/pdf/contractPdfCoordinates';
import { keywordResolvedRect } from '../../../packages/platform-console/src/features/contract/template/pdf/contractPdfEditorModel';
import { previewErrorCodeMessage } from '../../../packages/platform-console/src/features/contract/template/pdf/contractTemplatePreviewModel';
import type { createFilesDemo } from './files';
import { advance, checksum, contentDigest, MockFailure, type Fields } from './runtime';
import type { Enqueue } from './operations';

const pageWidth = 595;
const pageHeight = 842;

function resolve(
  field: ContractSignFieldDefinition,
  matches: ContractTemplatePreviewKeywordMatch[]
): ContractTemplatePreviewResolvedField | undefined {
  if (field.positionType === 'KEYWORD') return keywordResolvedRect(field, matches, []);
  const { fieldKey, positionType, pageNo, x, y, width, height } = field;
  if (pageNo == null || x == null || y == null) return;
  return { fieldKey, positionType, pageNo, x, y, width, height };
}

function fits(area: ContractTemplatePreviewResolvedField, pageCount: number) {
  const [x, y, width, height] = [area.x, area.y, area.width, area.height].map(Number);
  return (
    Number.isInteger(area.pageNo) &&
    area.pageNo >= 1 &&
    area.pageNo <= pageCount &&
    x >= 0 &&
    y >= 0 &&
    width > 0 &&
    height > 0 &&
    x + width <= pageWidth &&
    y + height <= pageHeight
  );
}

function checkLayout(
  fields: ContractSignFieldDefinition[],
  matches: ContractTemplatePreviewKeywordMatch[],
  pageCount: number
) {
  const resolvedFields: ContractTemplatePreviewResolvedField[] = [];
  let errorCode: ContractTemplatePreviewErrorCode | undefined;
  for (const field of fields) {
    const area = resolve(field, matches);
    if (!area && field.positionType === 'KEYWORD') {
      errorCode = matches.some((m) => m.fieldKey === field.fieldKey)
        ? 'CONTRACT_SIGN_KEYWORD_OCCURRENCE_INVALID'
        : 'CONTRACT_SIGN_KEYWORD_NOT_FOUND';
      break;
    }
    if (!area || !fits(area, pageCount)) {
      errorCode = 'CONTRACT_SIGN_FIELD_OUT_OF_BOUNDS';
      break;
    }
    resolvedFields.push(area);
  }
  return { resolvedFields, errorCode };
}

// Record matches while drawing the demo text. The PDF uses a bottom-left origin,
// and its rendered pages are images, so a second text extraction would be empty.
function pageText(
  ctx: CanvasRenderingContext2D,
  pageNo: number,
  keywords: { fieldKey: string; keyword: string; occurrence: number }[],
  matches: ContractTemplatePreviewKeywordMatch[]
) {
  return (text: string, x: number, y: number, width?: number) => {
    if (width) ctx.fillText(text, x, y, width);
    else ctx.fillText(text, x, y);
    for (const entry of keywords) {
      const { fieldKey, keyword } = entry;
      const scale = width ? Math.min(1, width / ctx.measureText(text).width) : 1;
      for (let i = text.indexOf(keyword); i >= 0; i = text.indexOf(keyword, i + keyword.length)) {
        const offset = ctx.measureText(text.slice(0, i)).width * scale;
        matches.push({
          fieldKey,
          occurrence: ++entry.occurrence,
          pageNo,
          x: formatPdfDecimal(x + offset),
          y: String(pageHeight - y)
        });
      }
    }
  };
}

function drawReceipt(
  ctx: CanvasRenderingContext2D,
  area: ContractTemplatePreviewResolvedField,
  signer: EsignFlowSigner
) {
  if (!signer.signedAt) return;
  const x = Number(area.x);
  const w = Number(area.width);
  const h = Number(area.height);
  const top = pageHeight - Number(area.y) - h;
  ctx.save();
  ctx.fillStyle = '#eef5ff';
  ctx.fillRect(x, top, w, h);
  ctx.strokeStyle = '#2c5593';
  ctx.strokeRect(x, top, w, h);
  ctx.fillStyle = '#214d8c';
  ctx.textAlign = 'center';
  ctx.textBaseline = 'middle';
  ctx.font = '600 ' + Math.min(12, h / 3) + 'px sans-serif';
  ctx.fillText(signer.signerRole + ' · 模拟签署', x + w / 2, top + h * 0.35, w * 0.92);
  ctx.fillText(signer.signedAt.slice(0, 10), x + w / 2, top + h * 0.7, w * 0.92);
  ctx.restore();
}

type Archive = { fields: ContractSignFieldDefinition[]; signers: EsignFlowSigner[] };

export async function renderContract(title: string, values: Fields, archive?: Archive) {
  const pdf = await createPdf(title, values, archive?.fields ?? [], archive?.signers);
  return pdf.blob;
}

async function createPdf(
  title: string,
  values: Fields,
  fields: ContractSignFieldDefinition[],
  signers?: EsignFlowSigner[]
) {
  const keywordMatches: ContractTemplatePreviewKeywordMatch[] = [];
  const keywords = fields.flatMap((field) =>
    field.positionType === 'KEYWORD' && field.keyword
      ? [{ fieldKey: field.fieldKey, keyword: field.keyword, occurrence: 0 }]
      : []
  );
  const doc = await PDFDocument.create({ updateMetadata: false });
  doc.setTitle(title);
  const pairs = Object.entries(values);
  const count = Math.max(2, Math.ceil(pairs.length / 12));
  for (let index = 0; index < count; index++) {
    const canvas = document.createElement('canvas');
    canvas.width = pageWidth * 2;
    canvas.height = pageHeight * 2;
    const ctx = canvas.getContext('2d')!;
    ctx.scale(2, 2);
    const write = pageText(ctx, index + 1, keywords, keywordMatches);
    ctx.fillStyle = 'white';
    ctx.fillRect(0, 0, pageWidth, pageHeight);
    ctx.fillStyle = '#2c5593';
    ctx.font = '600 12px sans-serif';
    write('SaaSForge    /    签署版面预览', 52, 55);
    if (signers) ctx.fillText('模拟签署存档', 456, 55);
    ctx.fillStyle = '#17233a';
    ctx.font = '600 24px sans-serif';
    write(index ? title + ' · 签署页' : title, 52, 121, 490);
    ctx.fillStyle = '#54637e';
    ctx.font = '12px sans-serif';
    write('本页使用演示数据，仅用于核对签署位置。', 52, 153);
    pairs.slice(index * 12, index * 12 + 12).forEach(([key, value], i) => {
      const y = 202 + i * 34;
      ctx.fillStyle = '#edf2fa';
      ctx.fillRect(52, y + 10, 490, 1);
      ctx.fillStyle = '#53637a';
      write(key === 'customerName' ? '签约单位' : key, 52, y, 136);
      ctx.fillStyle = '#17233a';
      write(typeof value === 'string' ? value : JSON.stringify(value), 206, y, 330);
    });
    ctx.fillStyle = '#54637e';
    write('我方盖章', 72, 688);
    write('签署日期', 367, 688);
    ctx.strokeStyle = '#c1ccdc';
    ctx.strokeRect(72, 722, 120, 48);
    ctx.strokeRect(367, 722, 120, 48);
    write(String(index + 1) + ' / ' + count, 506, 807);
    if (signers) {
      for (const field of fields) {
        const signer = signers.find((person) => person.signerKey === field.signerKey);
        const area = resolve(field, keywordMatches);
        if (signer && area?.pageNo === index + 1) drawReceipt(ctx, area, signer);
      }
    }
    const page = doc.addPage([pageWidth, pageHeight]);
    page.drawImage(await doc.embedPng(canvas.toDataURL('image/png')), {
      x: 0,
      y: 0,
      width: pageWidth,
      height: pageHeight
    });
  }
  const blob = new Blob([await doc.save()], { type: 'application/pdf' });
  const pages = Array.from({ length: count }, (_, i) => ({
    pageNo: i + 1,
    width: String(pageWidth),
    height: String(pageHeight),
    rotation: 0 as const
  }));
  return { blob, pages, keywordMatches, ...checkLayout(fields, keywordMatches, count) };
}

type Preview = ContractTemplatePreviewJob & { versionId: string };

export function createContractPreview(
  tenantId: string,
  appId: string,
  files: ReturnType<typeof createFilesDemo>,
  enqueue: Enqueue
) {
  const jobs: Preview[] = [];
  const latest = new Map<string, { task: ReturnType<Enqueue>; layout: string; preview: Preview }>();
  const digest = (value: string) => checksum(new TextEncoder().encode(value).buffer);

  async function previewInputHash(version: Fields, input: Fields, signFields: ContractSignFieldDefinition[]) {
    const { documentTemplateId, documentRevisionId, documentMappingId, sampleData } = input;
    const keywordPlacements = signFields
      .filter((field) => field.positionType === 'KEYWORD')
      .map(({ fieldKey, keyword, keywordOccurrence, keywordOffsetX, keywordOffsetY }) => ({
        fieldKey,
        keyword,
        keywordOccurrence,
        keywordOffsetX,
        keywordOffsetY
      }));
    return (
      await contentDigest({
        appId,
        templateId: version.templateId,
        versionId: String(version.id),
        documentTemplateId,
        documentRevisionId,
        documentMappingId,
        sampleData,
        keywordPlacements
      })
    ).slice(7);
  }

  // A seeded published version already has a validated preview. Loading it must not submit a user job.
  async function publishedSnapshot(version: Fields, title: string) {
    const fields = version.signFieldSchema as ContractSignFieldDefinition[];
    const { blob, pages, errorCode } = await createPdf(title, version.sampleData as Fields, fields);
    if (errorCode) throw new MockFailure(previewErrorCodeMessage(errorCode) ?? '无法生成预置合同预览');
    return {
      previewInputHash: await previewInputHash(version, version, fields),
      previewPdfChecksum: await checksum(await blob.arrayBuffer()),
      previewPageCount: pages.length,
      previewedAt: version.publishedAt
    };
  }

  async function submit(version: Fields, body: Fields, title: string) {
    advance(String(version.rowVersionNo), body.versionNo);
    const versionId = String(version.id);
    const { versionNo, documentTemplateId, documentMappingId } = body;
    const sampleData = body.sampleData as Fields;
    const signFields = body.signFields as ContractSignFieldDefinition[];
    const inputHash = await previewInputHash(version, body, signFields);
    const reuseKey = 'ctpr-' + (await digest([tenantId, appId, versionId, inputHash].join('\n')));
    // The same document can have a different layout or version. Only exact matches are reusable.
    const layout = await contentDigest({ versionNo, signFields });
    const previous = latest.get(reuseKey);
    if (previous?.layout === layout) {
      const { preview, task } = previous;
      if (preview.expiresAt && Date.parse(preview.expiresAt) > Date.now()) return { jobId: task.jobId };
      // An unchanged invalid layout fails deterministically when retried by the contract editor.
      if (preview.status === 'FAILED') {
        const at = new Date().toISOString();
        task.attempts++;
        task.updatedAt = task.finishedAt = at;
        task.versionNo = String(Number(task.versionNo) + 1);
        return { jobId: task.jobId };
      }
    }

    const { blob, pages, keywordMatches, resolvedFields, errorCode } = await createPdf(title, sampleData, signFields);
    const previewId = 'ctpa-' + (await digest(reuseKey + '\n' + (previous?.task.jobId ?? 'initial')));
    const task = enqueue(
      'contract_template_preview',
      'CONTRACT_TEMPLATE_PREVIEW',
      reuseKey,
      {},
      errorCode ? 'FAILED' : 'SUCCEEDED'
    );
    // Never put the sample values, signature placements or provider details in task history.
    Object.assign(task, {
      ownerManaged: true,
      triggerMode: 'SCHEDULED',
      priority: 0,
      attempts: 1,
      retryAttempts: 0,
      idempotencyKey: previewId,
      lastError: errorCode,
      payload: {
        templateId: version.templateId,
        versionId,
        versionNo,
        documentTemplateId,
        documentMappingId,
        inputHash,
        sampleDataKeys: Object.keys(sampleData).sort(),
        signFieldCount: signFields.length
      }
    });
    const { jobId } = task;
    const preview: Preview = {
      jobId,
      versionId,
      errorCode,
      status: errorCode ? 'FAILED' : 'SUCCEEDED',
      pages: [],
      keywordMatches: [],
      resolvedFields: []
    };
    if (!errorCode) {
      const pdfChecksum = await checksum(await blob.arrayBuffer());
      const fileCode = 'contract-preview-' + jobId;
      files.add(fileCode, '签署版面.pdf', async () => blob);
      task.resultPayload = { previewId, fileCode, pdfChecksum, inputHash, pageCount: pages.length };
      Object.assign(preview, task.resultPayload, {
        pages,
        resolvedFields,
        keywordMatches,
        expiresAt: new Date(Date.now() + 24 * 60 * 60 * 1000).toISOString()
      });
    }
    latest.set(reuseKey, { task, layout, preview });
    jobs.unshift(preview);
    return { jobId };
  }
  function proof(versionId: string, body: Fields) {
    if (!body.previewId) return;
    const preview = jobs.find(
      (job) =>
        job.versionId === versionId && job.previewId === body.previewId && job.pdfChecksum === body.previewPdfChecksum
    );
    if (!preview) throw new MockFailure(previewErrorCodeMessage('CONTRACT_TEMPLATE_PREVIEW_STALE')!);
    if (preview.expiresAt && Date.now() >= Date.parse(preview.expiresAt))
      throw new MockFailure(previewErrorCodeMessage('CONTRACT_TEMPLATE_PREVIEW_EXPIRED')!);
    return preview;
  }
  return { jobs, submit, proof, publishedSnapshot };
}
