import { describe, expect, it } from 'vitest';

import * as platform from '@saasforge/platform-console';
import { usePaginationState } from '../shared/hooks/usePaginationState';
import { useDocumentTitle } from '../shared/hooks/useDocumentTitle';
import { StatusTag } from '../shared/ui/StatusTag/StatusTag';
import { formatHkd } from '../shared/utils/formatters';

describe('host shared mechanism contract', () => {
  it('uses the platform implementations through the public package boundary', () => {
    expect(platform.usePaginationState).toBe(usePaginationState);
    expect(platform.useDocumentTitle).toBe(useDocumentTitle);
    expect(platform.StatusTag).toBe(StatusTag);
    expect(platform.formatHkd).toBe(formatHkd);
  });
});
