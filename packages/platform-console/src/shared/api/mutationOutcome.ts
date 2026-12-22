import { ApiError } from './httpClient';

/** These responses reject the mutation; timeouts and server/network failures remain unknown. */
export function isMutationRejected(error: unknown): boolean {
  return (
    error instanceof ApiError &&
    error.status !== undefined &&
    [400, 401, 403, 404, 409, 422, 429].includes(error.status)
  );
}
