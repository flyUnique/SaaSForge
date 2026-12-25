import { afterEach, expect, it, vi } from 'vitest';
import { downloadUrl } from './downloadBlob';

afterEach(() => { vi.restoreAllMocks(); });

it('uses the supplied filename for same-origin downloads and removes the temporary link', () => {
  const url = 'blob:' + location.origin + '/export';
  const click = vi.spyOn(HTMLAnchorElement.prototype, 'click').mockImplementation(function (this: HTMLAnchorElement) {
    expect(this.isConnected).toBe(true);
    expect(this.href).toBe(url);
    expect(this.download).toBe('经营日报-101.xlsx');
  });
  downloadUrl(url, '经营日报-101.xlsx');
  expect(click).toHaveBeenCalledOnce();
  expect(document.querySelector('a[download]')).toBeNull();
});

it('leaves signed cross-origin links to the storage service without exposing the opener or referrer', () => {
  const open = vi.spyOn(window, 'open').mockReturnValue(null);
  const url = 'https://storage.example.test/export?filename=a%2Bb.csv';
  downloadUrl(url, 'a+b.csv');
  expect(open).toHaveBeenCalledWith(url, '_blank', 'noopener,noreferrer');
});
