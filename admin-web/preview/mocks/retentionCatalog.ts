import type {
  RetentionStage,
  RetentionTarget
} from '../../../packages/platform-console/src/shared/api/dataRetentionApi';

function stage(
  targetCode: string,
  order: number,
  defaultAge: string,
  minimumAge = defaultAge,
  recordDeadline = false
): RetentionStage {
  return { targetCode, order, action: 'DELETE', defaultAge, minimumAge, recordDeadline };
}

function target(
  targetCode: string,
  resourceScope: RetentionTarget['resourceScope'],
  holdsSupported: boolean,
  ...stages: RetentionStage[]
): RetentionTarget {
  return { targetCode, resourceScope, holdsSupported, stages };
}

// Default catalog from DataRetentionApplicationContextSmokeTest, in registry order.
// The selectable resource can differ from its internal cleanup stage (e.g. file-parse-request).
export const retentionTargets = [
  target('contract-template-preview-file', 'APP', true, stage('contract-template-preview-file', 250, 'P1D')),
  target('file-parse-flow', 'APP', true, stage('file-parse-flow', 269, 'P0D', 'P0D', true)),
  target('file-parse-request', 'APP', true, stage('file-parse-artifact', 270, 'P7D', 'P1D', true)),
  target('file-parse-tool-debug-run', 'APP', true, stage('file-parse-tool-debug-run', 273, 'P0D', 'P0D', true)),
  target('file-parse-tool-debug-staging', 'APP', true, stage('file-parse-tool-debug-staging', 274, 'P0D', 'P0D', true)),
  target('file-parse-debug-staging', 'APP', true, stage('file-parse-debug-staging', 275, 'P0D', 'P0D', true)),
  target('file-parse-debug-run', 'APP', true, stage('file-parse-debug-run', 276, 'P30D', 'P30D', true)),
  target('file-parse-debug-expected', 'APP', true, stage('file-parse-debug-expected', 277, 'P0D', 'P0D', true)),
  target(
    'file-internal-upload',
    'APP',
    true,
    stage('file-internal-upload', 280, 'P0D'),
    stage('file-object-deletion', 990, 'P0D')
  ),
  target(
    'notification',
    'APP',
    true,
    stage('notification-operational', 300, 'P180D'),
    stage('notification-security', 301, 'P730D'),
    stage('notification-regulated', 302, 'P1825D', 'P1825D', true)
  ),
  target('credential-secret-material', 'APP', false, stage('credential-secret-material', 350, 'P0D', 'P0D', true)),
  target(
    'credential-app-secret-material',
    'PLATFORM',
    false,
    stage('credential-app-secret-material', 351, 'P0D', 'P0D', true)
  ),
  target(
    'credential-platform-secret-material',
    'PLATFORM',
    false,
    stage('credential-platform-secret-material', 352, 'P0D', 'P0D', true)
  ),
  target('esignbao-provider-receipt', 'APP', false, stage('esignbao-provider-receipt', 353, 'P0D', 'P0D', true)),
  target(
    'scheduled-task-trigger',
    'TENANT',
    true,
    stage('scheduled-task-trigger', 500, 'P90D', 'P1D'),
    stage('scheduled-task-trigger-failed', 501, 'P365D', 'P1D')
  ),
  target(
    'messaging-outbox',
    'APP',
    true,
    stage('messaging-outbox', 700, 'P30D', 'P1D'),
    stage('messaging-outbox-failed', 701, 'P180D', 'P1D')
  ),
  target(
    'messaging-outbox-platform',
    'TENANT',
    true,
    stage('messaging-outbox-platform', 700, 'P30D', 'P1D'),
    stage('messaging-outbox-failed-platform', 701, 'P180D', 'P1D')
  ),
  target(
    'messaging-consume',
    'APP',
    true,
    stage('messaging-consume', 702, 'P30D', 'P1D'),
    stage('messaging-consume-failed', 703, 'P180D', 'P1D')
  ),
  target(
    'messaging-consume-platform',
    'TENANT',
    true,
    stage('messaging-consume-platform', 702, 'P30D', 'P1D'),
    stage('messaging-consume-failed-platform', 703, 'P180D', 'P1D')
  ),
  target(
    'audit-log',
    'APP',
    true,
    stage('audit-log-operational', 800, 'P365D', 'P365D', true),
    stage('audit-log-security', 801, 'P730D', 'P730D', true),
    stage('audit-log-regulated', 802, 'P1825D', 'P1825D', true)
  ),
  target(
    'audit-log-platform',
    'TENANT',
    true,
    stage('audit-log-operational-platform', 800, 'P365D', 'P365D', true),
    stage('audit-log-security-platform', 801, 'P730D', 'P730D', true),
    stage('audit-log-regulated-platform', 802, 'P1825D', 'P1825D', true)
  ),
  target('auth-refresh-token', 'APP', true, stage('auth-refresh-token', 800, 'P30D', 'P1D')),
  target('auth-refresh-session', 'APP', true, stage('auth-refresh-session', 801, 'P90D', 'P1D')),
  target('data-exchange-job', 'APP', true, stage('data-exchange-job', 850, 'P365D', 'P1D')),
  target('report-runtime', 'APP', true, stage('report-runtime', 860, 'P2555D', 'P365D')),
  target('bi-dashboard-export', 'APP', true, stage('bi-dashboard-export', 875, 'PT1H')),
  target(
    'async-job',
    'APP',
    true,
    stage('async-job', 900, 'P90D', 'P1D'),
    stage('async-job-failed', 901, 'P365D', 'P1D')
  ),
  target(
    'async-job-platform',
    'TENANT',
    true,
    stage('async-job-platform', 900, 'P90D', 'P1D'),
    stage('async-job-failed-platform', 901, 'P365D', 'P1D')
  ),
  target('sandbox-instance', 'APP', true, stage('sandbox-instance', 980, 'P30D', 'P1D'))
];
