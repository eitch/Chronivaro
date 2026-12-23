# Browser sessions and OpenID Connect

Chronivaro keeps password registration and login, and can optionally offer OpenID Connect (OIDC) sign-in for identities
that a user has explicitly linked to their existing local account. OIDC is disabled by default. It does not create
accounts, match by email or username, or map provider groups to Chronivaro roles.

Both browser login methods use the local Strolch session in the HttpOnly `strolch.authorization` cookie. The browser
does not receive an authentication token in browser-session or OIDC responses and does not store tokens in
`localStorage`. Programmatic clients can continue using the Strolch token response and `Authorization` header. The legacy
`POST /rest/strolch/authentication` endpoint no longer sets a browser cookie; browser clients must use the Chronivaro
browser-session endpoints. Requests containing both an `Authorization` header and the authentication cookie are
rejected.

## Configuration

Set configuration in the service manager's secret/environment injection, not in source control, the WAR, or an
unprotected runtime XML file:

| Environment variable | Purpose |
| --- | --- |
| `CHRONIVARO_PUBLIC_ORIGIN` | Optional exact public origin. Required for OIDC and recommended behind a reverse proxy; if absent, password sessions derive the origin from the direct request scheme and authority. |
| `CHRONIVARO_OIDC_ENABLED` | Set to `true` to register OIDC login and linking. Unset or `false` leaves both resources disabled. |
| `CHRONIVARO_OIDC_ISSUER` | The trusted issuer URL, exactly as advertised in provider metadata. |
| `CHRONIVARO_OIDC_CLIENT_ID` | OIDC client identifier. |
| `CHRONIVARO_OIDC_CLIENT_SECRET` | Server-side client secret; keep it out of browser configuration and logs. |
| `CHRONIVARO_OIDC_PROVIDER_ID` | Optional server-selected provider ID used by the linking allowlist; defaults to `corporate`. |
| `CHRONIVARO_CONTEXT_PATH` | Optional deployed application context path when it cannot be derived automatically. For a WAR, the actual ServletContext path is used by default; for the embedded server, configure the same path with `--context-path`. |
| `CHRONIVARO_ALLOW_INSECURE_LOOPBACK` | Optional local-development switch for OIDC over HTTP. It permits OIDC only when the configured origin and direct client connection are both loopback. Password sessions do not require this switch; never use the OIDC exception in deployment. |

When set, `CHRONIVARO_PUBLIC_ORIGIN` must contain only scheme, host, and optional port, with no path or trailing slash.

When `CHRONIVARO_PUBLIC_ORIGIN` is absent, browser password sessions can work directly over HTTP or HTTPS using the request's scheme, host, and port. This does not inspect `X-Forwarded-*` headers: set the public origin explicitly when TLS terminates at a proxy or when the public URL differs from the direct connector. HTTP transmits passwords and session cookies without transport encryption, so use it only on a trusted network and prefer HTTPS for any deployed or internet-accessible service. OIDC still requires an explicitly configured origin and HTTPS, except for the explicit loopback development allowance above.

For example, the public browser origin `https://time.example.ch` and context path `/chronivaro` produce these exact
provider callback registrations:

```text
https://time.example.ch/chronivaro/rest/strolch/oidc/callback
https://time.example.ch/chronivaro/rest/strolch/oidc/link/callback
```

Register both URLs on the same confidential OIDC client. The client must support the authorization-code flow with
S256 PKCE. The issuer, client ID, and secret are configured on the server for both callbacks. Do not register wildcard,
HTTP, alternate-host, or browser-controlled redirect URLs. OIDC outcomes redirect only to fixed same-origin
Chronivaro views.

Production must terminate TLS at the public edge and use an HTTPS `CHRONIVARO_PUBLIC_ORIGIN`. Keep the application
connector reachable only through the trusted ingress/proxy. Configure Strolch's `RestfulStrolchComponent.forwardIgnoreIp`
to the single, fixed proxy peer address only when that proxy overwrites `X-Forwarded-For`; the framework trusts that
header only from the configured peer. Do not accept client-supplied forwarding headers or expose the connector directly
when this setting is active. Preserve the browser's `Origin` header. The application compares it to the configured
origin; without one, password sessions use the direct request origin. It never uses forwarding headers to derive origin.

