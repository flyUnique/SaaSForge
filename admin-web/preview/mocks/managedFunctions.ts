import { advance, MockFailure, record, type DemoRequest, type Fields } from './runtime';

export function createManagedFunctions() {
  const routes: Fields[] = [
    {
      functionCode: 'document-render',
      metadataScope: 'APP',
      routeConfigVersion: 'v1',
      versionNo: '1',
      updatedAt: new Date().toISOString(),
      targets: [
        {
          code: 'render-http',
          platform: 'GENERIC',
          transport: 'DIRECT_HTTP',
          endpoint: 'https://renderer.example.invalid/render',
          invocationMode: 'SYNC',
          weight: 1,
          enabled: true,
          sessionRouting: { type: 'NONE' },
          timeout: '60s'
        }
      ]
    }
  ];
  return ({ path, method, body, params }: DemoRequest) => {
    const [, domain, resource, id] = path.split('/');
    if (domain !== 'managed-functions' || resource !== 'routes') return;
    if (!id && method === 'GET') return routes;
    const code = decodeURIComponent(id);
    const existing = routes.find((route) => route.functionCode === code);
    if (method === 'PUT') {
      const { functionCode, metadataScope, routeConfigVersion, targets, expectedVersionNo } = body;
      const versionNo = advance(String(existing?.versionNo ?? '0'), expectedVersionNo);
      if (routes.some((route) => route !== existing && route.functionCode === functionCode))
        throw new MockFailure('该函数编码已被占用');
      if (!(targets as Fields[]).some((target) => target.enabled && Number(target.weight) > 0))
        throw new MockFailure('请至少启用一个有效目标');
      const route = {
        functionCode,
        metadataScope,
        routeConfigVersion,
        targets,
        versionNo,
        updatedAt: new Date().toISOString()
      };
      if (existing) Object.assign(existing, route);
      else routes.unshift(route);
      return route;
    }
    const route = record(routes, (row) => row.functionCode === code);
    if (method === 'GET') return route;
    if (method === 'DELETE') {
      advance(String(route.versionNo), params.get('expectedVersionNo'));
      routes.splice(routes.indexOf(route), 1);
      return null;
    }
  };
}
