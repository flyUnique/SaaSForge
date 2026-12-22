import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

import { requestJson } from './httpClient';
import { listInstalledResources } from './installedResourceApi';

vi.mock('./httpClient', () => ({ requestJson: vi.fn() }));

describe('installed resource batch contract', () => {
  beforeEach(() => { vi.mocked(requestJson).mockReset(); });
  afterEach(() => { vi.unstubAllGlobals(); });

  it.each(['1', '9223372036854775807'])('validates boundary ID %s without BigInt browser support', async (resourceId) => {
    vi.stubGlobal('BigInt', undefined);
    vi.mocked(requestJson).mockResolvedValue([{
      resourceId, installationId: '9223372036854775807', applicationId: '9223372036854775807',
      installationState: 'READY', managed: false, applicationStatus: 'APPLIED'
    }]);
    expect(await listInstalledResources('REPORT_VERSION', [resourceId])).toEqual([expect.objectContaining({
      resourceId, installationId: '9223372036854775807', applicationId: '9223372036854775807'
    })]);
  });

  it.each(['0', '01', '-1', '1e3', '9223372036854775808', '99999999999999999999'])('rejects invalid ID %s before sending a request', async (id) => {
    await expect(listInstalledResources('REPORT_VERSION', [id])).rejects.toThrow('安装资源 ID 无效或超出批量限制');
    expect(requestJson).not.toHaveBeenCalled();
  });

  it('keeps long IDs as strings and sends one deduplicated batch', async () => {
    vi.mocked(requestJson).mockResolvedValue([{
      resourceId: '2102946655291572226', installationId: '2102946655291572227',
      installationState: 'READY', managed: true, routeStatus: 'PAUSED'
    }]);
    expect(await listInstalledResources('REPORT_VERSION', ['2102946655291572226', '2102946655291572226']))
      .toEqual([{ resourceId: '2102946655291572226', installationId: '2102946655291572227',
        installationState: 'READY', managed: true, routeStatus: 'PAUSED' }]);
    expect(requestJson).toHaveBeenCalledTimes(1);
    expect(requestJson).toHaveBeenCalledWith('/installed-resources?resourceType=REPORT_VERSION&resourceIds=2102946655291572226');
  });

  it('rejects unsafe numeric IDs, unrelated rows and invalid enum values', async () => {
    for (const malformed of [
      { resourceId: Number('2102946655291572226') }, { installationId: Number('2102946655291572226') },
      { installationState: ['READY'] }, { routeStatus: ['ACTIVE'] }, { managed: true }, { resourceId: '102' }, { routeStatus: 'PUBLISHED' }, { routeStatus: 'FINALIZED' }, { rolloutStatus: 'ACTIVE' }, { releaseMode: 'FULL' }, { applicationStatus: 'UNKNOWN' }, { applicationId: 900 }
    ]) {
      vi.mocked(requestJson).mockResolvedValue([{
        resourceId: '101', installationId: '901', installationState: 'READY', managed: false, ...malformed
      }]);
      await expect(listInstalledResources('BI_DATASET_VERSION', ['101'])).rejects.toThrow('安装资源状态响应无效');
    }
  });

  it('avoids requests for empty pages and rejects oversized batches', async () => {
    expect(await listInstalledResources('REPORT_VERSION', [])).toEqual([]);
    await expect(listInstalledResources('REPORT_VERSION', Array.from({ length: 101 }, (_, i) => String(i + 1))))
      .rejects.toThrow('安装资源 ID 无效或超出批量限制');
    expect(requestJson).not.toHaveBeenCalled();
  });
  it('accepts formally applied native heads with immutable application identity', async () => {
    vi.mocked(requestJson).mockResolvedValue([{ resourceId: '101', installationId: '901', installationState: 'READY',
      managed: false, routeStatus: null, applicationStatus: 'APPLIED', applicationId: '2102946655291572227' }]);
    expect(await listInstalledResources('REPORT_VERSION', ['101'])).toEqual([expect.objectContaining({
      applicationStatus: 'APPLIED', applicationId: '2102946655291572227', managed: false })]);
  });

});
