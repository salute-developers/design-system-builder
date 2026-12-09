"""Настройка production realm одним процессом через Keycloak Admin REST API."""

import json
import os
from pathlib import Path
import sys
import time
from urllib.error import HTTPError, URLError
from urllib.parse import quote, urlencode
from urllib.request import Request, urlopen


class BootstrapError(RuntimeError):
    """Безопасная для журнала ошибка без тела ответа, токенов и секретов."""


class AdminApi:
    """Одна административная сессия; истёкший access token обновляется при 401."""

    def __init__(self, env):
        self.url = env.get("KEYCLOAK_BOOTSTRAP_URL", "http://keycloak:8080").rstrip("/")
        self.credentials = {
            "client_id": "admin-cli",
            "grant_type": "password",
            "username": env["KEYCLOAK_ADMIN"],
            "password": env["KEYCLOAK_ADMIN_PASSWORD"],
        }
        self.token = None
        self.realm = "/admin/realms/" + quote(env["KEYCLOAK_REALM"], safe="")

    def login(self):
        self.token = None
        request = Request(
            self.url + "/realms/master/protocol/openid-connect/token",
            data=urlencode(self.credentials).encode(),
            headers={"Content-Type": "application/x-www-form-urlencoded"},
            method="POST",
        )
        with urlopen(request, timeout=10) as response:
            self.token = json.load(response)["access_token"]

    def call(self, method, path="", body=None, missing_ok=False, refresh=True):
        request = Request(
            self.url + self.realm + path,
            data=None if body is None else json.dumps(body).encode(),
            headers={"Authorization": "Bearer " + self.token, "Content-Type": "application/json"},
            method=method,
        )
        try:
            with urlopen(request, timeout=10) as response:
                payload = response.read()
                return json.loads(payload) if payload else None
        except HTTPError as failure:
            status = failure.code
            failure.close()
            if status == 404 and missing_ok:
                return None
            if status == 401 and refresh:
                self.login()
                return self.call(method, path, body, missing_ok, refresh=False)
            raise BootstrapError(f"Keycloak Admin API {method} failed (HTTP {status})") from None

    def find_client(self, client_id):
        clients = self.call("GET", "/clients?" + urlencode({"clientId": client_id}))
        matches = [client for client in clients if client["clientId"] == client_id]
        if len(matches) > 1:
            raise BootstrapError("Keycloak returned duplicate client IDs")
        return matches[0] if matches else None

    def upsert_client(self, settings):
        existing = self.find_client(settings["clientId"])
        if existing is None:
            self.call("POST", "/clients", settings)
            existing = self.find_client(settings["clientId"])
            if existing is None:
                raise BootstrapError("Created Keycloak client was not found")
        else:
            # Сохраняем сторонние attributes, включая настройки других клиентов CLI.
            if "attributes" in settings:
                settings = dict(settings, attributes={
                    **existing.get("attributes", {}), **settings["attributes"],
                })
            self.call("PUT", "/clients/" + quote(existing["id"], safe=""), settings)
        return quote(existing["id"], safe="")

    def audience(self, client_id, audience):
        path = f"/clients/{client_id}/protocol-mappers/models"
        existing = self.call("GET", path)
        if any(mapper["name"] == "dsbuilder-api-audience" for mapper in existing):
            return
        self.call("POST", path, {
            "name": "dsbuilder-api-audience", "protocol": "openid-connect",
            "protocolMapper": "oidc-audience-mapper",
            "config": {"included.client.audience": audience, "access.token.claim": "true"},
        })

    def ensure_role(self, name, description):
        role = self.call("GET", "/roles/" + quote(name, safe=""), missing_ok=True)
        if role is None:
            self.call("POST", "/roles", {"name": name, "description": description})
            role = self.call("GET", "/roles/" + quote(name, safe=""))
        return role

    def ensure_client_scope(self, name):
        scopes = self.call("GET", "/client-scopes")
        matches = [scope for scope in scopes if scope["name"] == name]
        if not matches:
            self.call("POST", "/client-scopes", {"name": name, "protocol": "openid-connect"})
            scopes = self.call("GET", "/client-scopes")
            matches = [scope for scope in scopes if scope["name"] == name]
        if len(matches) != 1 or matches[0].get("protocol") != "openid-connect":
            raise BootstrapError("Required OIDC client scope was not found uniquely")
        return quote(matches[0]["id"], safe="")

    def ensure_plugin_role_mapper(self, client_id, roles_scope):
        provider = "oidc-usermodel-realm-role-mapper"
        required = {
            "claim.name": "realm_access.roles", "multivalued": "true", "jsonType.label": "String",
            "access.token.claim": "true", "usermodel.realmRoleMapping.rolePrefix": "",
        }

        def compatible(mapper):
            config = mapper.get("config", {})
            return (mapper.get("protocol") == "openid-connect" and mapper.get("protocolMapper") == provider
                    and all(config.get(key, "") == value for key, value in required.items()))

        shared = self.call("GET", f"/client-scopes/{roles_scope}/protocol-mappers/models")
        path = f"/clients/{client_id}/protocol-mappers/models"
        local = self.call("GET", path)
        name = "dsbuilder-figma-realm-roles"
        managed = next((mapper for mapper in local if mapper["name"] == name), None)
        if any(compatible(mapper) for mapper in shared):
            # Keycloak пропускает весь scope, если у пользователя нет ни одной из разрешающих ролей.
            restrictions = self.call("GET", f"/client-scopes/{roles_scope}/scope-mappings")
            if not (restrictions.get("realmMappings") or restrictions.get("clientMappings")):
                if managed:
                    self.call("DELETE", path + "/" + quote(managed["id"], safe=""))
                return
        if any(compatible(mapper) for mapper in local):
            return
        mapper = dict(managed or {}, name=name, protocol="openid-connect", protocolMapper=provider,
                      config={**(managed or {}).get("config", {}), **required})
        if managed:
            self.call("PUT", path + "/" + quote(managed["id"], safe=""), mapper)
        else:
            self.call("POST", path, mapper)

    def plugin_roles(self, client_id, roles):
        roles_scope = self.ensure_client_scope("roles")
        offline_scope = self.ensure_client_scope("offline_access")
        self.ensure_plugin_role_mapper(client_id, roles_scope)
        path = f"/clients/{client_id}"
        assigned = {
            group: {quote(scope["id"], safe="") for scope in self.call("GET", f"{path}/{group}-client-scopes")}
            for group in ("default", "optional")
        }
        for scope_id, target, previous in (
            (roles_scope, "default", "optional"), (offline_scope, "optional", "default"),
        ):
            if scope_id in assigned[target]:
                continue
            if scope_id in assigned[previous]:
                self.call("DELETE", f"{path}/{previous}-client-scopes/{scope_id}")
            self.call("PUT", f"{path}/{target}-client-scopes/{scope_id}")
        self.call("PUT", f"/clients/{client_id}", {"fullScopeAllowed": False})
        self.call("POST", f"/clients/{client_id}/scope-mappings/realm", roles)

    def offline_users(self, offline_role):
        self.call("POST", "/roles/user/composites", [offline_role])
        realm = self.call("GET")
        default_role = realm.get("defaultRole")
        if not default_role or not default_role.get("id"):
            raise BootstrapError("Realm default role was not found")
        self.call("POST", "/roles-by-id/" + quote(default_role["id"], safe="") + "/composites", [offline_role])
        first = 0
        while True:
            users = self.call("GET", "/users?" + urlencode({"first": first, "max": 100}))
            for user in users:
                if user.get("serviceAccountClientId"):
                    continue
                path = "/users/" + quote(user["id"], safe="") + "/role-mappings/realm"
                effective = self.call("GET", path + "/composite")
                if not any(role["name"] == "offline_access" for role in effective):
                    self.call("POST", path, [offline_role])
            if len(users) < 100:
                break
            first += len(users)

    def grant_roles(self, client_id, role_names, role_client=None):
        user = self.call("GET", f"/clients/{client_id}/service-account-user")
        user_id = quote(user["id"], safe="")
        if role_client is None:
            roles = [self.call("GET", "/roles/" + quote(name, safe="")) for name in role_names]
            path = f"/users/{user_id}/role-mappings/realm"
        else:
            owner = self.find_client(role_client)
            if owner is None:
                raise BootstrapError("Required role-owning client was not found")
            owner_id = quote(owner["id"], safe="")
            roles = [self.call("GET", f"/clients/{owner_id}/roles/" + quote(name, safe=""))
                     for name in role_names]
            path = f"/users/{user_id}/role-mappings/clients/{owner_id}"
        # Keycloak не дублирует уже назначенные роли. Ошибки не скрываются как успешный bootstrap.
        self.call("POST", path, roles)


