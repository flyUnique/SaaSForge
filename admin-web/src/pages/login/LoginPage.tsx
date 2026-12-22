import { ArrowRightOutlined, ClusterOutlined, GlobalOutlined, SafetyOutlined } from '@ant-design/icons';
import { Alert, Button, Card, Form, Input, Modal, Select, Space, Typography } from 'antd';
import type { InputRef } from 'antd';
import type { DefaultOptionType } from 'antd/es/select';
import { useRef } from 'react';
import { useLocation } from 'react-router-dom';

import { ExternalLoginOptions } from '../../features/auth/ExternalLoginOptions';
import { readReturnPath } from '../../features/auth/navigationReturnPath';
import { useLoginActions } from '../../features/auth/useLoginActions';
import type { LoginRequest } from '../../shared/api/authTypes';
import { useDocumentTitle } from '../../shared/hooks/useDocumentTitle';
import './LoginPage.css';
import saasforgeMark from '../../assets/brand/saasforge-mark.svg';

type TenantOption = DefaultOptionType & {
  tenantCode: string;
};

export function LoginPage() {
  useDocumentTitle('登录');
  const account = useRef<InputRef>(null);
  const returnPath = readReturnPath(useLocation().state);
  const {
    pending, errorMessage, scanError, tenantSelection, selectedTenantId, selectionExpired,
    signIn, signInWithDingtalk, chooseTenant, enterTenant, returnToLogin
  } = useLoginActions(returnPath);
  const submitting = Boolean(pending);

  const tenantOptions: TenantOption[] = (tenantSelection?.tenants ?? []).map((tenant) => ({
    value: tenant.tenantId,
    label: tenant.tenantName || tenant.tenantCode,
    tenantCode: tenant.tenantCode
  }));

  const selectedTenant = tenantOptions.find(option => option.value === selectedTenantId);
  const tenantAction = errorMessage && !selectionExpired ? '重试进入' : '进入租户';
  const tenantLabel = selectedTenant ? `${tenantAction} · ${selectedTenant.label}` : tenantAction;

  return (
    <main className="login-page" aria-label="管理后台登录">
      <header className="login-page__header">
        <div className="login-page__brand">
          <img src={saasforgeMark} alt="" />
          <strong>SaaSForge</strong>
        </div>
      </header>
      <div className="login-page__content">
        <section className="login-page__story">
          <Typography.Text type="secondary">PLATFORM CONSOLE</Typography.Text>
          <p className="login-page__tagline">让能力有序协作，<br />让工作清晰展开。</p>
          <Typography.Paragraph type="secondary">
            一个入口，连接资源配置、流程运行与团队协作。轻量界面，专注每一次操作。
          </Typography.Paragraph>
          <Space wrap>
            <span><SafetyOutlined aria-hidden /> 可信范围</span>
            <span><ClusterOutlined aria-hidden /> 能力协作</span>
            <span><GlobalOutlined aria-hidden /> 运行可见</span>
          </Space>
          <div className="login-page__decoration" aria-hidden="true">
            {[48, 78, 108, 142, 178].map((height, index) => <i key={height} style={{ height, opacity: .2 + index * .2 }} />)}
          </div>
        </section>
        <Card className="login-page__card">
          <Typography.Title level={1}>欢迎回来</Typography.Title>
          <Typography.Paragraph type="secondary">登录你的平台工作空间</Typography.Paragraph>
          {errorMessage && !tenantSelection && <Alert type="error" showIcon message={errorMessage} />}
          <Form<LoginRequest>
            scrollToFirstError={{ focus: true }}
            disabled={submitting || Boolean(tenantSelection)}
            layout="vertical"
            onFinish={signIn}
          >
            <Form.Item label="账号" name="account" rules={[{ required: true }]}>
              <Input ref={account} placeholder="请输入账号" autoComplete="username" />
            </Form.Item>
            <Form.Item label="密码" name="password" rules={[{ required: true }]}>
              <Input.Password placeholder="请输入密码" autoComplete="current-password" />
            </Form.Item>
            <Typography.Paragraph type="secondary">请使用已授权的账号登录</Typography.Paragraph>
            <Button type="primary" htmlType="submit" aria-label="登录" loading={pending === 'password'} aria-busy={pending === 'password'} block>
              登录 <ArrowRightOutlined aria-hidden />
            </Button>
          </Form>
          <ExternalLoginOptions
            disabled={Boolean(tenantSelection) || pending === 'password'}
            starting={pending === 'dingtalk'}
            error={scanError}
            onScan={signInWithDingtalk}
            onReturn={() => account.current?.focus()}
          />
          <Typography.Paragraph type="secondary" className="login-page__note">仅进入当前账号已授权的工作空间</Typography.Paragraph>
        </Card>
      </div>
      <footer className="login-page__footer">SaaSForge · 平台工作空间</footer>
      <Modal
        title="选择本次登录租户"
        open={Boolean(tenantSelection)}
        footer={<Space wrap>
          <Button disabled={submitting} onClick={returnToLogin}>返回登录</Button>
          <Button type="primary" disabled={!selectedTenant || selectionExpired}
            loading={pending === 'tenant'} aria-busy={pending === 'tenant'} aria-label={tenantLabel}
            style={{ whiteSpace: 'normal', height: 'auto', minHeight: 32, overflowWrap: 'anywhere' }}
            onClick={() => { if (selectedTenantId && selectedTenant && !selectionExpired) void enterTenant(selectedTenantId); }}>
            {tenantLabel}
          </Button>
        </Space>}
        onCancel={returnToLogin}
        keyboard={!submitting}
        closable={!submitting}
        maskClosable={false}
        destroyOnHidden
      >
        <Typography.Paragraph type="secondary">
          仅本次会话生效，不记住默认租户。
        </Typography.Paragraph>
        {errorMessage && <Alert type="error" showIcon message={errorMessage} />}
        <Select<string, TenantOption>
          disabled={submitting || selectionExpired}
          value={selectedTenantId}
          aria-label="选择租户"
          showSearch
          virtual
          autoFocus
          listHeight={256}
          placeholder="搜索租户名称或编码"
          style={{ width: '100%' }}
          loading={submitting}
          options={tenantOptions}
          filterOption={filterTenantOption}
          optionRender={(option) => (
            <div className="login-page__tenant-option">
              <span>{option.data.label}</span>
              <Typography.Text type="secondary">{option.data.tenantCode}</Typography.Text>
            </div>
          )}
          onChange={chooseTenant}
        />
      </Modal>
    </main>
  );
}

function filterTenantOption(input: string, option?: TenantOption) {
  const needle = input.trim().toLowerCase();
  if (!needle || !option) {
    return true;
  }
  return String(option.label ?? '').toLowerCase().includes(needle)
    || option.tenantCode.toLowerCase().includes(needle);
}
