import { PDFDocument } from 'pdf-lib';
import type { createFilesDemo } from './files';
import { checksum, type Fields } from './runtime';
import type { Enqueue } from './operations';

export async function renderContract(title: string, values: Fields, signedAt?: string) {
  const doc = await PDFDocument.create();
  doc.setTitle(title);
  const pairs = Object.entries(values);
  const count = Math.max(2, Math.ceil(pairs.length / 12));
  for (let index = 0; index < count; index++) {
    const canvas = document.createElement('canvas');
    canvas.width = 1190;
    canvas.height = 1684;
    const ctx = canvas.getContext('2d')!;
    ctx.scale(2, 2);
    ctx.fillStyle = 'white';
    ctx.fillRect(0, 0, 595, 842);
    ctx.fillStyle = '#2c5593';
    ctx.font = '600 12px sans-serif';
    ctx.fillText(signedAt ? 'SaaSForge    /    模拟签署存档' : 'SaaSForge    /    签署版面预览', 52, 55);
    ctx.fillStyle = '#17233a';
    ctx.font = '600 24px sans-serif';
    ctx.fillText(index ? title + ' · 签署页' : title, 52, 121, 490);
    ctx.fillStyle = '#54637e';
    ctx.font = '12px sans-serif';
    ctx.fillText('本页使用演示数据，仅用于核对签署位置。', 52, 153);
    pairs.slice(index * 12, index * 12 + 12).forEach(([key, value], i) => {
      const y = 202 + i * 34;
      ctx.fillStyle = '#edf2fa';
      ctx.fillRect(52, y + 10, 490, 1);
      ctx.fillStyle = '#53637a';
      ctx.fillText(key === 'customerName' ? '签约单位' : key, 52, y, 136);
      ctx.fillStyle = '#17233a';
      ctx.fillText(typeof value === 'string' ? value : JSON.stringify(value), 206, y, 330);
    });
    ctx.fillStyle = '#54637e';
    ctx.fillText('我方盖章', 72, 688);
    ctx.fillText('签署日期', 367, 688);
    ctx.strokeStyle = '#c1ccdc';
    ctx.strokeRect(72, 722, 120, 48);
    ctx.strokeRect(367, 722, 120, 48);
    if (signedAt) {
      ctx.fillStyle = '#2c5593';
      ctx.font = '600 12px sans-serif';
      ctx.fillText('已模拟签署', 100, 750);
      ctx.fillText(signedAt.slice(0, 10), 387, 750);
    }
    ctx.fillText(String(index + 1) + ' / ' + count, 506, 807);
    const page = doc.addPage([595, 842]);
    page.drawImage(await doc.embedPng(canvas.toDataURL('image/png')), { x: 0, y: 0, width: 595, height: 842 });
  }
  return new Blob([await doc.save()], { type: 'application/pdf' });
}

export function createContractPreview(files: ReturnType<typeof createFilesDemo>, enqueue: Enqueue) {
  const jobs: Fields[] = [];
  async function submit(version: Fields, body: Fields) {
    const data = body.sampleData as Fields;
    const blob = await renderContract(String(version.versionName), data);
    const pdfChecksum = await checksum(await blob.arrayBuffer());
    const previewId = 'ctpa-' + pdfChecksum;
    const { jobId } = enqueue('contract.preview', 'contract-template-version', String(version.id), { previewId });
    const fileCode = 'contract-preview-' + jobId;
    files.add(fileCode, '签署版面.pdf', async () => blob);
    const pages = Array.from({ length: Math.max(2, Math.ceil(Object.keys(data).length / 12)) }, (_, i) => ({
      pageNo: i + 1,
      width: '595',
      height: '842',
      rotation: 0
    }));
    const fields = body.signFields as Fields[];
    const resolvedFields = fields.map((item, index) => ({
      fieldKey: item.fieldKey,
      positionType: item.positionType,
      pageNo: item.pageNo ?? 1,
      x: item.x ?? String(72 + index * 150),
      y: item.y ?? '72',
      width: item.width ?? '120',
      height: item.height ?? '48'
    }));
    const keywordMatches = resolvedFields
      .filter((item) => item.positionType === 'KEYWORD')
      .map((item) => ({ ...item, occurrence: 1 }));
    jobs.push({
      jobId,
      previewId,
      versionId: version.id,
      fileCode,
      pdfChecksum,
      inputHash: pdfChecksum,
      status: 'SUCCEEDED',
      pageCount: pages.length,
      pages,
      resolvedFields,
      keywordMatches,
      expiresAt: new Date(Date.now() + 1800000).toISOString()
    });
    return { jobId };
  }
  return { jobs, submit };
}
