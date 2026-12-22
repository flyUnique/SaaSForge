#!/usr/bin/env python3
"""Explicit loopback-only registration through the authenticated API; no DB writes or automatic replay."""
import argparse
import json
import os
import re
import sys
import urllib.error
import urllib.parse
import urllib.request


class RegistrationError(Exception):
    pass


class Parser(argparse.ArgumentParser):
    def error(self, message):
        self.print_usage(sys.stderr)
        self.exit(2, "MQ_CONFIGURE_ARGUMENTS_INVALID\n")


def parse_args():
    parser = Parser(description=__doc__)
    for name in ["url", "account", "broker", "authentication", "endpoints", "connection-code", "binding-code", "channel"]:
        parser.add_argument("--" + name, required=True)
    parser.add_argument("--client-code", default="platform-admin-web")
    parser.add_argument("--origin", default="http://127.0.0.1:15173")
    parser.add_argument("--scope", choices=["APP", "GLOBAL"], default="APP")
    parser.add_argument("--credential-id", help="Existing broker credential ID in the selected scope")
    parser.add_argument("--management-credential-id", help="Existing RabbitMQ management credential ID in the selected scope")
    parser.add_argument("--name")
    parser.add_argument("--timeout-seconds", type=int, default=3)
    for flag in ["tls", "activate", "set-default", "activate-subscription"]:
        parser.add_argument("--" + flag, action="store_true")
    for name in ["producer-group", "topic", "tag", "exchange", "routing-key", "management-endpoint", "subscription-code", "consumer-code", "worker-group", "group-name", "queue-name", "binding-key"]:
        parser.add_argument("--" + name)
    parser.add_argument("--virtual-host", default="/")
    parser.add_argument("--concurrency", type=int, default=1)
    args = parser.parse_args()
    url = urllib.parse.urlsplit(args.url)
    if url.scheme not in {"http", "https"} or url.hostname not in {"127.0.0.1", "localhost", "::1"} or url.username or url.password or url.query or url.fragment or url.path not in {"", "/"}:
        raise RegistrationError("MQ_CONFIGURE_LOOPBACK_URL_REQUIRED")
    for value in [args.connection_code, args.binding_code, args.channel, args.subscription_code, args.consumer_code, args.worker_group]:
        if value is not None and not re.fullmatch(r"[a-z0-9][a-z0-9._-]{1,127}", value):
            raise RegistrationError("MQ_CONFIGURE_CODE_INVALID")
    if args.broker not in {"KAFKA", "ROCKETMQ", "RABBITMQ"} or not 1 <= args.timeout_seconds <= 300 or not 1 <= args.concurrency <= 64:
        raise RegistrationError("MQ_CONFIGURE_SETTINGS_INVALID")
    if (args.set_default or args.activate_subscription) and not args.activate:
        raise RegistrationError("MQ_CONFIGURE_ACTIVATION_REQUIRED")
    if args.activate_subscription and not args.subscription_code:
        raise RegistrationError("MQ_CONFIGURE_SUBSCRIPTION_REQUIRED")
    return args


def required(value, field):
    if not value:
        raise RegistrationError("MQ_CONFIGURE_REQUIRED_" + field)
    return value


def string_id(value, zero=False, error_code="MQ_CONFIGURE_INVALID_SERVER_ID"):
    if not isinstance(value, str) or not re.fullmatch(r"0|[1-9][0-9]{0,18}" if zero else r"[1-9][0-9]{0,18}", value) or int(value) > 9223372036854775807:
        raise RegistrationError(error_code)
    return value


def broker_credentials(args):
    if args.authentication == "NONE":
        if args.credential_id is not None or args.management_credential_id is not None:
            raise RegistrationError("MQ_CONFIGURE_UNEXPECTED_CREDENTIAL_ID")
        return {"change": "CLEAR"}

    credential_id = required(args.credential_id, "CREDENTIAL_ID")
    credentials = {"change": "BIND", "credentialId": string_id(credential_id, error_code="MQ_CONFIGURE_INVALID_CREDENTIAL_ID")}
    if args.broker == "RABBITMQ" and args.management_endpoint:
        management_id = required(args.management_credential_id, "MANAGEMENT_CREDENTIAL_ID")
        credentials["managementCredentialId"] = string_id(management_id, error_code="MQ_CONFIGURE_INVALID_MANAGEMENT_CREDENTIAL_ID")
    elif args.management_credential_id is not None:
        raise RegistrationError("MQ_CONFIGURE_UNEXPECTED_MANAGEMENT_CREDENTIAL_ID")
    return credentials


