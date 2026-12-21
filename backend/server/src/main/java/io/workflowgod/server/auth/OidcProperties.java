package io.workflowgod.server.auth;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Company sign-in straight with an identity provider that speaks OpenID Connect (Microsoft Entra ID,
 * Okta, Google Workspace, Keycloak, Auth0 and others), without a sign-in proxy.
 *
 * @param issuer       the provider's issuer address, such as https://login.microsoftonline.com/{tenant}/v2.0; empty turns this off
 * @param clientId     the app's client id at the provider
 * @param clientSecret the app's client secret (keep it in an environment variable)
 * @param redirectUri  where the provider sends people back: this server's /api/auth/oidc/callback, exactly as registered
 * @param claim        which claim names the person: email (default) or preferred_username, upn, sub
 * @param autoCreate   add people the first time they sign in (as workers with no teams)
 * @param label        the button's words on the sign-in page
 */
@ConfigurationProperties("workflow-god.oidc")
public record OidcProperties(String issuer, String clientId, String clientSecret, String redirectUri, String claim, Boolean autoCreate,
                             String label) {

    public boolean enabled() {
        return issuer != null && !issuer.isBlank() && clientId != null && !clientId.isBlank();
    }

    public String claimOrDefault() {
        return claim == null || claim.isBlank() ? "email" : claim.strip();
    }

    public boolean autoCreateOrDefault() {
        return Boolean.TRUE.equals(autoCreate);
    }

    public String labelOrDefault() {
        return label == null || label.isBlank() ? "Sign in with your company account" : label.strip();
    }
}
