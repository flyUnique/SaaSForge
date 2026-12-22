#!/usr/bin/env node
// Isolated UI acceptance fixture. Never proxies to a real backend or reads credentials.
import { createServer } from 'node:http';
import { readFileSync, appendFileSync } from 'node:fs';
import { fileURLToPath } from 'node:url';
import { resolve, dirname } from 'node:path';
import { workflowFixtureAnalysis } from './create-frontend-rollout-fixtures.mjs';

const root=resolve(dirname(fileURLToPath(import.meta.url)),'..');
const resources=JSON.parse(readFileSync(resolve(root,'scripts/tests/fixtures/frontend-rollout/resources.json'),'utf8'));
const menu=JSON.parse(readFileSync(resolve(root,'packages/platform-console/src/iam/console-menus.json'),'utf8'));
const permissionCodes=[...new Set([...JSON.stringify(menu).match(/\b[a-z][a-z-]*(?::[a-z][a-z-]*){2,}\b/g),
  'metadata-release:binding:read','metadata-release:binding:write','metadata-release:application:read','metadata-release:application:apply','metadata-release:application:revert'])];
export const dynamicEntries=[
  ['/platform/workflow-runs/:runId/runtime','/platform/workflow-runs/9201/runtime'],
  ['/platform/workflow-templates/:flowCode/versions/:version/designer','/platform/workflow-templates/designer-e2e/versions/1/designer?metadataScope=APP'],
  ['/platform/agents/:definitionId/studio','/platform/agents/1001/studio'],
  ['/platform/bi/datasets/:datasetId','/platform/bi/datasets/201'],
  ['/platform/bi/semantics/dimensions/:dimensionId','/platform/bi/semantics/dimensions/211'],
  ['/platform/bi/semantics/metrics/:metricId','/platform/bi/semantics/metrics/221'],
  ['/platform/bi/charts/:chartId','/platform/bi/charts/231'],
  ['/platform/bi/dashboards/:dashboardId/designer','/platform/bi/dashboards/241/designer'],
  ['/platform/metadata-releases/installations/:installationId','/platform/metadata-releases/installations/701'],
  ['/platform/reports/:reportId/designer','/platform/reports/101/designer'],
  ['/platform/reports/:reportCode/published-designer','/platform/reports/monthly-sales/published-designer'],
  ['/platform/reports/snapshots/:snapshotId/viewer','/platform/reports/snapshots/401/viewer'],
  ['/platform/reports/:reportCode/viewer','/platform/reports/monthly-sales/viewer'],
  ['/share/bi/dashboard/:shareToken','/share/bi/dashboard/fixture-dashboard'],
  ['/share/reports/:token','/share/reports/fixture-report'],
  ['/dashboard/:dashboardCode','/dashboard/SALES'],
  ['/platform/file-parsing/profiles/:profileId','/platform/file-parsing/profiles/501'],
  ['/platform/file-parsing/profiles/:profileId/editor','/platform/file-parsing/profiles/501/editor'],
  ['/platform/bi/data-exchange/sources/:dataSourceId','/platform/bi/data-exchange/sources/9111'],
  ['/platform/bi/data-exchange/queries/:queryId','/platform/bi/data-exchange/queries/9131?code=fixture_summary&scope=TENANT'],
  ['/platform/bi/data-exchange/templates/:templateId','/platform/bi/data-exchange/templates/9151']
].map(([pattern,path])=>({pattern,path}));

