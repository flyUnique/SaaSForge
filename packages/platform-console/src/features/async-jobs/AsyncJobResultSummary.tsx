import type { ComponentType } from 'react';

import type { AsyncJobRecord } from '../../entities/async-job/types';
import { RouteObservationJobSummary } from '../metadata-change/RouteObservationSummary';

const resultRenderers = new Map<string, ComponentType<{ result: unknown }>>([
  ['METADATA_ROUTE_OBSERVATION', RouteObservationJobSummary]
]);

export function AsyncJobResultSummary({ job }: { job: AsyncJobRecord }) {
  const Renderer = resultRenderers.get(job.jobType);
  return Renderer ? <Renderer result={job.resultPayload} /> : null;
}
