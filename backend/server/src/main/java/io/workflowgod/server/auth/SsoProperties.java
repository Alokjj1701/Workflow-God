package io.workflowgod.server.auth;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Company single sign-on through a sign-in proxy (for example oauth2-proxy, Azure App Proxy or an
 * Okta or Keycloak gateway). The proxy signs people in with the company's identity provider and
 * passes who they are in a header; Workflow God trusts that header only from the proxy's addresses.
 *
 * @param header         the header with the person's user id or email, such as X-Forwarded-Email; empty turns SSO off
 * @param nameHeader     optional header with their display name
 * @param trustedProxies addresses or ranges (10.0.0.0/8) of the proxy; required, so the header can't be faked
 * @param autoCreate     add people the first time they sign in (as workers with no teams; an admin adds teams)
 * @param passwordLogin  whether the user id and password form stays available
 */
@ConfigurationProperties("workflow-god.sso")
public record SsoProperties(String header, String nameHeader, String trustedProxies, Boolean autoCreate, Boolean passwordLogin) {

    public boolean enabled() {
        return header != null && !header.isBlank();
    }

    public boolean autoCreateOrDefault() {
        return Boolean.TRUE.equals(autoCreate);
    }

    public boolean passwordLoginOrDefault() {
        return passwordLogin == null || passwordLogin;
    }
}
