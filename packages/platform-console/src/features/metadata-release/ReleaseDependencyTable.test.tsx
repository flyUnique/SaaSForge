import { fireEvent, screen, within } from '@testing-library/react';
import { readFileSync } from 'node:fs';
import { dirname, resolve } from 'node:path';
import { fileURLToPath } from 'node:url';
import { afterEach, describe, expect, it, vi } from 'vitest';
import type { ArtifactRef, PortableArtifact } from '../../shared/api/metadataReleaseApi';
import { renderWithDesign } from '../../test-support/renderWithDesign';
import { ReleaseDependencyTable } from './ReleaseDependencyTable';

const dependencyStyles = readFileSync(resolve(dirname(fileURLToPath(import.meta.url)), 'ReleaseDependencyTable.css'), 'utf8');

const resourceCode = 'metadata-version-content-with-a-long-source-resource-code';
const dependencyCode = 'metadata-dependency-with-a-long-source-resource-code';
const logicalKey = 'artifact-source-configuration-for-tenant-metadata-runtime';
const capabilityCode = 'metadata-release-native-runtime-publication-capability';
const artifact: PortableArtifact = {
  ref: { key: { resourceType: 'CACHE_POLICY', metadataScope: 'APP', appCode: 'source-app', resourceCode },
    originDomain: 'metadata', version: '1', portableDigest: 'a'.repeat(64) },
  schemaVersion: 1, payloadJson: '{}',
  dependencies: [{ key: { resourceType: 'CACHE_POLICY', metadataScope: 'APP', appCode: 'source-app', resourceCode: dependencyCode },
    originDomain: 'metadata', version: '2', portableDigest: 'b'.repeat(64) }],
  environmentRequirements: [{ logicalKey, kind: 'DATA_SOURCE', contractJson: '{}', contractDigest: 'c'.repeat(64) }],
  capabilities: [{ kind: 'NATIVE_PUBLICATION', code: capabilityCode, contractVersion: '1', contractDigest: 'd'.repeat(64) }]
};

const appWorkflow: ArtifactRef = { ...artifact.ref,
  key: { resourceType: 'WORKFLOW_TEMPLATE', metadataScope: 'APP', appCode: 'source-app', resourceCode: 'approval' } };
const tenantWorkflow: ArtifactRef = { ...appWorkflow, key: { ...appWorkflow.key, metadataScope: 'TENANT', tenantCode: 'tenant-a' } };
const appRoute: ArtifactRef = { ...appWorkflow, key: { ...appWorkflow.key, resourceType: 'SANDBOX_PROVIDER_ROUTE' } };
const globalRoute: ArtifactRef = { ...appRoute,
  key: { resourceType: 'SANDBOX_PROVIDER_ROUTE', metadataScope: 'GLOBAL', resourceCode: 'approval' } };

function artifactWithMarker(ref: ArtifactRef, marker: string): PortableArtifact {
  return { ...artifact, ref, dependencies: [], environmentRequirements: [
    { ...artifact.environmentRequirements[0], logicalKey: marker }
  ] };
}

afterEach(() => { vi.restoreAllMocks(); });

