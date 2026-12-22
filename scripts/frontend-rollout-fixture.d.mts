export type FixtureState = { requests: Record<string, unknown>[]; writes: Map<string, number>; versions: Map<string, unknown> };
export function createFixtureState(): FixtureState;
export const dynamicEntries: { pattern: string; path: string }[];
export function fixtureResponse(state: FixtureState, input: { path: string; method?: string; authorization?: string; body?: Record<string, unknown> }): { status: number; data?: unknown; code?: string; message?: string };