def settings(args):
    result = {"brokerType": args.broker, "endpoints": [part.strip() for part in args.endpoints.split(",") if part.strip()], "timeoutSeconds": args.timeout_seconds}
    if args.broker == "KAFKA":
        if args.authentication not in {"NONE", "PLAIN", "SCRAM-SHA-256", "SCRAM-SHA-512"}:
            raise RegistrationError("MQ_CONFIGURE_AUTHENTICATION_INVALID")
        result.update(authentication=args.authentication, securityProtocol=("SASL_" if args.authentication != "NONE" else "") + ("SSL" if args.tls else "PLAINTEXT"))
    elif args.broker == "ROCKETMQ":
        if args.authentication not in {"NONE", "ACL"}:
            raise RegistrationError("MQ_CONFIGURE_AUTHENTICATION_INVALID")
        result.update(producerGroup=required(args.producer_group, "PRODUCER_GROUP"), tls=args.tls, credentialKind="NONE" if args.authentication == "NONE" else "ACCESS_KEY")
    else:
        if args.authentication != "USERNAME_PASSWORD":
            raise RegistrationError("MQ_CONFIGURE_AUTHENTICATION_INVALID")
        result.update(virtualHost=args.virtual_host, tls=args.tls)
        if args.management_endpoint:
            result["managementEndpoint"] = args.management_endpoint
    return result


def destination(args):
    if args.broker == "RABBITMQ":
        return {"exchange": required(args.exchange, "EXCHANGE"), "routingKey": required(args.routing_key, "ROUTING_KEY")}
    result = {"topic": required(args.topic, "TOPIC")}
    if args.broker == "ROCKETMQ":
        result["tag"] = required(args.tag, "TAG")
    return result


def consumer_settings(args):
    if not args.subscription_code:
        return None
    result = {"consumerCode": required(args.consumer_code, "CONSUMER_CODE"), "concurrency": args.concurrency}
    if args.broker == "RABBITMQ":
        required(args.management_endpoint, "MANAGEMENT_ENDPOINT")
        result.update(queueName=required(args.queue_name, "QUEUE_NAME"), bindingKey=required(args.binding_key, "BINDING_KEY"), initialPosition="NONE")
    else:
        result.update(groupName=required(args.group_name, "GROUP_NAME"), initialPosition="EARLIEST")
    return result


class Api:
    def __init__(self, args):
        self.args = args
        self.token = None
        self.refresh = None

    def request(self, method, path, body=None):
        headers = {"Origin": self.args.origin}
        if self.token:
            headers["Authorization"] = "Bearer " + self.token
        encoded = None if body is None else json.dumps(body).encode()
        if encoded is not None:
            headers["Content-Type"] = "application/json"
        request = urllib.request.Request(self.args.url.rstrip("/") + path, encoded, headers, method=method)
        try:
            with urllib.request.urlopen(request, timeout=15) as response:
                raw = response.read(1048577)
                if len(raw) > 1048576:
                    raise RegistrationError("MQ_CONFIGURE_RESPONSE_TOO_LARGE")
                result = json.loads(raw)
        except urllib.error.HTTPError as error:
            code = "MQ_CONFIGURE_HTTP_" + str(error.code)
            try:
                supplied = json.loads(error.read(65536)).get("code", "")
                if isinstance(supplied, str) and re.fullmatch(r"[A-Z][A-Z0-9_]{0,99}", supplied):
                    code = supplied
            except (ValueError, AttributeError):
                pass
            raise RegistrationError(code) from None
        except (urllib.error.URLError, OSError, TimeoutError, ValueError):
            raise RegistrationError("MQ_CONFIGURE_REQUEST_FAILED") from None
        if not isinstance(result, dict) or result.get("success") is not True:
            raise RegistrationError("MQ_CONFIGURE_RESPONSE_INVALID")
        return result.get("data")

    def scoped(self, path):
        return path + ("&" if "?" in path else "?") + urllib.parse.urlencode({"scope": self.args.scope})

    def create(self, resource, body, activate):
        base = "/api/v1/messaging/" + resource
        root = self.request("POST", self.scoped(base), body)
        identifier = string_id(root.get("id"))
        revision = self.request("GET", self.scoped(base + "/" + identifier + "/revisions?pageSize=1"))["items"][0]
        revision_id = string_id(revision.get("id"))
        if activate:
            root = self.request("POST", self.scoped(base + "/" + identifier + "/activate"), {"versionNo": string_id(root.get("versionNo"), True), "revisionId": revision_id})
        return root, revision


