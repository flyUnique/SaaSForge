import { describe, expect, it } from 'vitest';
import { reportVersionStatuses } from '../../../entities/reporting/definitionTypes';
import { reportVersionStatusLabel, reportVersionStatusColor, reportVersionActionLabel } from './reportVersionPresentation';

describe('native report version presentation', () => {
  it('distinguishes withdrawal and isolated sealing from archived executable history', () => {
    expect(reportVersionStatuses).toContain('WITHDRAWN');
    expect(reportVersionStatusLabel('WITHDRAWN')).toBe('已撤销');
    expect(reportVersionStatusColor('WITHDRAWN')).toBe('error');
    expect(reportVersionActionLabel('WITHDRAWN')).toBe('查看撤销版本');
    expect(reportVersionStatusLabel('SEALED')).toBe('已封存');
    expect(reportVersionStatusLabel('ARCHIVED')).toBe('历史归档');
  });
});