const page=items=>({items,total:String(items.length),pageNo:1,pageSize:20,totalPages:items.length?'1':'0',hasNext:false});
const identities=['editor','readonly','denied','other','writer'];
const success=data=>({status:200,data});
const fail=(status,code,message)=>({status,code,message});
export function createFixtureState(){return {requests:[],writes:new Map(),versions:new Map()};}
function identity(name){
  const other=name==='other';
  return {name,app:{appId:other?'20':'10',appCode:other?'fixture-other':'fixture',appName:other?'受控应用B':'受控应用A',appVersion:'0'},
    tenant:{tenantId:other?'202':'101',tenantCode:other?'fixture-b':'fixture-a',tenantType:'ADMIN',tenantName:other?'受控租户B':'受控租户A',tenantVersion:'0'},
    principal:{principalType:'SYS_USER',principalId:other?'1002':'1001',displayName:'受控身份 · '+name,userType:'INTERNAL'},
    roleCodes:[],permissionCodes:name==='denied'?[]:name==='readonly'?permissionCodes.filter(p=>/:(read|view|runtime-read)$/.test(p)):name==='writer'?permissionCodes.filter(p=>!p.endsWith(':publish')):permissionCodes,
    dataScopes:[],primaryOrgId:null,orgIds:[],positionIds:[],traceId:null,authMethod:'BEARER'};
}
function scoped(value,who){return JSON.parse(JSON.stringify(value,(key,item)=>{
  if(item!=null&&key==='tenantId')return who.tenant.tenantId;
  if(item!=null&&(key==='sourceAppId'||key==='appId'))return who.app.appId;
  return typeof item==='string'&&['name','title','flowName','dashboardName'].includes(key)?`${who.name==='other'?'B':'A'} · ${item}`:item;
}));}
function dashboardVersion(){return {versionId:'241',dashboardId:'141',revisionNo:1,status:'DRAFT',title:'验收看板',gridColumns:12,rowHeight:32,gridGap:8,
  rendererType:'GRID',rendererConfig:{},widgets:[{widgetKey:'w1',chartVersionId:'231',x:0,y:0,w:6,h:4,minW:3,minH:2,titleOverride:'图表'}],filters:[],filterBindings:[],versionNo:'3'};}
function dashboardDefinition(){const {layout,renderer,...rest}=resources.dashboardDefinition;return {...rest,gridColumns:layout.gridColumns,rowHeight:layout.rowHeight,gridGap:layout.gridGap,
  rendererSpec:{rendererType:'GRID',rendererKey:null,rendererConfigPayload:'{}'}};}
function reportSummary(){return {id:'101',code:'monthly-sales',name:'月度销售报表',enabled:true,currentDraftVersionId:'201',currentPublishedVersionId:'202',versionNo:'3',createdAt:'2026-08-22T00:00:00Z',updatedAt:'2026-08-23T00:00:00Z'};}
function dashboardResult(){return {dashboardVersionId:'801',revisionNo:3,widgets:['w1','w2'].map(widgetKey=>({widgetKey,status:'SUCCESS',cacheHit:false,refreshedAt:'2026-11-08T00:00:00Z',data:{columns:[],categories:[],series:[],rows:[],metrics:{value:12}}})),requestedAt:'2026-11-08T00:00:00Z',completedAt:'2026-11-08T00:00:00Z',traceId:'controlled-fixture'};}

const summaries={datasets:resources.dataset,dimensions:{dimensionId:'111',datasetId:'101',code:'region',name:'地区',enabled:true,currentPublishedVersionId:'211',versionNo:'3'},metrics:{metricId:'121',datasetId:'101',code:'amount',name:'金额',enabled:true,currentPublishedVersionId:'221',versionNo:'3'},charts:{chartId:'131',code:'sales',name:'销售图表',enabled:true,currentPublishedVersionId:'231',versionNo:'3'},dashboards:{dashboardId:'141',code:'SALES',name:'验收看板',enabled:true,currentPublishedVersionId:'241',isDefault:true,displayOrder:0,versionNo:'3'}};
const versions={'dataset-versions':resources.datasetVersion,'dimension-versions':resources.dimensionVersion,'metric-versions':resources.metricVersion,'chart-versions':resources.chartVersion,'dashboard-versions':dashboardVersion()};

// Native read contracts only; these objects never authorize an external execution or publish.
const profileStages=['INPUT_VALIDATE','EXTRACT','BUSINESS_VALIDATE','BUILD_CANDIDATE'];
const profileCatalog={businessHandlers:[{handlerCode:'documents'}],contentTypes:['application/pdf'],routePolicies:[{policyCode:'local-only-v1'}],
  processors:profileStages.map(stageCode=>({stageCode,processorCode:'registered.'+stageCode,processorVersion:'1',allowedTargets:['IN_PROCESS'],safeParameterSchema:{type:'object'},skippable:false}))};
