# Company sign-in (single sign-on)

Workflow God can let people sign in with their company account (Microsoft Entra ID, Okta, Google
Workspace, Keycloak and others) in two ways: **directly with OpenID Connect** (see the last section),
or through a **sign-in proxy**: a small service in front of Workflow God
that sends people to the company's sign-in page and then passes on who they are in a header.
Common choices are [oauth2-proxy](https://oauth2-proxy.github.io/oauth2-proxy/), Azure App Proxy,
Cloudflare Access, or the gateway that comes with Okta or Keycloak.

Workflow God trusts that header **only from the proxy's own network addresses**, so nobody can
sign in as someone else by sending the header themselves.

## Settings

| Setting | Meaning |
| --- | --- |
| `WG_SSO_HEADER` | The header with the person's email or user id, for example `X-Forwarded-Email`. Setting it turns company sign-in on. |
| `WG_SSO_NAME_HEADER` | Optional header with their display name, for example `X-Forwarded-User`. |
| `WG_SSO_TRUSTED_PROXIES` | Required. The proxy's addresses or ranges, comma separated, for example `10.0.3.0/24`. |
| `WG_SSO_AUTO_CREATE` | `true` adds people the first time they sign in, as workers with no teams; an admin then adds their teams. Default `false`: only people an admin added can sign in. |
| `WG_SSO_PASSWORD_LOGIN` | `false` hides the user id and password form, so everyone uses the company account. Default `true` (handy for a break-glass admin). |

People are matched by user id or email. Switching someone off in **Users** stops them even if the
company account still works.

## How it fits together

1. The sign-in page shows **Sign in with your company account**, which opens `/api/auth/sso`.
2. The proxy protects that address: it signs the person in with the company, then forwards the
   request with the identity header.
3. Workflow God checks the request came from a trusted proxy address, finds (or adds) the person,
   starts a normal session and sends them to the screens.

Only `/api/auth/sso` needs the proxy's protection; the rest works with the session cookie as usual,
so the proxy can sit in front of the whole site or just that path.

## Example: oauth2-proxy with Microsoft Entra ID

```bash
oauth2-proxy \
  --provider=entra-id --oidc-issuer-url=https://login.microsoftonline.com/<tenant-id>/v2.0 \
  --client-id=<app-id> --client-secret=<secret> --cookie-secret=<32 random bytes> \
  --email-domain=yourcompany.com \
  --upstream=http://workflow-god:8080 --http-address=0.0.0.0:4180 \
  --pass-user-headers=true --set-xauthrequest=true
```

```bash
WG_SSO_HEADER=X-Forwarded-Email
WG_SSO_NAME_HEADER=X-Forwarded-Preferred-Username
WG_SSO_TRUSTED_PROXIES=10.0.3.15      # the oauth2-proxy container's address
WG_SECURE_COOKIES=true
```

Behind a load balancer, also set `server.forward-headers-strategy: framework` so Workflow God sees the
proxy's address correctly.

## Direct connection with OpenID Connect

No proxy needed. Register Workflow God as a web app at your identity provider with the redirect address
`https://<your server>/api/auth/oidc/callback`, then set:

| Setting | What it is |
| --- | --- |
| `WG_OIDC_ISSUER` | The provider's issuer, e.g. `https://login.microsoftonline.com/<tenant id>/v2.0`, `https://<org>.okta.com`, `https://accounts.google.com` |
| `WG_OIDC_CLIENT_ID`, `WG_OIDC_CLIENT_SECRET` | From the app registration. Keep the secret in an environment variable or secret store. |
| `WG_OIDC_REDIRECT_URI` | Exactly the redirect address you registered. |
| `WG_OIDC_CLAIM` | Which claim names the person: `email` (default), `preferred_username` or `upn`. It must match a person's login or email in Workflow God. |
| `WG_OIDC_AUTO_CREATE` | `true` adds people the first time they sign in, as workers with no teams. Default `false`. |
| `WG_OIDC_LABEL` | The button's words, e.g. `Sign in with Microsoft`. |
| `WG_SSO_PASSWORD_LOGIN` | `false` hides the password form, so everyone uses the company sign-in. |

How it is checked: the server uses the authorization code flow with PKCE. The random state, nonce and
code verifier live in an encrypted, HttpOnly cookie for 10 minutes. The ID token must be signed with
RS256 or ES256 by one of the keys the provider publishes (keys are refreshed when they rotate), and its
issuer, audience, expiry, issue time and nonce must all match. Provider addresses must use https. An
email claim marked unverified is refused. When something doesn't match, the person lands back on the
sign-in page with the reason, and nobody is signed in.

## How the code fits together

The sign-in logic lives in `backend/server/src/main/java/io/workflowgod/server/auth`: `SsoGate` decides
who a proxied request is, `Oidc` runs the OpenID Connect flow and checks tokens, and `Accounts.ssoLogin`
finds or adds the person and starts a session.
