"""Контракт bootstrap с HTTP Admin API: повторный запуск, роли и ошибки."""

import contextlib
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
import importlib.util
import io
import json
from pathlib import Path
from threading import Thread
import unittest
from urllib.parse import parse_qs, urlsplit

SPEC = importlib.util.spec_from_file_location("bootstrap", Path(__file__).with_name("bootstrap-production-keycloak.py"))
bootstrap = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(bootstrap)


class FakeAdmin(BaseHTTPRequestHandler):
    """HTTP-сервер сохраняет состояние между запусками bootstrap, как существующий realm."""

    def log_message(self, *_args):
        pass

    def respond(self, status, body=None):
        payload = b"" if body is None else json.dumps(body).encode()
        self.send_response(status)
        self.send_header("Content-Length", str(len(payload)))
        self.end_headers()
        self.wfile.write(payload)

    def handle_api(self):
        state = self.server.state
        split = urlsplit(self.path)
        path = split.path.removeprefix("/admin/realms/fixture")
        body = self.rfile.read(int(self.headers.get("Content-Length", 0)))
        if split.path == "/realms/master/protocol/openid-connect/token":
            state["login_forms"].append(parse_qs(body.decode()))
            return self.respond(200, {"access_token": "fixture-token"})
        if self.headers.get("Authorization") != "Bearer fixture-token":
            return self.respond(401)
        if path == "" and state["readiness_failures"]:
            state["readiness_failures"] -= 1
            return self.respond(503)
        state["requests"].append((self.command, path))
        if path == "" and self.command == "GET":
            return self.respond(200, state["realm"])
        if path == "" and self.command == "PUT":
            state["realm"].update(json.loads(body))
            return self.respond(204)
        if state["deny_plugin_roles"] and path.endswith("/scope-mappings/realm"):
            return self.respond(403, {"error": "fixture-secret-must-not-be-logged"})
        if path == "/client-scopes":
            if self.command == "POST":
                scope = json.loads(body)
                scope["id"] = "scope-" + str(len(state["scopes"]))
                state["scopes"][scope["id"]] = scope
                return self.respond(201)
            return self.respond(200, list(state["scopes"].values()))
        if path.startswith("/client-scopes/"):
            parts = path.split("/")
            if parts[3:] == ["scope-mappings"] and self.command == "GET":
                return self.respond(200, {})
            mappers = state["scope_mappers"].setdefault(parts[2], [])
            if self.command == "POST":
                mapper = json.loads(body)
                mapper["id"] = "mapper-" + str(len(mappers))
                mappers.append(mapper)
                return self.respond(201)
            if self.command == "PUT":
                mapper = next(m for m in mappers if m["id"] == parts[5])
                mapper.update(json.loads(body))
                return self.respond(204)
            return self.respond(200, mappers)
        if path.startswith("/roles-by-id/") and path.endswith("/composites"):
            state["default_composites"].update(role["name"] for role in json.loads(body))
            return self.respond(204)
        if path == "/users" and self.command == "GET":
            query = parse_qs(split.query)
            first, maximum = int(query["first"][0]), int(query["max"][0])
            state["user_pages"].append(first)
            return self.respond(200, state["users"][first:first + maximum])
        if path.startswith("/users/") and path.endswith("/role-mappings/realm/composite"):
            user_id = path.split("/")[2]
            assigned = set(state["user_roles"].get(user_id, set()))
            assigned.update(state["mappings"].get(path.removesuffix("/composite"), set()))
            if "user" in assigned:
                assigned.update(state["composites"])
            return self.respond(200, [{"name": role} for role in assigned])
        if path == "/users/profile":
            state["profile"] = json.loads(body)
            return self.respond(204)
        if path == "/clients" and self.command == "GET":
            if state["expire_token"]:
                state["expire_token"] = False
                return self.respond(401)
            client_id = parse_qs(split.query)["clientId"][0]
            return self.respond(200, [c for c in state["clients"].values() if c["clientId"] == client_id])
        if path == "/clients" and self.command == "POST":
            client = json.loads(body)
            client["id"] = "client-" + str(len(state["clients"]))
            state["clients"][client["id"]] = client
            return self.respond(201)
        if path.startswith("/clients/"):
            _, _, client_id, *tail = path.split("/")
            if not tail and self.command == "PUT":
                state["clients"][client_id].update(json.loads(body))
                return self.respond(204)
            if tail[:1] == ["scope-mappings"]:
                state["client_roles"].setdefault(client_id, set()).update(
                    role["name"] for role in json.loads(body))
                return self.respond(204)
            if tail and tail[0] in ("default-client-scopes", "optional-client-scopes"):
                scopes = state["assignments"].setdefault((client_id, tail[0]), set())
                if self.command == "GET":
                    return self.respond(200, [{"id": scope_id} for scope_id in scopes])
                if self.command == "DELETE":
                    # В Keycloak 26 удаление scope снимает назначение независимо от группы.
                    for group in ("default-client-scopes", "optional-client-scopes"):
                        state["assignments"].get((client_id, group), set()).discard(tail[1])
                else:
                    scopes.add(tail[1])
                return self.respond(204)
            if tail[:2] == ["protocol-mappers", "models"]:
                mappers = state["mappers"].setdefault(client_id, [])
                if self.command == "POST":
                    mappers.append(dict(json.loads(body), id="local-" + str(len(mappers))))
                    return self.respond(201)
                if self.command in ("PUT", "DELETE"):
                    mapper = next(m for m in mappers if m["id"] == tail[2])
                    if self.command == "PUT":
                        mapper.update(json.loads(body))
                    else:
                        mappers.remove(mapper)
                    return self.respond(204)
                return self.respond(200, mappers)
            if tail == ["service-account-user"]:
                return self.respond(200, {"id": "user-" + client_id})
            if tail[:1] == ["roles"]:
                return self.respond(200, {"id": "role-" + tail[1], "name": tail[1]})
        if path == "/roles" and self.command == "POST":
            role = json.loads(body)
            state["roles"][role["name"]] = dict(role, id="realm-role")
            return self.respond(201)
        if path == "/roles/user/composites" and self.command == "POST":
            state["composites"].update(role["name"] for role in json.loads(body))
            return self.respond(204)
        if path.startswith("/roles/"):
            role = state["roles"].get(path.removeprefix("/roles/"))
            return self.respond(200 if role else 404, role)
        if path.startswith("/users/") and "/role-mappings/" in path:
            if state["deny_roles"]:
                return self.respond(403, {"error": "fixture-secret-must-not-be-logged"})
            state["mappings"].setdefault(path, set()).update(role["name"] for role in json.loads(body))
            return self.respond(204)
        self.respond(404)

    do_GET = handle_api
    do_POST = handle_api
    do_PUT = handle_api
    do_DELETE = handle_api