def service_client(client_id, name, secret):
    """Конфигурация доверенного клиента с service account без интерактивного входа."""
    return {
        "clientId": client_id, "name": name, "enabled": True, "protocol": "openid-connect",
        "publicClient": False, "clientAuthenticatorType": "client-secret", "secret": secret,
        "standardFlowEnabled": False, "directAccessGrantsEnabled": False, "serviceAccountsEnabled": True,
    }


def bootstrap(env, sleep=time.sleep):
    """Ожидает Admin API, затем применяет ту же конфигурацию к новым и существующим клиентам."""
    required = (
        "KEYCLOAK_REALM", "OIDC_CLIENT_ID", "OIDC_REDIRECT_URI", "OIDC_WEB_ORIGIN",
        "PROJECTS_IDENTITY_KEYCLOAK_CLIENT_ID", "PROJECTS_IDENTITY_KEYCLOAK_CLIENT_SECRET",
        "KEYCLOAK_ADMIN", "KEYCLOAK_ADMIN_PASSWORD",
    )
    for name in required:
        if not env.get(name):
            raise BootstrapError(f"{name} is required")
    api = AdminApi(env)
    for attempt in range(1, 31):
        try:
            if api.token is None:
                api.login()
            api.call("PUT", "", {
                "registrationAllowed": False, "registrationEmailAsUsername": False,
                "verifyEmail": False, "loginWithEmailAllowed": False, "resetPasswordAllowed": False,
                "offlineSessionIdleTimeout": 2592000, "offlineSessionMaxLifespanEnabled": True,
                "offlineSessionMaxLifespan": 7776000,
            })
            break
        except (HTTPError, URLError, TimeoutError, BootstrapError):
            if attempt == 30:
                raise BootstrapError("Keycloak Admin API readiness failed after 30 attempts") from None
            print(f"Keycloak Admin API readiness check {attempt} failed; retrying in 2 seconds", flush=True)
            sleep(2)

    resources = Path(__file__).resolve().parent
    api.call("PUT", "/users/profile", json.loads((resources / "bootstrap-user-profile.json").read_text()))
    public_id = api.upsert_client({
        "clientId": env["OIDC_CLIENT_ID"], "enabled": True, "publicClient": True,
        "directAccessGrantsEnabled": True, "standardFlowEnabled": True,
        "redirectUris": [env["OIDC_REDIRECT_URI"]], "webOrigins": [env["OIDC_WEB_ORIGIN"]],
        "protocol": "openid-connect",
    })
    api.audience(public_id, env["OIDC_CLIENT_ID"])
    studio = json.loads((resources / "studio-plugin-client.json").read_text())
    studio_id = api.upsert_client(studio)
    api.audience(studio_id, env["OIDC_CLIENT_ID"])
    figma = json.loads((resources / "figma-plugin-client.json").read_text())
    figma_id = api.upsert_client(figma)
    api.audience(figma_id, env["OIDC_CLIENT_ID"])
    projects_id = api.upsert_client(service_client(
        env["PROJECTS_IDENTITY_KEYCLOAK_CLIENT_ID"], "Projects Service Lookup",
        env["PROJECTS_IDENTITY_KEYCLOAK_CLIENT_SECRET"],
    ))
    user_role = api.ensure_role("user", "Default DS Builder user")
    admin_role = api.ensure_role("system_admin", "Platform administrator")
    offline_role = api.call("GET", "/roles/offline_access")
    api.offline_users(offline_role)
    api.plugin_roles(figma_id, [user_role, offline_role, admin_role])
    api.grant_roles(projects_id, ["query-users", "view-users", "view-clients"], "realm-management")
    if env.get("PREVIEW_PUBLISHER_CLIENT_SECRET"):
        role = "compose_preview_publisher"
        if api.call("GET", "/roles/" + role, missing_ok=True) is None:
            api.call("POST", "/roles", {
                "name": role, "description": "Publishes Compose preview plugin builds",
            })
        publisher_id = api.upsert_client(service_client(
            env.get("PREVIEW_PUBLISHER_CLIENT_ID") or "dsbuilder-preview-publisher",
            "DS Builder Compose preview publisher", env["PREVIEW_PUBLISHER_CLIENT_SECRET"],
        ))
        api.audience(publisher_id, env["OIDC_CLIENT_ID"])
        api.grant_roles(publisher_id, [role])
    print("Keycloak production bootstrap completed", flush=True)


if __name__ == "__main__":
    try:
        bootstrap(os.environ)
    except (BootstrapError, HTTPError, URLError, TimeoutError, ValueError, KeyError, OSError) as failure:
        # Не выводим ответы сервера, HTTP-заголовки, окружение или значения credentials.
        message = str(failure) if isinstance(failure, BootstrapError) else type(failure).__name__
        print(f"Keycloak production bootstrap failed: {message}", file=sys.stderr)
        sys.exit(1)
