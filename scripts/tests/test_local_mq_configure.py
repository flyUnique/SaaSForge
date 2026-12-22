import http.server
import json
import os
from pathlib import Path
import subprocess
import sys
import threading
import unittest
import urllib.parse

SCRIPT=Path(__file__).resolve().parents[1]/'local-mq-configure.py'

class LocalMqConfigureTest(unittest.TestCase):
    def run_registration(self,*extra,numeric=False,broker='KAFKA',authentication='PLAIN'):
        requests=[]
        class Handler(http.server.BaseHTTPRequestHandler):
            def log_message(self,*args): pass
            def handle_request(self):
                path=urllib.parse.urlsplit(self.path).path
                body=json.loads(self.rfile.read(int(self.headers.get('Content-Length','0')))) if self.headers.get('Content-Length') else None
                requests.append((self.command,self.path,body))
                if path.endswith('/auth/login'): data={'accessToken':'synthetic-access','refreshToken':'synthetic-refresh'}
                elif path.endswith('/auth/logout'): data=None
                elif path.endswith('/bindings/catalog'): data={'channels':[{'code':'async-job','reliableRequired':True}],'consumers':[{'consumerCode':'async-job','channelCode':'async-job'}],'brokers':[{'brokerType':broker,'capabilities':{'authenticationModes':[authentication],'tlsSupported':True}}]}
                elif '/connections' in path: data={'items':[{'id':'102'}]} if path.endswith('/revisions') else {'id':101 if numeric else '101','versionNo':'0','status':'ACTIVE' if path.endswith('/activate') else 'DISABLED'}
                elif '/bindings' in path: data={'items':[{'id':'202'}]} if path.endswith('/revisions') else {'id':'201','versionNo':'0','status':'ACTIVE' if path.endswith('/activate') else 'DISABLED'}
                elif '/subscriptions' in path: data={'items':[{'id':'302','physicalGroup':'app-1-sub-301-jobs'}]} if path.endswith('/revisions') else {'id':'301','versionNo':'0','status':'ACTIVE' if path.endswith('/activate') else 'DISABLED'}
                else: self.send_error(404);return
                raw=json.dumps({'success':True,'code':'SUCCESS','data':data}).encode();self.send_response(200);self.send_header('Content-Type','application/json');self.send_header('Content-Length',str(len(raw)));self.end_headers();self.wfile.write(raw)
            do_POST=handle_request
            do_GET=handle_request
        server=http.server.ThreadingHTTPServer(('127.0.0.1',0),Handler);thread=threading.Thread(target=server.serve_forever,daemon=True);thread.start()
        try:
            destination = ['--exchange','events','--routing-key','jobs'] if broker == 'RABBITMQ' else ['--topic','jobs']
            args=[sys.executable,str(SCRIPT),'--url',f'http://127.0.0.1:{server.server_port}','--account','admin','--broker',broker,'--authentication',authentication,'--tls',
                  '--endpoints','cluster:9092','--connection-code','fixture-connection','--binding-code','fixture-binding','--channel','async-job',*destination,*extra]
            result=subprocess.run(args,env={**os.environ,'MQ_CONFIGURE_PASSWORD':'synthetic-login-password','MQ_BROKER_PRINCIPAL':'fixture','MQ_BROKER_SECRET':'synthetic-broker-secret'},capture_output=True,text=True,timeout=15)
            return result,requests
        finally: server.shutdown();server.server_close();thread.join(2)
    def test_full_explicit_bundle_preserves_scope_string_ids_and_never_prints_credentials(self):
        result,requests=self.run_registration('--credential-id','4900000000000000001','--scope','GLOBAL','--activate','--set-default','--subscription-code','fixture-sub','--consumer-code','async-job','--worker-group','workers','--group-name','jobs','--activate-subscription')
        self.assertEqual(result.returncode,0,result.stderr)
        output=json.loads(result.stdout);self.assertEqual(output['connection']['id'],'101');self.assertEqual(output['subscription']['physicalGroup'],'app-1-sub-301-jobs')
        for secret in ['synthetic-login-password','synthetic-broker-secret','synthetic-access','synthetic-refresh']: self.assertNotIn(secret,result.stdout+result.stderr)
        mutations=[(path,body) for method,path,body in requests if method=='POST' and '/messaging/' in path]
        self.assertTrue(any('/default?' in path for path,_ in mutations))
        for path,body in mutations:
            self.assertIn('scope=GLOBAL',path)
            for forbidden in ['appId','tenantId','actorId','createdBy','updatedBy']: self.assertNotIn(forbidden,body)
        created=next(body for path,body in mutations if path.split('?')[0].endswith('/connections'))
        self.assertEqual(created['credentials'], {'change':'BIND','credentialId':'4900000000000000001'})
        self.assertEqual(created['settings']['securityProtocol'],'SASL_SSL')
        self.assertEqual(requests[-1][1],'/api/v1/auth/logout');self.assertEqual(requests[-1][2],{'clientCode':'platform-admin-web','refreshToken':'synthetic-refresh'})
    def test_default_invocation_leaves_drafts_without_implicit_default_or_subscription(self):
        result,requests=self.run_registration(authentication='NONE')
        self.assertEqual(result.returncode,0,result.stderr)
        self.assertFalse(any('/activate?' in path or '/default?' in path or '/subscriptions' in path for _,path,_ in requests))
        self.assertEqual(json.loads(result.stdout)['binding']['status'],'DISABLED')
        created = next(body for method,path,body in requests if method == 'POST' and path.split('?')[0].endswith('/connections'))
        self.assertEqual(created['credentials'], {'change':'CLEAR'})
    def test_subscription_can_use_the_server_worker_group_default(self):
        result, requests = self.run_registration(
            '--subscription-code', 'fixture-sub', '--consumer-code', 'async-job', '--group-name', 'jobs',
            authentication='NONE')
        self.assertEqual(result.returncode, 0, result.stderr)
        created = next(body for method, path, body in requests
                       if method == 'POST' and path.split('?')[0].endswith('/subscriptions'))
        self.assertNotIn('workerGroup', created)
    def test_numeric_server_identifiers_fail_without_retrying_or_leaking_the_session(self):
        result,requests=self.run_registration('--credential-id','4900000000000000001',numeric=True)
        self.assertNotEqual(result.returncode,0)
        self.assertNotIn('synthetic-access',result.stderr)
        self.assertEqual(sum(path.split('?')[0].endswith('/connections') and method=='POST' for method,path,_ in requests),1)
        self.assertTrue(requests[-1][1].endswith('/auth/logout'))
    def test_rabbit_management_uses_its_own_explicit_binding(self):
        result, requests = self.run_registration(
            '--credential-id','4900000000000000001','--management-endpoint','https://cluster:15671',
            '--management-credential-id','4900000000000000002',broker='RABBITMQ',authentication='USERNAME_PASSWORD')
        self.assertEqual(result.returncode,0,result.stderr)
        created = next(body for method,path,body in requests if method == 'POST' and path.split('?')[0].endswith('/connections'))
        self.assertEqual(created['credentials'], {'change':'BIND','credentialId':'4900000000000000001',
                                                  'managementCredentialId':'4900000000000000002'})
    def test_authenticated_broker_without_credential_is_rejected_before_login(self):
        result, requests = self.run_registration()
        self.assertNotEqual(result.returncode,0)
        self.assertIn('MQ_CONFIGURE_REQUIRED_CREDENTIAL_ID',result.stderr)
        self.assertEqual(requests,[])
    def test_rabbit_management_endpoint_without_credential_is_rejected_before_login(self):
        result, requests = self.run_registration(
            '--credential-id','4900000000000000001','--management-endpoint','https://cluster:15671',
            broker='RABBITMQ',authentication='USERNAME_PASSWORD')
        self.assertNotEqual(result.returncode,0)
        self.assertIn('MQ_CONFIGURE_REQUIRED_MANAGEMENT_CREDENTIAL_ID',result.stderr)
        self.assertEqual(requests,[])
    def test_non_loopback_destinations_are_rejected_before_login(self):
        result=subprocess.run([sys.executable,str(SCRIPT),'--url','https://example.com','--account','admin','--broker','KAFKA','--authentication','NONE','--endpoints','cluster:9092','--connection-code','fixture-connection','--binding-code','fixture-binding','--channel','async-job','--topic','jobs'],capture_output=True,text=True,timeout=5)
        self.assertNotEqual(result.returncode,0)
        self.assertIn('LOOPBACK',result.stderr)

if __name__=='__main__': unittest.main()
