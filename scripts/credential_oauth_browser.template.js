// Controlled HTTPS acceptance only. Generated metadata and passwords must never be committed.
async (page) => {
  const m = __CONTROLLED_FIXTURE_METADATA__;
  const check = (condition, message) => { if (!condition) throw new Error(message); };
  const serveConsoleAssets = context => context.route(url => url.origin === m.origin
      && (['/', '/login', '/platform/credentials'].includes(url.pathname) || /^\/assets\/[A-Za-z0-9_.-]+$/.test(url.pathname)), route => {
      const path = new URL(route.request().url()).pathname;
      const asset = path.startsWith('/assets/') ? path : '/index.html';
      return route.fulfill({path: m.consoleAssets + asset});
    });
  await page.goto(m.origin + '/actuator/health');
  const platformToken = await page.evaluate(async ({account,password}) => {
    const response = await fetch('/api/v1/auth/login', {method:'POST',headers:{'Content-Type':'application/json'},body:JSON.stringify({clientCode:'platform-admin-web',account,password})});
    const body = await response.json(); if (!response.ok || !body.data?.accessToken) throw new Error('synthetic fixture login failed'); return body.data.accessToken;
  }, m);
  const api = async (path, body) => page.evaluate(async ({path,body,token}) => {
    const response = await fetch(path,{method:body?'POST':'GET',headers:{Authorization:'Bearer '+token,...(body?{'Content-Type':'application/json'}:{})},...(body?{body:JSON.stringify(body)}:{})});
    const result = await response.json(); if(!response.ok) throw new Error('fixture API status '+response.status); return result.data;
  },{path,body,token:platformToken});
  const start = (id, version) => api('/api/v1/credential-oauth/connections/'+id+'/authorizations',{versionNo:String(version),scopes:['read'],audiences:[]});
  const poll = async (id, expected) => {
    for(let n=0;n<100;n++) {const value=await api('/api/v1/credential-oauth/authorizations/'+id); if(value.status===expected) return value; if(['FAILED','EXPIRED'].includes(value.status)&&value.status!==expected) throw new Error('unexpected '+value.status+' '+value.errorCode); await new Promise(r=>setTimeout(r,100));} throw new Error('authorization did not finish');
  };
  const query = await start(m.queryConnectionId,0);
  const queryCookie = (await page.context().cookies(m.origin)).find(c=>c.name==='__Host-credential-oauth-init-'+query.attemptId);
  check(queryCookie?.secure && queryCookie.httpOnly && queryCookie.sameSite==='Lax' && queryCookie.path==='/', 'initial Host cookie policy');
  check(!(await page.evaluate(()=>document.cookie)).includes('credential-oauth-init-'), 'initial proof exposed to JavaScript');
  const auth = await page.context().newPage();
  await auth.goto(query.authorizationUrl); await auth.waitForURL(m.origin+'/api/v1/credential-oauth/result');
  await poll(query.attemptId,'SUCCEEDED');
  check(!(await page.context().cookies(m.origin)).some(c=>c.name.endsWith('-'+query.attemptId)), 'query proof cookies not cleared');
  const form = await start(m.formConnectionId,0);
  await auth.goto(form.authorizationUrl);
  check(await auth.getByRole('button',{name:'Continue'}).count()===1, 'controlled form_post consent missing');
  const posted = auth.waitForRequest(r=>r.method()==='POST' && r.url().includes('/api/v1/credential-oauth/callback/'));
  await auth.getByRole('button',{name:'Continue'}).click();
  const formRequest = await posted; const headers = await formRequest.allHeaders();
  check(!(headers.cookie||'').includes('__Host-credential-oauth-init-'), 'cross-site form_post incorrectly carried a Lax initiation cookie');
  await auth.waitForURL(m.origin+'/api/v1/credential-oauth/result'); await poll(form.attemptId,'SUCCEEDED');
  check(!(await page.context().cookies(m.origin)).some(c=>c.name.endsWith('-'+form.attemptId)), 'form proof cookies not cleared');
  const race = await start(m.queryConnectionId,2);
  const other = await page.context().browser().newContext({ignoreHTTPSErrors:true});
  const victim = await other.newPage();
  let callbackUrl;
  await victim.route(url=>url.origin===m.issuer && url.pathname==='/authorize',async route=>{
    const response=await route.fetch({maxRedirects:0,url:route.request().url().replace('as.oauth.test','127.0.0.1')});
    callbackUrl=response.headers().location; await route.fulfill({status:200,contentType:'text/html',body:'Controlled authorization return paused'});
  });
  await victim.route(url=>url.origin===m.origin && url.pathname.includes('/credential-oauth/callback/'),async route=>{
    const response=await route.fetch({maxRedirects:0,url:route.request().url().replace('console.saasforge.test','127.0.0.1')}); await route.fulfill({response,status:200});
  });
  await victim.goto(race.authorizationUrl);
  check(callbackUrl,'controlled AS callback target missing');
  await victim.goto(callbackUrl);
  const candidate = (await other.cookies(m.origin)).find(c=>c.name==='__Host-credential-oauth-callback-'+race.attemptId);
  check(candidate?.httpOnly && candidate.secure, 'other browser did not receive candidate cookie');
  const completion = m.origin+'/api/v1/credential-oauth/authorizations/'+race.attemptId+'/complete';
  await auth.goto(completion); await auth.waitForURL(m.origin+'/api/v1/credential-oauth/result');
  const pending = await api('/api/v1/credential-oauth/authorizations/'+race.attemptId);
  check(pending.status==='CALLBACK_RECEIVED', 'original browser raced another browser callback');
  check((await page.context().cookies(m.origin)).some(c=>c.name==='__Host-credential-oauth-init-'+race.attemptId), 'unproven completion cleared initial cookie');

  await victim.goto(completion); await victim.waitForURL(m.origin+'/api/v1/credential-oauth/result');
  const failed = await poll(race.attemptId,'FAILED'); check(failed.errorCode==='OAUTH_BROWSER_MISMATCH','cross-browser callback was not denied');
  await other.close();

  const resourcePath = '/lifecycle/resource';
  const createProfile = async (code, authType, credentialId, oauthConnectionId) => {
    const profile = await api('/api/v1/http-endpoint-profiles', {
      profileCode: code, profileName: 'Controlled OAuth resource', baseUrl: m.issuer,
      allowedPathPatterns: [resourcePath], allowedMethods: ['GET'], allowedHeaderNames: [],
      allowPrivateNetwork: true, authType, credentialId,
      ...(oauthConnectionId ? {oauthConnectionId} : {}), scopes: ['read'], timeoutSeconds: 10
    });
    return profile.id;
  };
  let invocationNumber = 0;
  const invoke = async (profileId, expected) => {
    const submitted = await api('/api/v1/http-endpoint-profiles/'+profileId+'/async-invocations',
      {path: resourcePath, method: 'GET', idempotencyKey: 'oauth-browser-'+m.lifecycle.connectionId+'-'+(++invocationNumber)});
    for (let n = 0; n < 100; n++) {
      const job = await api('/api/v1/async-jobs/'+submitted.jobId);
      if (['SUCCEEDED','FAILED','CANCELLED','TIMEOUT'].includes(job.status)) {
        check(job.status===expected, 'protected HTTP Job ended '+job.status+' '+job.lastError);
        check(job.triggerMode==='THREAD' && job.attempts===1, 'protected HTTP Job was not immediate THREAD execution');
        if (expected==='SUCCEEDED') check(job.resultPayload?.statusCode===204, 'protected resource did not return 204');
        return;
      }
      await new Promise(r=>setTimeout(r,100));
    }
    throw new Error('protected HTTP Job did not finish');
  };
  const clientCredentialModes = {};
  for (const [code, credentialId] of Object.entries(m.lifecycle.clients)) {
    const profile = await createProfile(code, 'OAUTH2_CLIENT_CREDENTIALS', credentialId);
    await invoke(profile, 'SUCCEEDED');
    clientCredentialModes[code] = 204;
  }

  const connection = async () => {
    const connections = await api('/api/v1/credentials/'+m.lifecycle.credentialId+'/oauth-connections');
    const value = connections.find(entry=>entry.id===m.lifecycle.connectionId);
    check(value, 'controlled authorization connection missing');
    return value;
  };
  const authorize = async () => {
    const current = await connection();
    const attempt = await start(current.id, current.versionNo);
    await auth.goto(attempt.authorizationUrl);
    await auth.waitForURL(m.origin+'/api/v1/credential-oauth/result');
    await poll(attempt.attemptId,'SUCCEEDED');
    check((await connection()).status==='READY','authorization did not produce READY');
  };
  const waitForExpiry = () => new Promise(r=>setTimeout(r, (m.tokenTtlSeconds+1)*1000));
  const latestScan = async () => {
    const scans = await api('/api/v1/scheduled-tasks/triggers?scheduleId='+m.scannerId+'&status=SUCCEEDED&pageNo=1&pageSize=20');
    return scans.items.find(item=>item.executionScope==='PLATFORM' && item.triggerType==='FIXED_DELAY')?.id;
  };

  if (m.consoleAssets) {
    const credential = await api('/api/v1/credentials/' + m.lifecycle.credentialId);
    const context = await page.context().browser().newContext({ignoreHTTPSErrors: true});
    await serveConsoleAssets(context);
    const consolePage = await context.newPage();
    await consolePage.goto(m.origin + '/platform/credentials?tab=tenant');
    const account = consolePage.getByLabel('账号', {exact: true});
    await account.fill(m.account);
    await consolePage.getByLabel('密码', {exact: true}).fill(m.password);
    await consolePage.getByRole('button', {name: /^登\s*录$/}).click();
    await consolePage.waitForURL(url => url.pathname !== '/login');
    await consolePage.goto(m.origin + '/platform/credentials?tab=tenant');
    const credentialRow = consolePage.getByRole('row').filter({has: consolePage.getByRole('cell', {name: credential.code, exact: true})});
    await credentialRow.getByRole('button', {name: credential.name, exact: true}).click();
    await consolePage.getByRole('tab', {name: 'OAuth2', exact: true}).click();
    await consolePage.getByRole('tab', {name: '授权连接', exact: true}).click();
    const connectionRow = consolePage.getByRole('row').filter({has: consolePage.getByRole('cell', {name: 'browser-lifecycle', exact: true})});
    const authorizeButton = connectionRow.getByRole('button', {name: '开始授权', exact: true});
    await authorizeButton.waitFor();
    const newPage = context.waitForEvent('page', {timeout: 5000}).catch(() => undefined);
    await authorizeButton.click();
    const link = consolePage.getByRole('link', {name: '打开授权页面', exact: true});
    await link.waitFor();
    const popup = await newPage ?? await Promise.all([context.waitForEvent('page'), link.click()]).then(([opened]) => opened);
    await popup.waitForURL(m.origin + '/api/v1/credential-oauth/result');
    await connectionRow.getByText('可用', {exact: true}).waitFor();
    check((await connection()).status === 'READY', 'console and connection status disagree');
    await context.close();
  } else {
    await authorize();
  }
  const lifecycleProfile = await createProfile('browser-lifecycle', 'OAUTH2_AUTHORIZATION_CODE',
    m.lifecycle.credentialId, m.lifecycle.connectionId);
  await invoke(lifecycleProfile, 'SUCCEEDED');
  await waitForExpiry();
  await invoke(lifecycleProfile, 'SUCCEEDED');
  await waitForExpiry();
  await invoke(lifecycleProfile, 'FAILED');
  check((await connection()).status==='REAUTH_REQUIRED','lost refresh did not require reauthorization');
  const priorScan = await latestScan();
  check(priorScan, 'unified scanner has no successful trigger history');
  const scanDeadline = Date.now()+65000;
  let recovered = false;
  while (Date.now()<scanDeadline) {
    const latest = await latestScan();
    if (latest && latest!==priorScan) { recovered = true; break; }
    await new Promise(r=>setTimeout(r,500));
  }
  check(recovered, 'unified scanner did not complete after the lost refresh');
  await invoke(lifecycleProfile, 'FAILED');
  check((await connection()).status==='REAUTH_REQUIRED','scanner replayed an unknown refresh');
  await authorize();
  await invoke(lifecycleProfile, 'SUCCEEDED');
  const current = await connection();
  const revoke = await api('/api/v1/credential-oauth/connections/'+current.id+'/revoke',
    {versionNo: String(current.versionNo), requestRemote: true});
  check(revoke.remoteOperationId, 'controlled remote revocation was not submitted');
  check((await connection()).status==='REVOKED','local revocation did not complete');
  await invoke(lifecycleProfile, 'FAILED');

  await auth.screenshot({path:'output/playwright/credential-oauth/result.png'}); await auth.close();
  return {consoleAuthorization:Boolean(m.consoleAssets),query:'SUCCEEDED',formPost:'SUCCEEDED',crossSitePostInitialCookie:false,
    originalInitiatorRace:'DENIED_WITHOUT_COOKIE_CLEAR',otherBrowser:'FAILED_BROWSER_MISMATCH',
    clientCredentialModes,protectedResource:204,refreshAfterExpiry:204,refreshLoss:'REAUTH_REQUIRED',
    unifiedScannerCompleted:true,reauthorizedResource:204,revokedResource:'DENIED'};
}