function profileVersion(profileVersionId,versionNo,status,maxPages){return {profileVersionId,profileId:'501',profileCode:'documents',versionNo,businessHandlerCode:'documents',status,
  inputPolicy:{allowedContentTypes:['application/pdf'],maxBytes:'10485760',maxPages,maxPixelsPerPage:'24000000'},
  stageConfig:profileStages.map(stageCode=>({stageCode,processorCode:'registered.'+stageCode,processorVersion:'1',routePolicyCode:'local-only-v1',weight:25,skipped:false,safeParameters:{}})),
  outputSchema:{type:'object',additionalProperties:false,properties:{documentType:{type:'string'},amount:{type:'number'}}},qualityPolicy:{minQualityScore:80},reviewPolicy:{required:true},retentionPolicy:{intermediateDays:7},contentHash:'a'.repeat(64),rowVersionNo:'9007199254740993'};}
const profileSummary={profileId:'501',profileCode:'documents',displayName:'受控文档配置',businessHandlerCode:'documents',status:'ACTIVE',rowVersionNo:'9007199254740995',currentVersionId:'601',summaryColumns:[]};
const profilePublished=profileVersion('601',1,'PUBLISHED',11),profileDraft=profileVersion('602',2,'DRAFT',20);
const profileDetail={...profileSummary,currentVersion:profilePublished,draftVersion:profileDraft,versions:[profilePublished,profileDraft]};
const exchangeSource={id:'9111',dataSourceCode:'FIXTURE_REPORTING',metadataScope:'APP',currentPublishedVersionId:'9112',enabled:true};
const exchangeSourceVersion={resourceType:'DATA_SOURCE',resourceId:'9111',versionId:'9112',versionNo:1,source:'ONLINE',status:'PUBLISHED',contentDigest:'b'.repeat(64),credentialsConfigured:true,
  databaseType:'POSTGRESQL',credentialMode:'CONFIG_REF',configRef:'saasforge.data-exchange.sources.controlled-fixture',connectionConfig:{},
  resourcePolicy:{schemas:['public'],tables:['public.fact'],views:[],functions:['sum','count']},tenantIsolationMode:'SQL_GUARD'};
const exchangeQuery={id:'9131',queryCode:'fixture_summary',metadataScope:'TENANT',tenantId:'101',currentPublishedVersionId:'9132',enabled:true};
const exchangeQueryVersion={resourceType:'QUERY',resourceId:'9131',versionId:'9132',versionNo:1,source:'ONLINE',status:'PUBLISHED',contentDigest:'c'.repeat(64),
  sql:'SELECT amount FROM public.fact f WHERE f.tenant_id = :__tenantId AND :__allScope = true',dataScope:'TENANT',dataSourceId:'9111',dataSourceVersionId:'9112',
  parameterSchema:{type:'object',properties:{year:{type:'integer'}},required:[]},outputSchema:[{name:'amount',type:'DECIMAL',sensitive:false}],maxRows:1000,queryTimeoutSeconds:15,
  securityScopeContract:{resourceCode:'bi:dataset',contractVersion:1,enforcementMode:'SQL_GUARD',supportedDataScopeTypes:['ALL'],protectedRelationsOrViews:['public.fact'],requiredSessionKeys:[],guardProfileCode:'first-phase-v1'}};
const exchangeTemplate={id:'9151',templateCode:'fixture_export_rows',direction:'EXPORT',metadataScope:'APP',currentPublishedVersionId:'9152',enabled:true};
const exchangeTemplateVersion={versionId:'9152',resourceId:'9151',versionNo:1,source:'ONLINE',status:'PUBLISHED',contentDigest:'d'.repeat(64),processingMode:'DIRECT_WRITE',queryVersionId:'9132',definition:{},maxRows:1000,timeoutSeconds:60};
function workspacePage(items,url){
  const pageNo=Number(url.searchParams.get('pageNo')??1),pageSize=Number(url.searchParams.get('pageSize')??20);
  if(!Number.isSafeInteger(pageNo)||pageNo<1||!Number.isSafeInteger(pageSize)||pageSize<1||pageSize>100)return undefined;
  const keyword=(url.searchParams.get('keyword')??'').trim().toLowerCase(),enabled=url.searchParams.get('enabled');
  const matching=items.filter(item=>(!keyword||(item.dataSourceCode??item.queryCode??item.templateCode??'').toLowerCase().includes(keyword))&&(enabled===null||String(item.enabled)===enabled));
  return {items:matching.slice((pageNo-1)*pageSize,pageNo*pageSize),total:String(matching.length),pageNo,pageSize,totalPages:String(Math.ceil(matching.length/pageSize)),hasNext:pageNo*pageSize<matching.length};
}

