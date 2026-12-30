import { expect, it } from 'vitest';
import { installationListOwner, installationListPath, readInstallationListSource } from './installationListNavigation';

const owner = installationListOwner('10', '101', 'session-a');
const listing = {
  owner,
  href: installationListPath + '?bookmark=1#installations',
  scrollY: 840,
  pageNo: 3,
  targetPageNo: 2,
  bundleCursors: ['8000000000000000123', '8000000000000000103']
};

it('restores the three independent pagers only for their original list and session', () => {
  expect(readInstallationListSource(listing, owner)).toEqual(listing);
  for (const changed of [
    installationListOwner('20', '101', 'session-a'),
    installationListOwner('10', '102', 'session-a'),
    installationListOwner('10', '101', 'session-b')
  ]) expect(readInstallationListSource(listing, changed)).toBeUndefined();
});

it.each([
  { href: installationListPath + '/installations/2' },
  { pageNo: 0 },
  { targetPageNo: -1 },
  { targetPageNo: 2.5 },
  { bundleCursors: ['0'] },
  { bundleCursors: ['300', 299] },
  { bundleCursors: '101' }
])('ignores malformed list state %j', invalid => {
  expect(readInstallationListSource({ ...listing, ...invalid }, owner)).toBeUndefined();
});
