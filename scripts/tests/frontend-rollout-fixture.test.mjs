import { test } from 'node:test';
import assert from 'node:assert/strict';
import { createFixtureState, fixtureResponse, dynamicEntries } from '../frontend-rollout-fixture.mjs';

test('lists all21 actual dynamic entry patterns without guessed object identifiers', () => {
  assert.equal(dynamicEntries.length, 21);
  assert.equal(new Set(dynamicEntries.map(x => x.pattern)).size, 21);
  assert.ok(dynamicEntries.every(x => !x.path.includes(':')));
});
test('rejects unknown endpoints and unauthenticated protected resources', () => {
  const state=createFixtureState();
  assert.equal(fixtureResponse(state,{path:'/api/v1/bi/dataset-versions/201'}).status,401);
  assert.equal(fixtureResponse(state,{path:'/api/v1/unknown',authorization:'Bearer fixture-editor'}).status,501);
});
test('uses the existing account/password normal login contract', () => {
  const state=createFixtureState();
  const result=fixtureResponse(state,{path:'/api/v1/auth/login',method:'POST',body:{account:'readonly',password:'fixture'}});
  assert.equal(result.status,200);
  assert.equal(result.data.accessToken,'fixture-readonly');
});
test('selects owner from authenticated identity and denies restricted writes', () => {
  const state=createFixtureState();
  const call=(name,method='GET',body={})=>fixtureResponse(state,{path:'/api/v1/bi/dataset-versions/201',authorization:'Bearer fixture-'+name,method,body});
  assert.equal(call('readonly','PUT').status,403);
  const a=fixtureResponse(state,{path:'/api/v1/auth/me',authorization:'Bearer fixture-editor'}).data;
  const b=fixtureResponse(state,{path:'/api/v1/auth/me',authorization:'Bearer fixture-other'}).data;
  assert.notEqual(a.app.appId,b.app.appId);
  assert.notEqual(a.tenant.tenantId,b.tenant.tenantId);
  assert.equal(call('editor','GET',{appId:'999',tenantId:'999'}).status,400);
});
test('accepts only the declared public share token and no surrounding token text', () => {
  const state=createFixtureState();
  assert.equal(fixtureResponse(state,{path:'/api/v1/report-shares/fixture-report/viewer'}).status,200);
  assert.equal(fixtureResponse(state,{path:'/api/v1/report-shares/xfixture-report/viewer'}).status,404);
});

test('rejects unregistered subpaths, slot keys and wrong methods without recording writes', () => {
  const state=createFixtureState();
  for(const [method,path] of [
    ['GET','/workflow/templates/designer-e2e/versions/199/unregistered'],
    ['DELETE','/reports/101/draft'],
    ['PUT','/reports/101/draft'],
    ['GET','/report-snapshots/401/slots/unregistered/subpath'],
    ['GET','/report-snapshots/401/regions/unregistered'],
    ['DELETE','/bi/dataset-versions/201'],
    ['POST','/bi/datasets'],
    ['GET','/bi/dashboards/SALES/query'],
    ['GET','/workflows/designer/analysis'],
    ['DELETE','/auth/logout']
  ]) assert.ok(fixtureResponse(state,{path:'/api/v1'+path,method,authorization:'Bearer fixture-editor'}).status>=400,`${method} ${path}`);
  assert.equal(state.writes.size,0);
});

test('rejects writes and unknown result keys on public tokens while retaining known reads', () => {
  const state=createFixtureState();
  for(const [method,path] of [
    ['DELETE','/public/share-links/fixture-dashboard/bi-dashboard'],
    ['GET','/public/share-links/fixture-dashboard/bi-dashboard/query'],
    ['POST','/report-shares/fixture-report/viewer'],
    ['GET','/report-shares/fixture-report/slots/unregistered'],
    ['GET','/report-shares/fixture-report/slots/details/subpath']
  ]) assert.ok(fixtureResponse(state,{path:'/api/v1'+path,method}).status>=400,`${method} ${path}`);
  assert.equal(fixtureResponse(state,{path:'/api/v1/report-shares/fixture-report/slots/details'}).status,200);
  assert.equal(fixtureResponse(state,{path:'/api/v1/report-snapshots/401/regions/details',authorization:'Bearer fixture-editor'}).status,200);
});