// Every supported method is explicit: reads must never impersonate an unimplemented write.
const routeMethods=new Map();
function register(method,paths){for(const path of paths)routeMethods.set(path,[...(routeMethods.get(path)??[]),method]);}
register('GET',[
  '/auth/bootstrap','/auth/me','/auth/tenants','/installed-resources','/agents','/agent-capabilities','/agents/1001',
  ...['','/draft','/resources','/versions','/schedules'].map(tail=>'/agent-definitions/1001/studio'+tail),
  ...['','/template','/nodes/9301/form','/runtime','/runtime/summary','/runtime/events'].map(tail=>'/workflows/runs/9201'+tail),
  '/workflow/templates/designer-e2e/versions/1','/workflows/designer/catalog','/bi/published-query-catalog',
  '/bi/dashboards/SALES/published','/bi/dashboards/published',
  '/reports','/reports/101','/reports/101/draft','/reports/101/versions','/reports/101/versions/201',
  '/reports/by-code/monthly-sales/published','/reports/by-code/monthly-sales/runtime-definition',
  '/reports/catalog/datasets','/reports/catalog/renderers','/report-snapshots/401','/report-snapshots/401/viewer',
  ...['','/activation-context','/bindings','/applications'].map(tail=>'/metadata-releases/installations/701'+tail),
  '/async-jobs',
  '/file-parsing/catalog','/file-parsing/profiles','/file-parsing/profiles/documents',
  '/data-exchange/data-source-config-refs','/data-exchange/data-sources','/data-exchange/data-sources/9111','/data-exchange/data-source-versions/9112',
  '/data-exchange/queries','/data-exchange/queries/management','/data-exchange/queries/9131/open-version','/data-exchange/query-versions/9132',
  '/data-exchange/templates','/data-exchange/templates/9151','/data-exchange/templates/9151/versions','/data-exchange/template-versions/9152',
  '/report-shares/fixture-report','/report-shares/fixture-report/viewer',
  ...['slots','regions'].flatMap(kind=>Object.keys(kind==='slots'?resources.reportSnapshot.manifest.slotSchemas:resources.reportSnapshot.manifest.repeatRegionRowCounts)
    .flatMap(key=>[`/report-snapshots/401/${kind}/${key}`,`/report-shares/fixture-report/${kind}/${key}`])),
  ...['fixture-dashboard','fixture-dashboard-b'].map(token=>`/public/share-links/${token}/bi-dashboard`)
]);
register('POST',[
  '/auth/login','/auth/logout','/workflows/designer/analysis','/bi/dataset-versions/201/preview',
  '/bi/dashboards/SALES/query','/bi/dashboards/SALES/share-links','/metadata-releases/installations/701/application-previews',
  ...['fixture-dashboard','fixture-dashboard-b'].map(token=>`/public/share-links/${token}/bi-dashboard/query`)
]);
for(const [kind,summary] of Object.entries(summaries)){
  const id=summary[kind.slice(0,-1)+'Id'];
  register('GET',[`/bi/${kind}`,`/bi/${kind}/${id}`,`/bi/${kind}/${id}/versions`]);
}
for(const [kind,version] of Object.entries(versions)){
  const path=`/bi/${kind}/${version.versionId}`;
  register('GET',[path]);register('PUT',[path]);
}

