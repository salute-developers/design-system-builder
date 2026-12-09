"""Проверка bootstrap и реальных JWT на отдельном одноразовом Keycloak в Docker."""

import base64
import contextlib
import importlib.util
import io
import json
from pathlib import Path
import subprocess
import time
import unittest
from urllib.error import URLError
from urllib.parse import urlencode
from urllib.request import Request, urlopen
import uuid

SPEC = importlib.util.spec_from_file_location("bootstrap", Path(__file__).with_name("bootstrap-production-keycloak.py"))
bootstrap = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(bootstrap)


def claims(token):
    payload = token.split(".")[1]
    return json.loads(base64.urlsafe_b64decode(payload + "=" * (-len(payload) % 4)))


class KeycloakBootstrapIntegrationTest(unittest.TestCase):
    def test_bootstrap_repairs_existing_realm_and_issues_offline_tokens_with_assigned_roles(self):
        name = "dsbuilder-bootstrap-test-" + uuid.uuid4().hex[:12]
        subprocess.run([
            "docker", "run", "--detach", "--pull=never", "--name", name,
            "--publish", "127.0.0.1::8080", "--env", "KC_BOOTSTRAP_ADMIN_USERNAME=fixture-admin",
            "--env", "KC_BOOTSTRAP_ADMIN_PASSWORD=fixture-admin-password",
            "quay.io/keycloak/keycloak:26.6.1", "start-dev",
        ], check=True, capture_output=True)
        self.addCleanup(subprocess.run, ["docker", "rm", "--force", name], check=True, capture_output=True)
        address = subprocess.check_output(["docker", "port", name, "8080/tcp"], text=True).strip()
        base_url = "http://" + address
        env = {
            "KEYCLOAK_BOOTSTRAP_URL": base_url, "KEYCLOAK_REALM": "fixture",
            "KEYCLOAK_ADMIN": "fixture-admin", "KEYCLOAK_ADMIN_PASSWORD": "fixture-admin-password",
            "OIDC_CLIENT_ID": "dsbuilder-api", "OIDC_REDIRECT_URI": "http://localhost/callback",
            "OIDC_WEB_ORIGIN": "http://localhost",
            "PROJECTS_IDENTITY_KEYCLOAK_CLIENT_ID": "projects", "PROJECTS_IDENTITY_KEYCLOAK_CLIENT_SECRET": "fixture-secret",
        }
        api = bootstrap.AdminApi(env)
        deadline = time.monotonic() + 90
        while True:
            try:
                api.login()
                break
            except (URLError, OSError):
                if time.monotonic() >= deadline:
                    raise
                time.sleep(1)
        # Создание realm выполняется относительно /admin/realms, а не несуществующего realm.
        original_realm = api.realm
        api.realm = "/admin/realms"
        api.call("POST", "", {"realm": "fixture", "enabled": True})
        api.realm = original_realm
        api.call("POST", "/users", {
            "username": "legacy", "enabled": True,
            "credentials": [{"type": "password", "value": "fixture-user-password", "temporary": False}],
        })
        legacy = api.call("GET", "/users?username=legacy&exact=true")[0]
        direct_roles = api.call("GET", f'/users/{legacy["id"]}/role-mappings/realm')
        api.call("DELETE", f'/users/{legacy["id"]}/role-mappings/realm', direct_roles)
        service_id = api.upsert_client(bootstrap.service_client("unrelated-service", "Fixture service", "fixture-secret"))
        service_user = api.call("GET", f"/clients/{service_id}/service-account-user")
        service_roles_path = f'/users/{service_user["id"]}/role-mappings/realm/composite'
        service_roles_before = {role["name"] for role in api.call("GET", service_roles_path)}

        def tokens(**form):
            request = Request(
                base_url + "/realms/fixture/protocol/openid-connect/token", data=urlencode(form).encode(),
                headers={"Content-Type": "application/x-www-form-urlencoded"},
            )
            with urlopen(request, timeout=10) as response:
                return json.load(response)

        roles_id = api.ensure_client_scope("roles")
        shared_path = f"/client-scopes/{roles_id}/protocol-mappers/models"
        mapper = next(m for m in api.call("GET", shared_path) if m["name"] == "realm roles")
        original_config = dict(mapper["config"])
        mapper["config"].update({"claim.name": "external_roles", "usermodel.realmRoleMapping.rolePrefix": "ext:"})
        api.call("PUT", f'{shared_path}/{mapper["id"]}', mapper)
        other_client = dict(client_id="unrelated-service", client_secret="fixture-secret", grant_type="client_credentials")
        before = claims(tokens(**other_client)["access_token"])
        self.assertTrue(before["external_roles"])
        self.assertTrue(all(role.startswith("ext:") for role in before["external_roles"]))
        api.upsert_client({"clientId": "dsbuilder-figma-plugin", "protocol": "openid-connect", "fullScopeAllowed": False})
        with contextlib.redirect_stdout(io.StringIO()):
            bootstrap.bootstrap(env)
            bootstrap.bootstrap(env)
        after = claims(tokens(**other_client)["access_token"])
        self.assertCountEqual(before["external_roles"], after["external_roles"])
        self.assertEqual(before.get("realm_access"), after.get("realm_access"))
        self.assertEqual(service_roles_before, {role["name"] for role in api.call("GET", service_roles_path)})
        figma = api.find_client("dsbuilder-figma-plugin")
        self.assertTrue(figma["consentRequired"])
        self.assertFalse(figma["directAccessGrantsEnabled"])
        self.assertFalse(figma["fullScopeAllowed"])
        effective = api.call("GET", f'/users/{legacy["id"]}/role-mappings/realm/composite')
        self.assertIn("offline_access", {role["name"] for role in effective})
        self.assertNotIn("system_admin", {role["name"] for role in effective})
        api.call("POST", "/users", {"username": "new-user", "enabled": True})
        new_user = api.call("GET", "/users?username=new-user&exact=true")[0]
        new_roles = api.call("GET", f'/users/{new_user["id"]}/role-mappings/realm/composite')
        self.assertTrue({"offline_access"}.issubset({role["name"] for role in new_roles}))
        # Только в одноразовом контейнере включаем парольный вход для проверки выдачи JWT.
        # Device flow в production остаётся единственным способом входа Figma-плагина.
        api.call("PUT", f'/clients/{figma["id"]}', {"directAccessGrantsEnabled": True, "consentRequired": False})

        figma_login = dict(client_id="dsbuilder-figma-plugin", grant_type="password", username="legacy",
                           password="fixture-user-password", scope="openid offline_access")
        result = tokens(**figma_login)
        self.assertEqual("Offline", claims(result["refresh_token"])["typ"])
        self.assertNotIn("system_admin", claims(result["access_token"])["realm_access"]["roles"])
        admin = api.call("GET", "/roles/system_admin")
        api.call("POST", f'/users/{legacy["id"]}/role-mappings/realm', [admin])
        result = tokens(**figma_login)
        access = claims(result["access_token"])
        self.assertIn("system_admin", access["realm_access"]["roles"])
        self.assertEqual("dsbuilder-figma-plugin", access["azp"])
        self.assertIn("dsbuilder-api", access["aud"])

        # Даже стандартный mapper общей области может быть недоступен этому пользователю.
        mapper["config"] = original_config
        api.call("PUT", f'{shared_path}/{mapper["id"]}', mapper)
        restricted_role = api.ensure_role("other-client-only", "Fixture scope restriction")
        api.call("POST", f"/client-scopes/{roles_id}/scope-mappings/realm", [restricted_role])
        with contextlib.redirect_stdout(io.StringIO()):
            bootstrap.bootstrap(env)
        api.call("PUT", f'/clients/{figma["id"]}', {"directAccessGrantsEnabled": True, "consentRequired": False})
        self.assertIn("system_admin", claims(tokens(**figma_login)["access_token"])["realm_access"]["roles"])


if __name__ == "__main__":
    unittest.main()
