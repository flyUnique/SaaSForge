import data from './wire-fixtures.json';
import type { ImContent } from './messages';

// ImClientWireFixturesTest checks these exact literals against the real Java records + web serializer.
export const id = data.id;
export const time = data.time;
export const fixtures = data.fixtures;
export const textContent = data.textContent as ImContent;
export const approvalDetail = data.approvalDetail;
export const preview = data.preview;
export const decisionResult = data.decisionResult;
