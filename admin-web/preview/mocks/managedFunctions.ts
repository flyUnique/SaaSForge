import {
  directHttpEndpointError,
  sessionKeyError
} from '../../../packages/platform-console/src/features/managed-function/route/routeFieldValidation';
import { advance, MockFailure, record, type DemoRequest } from './runtime';
import type {
  ManagedFunctionRoute,
  PublishManagedFunctionRoutePayload
} from '../../../packages/platform-console/src/entities/managed-function/types';

export function createManagedFunctions() {
  const routes: ManagedFunctionRoute[] = [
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
          timeout: 'PT1M'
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
      const {
        functionCode = code,
        metadataScope,
        routeConfigVersion,
        targets,
        expectedVersionNo
      } = body as PublishManagedFunctionRoutePayload;
      const versionNo = advance(String(existing?.versionNo ?? '0'), expectedVersionNo);
      if (!routeConfigVersion?.trim()) throw new MockFailure('请输入配置版本');
      if (existing?.routeConfigVersion === routeConfigVersion) throw new MockFailure('路由配置版本未变化', 409);
      if (routes.some((route) => route !== existing && route.functionCode === functionCode))
        throw new MockFailure('该函数编码已被占用', 409);
      for (const target of targets) {
        if (!Number.isInteger(target.weight) || target.weight < 0 || target.weight > 2147483647) {
          throw new MockFailure('权重必须为 0 至 2147483647 的整数');
        }
        if (!target.code?.trim()) throw new MockFailure('请输入 target code');
        if (target.platform !== 'GENERIC' && (!target.region?.trim() || !target.functionName?.trim())) {
          throw new MockFailure('云厂商目标需要 region 和 functionName');
        }
        if (target.transport === 'DIRECT_HTTP' || target.endpoint) {
          const error = directHttpEndpointError(target.endpoint);
          if (error) throw new MockFailure(error);
        }
        const error = sessionKeyError(target.sessionRouting.type, target.sessionRouting.keyName);
        if (error) throw new MockFailure(error);
      }
      if (new Set(targets.map((target) => target.code)).size !== targets.length)
        throw new MockFailure('Target 编码不能重复');
      if (!targets.some((target) => target.enabled && Number(target.weight) > 0))
        throw new MockFailure('请至少启用一个有效目标');
      const route = {
        functionCode,
        metadataScope,
        routeConfigVersion,
        targets: targets.map((target) => ({ ...target, timeout: responseDuration(target.timeout) })),
        versionNo,
        updatedAt: new Date().toISOString()
      };
      if (existing) Object.assign(existing, route);
      else routes.unshift(route);
      return route;
    }
    if (method === 'DELETE' && !existing) throw new MockFailure('路由已变更，请刷新列表', 409);
    const route = record(routes, (row) => row.functionCode === code);
    if (method === 'GET') return route;
    if (method === 'DELETE') {
      advance(String(route.versionNo), params.get('expectedVersionNo'));
      routes.splice(routes.indexOf(route), 1);
      return null;
    }
  };
}

// ManagedFunctionRouteController returns Duration.toString() even for shorthand input.
function responseDuration(input: string) {
  const short = /^(\d+)([smh])$/i.exec(input);
  const iso = /^PT(?:(\d+)H)?(?:(\d+)M)?(?:(\d+(?:\.\d+)?)S)?$/i.exec(input);
  const unit = short?.[2].toLowerCase();
  const hours = Number(unit === 'h' ? short?.[1] : (iso?.[1] ?? 0));
  const minutes = Number(unit === 'm' ? short?.[1] : (iso?.[2] ?? 0));
  const seconds = Number(unit === 's' ? short?.[1] : (iso?.[3] ?? 0));
  const millis = ((hours * 60 + minutes) * 60 + Math.trunc(seconds)) * 1000 + Math.round((seconds % 1) * 1000);
  if (!Number.isSafeInteger(millis) || millis <= 0) throw new MockFailure('超时时间无效');
  const h = Math.floor(millis / 3600000);
  const m = Math.floor(millis / 60000) % 60;
  const s = (millis % 60000) / 1000;
  return `PT${h ? h + 'H' : ''}${m ? m + 'M' : ''}${s ? s + 'S' : ''}`;
}