const workspaceReads = [
  '/file-parsing/catalog', '/file-parsing/profiles', '/file-parsing/profiles/documents',
  '/data-exchange/data-source-config-refs', '/data-exchange/data-sources', '/data-exchange/data-sources/9111', '/data-exchange/data-source-versions/9112',
  '/data-exchange/queries', '/data-exchange/query-versions/9132',
  '/data-exchange/templates', '/data-exchange/templates/9151', '/data-exchange/templates/9151/versions', '/data-exchange/template-versions/9152'
];
test('serves exact normal Profile and Exchange workspace reads for authenticated readonly identities', () => {
  const state=createFixtureState();
  const read=path=>fixtureResponse(state,{path:'/api/v1'+path,authorization:'Bearer fixture-readonly'});
  for(const path of workspaceReads) assert.equal(read(path).status,200,path);
  const profile=read('/file-parsing/profiles/documents').data;
  assert.equal(profile.profileId,'501'); assert.equal(profile.currentVersion.profileVersionId,'601');
  assert.equal(profile.currentVersion.inputPolicy.maxBytes,'10485760');
  assert.equal(profile.currentVersion.stageConfig.length,4);
  assert.equal(read('/file-parsing/profiles').data[0].profileId,profile.profileId);
  const source=read('/data-exchange/data-sources/9111').data;
  const sourceVersion=read('/data-exchange/data-source-versions/9112').data;
  assert.equal(source.currentPublishedVersionId,sourceVersion.versionId); assert.equal(source.id,sourceVersion.resourceId);
  const query=read('/data-exchange/queries').data.items[0],queryVersion=read('/data-exchange/query-versions/9132').data;
  assert.equal(query.id,'9131'); assert.equal(query.currentPublishedVersionId,queryVersion.versionId);
  assert.equal(queryVersion.resourceId,query.id); assert.equal(queryVersion.dataSourceId,source.id);
  assert.equal(queryVersion.securityScopeContract.enforcementMode,'SQL_GUARD');
  const template=read('/data-exchange/templates/9151').data,version=read('/data-exchange/template-versions/9152').data;
  assert.equal(template.currentPublishedVersionId,version.versionId); assert.equal(version.resourceId,template.id); assert.equal(version.queryVersionId,queryVersion.versionId);
  assert.equal(read('/data-exchange/queries/management').status,403);
  assert.equal(read('/data-exchange/queries/9131/open-version').status,403);
  assert.equal(state.writes.size,0);
});
test('keeps new workspace reads bound to the five fixture identities and rejects scope overrides', () => {
  const state=createFixtureState();
  for(const path of workspaceReads){
    assert.equal(fixtureResponse(state,{path:'/api/v1'+path}).status,401,path);
    assert.equal(fixtureResponse(state,{path:'/api/v1'+path,authorization:'Bearer fixture-denied'}).status,403,path);
    for(const name of ['editor','readonly','other','writer']) assert.equal(fixtureResponse(state,{path:'/api/v1'+path,authorization:'Bearer fixture-'+name}).status,200,`${name}: ${path}`);
    for(const suffix of ['?tenantId=999','?appId=999']) assert.equal(fixtureResponse(state,{path:'/api/v1'+path+suffix,authorization:'Bearer fixture-editor'}).status,400,path+suffix);
  }
  const a=fixtureResponse(state,{path:'/api/v1/data-exchange/queries',authorization:'Bearer fixture-editor'}).data.items[0];
  const b=fixtureResponse(state,{path:'/api/v1/data-exchange/queries',authorization:'Bearer fixture-other'}).data.items[0];
  assert.equal(a.tenantId,'101'); assert.equal(b.tenantId,'202');
});
test('never invents successful writes or accepts neighboring workspace IDs and fake summary endpoints', () => {
  const state=createFixtureState();
  const unsupported=[['POST','/file-parsing/profiles'],['POST','/file-parsing/profiles/documents/draft'],['PUT','/file-parsing/profiles/documents/draft'],['POST','/file-parsing/profiles/documents/draft/publish'],['POST','/data-exchange/data-source-versions/9112/test'],['POST','/data-exchange/data-sources/9111/versions'],['POST','/data-exchange/queries/9131/versions'],['POST','/data-exchange/templates/9151/versions'],['PUT','/data-exchange/template-versions/9152'],['GET','/file-parsing/profiles/501'],['GET','/data-exchange/queries/9131'],['GET','/data-exchange/data-sources/91110'],['GET','/data-exchange/template-versions/91520']];
  for(const name of ['editor','readonly','writer']) for(const [method,path] of unsupported) assert.ok(fixtureResponse(state,{path:'/api/v1'+path,method,authorization:'Bearer fixture-'+name}).status>=400,`${name}: ${method} ${path}`);
  assert.equal(state.writes.size,0);
});
