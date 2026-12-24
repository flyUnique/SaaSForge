import { readShare } from './mocks/sharing';

const main = document.querySelector('main')!;
async function preview() {
  const token = location.hash.slice(1);
  if (!/^attachment-[0-9a-f-]{36}$/.test(token)) throw new Error();
  const file = await readShare(token);
  if (!(file instanceof File)) throw new Error();
  document.querySelector('h1')!.textContent = file.name;
  const url = URL.createObjectURL(file);
  window.addEventListener('pagehide', () => URL.revokeObjectURL(url), { once: true });
  const link = document.createElement('a');
  link.download = file.name;
  link.href = url;
  link.textContent = '下载附件';
  main.replaceChildren(link);
  if (/^image\/(png|jpeg|gif|webp)$/.test(file.type)) {
    const img = document.createElement('img');
    img.alt = file.name;
    img.src = url;
    main.append(document.createElement('br'), img);
  } else if (file.type === 'application/pdf') {
    const frame = document.createElement('iframe');
    frame.title = file.name;
    frame.src = url;
    main.append(frame);
  } else if (file.type.startsWith('text/') || file.type === 'application/json') {
    const text = document.createElement('pre');
    text.textContent = await file.slice(0, 1024 * 1024).text();
    if (file.size > 1024 * 1024) text.textContent += '\n…仅预览前 1 MiB，请下载查看完整文件。';
    main.append(text);
  } else main.append(document.createElement('br'), '此类型请下载查看。');
}

preview().catch(() => {
  main.textContent = '附件预览已失效，请返回会话重新打开。';
});