def register(args):
    connection_settings = settings(args)
    target = destination(args)
    consumer = consumer_settings(args)
    credentials = broker_credentials(args)
    password = required(os.environ.get("MQ_CONFIGURE_PASSWORD"), "LOGIN_PASSWORD")
    api = Api(args)
    try:
        login = api.request("POST", "/api/v1/auth/login", {"clientCode": args.client_code, "account": args.account, "password": password})
        api.token = required(login.get("accessToken"), "LOGIN_SESSION")
        api.refresh = required(login.get("refreshToken"), "LOGIN_SESSION")
        catalog = api.request("GET", api.scoped("/api/v1/messaging/bindings/catalog"))
        capabilities = next((row.get("capabilities") for row in catalog.get("brokers", []) if row.get("brokerType") == args.broker), None)
        if not capabilities or args.authentication not in capabilities.get("authenticationModes", []) or (args.tls and capabilities.get("tlsSupported") is not True):
            raise RegistrationError("MQ_CONFIGURE_BROKER_CAPABILITY_UNAVAILABLE")
        connection, cr = api.create("connections", {"code": args.connection_code, "name": args.name or args.connection_code, "settings": connection_settings, "credentials": credentials}, args.activate)
        binding, br = api.create("bindings", {"code": args.binding_code, "name": args.binding_code, "channelCode": args.channel, "connectionScope": args.scope, "connectionRevisionId": string_id(cr["id"]), "destination": target, "publishMode": "RELIABLE_OUTBOX"}, args.activate)
        if args.set_default:
            binding = api.request("POST", api.scoped("/api/v1/messaging/bindings/" + string_id(binding["id"]) + "/default"), {"versionNo": string_id(binding["versionNo"], True)})
        result = {"scope": args.scope, "connection": {"id": string_id(connection["id"]), "revisionId": string_id(cr["id"]), "status": connection["status"]},
                  "binding": {"id": string_id(binding["id"]), "revisionId": string_id(br["id"]), "status": binding["status"], "defaultSelected": args.set_default}}
        if consumer:
            request = {"code": args.subscription_code, "name": args.subscription_code, "bindingScope": args.scope,
                       "bindingRevisionId": string_id(br["id"]), "settings": consumer}
            if args.worker_group is not None:
                request["workerGroup"] = args.worker_group
            sub, sr = api.create("subscriptions", request, args.activate_subscription)
            result["subscription"] = {"id": string_id(sub["id"]), "revisionId": string_id(sr["id"]), "status": sub["status"], "physicalGroup": sr.get("physicalGroup"), "physicalQueue": sr.get("physicalQueue")}
        return result
    finally:
        if api.refresh:
            api.request("POST", "/api/v1/auth/logout", {"clientCode": args.client_code, "refreshToken": api.refresh})


def main():
    try:
        print(json.dumps(register(parse_args()), ensure_ascii=False))
        return 0
    except RegistrationError as error:
        print(str(error), file=sys.stderr)
        return 1
    except (KeyError, IndexError, TypeError, AttributeError):
        print("MQ_CONFIGURE_RESPONSE_INVALID", file=sys.stderr)
        return 1


if __name__ == "__main__":
    sys.exit(main())
