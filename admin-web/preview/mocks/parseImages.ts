import { checksum, MockFailure } from './runtime';

export const attachmentUrl = new URL('../sample-attachment.svg', import.meta.url).href;
export const sampleUrl = new URL('../sample-document.svg', import.meta.url).href;

const png = (canvas: HTMLCanvasElement) =>
  new Promise<Blob>((resolve, reject) =>
    canvas.toBlob((blob) => (blob ? resolve(blob) : reject(new MockFailure('图片生成失败'))), 'image/png')
  );

const images = new Map<string, Promise<Blob>>();
export function sampleImage(url = sampleUrl) {
  let image = images.get(url);
  if (!image)
    image = (async () => {
      const element = new Image();
      element.src = url;
      await element.decode();
      const canvas = document.createElement('canvas');
      canvas.width = element.width;
      canvas.height = element.height;
      canvas.getContext('2d')!.drawImage(element, 0, 0);
      return png(canvas);
    })().catch((error) => {
      images.delete(url);
      throw error;
    });
  images.set(url, image);
  return image;
}

type Rectangle = { x: number; y: number; width: number; height: number };

export async function renderImage(image: ImageBitmap, rect: Rectangle, maxWidth: number, maxHeight: number) {
  try {
    const { width: sourceWidth, height: sourceHeight } = image;
    const w = sourceWidth * rect.width,
      h = sourceHeight * rect.height;
    const tx = sourceWidth * rect.x,
      ty = sourceHeight * rect.y;
    const scale = Math.min(1, maxWidth / w, maxHeight / h);
    if (!Number.isFinite(scale) || scale <= 0) throw new MockFailure('图片尺寸无效');
    const canvas = document.createElement('canvas');
    canvas.width = Math.max(1, Math.round(w * scale));
    canvas.height = Math.max(1, Math.round(h * scale));
    const { width: outputWidth, height: outputHeight } = canvas;
    canvas.getContext('2d')!.drawImage(image, tx, ty, w, h, 0, 0, outputWidth, outputHeight);
    const outputToSource = {
      sourceWidth,
      sourceHeight,
      outputWidth,
      outputHeight,
      a: w / outputWidth,
      b: 0,
      c: 0,
      d: h / outputHeight,
      tx,
      ty
    };
    return { body: await png(canvas), outputToSource };
  } finally {
    image.close();
  }
}

// Only the two bundled comparison pages share renderings. Their execution and file IDs stay distinct.
async function prepareInput(pageIndex: number) {
  const original = await sampleImage(pageIndex === 1 ? attachmentUrl : sampleUrl);
  const rect = pageIndex === 1 ? { x: 0.05, y: 0.4, width: 0.3, height: 0.15 } : { x: 0, y: 0, width: 1, height: 1 };
  const { body, outputToSource } = await renderImage(await createImageBitmap(original), rect, 360, 460);
  const sourceDigest = await checksum(await original.arrayBuffer());
  const outputDigest = await checksum(await body.arrayBuffer());
  const recipeDigest = await checksum(new TextEncoder().encode(JSON.stringify({ pageIndex, outputToSource })).buffer);
  return { body, geometry: { sourceDigest, outputDigest, recipeDigest, pageIndex, outputToSource } };
}

const inputs = new Map<number, ReturnType<typeof prepareInput>>();
export function sampleOcrInput(pageIndex: number) {
  let result = inputs.get(pageIndex);
  if (!result) {
    result = prepareInput(pageIndex).catch((error) => {
      inputs.delete(pageIndex);
      throw error;
    });
    inputs.set(pageIndex, result);
  }
  return result;
}
