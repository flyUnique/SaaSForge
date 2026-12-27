import type {
  WorkflowDesignerNodeTestRequest,
  WorkflowDesignerNodeTestResult
} from '../../../packages/platform-console/src/entities/workflow/designerAnalysisTypes';
import { canonicalJsonValue } from '../../../packages/platform-console/src/shared/utils/canonicalJsonValue';
import { demoTodoReader } from './agentCatalog';
import type { createOperationsDemo, Enqueue } from './operations';
import { contentDigest, MockFailure, objectValue, type Fields } from './runtime';
import { requireSample, toolArguments } from './workflowData';

type Sample = {
  requestKey: string;
  job: ReturnType<Enqueue>;
  result: WorkflowDesignerNodeTestResult;
};

export function createWorkflowToolSamples(
  available: (scope: unknown) => Fields[],
  operations: Pick<ReturnType<typeof createOperationsDemo>, 'enqueue' | 'listOwnOpenTodos'>
) {
  const requests = new Map<string, Sample>();
  const jobs = new Map<string, Sample>();

  function supported(scope: string, config: Fields) {
    const candidates = available(scope).filter(
      (c) => c.capabilityCode === config.capabilityCode && c.capabilityVersion === config.capabilityVersion
    );
    const selected = candidates.find((c) => c.metadataScope === scope) ?? candidates[0];
    // Only the registered read-only fixture has a local sample handler. Never execute an imported tool.
    return (
      selected?.capabilityVersionId === demoTodoReader.capabilityVersionId &&
      selected.riskLevel === 'READ_ONLY' &&
      selected.minimumApprovalMode === 'NONE' &&
      selected.executionTarget === 'LOCAL_TRUSTED'
    );
  }

  function response({ job, result }: Sample): WorkflowDesignerNodeTestResult {
    const jobId = job.jobId;
    if (job.status === 'SUCCEEDED') {
      return {
        ...result,
        jobId,
        status: 'SUCCEEDED',
        output: objectValue(job.resultPayload.output, '工作流工具样例结果')
      };
    }
    if (['FAILED', 'CANCELLED', 'TIMEOUT'].includes(job.status))
      return { ...result, jobId, status: 'FAILED', unavailableReason: 'WORKFLOW_TOOL_SAMPLE_EXECUTION_FAILED' };
    return { ...result, jobId, status: 'QUEUED' };
  }

  function check(request: WorkflowDesignerNodeTestRequest, config: Fields, result: WorkflowDesignerNodeTestResult) {
    const scope = request.draft.metadataScope;
    const args = toolArguments(config, request.sampleInput);
    const readOnly = supported(scope, config);
    const { limit = 20 } = args;
    if (readOnly)
      requireSample(
        Object.keys(args).every((key) => key === 'limit') &&
          typeof limit === 'number' &&
          Number.isInteger(limit) &&
          limit >= 1 &&
          limit <= 50,
        '待办查询仅支持 limit 参数，必须为 1 到 50 的整数'
      );
    if (request.mode === 'ARGUMENTS') return { ...result, output: args };
    if (!readOnly)
      return {
        ...result,
        status: 'UNSUPPORTED' as const,
        unavailableReason: 'WORKFLOW_TOOL_TEST_EXECUTION_UNAVAILABLE'
      };
    const key = request.idempotencyKey;
    requireSample(key && key.trim() && key.length <= 200, '缺少样例请求标识');
    const { templateId, nodeKey, authoringDigest } = result;
    const payload = { templateId, nodeKey, authoringDigest, arguments: args };
    const requestKey = canonicalJsonValue(payload);
    const previous = requests.get(key);
    if (previous) {
      requireSample(previous.requestKey === requestKey, '此样例请求标识已用于其他输入');
      return response(previous);
    }
    const job = operations.enqueue(
      'workflow_designer_node_test',
      'workflow_designer_sample',
      templateId,
      {},
      'PENDING',
      payload,
      {
        finish: async (_at, jobId) => {
          if (!supported(scope, config)) return { result: {}, error: 'WORKFLOW_TOOL_SAMPLE_EXECUTION_FAILED' };
          const output = operations.listOwnOpenTodos(Number(limit));
          const result = {
            schemaVersion: 'saasforge-workflow-tool-result-v1',
            toolCallId: jobId,
            outputDigest: await contentDigest(output),
            output,
            budgetOverrun: false
          };
          return { result: { output: result } };
        }
      }
    );
    job.triggerMode = 'THREAD';
    job.maxAttempts = 1;
    const sample = { requestKey, job, result };
    requests.set(key, sample);
    jobs.set(job.jobId, sample);
    return response(sample);
  }

  function get(jobId: string) {
    const sample = jobs.get(jobId);
    if (!sample) throw new MockFailure('未找到工作流样例任务', 404);
    return response(sample);
  }
  return { supported, check, get };
}
export type WorkflowToolSamples = ReturnType<typeof createWorkflowToolSamples>;