class BootstrapTest(unittest.TestCase):
    def setUp(self):
        self.server = ThreadingHTTPServer(("127.0.0.1", 0), FakeAdmin)
        self.server.state = {
            "clients": {"management": {"id": "management", "clientId": "realm-management"}},
            "mappers": {}, "roles": {"offline_access": {"id": "offline-role", "name": "offline_access"}},
            "composites": set(), "mappings": {}, "login_forms": [],
            "realm": {"defaultRole": {"id": "default-role", "name": "default-roles-fixture"}},
            "default_composites": {"existing-default"}, "requests": [],
            "scopes": {"roles-scope": {"id": "roles-scope", "name": "roles", "protocol": "openid-connect"}},
            "scope_mappers": {"roles-scope": [{
                "id": "realm-mapper", "name": "realm roles", "protocol": "openid-connect",
                "protocolMapper": "oidc-usermodel-realm-role-mapper", "config": {
                    "claim.name": "realm_access.roles", "multivalued": "true", "jsonType.label": "String",
                    "access.token.claim": "true",
                },
            }]}, "assignments": {}, "client_roles": {},
            "users": [], "user_roles": {}, "user_pages": [], "deny_plugin_roles": False,
            "readiness_failures": 0, "expire_token": False, "deny_roles": False,
        }
        self.thread = Thread(target=self.server.serve_forever, daemon=True)
        self.thread.start()
        self.env = {
            "KEYCLOAK_BOOTSTRAP_URL": f"http://127.0.0.1:{self.server.server_port}",
            "KEYCLOAK_REALM": "fixture", "KEYCLOAK_ADMIN": "admin+fixture",
            "KEYCLOAK_ADMIN_PASSWORD": 'password +&="special"',
            "OIDC_CLIENT_ID": "web", "OIDC_REDIRECT_URI": "https://fixture.test/callback",
            "OIDC_WEB_ORIGIN": "https://fixture.test",
            "PROJECTS_IDENTITY_KEYCLOAK_CLIENT_ID": "projects",
            "PROJECTS_IDENTITY_KEYCLOAK_CLIENT_SECRET": 'projects +&="special"',
        }
        self.output = io.StringIO()
        self.sleeps = []

    def tearDown(self):
        self.server.shutdown()
        self.server.server_close()
        self.thread.join()

    def run_bootstrap(self):
        with contextlib.redirect_stdout(self.output):
            bootstrap.bootstrap(self.env, sleep=self.sleeps.append)

    def client(self, name):
        return next(c for c in self.server.state["clients"].values() if c["clientId"] == name)

    def test_create_then_update_preserves_security_and_does_not_duplicate_clients_or_mappers(self):
        self.run_bootstrap()
        studio = self.client("dsbuilder-studio-plugin")
        studio["attributes"]["external-attribute"] = "keep"
        self.env["PROJECTS_IDENTITY_KEYCLOAK_CLIENT_SECRET"] = "rotated"
        self.run_bootstrap()
        state = self.server.state
        self.assertEqual(5, len(state["clients"]))
        self.assertEqual("rotated", self.client("projects")["secret"])
        self.assertFalse(self.client("projects")["publicClient"])
        self.assertTrue(self.client("projects")["serviceAccountsEnabled"])
        self.assertEqual([self.env["OIDC_REDIRECT_URI"]], self.client("web")["redirectUris"])
        self.assertTrue(self.client("web")["directAccessGrantsEnabled"])
        self.assertFalse(studio["directAccessGrantsEnabled"])
        self.assertEqual("S256", studio["attributes"]["pkce.code.challenge.method"])
        self.assertEqual("dsbuilder", studio["attributes"]["login_theme"])
        self.assertEqual("keep", studio["attributes"]["external-attribute"])
        self.assertTrue(all(len(mappers) == 1 for mappers in state["mappers"].values()))
        self.assertEqual([{"query-users", "view-users", "view-clients"}], list(state["mappings"].values()))
        self.assertEqual("ENABLED", state["profile"]["unmanagedAttributePolicy"])
        self.assertFalse(state["realm"]["registrationAllowed"])
        self.assertTrue(state["realm"]["offlineSessionMaxLifespanEnabled"])
        self.assertEqual(7776000, state["realm"]["offlineSessionMaxLifespan"])
        figma = self.client("dsbuilder-figma-plugin")
        self.assertTrue(figma["consentRequired"])
        self.assertEqual("true", figma["attributes"]["oauth2.device.authorization.grant.enabled"])
        self.assertEqual("7776000", figma["attributes"]["client.offline.session.max.lifespan"])
        self.assertEqual(self.env["KEYCLOAK_ADMIN_PASSWORD"], state["login_forms"][0]["password"][0])

    def test_optional_publisher_has_audience_and_only_required_realm_role(self):
        self.env["PREVIEW_PUBLISHER_CLIENT_SECRET"] = "publisher-secret"
        self.run_bootstrap()
        self.run_bootstrap()
        self.assertEqual(6, len(self.server.state["clients"]))
        publisher = self.client("dsbuilder-preview-publisher")
        self.assertFalse(publisher["standardFlowEnabled"])
        self.assertEqual("publisher-secret", publisher["secret"])
        self.assertIn({"compose_preview_publisher"}, self.server.state["mappings"].values())
        self.assertEqual(1, len(self.server.state["mappers"][publisher["id"]]))

    def test_imported_user_role_gains_offline_access_without_losing_existing_composites(self):
        self.server.state["roles"]["user"] = {"id": "existing-user-role", "name": "user"}
        self.server.state["composites"].add("existing-composite")
        self.run_bootstrap()
        self.run_bootstrap()
        self.assertEqual("existing-user-role", self.server.state["roles"]["user"]["id"])
        self.assertEqual({"existing-composite", "offline_access"}, self.server.state["composites"])

    def test_new_installation_configures_default_roles_and_plugin_permissions(self):
        self.run_bootstrap()
        state = self.server.state
        figma_id = self.client("dsbuilder-figma-plugin")["id"]
        scope_ids = {scope["name"]: scope["id"] for scope in state["scopes"].values()}
        self.assertEqual({"existing-default", "offline_access"}, state["default_composites"])
        self.assertIn("offline_access", state["composites"])
        self.assertIn("system_admin", state["roles"])
        self.assertNotIn("system_admin", state["composites"] | state["default_composites"])
        self.assertFalse(self.client("dsbuilder-figma-plugin")["fullScopeAllowed"])
        self.assertEqual({"user", "offline_access", "system_admin"}, state["client_roles"][figma_id])
        self.assertEqual({scope_ids["roles"]}, state["assignments"][(figma_id, "default-client-scopes")])
        self.assertEqual({scope_ids["offline_access"]}, state["assignments"][(figma_id, "optional-client-scopes")])
        mapper, = state["scope_mappers"][scope_ids["roles"]]
        self.assertEqual("oidc-usermodel-realm-role-mapper", mapper["protocolMapper"])
        self.assertEqual("realm_access.roles", mapper["config"]["claim.name"])
        self.assertEqual("true", mapper["config"]["access.token.claim"])

    def test_existing_installation_repairs_scopes_mapper_and_preserves_custom_settings(self):
        self.run_bootstrap()
        state = self.server.state
        figma = self.client("dsbuilder-figma-plugin")
        figma_id = figma["id"]
        roles_id = next(s["id"] for s in state["scopes"].values() if s["name"] == "roles")
        offline_id = next(s["id"] for s in state["scopes"].values() if s["name"] == "offline_access")
        state["assignments"][(figma_id, "default-client-scopes")] = {"custom-default", offline_id}
        state["assignments"][(figma_id, "optional-client-scopes")] = {"custom-optional", roles_id}
        state["client_roles"][figma_id] = {"custom-role"}
        figma["attributes"]["external"] = "keep"
        mapper = state["scope_mappers"][roles_id][0]
        mapper["config"].update({"access.token.claim": "false", "claim.name": "wrong", "custom": "keep"})
        state["scope_mappers"][roles_id].append({"id": "custom", "name": "custom-mapper"})
        self.run_bootstrap()
        state["requests"].clear()
        self.run_bootstrap()
        self.assertFalse(any(method in ("DELETE", "PUT") and "-client-scopes/" in path
                             for method, path in state["requests"]))
        self.assertEqual({roles_id, "custom-default"}, state["assignments"][(figma_id, "default-client-scopes")])
        self.assertEqual({offline_id, "custom-optional"}, state["assignments"][(figma_id, "optional-client-scopes")])
        self.assertEqual({"user", "offline_access", "system_admin", "custom-role"}, state["client_roles"][figma_id])
        self.assertEqual("keep", figma["attributes"]["external"])
        self.assertEqual(2, len(state["scopes"]))
        self.assertEqual(2, len(state["scope_mappers"][roles_id]))
        self.assertEqual("keep", mapper["config"]["custom"])
        self.assertEqual("wrong", mapper["config"]["claim.name"])
        self.assertEqual("false", mapper["config"]["access.token.claim"])
        dedicated, = [m for m in state["mappers"][figma_id] if m["name"] == "dsbuilder-figma-realm-roles"]
        self.assertEqual("realm_access.roles", dedicated["config"]["claim.name"])
        self.assertEqual("true", dedicated["config"]["access.token.claim"])

    def test_missing_shared_mapper_is_configured_only_on_figma(self):
        state = self.server.state
        state["scopes"].clear()
        state["scope_mappers"].clear()
        self.run_bootstrap()
        self.run_bootstrap()
        self.assertTrue(all(not mappers for mappers in state["scope_mappers"].values()))
        figma_id = self.client("dsbuilder-figma-plugin")["id"]
        self.assertEqual(["dsbuilder-api-audience", "dsbuilder-figma-realm-roles"],
                         [m["name"] for m in state["mappers"][figma_id]])

    def test_existing_users_backfilled_across_pages_without_granting_admin_or_touching_service_accounts(self):
        state = self.server.state
        state["users"] = [{"id": f"person-{index}"} for index in range(101)] + [
            {"id": "inherited"}, {"id": "service", "serviceAccountClientId": "fixture-service"},
        ]
        state["user_roles"]["inherited"] = {"user"}
        state["user_roles"]["person-0"] = {"system_admin", "custom-role"}
        self.run_bootstrap()
        self.assertEqual([0, 100], state["user_pages"])
        for index in range(101):
            self.assertEqual({"offline_access"}, state["mappings"][f"/users/person-{index}/role-mappings/realm"])
        self.assertNotIn("/users/inherited/role-mappings/realm", state["mappings"])
        self.assertNotIn("/users/service/role-mappings/realm", state["mappings"])
        self.assertEqual({"system_admin", "custom-role"}, state["user_roles"]["person-0"])
        state["requests"].clear()
        self.run_bootstrap()
        self.assertFalse(any(method == "POST" and path.startswith("/users/person-")
                             for method, path in state["requests"]))

    def test_plugin_permission_failure_is_reported_without_secrets_and_can_be_retried(self):
        self.server.state["deny_plugin_roles"] = True
        with self.assertRaisesRegex(bootstrap.BootstrapError, "HTTP 403") as result:
            self.run_bootstrap()
        self.assertNotIn("completed", self.output.getvalue())
        self.assertNotIn("fixture-secret-must-not-be-logged", str(result.exception))
        self.server.state["deny_plugin_roles"] = False
        self.run_bootstrap()
        self.assertIn("completed", self.output.getvalue())

    def test_waits_for_realm_and_refreshes_expired_token(self):
        self.server.state.update(readiness_failures=1, expire_token=True)
        self.run_bootstrap()
        self.assertEqual([2], self.sleeps)
        self.assertEqual(2, len(self.server.state["login_forms"]))

    def test_role_failure_is_not_reported_as_success_and_does_not_leak_response_or_secrets(self):
        self.server.state["deny_roles"] = True
        with self.assertRaisesRegex(bootstrap.BootstrapError, "HTTP 403") as result:
            self.run_bootstrap()
        self.assertNotIn("completed", self.output.getvalue())
        text = str(result.exception) + self.output.getvalue()
        for secret in ["fixture-secret-must-not-be-logged", self.env["KEYCLOAK_ADMIN_PASSWORD"],
                       self.env["PROJECTS_IDENTITY_KEYCLOAK_CLIENT_SECRET"], "fixture-token"]:
            self.assertNotIn(secret, text)

    def test_readiness_has_bounded_retries(self):
        self.server.state["readiness_failures"] = 30
        with self.assertRaisesRegex(bootstrap.BootstrapError, "after 30 attempts"):
            self.run_bootstrap()
        self.assertEqual([2] * 29, self.sleeps)
        self.assertEqual(1, len(self.server.state["clients"]))


if __name__ == "__main__":
    unittest.main()