When OIDC is enabled, provider metadata is validated during startup. Missing or invalid settings or unavailable
discovery disable only the OIDC resources; password login remains available. The provider ID is server-allowlisted and
defaults to `corporate`; do not accept arbitrary issuer URLs or provider identifiers from the browser.

The session cookie is `HttpOnly` and `SameSite=Strict`; it is `Secure` when the resolved browser origin uses HTTPS and is
not `Secure` for an HTTP origin. Its path includes the application context path; cookie domain remains host-only unless a
domain is deliberately configured in `RestfulStrolchComponent`. Mutating requests using cookies—including inherited
Strolch endpoints—require the server-issued CSRF header and exact resolved `Origin` (the configured origin, or the direct
request origin when no setting is present). The OIDC transaction cookie is scoped to the callback and
uses the framework's cross-site callback setting; the staged-link confirmation cookie is separate and HttpOnly.

## Browser API contract

All browser requests use same-origin credentials. The bootstrap endpoint returns a browser-bound `csrfToken` and sets a
pre-authentication cookie for anonymous users, or returns validated session metadata for an authenticated cookie. It
never returns the session token. Send that CSRF token in `X-CSRF-Token` and the exact `Origin` on every cookie-backed
mutation. The password field on the browser-session login endpoint is Base64-encoded by the current UI for wire
compatibility; Base64 is not encryption, so use HTTPS for deployed use.

| Operation | Method and path | Result |
| --- | --- | --- |
| Bootstrap session/CSRF | `GET /rest/chronivaro/v1/browser-session` | Anonymous or authenticated metadata, `csrfToken`, and OIDC availability; no token. |
| Password login | `POST /rest/chronivaro/v1/browser-session/login` | Accepts `{username, password, keepAlive?}`; rotates the HttpOnly cookie and returns metadata/CSRF only. |
| Refresh session | `POST /rest/chronivaro/v1/browser-session/refresh` | Requires an authenticated cookie and CSRF; rotates the cookie if refresh is enabled. |
| Local logout | `POST /rest/chronivaro/v1/browser-session/logout` | Requires an authenticated cookie and CSRF; revokes the local session and expires the cookie. |
| Start OIDC login | `POST /rest/strolch/oidc/login` | Empty body; returns `authorizationUri` after same-origin/CSRF validation. |
| Start identity link | `POST /rest/strolch/oidc/link/start` | Accepts `{providerId, password}`; returns `authorizationUri` after local-password reauthentication. |
| Link callback | `GET /rest/strolch/oidc/link/callback` | Stages the framework-verified identity and redirects to the fixed confirmation view. |
| Pending links | `GET /rest/strolch/oidc/link/pending` | Returns stages for the currently authenticated user/session only. |
| Confirm link | `POST /rest/strolch/oidc/link/confirm` | Accepts `{stageId, confirm: true}`; confirmation is session-bound and the stage ID is not proof. |
| Linked identities | `GET /rest/strolch/oidc/link/bindings` | Returns exact issuer/subject pairs for the current local account. |
| Unlink identity | `POST /rest/strolch/oidc/link/unlink` | Accepts `{issuer, subject, password}`; revokes all local-user sessions and reserves the identity pair. |

Successful link confirmation and unlink return no session cookie because Strolch revokes every user session. The UI then
bootstraps, receives an expired-cookie response, and requires the user to sign in again.

## Safe identity-store upgrade

OIDC linking requires Strolch `2.9.0-SNAPSHOT` external-identity support and the XML privilege persistence mode. Keep
OIDC disabled until the persistence upgrade has completed and been verified.

