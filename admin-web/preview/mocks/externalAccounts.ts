import type { Credential } from '../../../packages/platform-console/src/entities/credential/types';
import { externalCredentialKinds } from '../../../packages/platform-console/src/entities/external-automation/credentialKinds';
import type { Enqueue } from './operations';
import { requireActiveCredential, type createVisibleBindings } from './credentialBindings';
import {
  advance,
  matchesFields,
  MockFailure,
  pageOf,
  recentlyUpdatedFirst,
  record,
  type DemoRequest,
  type Fields
} from './runtime';

const now = () => new Date().toISOString();

function checkSiteProfile(value: unknown) {
  if (value === null || typeof value !== 'object') return;
  for (const [key, item] of Object.entries(value)) {
    if (
      /password|secret|token|cookie|credential|certificate|privatekey|apikey|otp|verificationcode/i.test(
        key.replace(/[^a-z0-9]/gi, '')
      )
    ) {
      throw new MockFailure('站点配置参数不得包含敏感字段', 400, 'EXTERNAL_SITE_PROFILE_SENSITIVE_FIELD');
    }
    checkSiteProfile(item);
  }
}

export function createExternalAccounts(
  credentials: Credential[],
  enqueue: Enqueue,
  requireConnection: (credentialId: string, connectionId: unknown) => void,
  bindings: ReturnType<typeof createVisibleBindings>
) {
  function bind(accountId: string, credentialId: string) {
    return bindings.bind({
      credentialId,
      consumer: { type: 'EXTERNAL_SITE_ACCOUNT', id: accountId },
      purpose: 'EXTERNAL_LOGIN'
    }).id;
  }
  function requireCredential(input: Fields, mode: unknown = input.authMode) {
    const credential = requireActiveCredential(credentials, input.credentialId);
    if (
      !externalCredentialKinds(mode).includes(credential.kind) ||
      (credential.kind !== 'OAUTH2_CLIENT' && input.oauthConnectionId != null)
    ) {
      throw new MockFailure('凭据类型或授权连接与认证方式不匹配', 403, 'CREDENTIAL_KIND_MISMATCH');
    }
    if (credential.kind === 'OAUTH2_CLIENT') requireConnection(credential.id, input.oauthConnectionId);
    return credential;
  }
  let next = 7000;
  const accounts: Fields[] = [
    ['采购门户', 'procurement', 'PASSWORD'],
    ['协作站点', 'workspace', 'MFA']
  ].map(([accountAlias, siteCode, authMode], index) => ({
    accountId: String(index + 1),
    accountAlias,
    siteCode,
    authMode,
    status: 'ACTIVE',
    ownerId: '1001',
    ownerType: 'SYS_USER',
    credentialId: '501',
    credentialBindingId: bind(String(index + 1), '501'),
    accountBindingGeneration: '1',
    accountDisplayMask: 'd***',
    versionNo: '1',
    createdAt: now(),
    updatedAt: now(),
    siteProfile: {}
  }));
  const challenges = new Map<string, { challenge: Fields; job: ReturnType<Enqueue>; identity: Fields }>();
  function identity(account: Fields) {
    const { credentialId, accountBindingGeneration } = account;
    const credential = record(credentials, (item) => item.id === credentialId);
    return { credentialId, accountBindingGeneration, materialVersion: credential.currentVersion };
  }
  function view(account: Fields) {
    const currentCredentialIdentity = identity(account);
    const verified = account.verifiedCredentialIdentity as Fields | undefined;
    const currentIdentityVerified =
      !!verified && Object.entries(currentCredentialIdentity).every(([key, value]) => verified[key] === value);
    return {
      ...account,
      currentCredentialIdentity,
      currentIdentityVerified
    };
  }
  accounts[0].verifiedCredentialIdentity = identity(accounts[0]);
  function verified(account: Fields) {
    Object.assign(account, {
      verifiedCredentialIdentity: identity(account),
      status: 'ACTIVE',
      updatedAt: now(),
      versionNo: String(Number(account.versionNo) + 1)
    });
  }

  function handle({ path, method, body, params }: DemoRequest) {
    const [, segment, id, action] = path.split('/');
    if (segment === 'external-auth-challenges') {
      const attempt = challenges.get(id);
      if (!attempt) throw new MockFailure('未找到验证任务');
      const { challenge, job, identity: expected } = attempt;
      if (method === 'GET') return challenge;
      if (method !== 'POST' || action !== 'response') return;
      const account = record(accounts, (item) => item.accountId === challenge.externalSiteAccountId);
      const current = identity(account);
      if (
        account.status !== 'ACTIVE' ||
        job.status !== 'WAITING_INPUT' ||
        challenge.status !== 'PENDING' ||
        Date.parse(String(challenge.expiresAt)) <= Date.now() ||
        Object.entries(current).some(([key, value]) => expected[key] !== value)
      )
        throw new MockFailure('验证已过期，请重新发起验证');
      requireCredential(account);
      if (!String(body.code ?? '').trim()) throw new MockFailure('请输入验证码');
      challenge.status = 'CONSUMED';
      challenge.attemptCount = 1;
      Object.assign(job, { status: 'SUCCEEDED', progressPercent: 100, resultPayload: { outcome: 'VERIFIED' } });
      job.steps[1].status = 'SUCCEEDED';
      verified(account);
      return challenge;
    }
    if (segment !== 'external-site-accounts') return;
    if (!id && method === 'GET')
      return pageOf(
        accounts
          .filter((item) => matchesFields(params, item, ['ownerType', 'ownerId', 'siteCode']))
          .sort(recentlyUpdatedFirst)
          .map(view),
        params
      );
    if (!id && method === 'POST') {
      const { ownerId, ownerType, siteCode, accountAlias, authMode, siteProfile, oauthConnectionId } = body;
      checkSiteProfile(siteProfile);
      const { id: credentialId } = requireCredential(body);
      const accountId = String(++next);
      const item = {
        ownerId,
        ownerType,
        siteCode,
        accountAlias,
        authMode,
        siteProfile,
        credentialId,
        oauthConnectionId,
        accountId,
        credentialBindingId: bind(accountId, credentialId),
        accountBindingGeneration: '1',
        accountDisplayMask: String(body.loginId).trim().slice(0, 1) + '***',
        status: 'ACTIVE',
        createdAt: now(),
        updatedAt: now(),
        versionNo: '1'
      };
      const result = view(item);
      accounts.unshift(item);
      return result;
    }
    const account = record(accounts, (row) => row.accountId === id);
    if (method === 'GET') return view(account);
    if (method === 'DELETE') {
      bindings.unbind(account.credentialBindingId);
      accounts.splice(accounts.indexOf(account), 1);
      return null;
    }
    if (action === 'verify' && method === 'POST') {
      if (account.status !== 'ACTIVE') throw new MockFailure('请先激活站点账号');
      requireCredential(account);
      const type = 'external-account-verify';
      if (account.authMode !== 'MFA') {
        verified(account);
        return enqueue(type, 'external-site-account', id, { outcome: 'VERIFIED' }, 'SUCCEEDED', {
          externalSiteAccountId: id
        });
      }
      const challengeId = String(++next);
      const job = enqueue(type, 'external-site-account', id, { challengeId }, 'WAITING_INPUT', {
        externalSiteAccountId: id
      });
      const challenge = {
        challengeId,
        externalSiteAccountId: id,
        jobId: job.jobId,
        type: 'SMS',
        status: 'PENDING',
        expiresAt: new Date(Date.now() + 300000).toISOString(),
        attemptCount: 0
      };
      challenges.set(challengeId, { job, challenge, identity: identity(account) });
      return job;
    }
    if (method === 'PUT' && action === 'credentials') {
      const credential = requireCredential(body, account.authMode);
      advance(String(account.versionNo), body.versionNo);
      bindings.unbind(account.credentialBindingId);
      Object.assign(account, {
        credentialId: credential.id,
        credentialBindingId: bind(id, credential.id),
        oauthConnectionId: body.oauthConnectionId,
        verifiedCredentialIdentity: undefined,
        accountBindingGeneration: String(Number(account.accountBindingGeneration) + 1),
        status: 'ACTIVE'
      });
    } else if (method === 'PUT' && !action) {
      checkSiteProfile(body.siteProfile);
      Object.assign(account, { accountAlias: body.accountAlias, siteProfile: body.siteProfile });
    } else if (method === 'POST' && action === 'disable') account.status = 'REVOKED';
    else if (method === 'POST' && action === 'activate') account.status = 'ACTIVE';
    else return;
    account.updatedAt = now();
    account.versionNo = String(Number(account.versionNo) + 1);
    return view(account);
  }
  return { exists: (id: string) => accounts.some((row) => row.accountId === id), handle };
}
