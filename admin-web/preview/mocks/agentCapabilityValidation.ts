import {
  maxBudgetCount,
  mcpToolLimits,
  validMcpToolLimit,
  validTextBudget
} from '../../../packages/platform-console/src/entities/agent/budget';
import { MockFailure, objectValue, type Fields } from './runtime';
import type { SandboxConfig } from './sandboxConfig';

export const stageTargets = ['LOCAL_TRUSTED', 'SANDBOX'];
// The demo handlers are local fixtures. No code, schema URL or process is executed here.
const localHandlers = new Set([
  'document.lookup',
  'tenant.task.lookup',
  'review.lookup',
  'platform.todo.list-own-open',
  'platform.todo.create-follow-up'
]);
const referenceKeys = new Set(['$ref', '$dynamicRef', '$recursiveRef']);

function checkReferences(node: unknown) {
  if (!node || typeof node !== 'object') return;
  for (const [key, value] of Object.entries(node)) {
    if (referenceKeys.has(key) && (typeof value !== 'string' || !value.startsWith('#')))
      throw new MockFailure('能力 Schema 不允许外部引用');
    checkReferences(value);
  }
}

function checkSchema(schema: unknown) {
  if (typeof schema !== 'boolean') objectValue(schema, '能力 Schema');
  if (new TextEncoder().encode(JSON.stringify(schema)).byteLength > 131072)
    throw new MockFailure('能力 Schema 不能超过 128 KiB');
  checkReferences(schema);
}

function checkSandbox(spec: Fields, sandbox: SandboxConfig) {
  const config = objectValue(
    objectValue(spec.inputSchema, '输入 Schema')['x-saasforge-sandbox'],
    'x-saasforge-sandbox'
  );
  const references: Fields = {};
  for (const key of ['template', 'profile', 'providerRoute']) {
    const { scope, code, version } = objectValue(config[key], key);
    if (scope !== 'APP' && scope !== 'GLOBAL') throw new MockFailure(key + ' 需要指定 APP 或 GLOBAL 范围');
    references[key + 'Scope'] = scope;
    references[key + 'Code'] = code;
    references[key + 'Version'] = version;
  }
  const process = objectValue(config.process, 'process');
  const limits = objectValue(process.limits, 'process.limits');
  if (
    typeof process.executable !== 'string' ||
    !process.executable.trim() ||
    !Array.isArray(process.args) ||
    process.args.some((v) => typeof v !== 'string')
  )
    throw new MockFailure('请填写 Sandbox 可执行程序和参数列表');
  const wait = Number(config.waitTimeoutMillis);
  const wall = Number(limits.wallClockTimeoutMillis);
  if (
    [wait, wall, limits.cpuCount, limits.memoryBytes, limits.outputBytes].some(
      (v) => !Number.isSafeInteger(Number(v)) || Number(v) < 1
    )
  )
    throw new MockFailure('Sandbox 资源限制和等待时间必须为正整数');
  if (wait > Number(spec.timeoutMillis) || wall > wait)
    throw new MockFailure('进程超时不能超过等待时间，等待时间不能超过能力超时');
  sandbox.configuration(references);
}

export function governanceList(value: unknown, label: string) {
  if (!Array.isArray(value) || !value.length || value.some((item) => typeof item !== 'string' || !item.trim()))
    throw new MockFailure('请填写有效的' + label);
  return [...new Set(value.map((item: string) => item.trim()))].sort();
}

function requireVersion(version: unknown) {
  if (typeof version !== 'number' || !Number.isInteger(version) || version < 1 || version > maxBudgetCount)
    throw new MockFailure('请填写有效的能力版本');
}

export function validateMcpToolLimits(body: Fields) {
  requireVersion(body.capabilityVersion);
  for (const { name, label, max } of mcpToolLimits)
    if (!validMcpToolLimit(body[name], max)) throw new MockFailure(label + '必须是 1 到 ' + max + ' 之间的整数');
}

export function nativeSpecification(version: unknown, input: unknown) {
  requireVersion(version);
  const spec = objectValue(input, '能力规格');
  for (const value of [spec.timeoutMillis, spec.maxInputBytes, spec.maxOutputBytes]) {
    if (typeof value !== 'string' || !validTextBudget(value))
      throw new MockFailure('超时和输入输出限制必须为有效的正整数');
  }
  return {
    ...spec,
    requiredPermissions: governanceList(spec.requiredPermissions, '所需权限'),
    audiences: governanceList(spec.audiences, '受众'),
    allowedPrincipalTypes: governanceList(spec.allowedPrincipalTypes, '允许主体'),
    allowedAuthenticationMethods: governanceList(spec.allowedAuthenticationMethods, '允许认证方式')
  };
}

export function validateCapability(code: unknown, spec: Fields, sandbox: SandboxConfig) {
  if (!stageTargets.includes(String(spec.executionTarget))) throw new MockFailure('该执行目标请使用专用发布入口');
  checkSchema(spec.inputSchema);
  checkSchema(spec.outputSchema);
  if (spec.executionTarget === 'SANDBOX') checkSandbox(spec, sandbox);
  else if (!localHandlers.has(String(code)))
    throw new MockFailure('未注册本地处理器，可使用演示编码 review.lookup', 409);
}