describe('release dependency readability', () => {
  it('keeps readable columns in a local horizontal canvas inside a 272px drawer body', () => {
    renderWithDesign(<div style={{ width: 272 }}><ReleaseDependencyTable artifacts={[artifact]} /></div>);
    const table = screen.getByRole('table');
    const scrollContainer = table.parentElement!;

    expect(scrollContainer).toHaveStyle({ overflowX: 'auto' });
    expect(parseFloat(table.style.width)).toBeGreaterThanOrEqual(800);
    const columnWidths = Array.from(table.querySelectorAll('colgroup col'), (column) => parseFloat((column as HTMLElement).style.width));
    expect(columnWidths).toHaveLength(4);
    columnWidths.forEach((width) => expect(width).toBeGreaterThanOrEqual(160));
    expect(within(table).getByRole('columnheader', { name: '依赖（先安装）' })).toBeInTheDocument();
    expect(within(table).getByText(resourceCode)).toBeInTheDocument();
    expect(within(table).getByText(`${dependencyCode}@2`)).toBeInTheDocument();
  });

  it('preserves the four-column comparison and keyboard scrolling on a narrow viewport', () => {
    vi.stubGlobal('innerWidth', 320);
    try {
      renderWithDesign(<ReleaseDependencyTable artifacts={[artifact]} />);
      const viewport = screen.getByRole('group', { name: '使用左右方向键横向滚动表格' });
      expect(within(viewport).getAllByRole('columnheader')).toHaveLength(4);
      viewport.focus();
      expect(viewport).toHaveFocus();
      fireEvent.keyDown(viewport, { key: 'ArrowRight' });
      expect(viewport.scrollLeft).toBeGreaterThan(0);
      fireEvent.keyDown(viewport, { key: 'ArrowLeft' });
      expect(viewport.scrollLeft).toBe(0);
    } finally {
      vi.unstubAllGlobals();
    }
  });

  it('wraps full dependency, environment and capability labels inside their readable columns', () => {
    // Vitest skips CSS imports, so apply the actual stylesheet for this style contract.
    renderWithDesign(<><ReleaseDependencyTable artifacts={[artifact]} /><style>{dependencyStyles}</style></>);
    for (const label of [`${dependencyCode}@2`, logicalKey, `${capabilityCode}:1`]) {
      const tag = screen.getByText(label);
      expect(getComputedStyle(tag).whiteSpace).toBe('normal');
      expect(getComputedStyle(tag).maxWidth).toBe('100%');
    }
  });

  it('distinguishes the ownership of same-code APP, TENANT and GLOBAL resources', () => {
    vi.spyOn(console, 'error').mockImplementation(() => undefined);
    const owners = [
      { ref: appWorkflow, marker: 'workflow-shared', label: 'APP · source-app' },
      { ref: tenantWorkflow, marker: 'workflow-tenant', label: 'TENANT · source-app · tenant-a' },
      { ref: appRoute, marker: 'route-shared', label: 'APP · source-app' },
      { ref: globalRoute, marker: 'route-global', label: 'GLOBAL' }
    ];
    renderWithDesign(<ReleaseDependencyTable artifacts={owners.map(({ ref, marker }) => artifactWithMarker(ref, marker))} />);

    for (const { marker, label } of owners) {
      const row = screen.getByText(marker).closest('tr')!;
      expect(within(row).getByText('approval')).toBeInTheDocument();
      expect(within(row).getByText(label)).toBeInTheDocument();
    }
  });

  it('keeps each exact resource row stable through reordering and updates without duplicate keys', () => {
    const errors = vi.spyOn(console, 'error').mockImplementation(() => undefined);
    const shared = artifactWithMarker(appWorkflow, 'shared-before');
    const tenant = artifactWithMarker(tenantWorkflow, 'tenant-before');
    const view = renderWithDesign(<ReleaseDependencyTable artifacts={[shared, tenant]} />);
    const sharedRow = screen.getByText('shared-before').closest('tr');
    const tenantRow = screen.getByText('tenant-before').closest('tr');

    view.rerender(<ReleaseDependencyTable artifacts={[
      artifactWithMarker(tenantWorkflow, 'tenant-after'), artifactWithMarker(appWorkflow, 'shared-after')
    ]} />);

    expect(screen.getByText('tenant-after').closest('tr')).toBe(tenantRow);
    expect(screen.getByText('shared-after').closest('tr')).toBe(sharedRow);
    expect(screen.queryByText('shared-before')).not.toBeInTheDocument();
    expect(screen.queryByText('tenant-before')).not.toBeInTheDocument();
    expect(errors.mock.calls.filter(([message]) => String(message).includes('Encountered two children with the same key'))).toEqual([]);
  });

  it('replaces the row identity when any part of its exact owner or source reference changes', () => {
    const changes: Array<[ArtifactRef, ArtifactRef]> = [
      [appWorkflow, { ...appWorkflow, key: { ...appWorkflow.key, appCode: 'other-app' } }],
      [appWorkflow, tenantWorkflow],
      [tenantWorkflow, { ...tenantWorkflow, key: { ...tenantWorkflow.key, tenantCode: 'tenant-b' } }],
      [appRoute, globalRoute],
      [appWorkflow, { ...appWorkflow, originDomain: 'other-source' }],
      [appWorkflow, { ...appWorkflow, portableDigest: 'e'.repeat(64) }]
    ];
    const view = renderWithDesign(<ReleaseDependencyTable artifacts={[artifactWithMarker(appWorkflow, 'source-row')]} />);

    for (const [before, proposed] of changes) {
      view.rerender(<ReleaseDependencyTable artifacts={[artifactWithMarker(before, 'source-row')]} />);
      const previousRow = screen.getByText('source-row').closest('tr');
      view.rerender(<ReleaseDependencyTable artifacts={[artifactWithMarker(proposed, 'source-row')]} />);
      const currentRow = screen.getByText('source-row').closest('tr');
      expect(currentRow).not.toBe(previousRow);
    }
  });

  it('keeps same-code/version dependencies with different exact owners as separate tags', () => {
    const errors = vi.spyOn(console, 'error').mockImplementation(() => undefined);
    const otherTenant = { ...tenantWorkflow, key: { ...tenantWorkflow.key, tenantCode: 'tenant-b' } };
    renderWithDesign(<ReleaseDependencyTable artifacts={[{ ...artifact,
      dependencies: [appWorkflow, tenantWorkflow, otherTenant] }]} />);

    expect(screen.getAllByText('approval@1')).toHaveLength(3);
    expect(errors.mock.calls.filter(([message]) => String(message).includes('Encountered two children with the same key'))).toEqual([]);
  });
});