export function fixtureResponse(state,{path,method='GET',authorization='',body={}}){
  const url=new URL(path,'http://fixture.local'),p=url.pathname.replace(/^\/api\/v1/,'');
  const name=authorization.replace(/^Bearer fixture-/,''),who=identities.includes(name)?identity(name):undefined;
  state.requests.push({method,path:url.pathname,query:url.search,identity:who?.name??'anonymous',appId:who?.app.appId,tenantId:who?.tenant.tenantId});
  const methods=routeMethods.get(p);
  if(!methods)return fail(p.startsWith('/public/share-links/')||p.startsWith('/report-shares/')?404:501,'UNHANDLED_FIXTURE_REQUEST',`未登记的受控请求：${method} ${p}`);
  if(!methods.includes(method))return fail(405,'METHOD_NOT_ALLOWED',`未登记的受控方法：${method} ${p}`);
  if(p==='/auth/bootstrap')return success({externalLoginProviders:[]});
  if(p==='/auth/login'&&method==='POST'){
    if(!identities.includes(body.account)||body.password!=='fixture')return fail(401,'BAD_CREDENTIALS','受控测试账号无效');
    return success({status:'AUTHENTICATED',tokenType:'Bearer',accessToken:'fixture-'+body.account,refreshToken:'fixture-refresh-'+body.account,accessTokenExpiresAt:'2099-01-01T00:00:00Z',refreshTokenExpiresAt:'2099-02-01T00:00:00Z',sessionId:body.account==='other'?'9002':'9001'});
  }
  if(p==='/auth/logout')return success(null);
  if(p.startsWith('/public/share-links/')){
    if(!/^\/public\/share-links\/fixture-dashboard(?:-b)?\/bi-dashboard(?:\/query)?$/.test(p))return fail(404,'NOT_FOUND','分享已过期或不可用');
    const value=method==='POST'?dashboardResult():dashboardDefinition();
    return success(p.includes('fixture-dashboard-b')?scoped(value,identity('other')):value);
  }
  if(p.startsWith('/report-shares/')){
    if(!/^\/report-shares\/fixture-report(?:\/viewer|\/(?:slots|regions)\/[a-z_]+)?$/.test(p))return fail(404,'NOT_FOUND','分享已过期或不可用');
    return success(/\/(slots|regions)\//.test(p)?page([]):resources.reportSnapshot);
  }
  if(!who)return fail(401,'UNAUTHORIZED','需要受控测试登录');
  if(p==='/auth/me')return success(who);
  if(p==='/auth/tenants')return success([who.tenant]);
  if((p.startsWith('/bi/')||p.startsWith('/file-parsing/')||p.startsWith('/data-exchange/'))&&(body.appId||body.tenantId||url.searchParams.has('appId')||url.searchParams.has('tenantId')))return fail(400,'SCOPE_OVERRIDE_REJECTED','作用域不能由客户端覆盖');
  if(who.name==='denied')return fail(403,'FORBIDDEN','当前身份没有访问权限');
  const readQuery = p==='/bi/dashboards/SALES/query'||p==='/bi/dataset-versions/201/preview'||p==='/bi/dashboards/SALES/share-links';
  if(!['GET','HEAD'].includes(method)&&who.name==='readonly'&&!readQuery)return fail(403,'FORBIDDEN','当前身份没有执行权限');
  if(who.name==='writer'&&p.endsWith('/publish'))return fail(403,'FORBIDDEN','当前身份没有发布权限');
  const fixture=value=>success(scoped(value,who));
  if(p.startsWith('/file-parsing/')){
    if(!who.permissionCodes.includes('file-parsing:profile:read'))return fail(403,'FORBIDDEN','当前身份没有配置读取权限');
    if(p==='/file-parsing/catalog')return fixture(profileCatalog);
    if(p==='/file-parsing/profiles')return fixture([profileSummary]);
    if(p==='/file-parsing/profiles/documents')return fixture(profileDetail);
  }
  if(p.startsWith('/data-exchange/')){
    const permission=p.includes('/queries/management')||p.endsWith('/open-version')?'data-exchange:query:approve':
      p.includes('/data-source')?'data-exchange:data-source:read':p.includes('/quer')?'data-exchange:query:read':'data-exchange:template:read';
    if(!who.permissionCodes.includes(permission))return fail(403,'FORBIDDEN','当前身份没有资源读取权限');
    if(p==='/data-exchange/data-source-config-refs')return success([{databaseType:'POSTGRESQL',label:'受控服务端配置引用',configRef:exchangeSourceVersion.configRef,current:true}]);
    if(p==='/data-exchange/data-sources/9111')return fixture(exchangeSource);
    if(p==='/data-exchange/data-source-versions/9112')return fixture(exchangeSourceVersion);
    if(p==='/data-exchange/query-versions/9132')return fixture(exchangeQueryVersion);
    if(p==='/data-exchange/queries/9131/open-version')return success({versionId:null});
    if(p==='/data-exchange/templates/9151')return fixture(exchangeTemplate);
    if(p==='/data-exchange/template-versions/9152')return fixture(exchangeTemplateVersion);
    const items=p==='/data-exchange/data-sources'?[exchangeSource]:p==='/data-exchange/queries'||p==='/data-exchange/queries/management'?[exchangeQuery]:p==='/data-exchange/templates'?[exchangeTemplate]:p==='/data-exchange/templates/9151/versions'?[exchangeTemplateVersion]:undefined;
    if(items){const result=workspacePage(items,url);return result?fixture(result):fail(400,'INVALID_PAGE_QUERY','受控分页参数无效');}
  }
  if(p==='/installed-resources')return success([]);
  if(p==='/agents')return fixture({items:[resources.agentDefinition]});
  if(p==='/agent-capabilities')return success({items:[]});
  if(p==='/agents/1001')return fixture({definition:resources.agentDefinition,releases:[],aliases:[]});
  if(p==='/agent-definitions/1001/studio')return fixture({studioAvailable:true,previewAvailable:true,definition:resources.agentDefinition,draft:{persisted:true,draftId:'1003',safeSummary:{},versionNo:'1'},permissions:{canManage:who.name!=='readonly',canPreview:who.name!=='readonly',canPublish:who.name!=='readonly'&&who.name!=='writer'}});
  if(p==='/agent-definitions/1001/studio/draft')return fixture({draftId:'1003',definitionId:'1001',metadataScope:'APP',persisted:true,content:{...resources.agentContent,allowedAuthenticationMethods:['BEARER'],minimumRiskLevel:'READ_ONLY'},versionNo:'1'});
  if(p==='/agent-definitions/1001/studio/resources')return success({models:[],capabilities:[],skills:[],boundSkills:[],nextCapabilityVersionId:null,nextSkillDefinitionId:null});
  if(p==='/agent-definitions/1001/studio/versions')return success({releases:[],aliases:[]});
  if(p==='/agent-definitions/1001/studio/schedules')return success([]);
  if(p==='/workflows/runs/9201/template'){
    const template=structuredClone(resources.workflowTemplate),start=template.nodes[0],end=template.nodes[1];
    const form={...start,nodeKey:'collect',nodeName:'填写材料',nodeType:'FORM',viewCode:'collect',sortNo:15,extension:{ports:[{portKey:'in',label:'输入',direction:'input'},{portKey:'success',label:'成功',direction:'output'}]}};
    return fixture({...template,flowCode:resources.workflow.run.flowCode,version:resources.workflow.run.flowVersion,status:'PUBLISHED',nodes:[start,form,end]});
  }
  if(p==='/workflows/runs/9201/nodes/9301/form')return fixture({runId:'9201',nodeRunId:'9301',nodeKey:'collect',nodeName:'填写材料',nodeType:'FORM',status:'READY',viewCode:'collect',actionSchema:{},inputRefs:{},versionNo:1,allowedPorts:['success'],allowedActions:who.name==='readonly'?['VIEW']:['VIEW','SAVE_DRAFT','SUBMIT'],draftPayload:{name:''},formConfig:{fields:[{key:'name',label:'公司名称',type:'TEXT',required:true}]}});
  if(/^\/workflows\/runs\/9201(?:\/runtime(?:\/summary)?)?$/.test(p))return fixture(resources.workflow);
  if(p==='/workflows/runs/9201/runtime/events')return fixture({events:resources.workflow.events,nextSequence:'1',hasMore:false});
  if(p==='/workflow/templates/designer-e2e/versions/1')return fixture(resources.workflowTemplate);
  if(p==='/workflows/designer/catalog')return success(resources.workflowCatalog);
  if(p==='/workflows/designer/analysis')return success(workflowFixtureAnalysis(body));
  if(p==='/bi/published-query-catalog')return fixture([resources.query]);
  if(p==='/bi/dataset-versions/201/preview')return success({columns:['amount'],rows:[{values:{amount:{type:'DECIMAL',value:12}}}],refreshedAt:'2026-11-08T00:00:00Z'});
  for(const [kind,summary] of Object.entries(summaries)){
    if(p==='/bi/'+kind)return fixture(page([summary]));
    const id=Object.entries(summary).find(([key])=>key===kind.slice(0,-1)+'Id')?.[1];
    if(p==='/bi/'+kind+'/'+id)return fixture(summary);
    if(p==='/bi/'+kind+'/'+id+'/versions')return fixture(page([Object.values(versions).find(v=>v[kind.slice(0,-1)+'Id']===id)]));
  }
  for(const [kind,version] of Object.entries(versions))if(p===`/bi/${kind}/${version.versionId}`){
    if(method==='GET')return fixture(state.versions.get(who.name+p)??version);
    const count=(state.writes.get(who.name+p)??0)+1;state.writes.set(who.name+p,count);
    if(count===1)return fail(503,'FIXTURE_SAVE_UNAVAILABLE','受控保存暂时失败，输入仍保留，可手动重试');
    const saved={...version,...body,versionNo:String(Number(version.versionNo)+count)};delete saved.expectedVersionNo;
    state.versions.set(who.name+p,saved);return fixture(saved);
  }
  if(p==='/bi/dashboards/SALES/published')return fixture(dashboardDefinition());
  if(p==='/bi/dashboards/published')return fixture([dashboardDefinition()]);
  if(p==='/bi/dashboards/SALES/query')return fixture(dashboardResult());
  if(p==='/bi/dashboards/SALES/share-links')return success({shareLinkId:'711',shareToken:who.name==='other'?'fixture-dashboard-b':'fixture-dashboard',scenario:'BI_DASHBOARD_VIEW',resourceType:'BI_DASHBOARD',resourceCode:'SALES',resourceVersionId:'801',resourceRevision:3,expiresAt:'2099-01-01T00:00:00Z'});
  if(p==='/reports/101')return fixture(reportSummary());
  if(p==='/reports')return fixture(page([reportSummary()]));
  if(p==='/reports/101/draft'||p==='/reports/101/versions/201')return fixture(resources.reportVersion);
  if(p==='/reports/101/versions')return fixture(page([resources.reportVersion,{...resources.reportVersion,id:'202',status:'PUBLISHED'}]));
  if(p==='/reports/by-code/monthly-sales/published')return fixture({...resources.reportVersion,id:'202',status:'PUBLISHED'});
  if(p==='/reports/by-code/monthly-sales/runtime-definition')return fixture({version:{...resources.reportVersion,id:'202',status:'PUBLISHED'},managed:false});
  if(p==='/reports/catalog/datasets')return success(page([]));
  if(p==='/reports/catalog/renderers')return success([]);
  if(/^\/report-snapshots\/401(?:\/viewer)?$/.test(p))return fixture(resources.reportSnapshot);
  if(/^\/report-snapshots\/401\/(slots|regions)\/[^/]+$/.test(p))return success(page([]));
  if(p==='/metadata-releases/installations/701')return fixture(resources.installation);
  if(p==='/metadata-releases/installations/701/activation-context')return fixture({...resources.installationContext,releaseCompleted:false,routes:[],roots:[]});
  if(p==='/metadata-releases/installations/701/bindings')return success([]);
  if(p==='/metadata-releases/installations/701/applications')return success({items:[],total:'0',pageNo:1,pageSize:10});
  if(p==='/metadata-releases/installations/701/application-previews')return success({schemaVersion:2,previewId:'711',installationId:'701',operation:'APPLY',digest:'a'.repeat(64),expiresAt:'2099-01-01T00:00:00Z',items:[],reverts:[],routeVersions:[]});
  if(p==='/async-jobs')return success(page([]));
  return fail(501,'UNHANDLED_FIXTURE_REQUEST',`未登记的受控请求：${method} ${p}`);
}

if(process.argv[1]&&resolve(process.argv[1])===fileURLToPath(import.meta.url)){
  const state=createFixtureState();const port=Number(process.env.FRONTEND_FIXTURE_PORT??19086);
  createServer(async(req,res)=>{
    let raw='';for await(const part of req){raw+=part;if(raw.length>2_000_000){res.writeHead(413);res.end();return;}}
    let body;try{body=raw?JSON.parse(raw):{};}catch{res.writeHead(400);res.end();return;}
    const result=fixtureResponse(state,{path:req.url,method:req.method,authorization:req.headers.authorization,body});
    const last=state.requests.at(-1);appendFileSync('/tmp/saasforge-dynamic-fixture-requests.jsonl',JSON.stringify({...last,status:result.status})+'\n');
    res.writeHead(result.status,{'content-type':'application/json','cache-control':'no-store'});
    res.end(JSON.stringify(result.status<400?{success:true,data:result.data}:{success:false,code:result.code,message:result.message}));
  }).listen(port,'127.0.0.1',()=>console.log(`Controlled UI fixture API on127.0.0.1:${port}; no real backend connection.`));
}