Chronivaro pins Strolch `2.9.0-SNAPSHOT`. Until the snapshot is published, build and install Strolch from the verified
source commit `b0102310ece749ab1d99ec52061e0818cdb70358` before building Chronivaro. Do not silently substitute an older
same-named artifact from a stale local Maven repository.

1. Stop every Chronivaro process and every other writer to the privilege XML files. Do not overlap an older Strolch
   process with the upgraded handler.
2. Back up the complete runtime directory, including configuration and all persisted privilege/users XML files. Verify
   that the backup can be restored before proceeding.
3. Use a single active writer on a local filesystem that supports reliable advisory file locks, same-directory atomic
   replacement, file synchronization, and directory synchronization. Do not use a network/shared filesystem or
   multi-host writer for this XML mode.
4. In `runtime/config/PrivilegeConfig.xml`, set `externalIdentitiesEnabled=true` on the **privilege**
   `XmlPersistenceHandler` only. Do not set it on the domain `PersistenceHandler` or enable OIDC before this step is
   complete.
5. Start one instance with the Strolch `2.9.0-SNAPSHOT` implementation. Verify that the external-identity marker is
   created beside the configured privilege users XML file, startup completes, and existing users/roles remain intact.
   Existing persisted sessions may be invalidated once because sessions are now bound to stable user IDs and
   authorization versions.
6. Only after the store is healthy, inject OIDC configuration and enable `CHRONIVARO_OIDC_ENABLED=true`. Test one
   existing account's password sign-in, explicit identity linking, OIDC sign-in, unlink, and required re-login before
   wider rollout.

The persistent marker prevents loading an upgraded store without external-identity support. A downgrade is not a
configuration toggle: stop the service and restore the complete pre-upgrade backup. Do not delete the marker or edit
identity XML by hand. If an XML replacement or sync fails, stop the application and reconcile the complete store from a
known-good backup before restarting; the write outcome may be uncertain.

## Linking, revocation, and recovery

The user must first authenticate locally, re-enter their local password, complete the provider flow, and explicitly
confirm the staged identity in the same still-active browser session. Strolch verifies and stages the exact `(issuer,
subject)` pair; Chronivaro never accepts provider claims or a browser-supplied stage ID as identity proof. Unknown,
unlinked, disabled, or locally unauthorized identities receive no session. Provider group/role claims do not grant
Chronivaro roles.

Link and unlink operations revoke all sessions for that local user, including the current session. The UI bootstraps the
expired cookie and requires sign-in again. Unlinking leaves a reservation for the exact identity pair; the pair cannot
automatically sign in or be linked to another account. Releasing a reservation requires the privileged, audited
Strolch `releaseLocalIdentityReservation` recovery operation, an expected owner check, and confirmation that no active
binding remains. There is no self-service reservation-release endpoint.

The login and linking resources keep pending transactions in process-local memory. Deploy exactly one application
instance while using these flows; sticky load balancing does not make the state shared. Restarting cancels in-progress
login/link flows, which users can start again. XML identity changes and audit writes are separate durability boundaries:
an audit failure does not roll back an already committed identity change. Preserve audit logs and reconcile them with
the privilege store during recovery.

Logout revokes the local Strolch session only. It does not promise to sign the user out of the identity provider.

## Logging and client compatibility

Do not enable request-body or Jersey payload logging on authentication routes. Chronivaro disables the WAR's Jersey
payload/tracing logger even if the general `restLoggingEntity` option is enabled. Strolch request logging redacts query
strings, cookies, and sensitive headers; keep it that way. Configure ingress, reverse-proxy, CDN, APM, and browser error
reporting to omit or redact callback query strings (`code` and `state`), cookies, authorization headers, client secrets,
password bodies, and OIDC payloads. Do not log full request bodies or the full callback URL.

The new browser UI clears legacy `localStorage` tokens and readable Strolch cookies and uses the HttpOnly session cookie.
Older custom browser clients that depend on the legacy endpoint's readable cookie must migrate. API clients that consume
the legacy token response and send the token in `Authorization` remain supported. Registration, password changes, and
API-token management remain available through the existing flows.