package ch.eitchnet.chronivaro.rest;

import ch.eitchnet.chronivaro.rest.providers.BrowserSessionSecurity;
import li.strolch.oidc.OidcClientConfiguration;
import li.strolch.oidc.StrolchOidcClient;
import li.strolch.oidc.web.OidcWebConfiguration;
import li.strolch.oidc.web.OidcWebLinkConfiguration;
import li.strolch.oidc.web.OidcWebLinkResource;
import li.strolch.oidc.web.OidcWebResource;
import li.strolch.oidc.web.StrolchOidcWebClient;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.net.URI;
import java.util.Map;
import java.util.Optional;

public final class ChronivaroOidcRegistration {
	private static final Logger logger = LoggerFactory.getLogger(ChronivaroOidcRegistration.class);
	private static final String ENABLED_PROPERTY = "chronivaro.oidc.enabled";
	private static final String ISSUER_PROPERTY = "chronivaro.oidc.issuer";
	private static final String CLIENT_ID_PROPERTY = "chronivaro.oidc.clientId";
	private static final String CLIENT_SECRET_PROPERTY = "chronivaro.oidc.clientSecret";
	private static final String PROVIDER_ID_PROPERTY = "chronivaro.oidc.providerId";
	private static final String CONTEXT_PATH_PROPERTY = "chronivaro.context.path";
	private static volatile String registeredProviderId;
	private static volatile String deployedContextPath;

	private ChronivaroOidcRegistration() {
	}

	public static Optional<OidcResources> create(String applicationContextPath) {
		registeredProviderId = null;
		String enabled = setting(ENABLED_PROPERTY, "CHRONIVARO_OIDC_ENABLED");
		if (enabled == null || "false".equalsIgnoreCase(enabled.trim()))
			return Optional.empty();
		if (!"true".equalsIgnoreCase(enabled.trim())) {
			logger.warn("OIDC login is disabled because its enabled setting is invalid");
			return Optional.empty();
		}

		try {
			String origin = BrowserSessionSecurity.getConfiguredOrigin();
			if (origin == null)
				throw new IllegalArgumentException("Browser origin is not configured");
			String issuer = requiredSetting(ISSUER_PROPERTY, "CHRONIVARO_OIDC_ISSUER");
			String clientId = requiredSetting(CLIENT_ID_PROPERTY, "CHRONIVARO_OIDC_CLIENT_ID");
			String clientSecret = requiredSetting(CLIENT_SECRET_PROPERTY, "CHRONIVARO_OIDC_CLIENT_SECRET");
			String providerId = setting(PROVIDER_ID_PROPERTY, "CHRONIVARO_OIDC_PROVIDER_ID");
			if (providerId == null)
				providerId = "corporate";
			boolean allowHttpLoopback = BrowserSessionSecurity.isInsecureLoopbackOriginConfigured();
			String contextPath = normalizeContextPath(applicationContextPath);
			URI callbackUri = URI.create(origin + contextPath + "/rest/strolch/oidc/callback");
			URI linkCallbackUri = URI.create(origin + contextPath + "/rest/strolch/oidc/link/callback");
			OidcWebConfiguration webConfiguration = new OidcWebConfiguration(callbackUri,
					URI.create(origin + contextPath + "/#sso-success"),
					URI.create(origin + contextPath + "/#sso-pending"),
					URI.create(origin + contextPath + "/#sso-denied"),
					URI.create(origin + contextPath + "/#sso-failed"), allowHttpLoopback);
			OidcClientConfiguration clientConfiguration = OidcClientConfiguration.withDefaults(URI.create(issuer), clientId,
					clientSecret, callbackUri, allowHttpLoopback);
			StrolchOidcWebClient webClient = new StrolchOidcWebClient(new StrolchOidcClient(clientConfiguration));
			OidcClientConfiguration linkClientConfiguration = OidcClientConfiguration.withDefaults(URI.create(issuer),
					clientId, clientSecret, linkCallbackUri, allowHttpLoopback);
			StrolchOidcWebClient linkWebClient = new StrolchOidcWebClient(
					new StrolchOidcClient(linkClientConfiguration));
			OidcWebLinkConfiguration linkConfiguration = new OidcWebLinkConfiguration(linkCallbackUri,
					URI.create(origin + contextPath + "/"), allowHttpLoopback);
			OidcWebLinkResource linkResource = new OidcWebLinkResource(linkConfiguration,
					Map.of(providerId, () -> linkWebClient), new ChronivaroOidcLinkApplication(providerId));
			OidcWebResource loginResource = new OidcWebResource(webConfiguration, () -> webClient,
					new ChronivaroOidcApplication());
			registeredProviderId = providerId;
			logger.info("OIDC login resource registered");
			return Optional.of(new OidcResources(loginResource, linkResource));
		} catch (Exception e) {
			logger.warn("OIDC login is disabled because configuration or provider metadata is invalid ({})",
					e.getClass().getSimpleName());
			return Optional.empty();
		}
	}

	public static String registeredProviderId() {
		return registeredProviderId;
	}

	public record OidcResources(OidcWebResource loginResource, OidcWebLinkResource linkResource) {
	}

	public static String configuredContextPath() {
		String configured = setting(CONTEXT_PATH_PROPERTY, "CHRONIVARO_CONTEXT_PATH");
		if (configured != null)
			return configured;
		return deployedContextPath == null ? "" : deployedContextPath;
	}

	public static void setDeployedContextPath(String contextPath) {
		deployedContextPath = contextPath;
	}

	private static String normalizeContextPath(String contextPath) {
		if (contextPath == null || contextPath.isBlank() || "/".equals(contextPath.trim()))
			return "";
		String path = contextPath.trim();
		if (!path.startsWith("/"))
			path = "/" + path;
		while (path.endsWith("/"))
			path = path.substring(0, path.length() - 1);
		URI uri = URI.create(path);
		if (!path.equals(uri.getRawPath()) || uri.getRawQuery() != null || uri.getRawFragment() != null
				|| path.contains("//") || path.contains("\\") || !uri.normalize().getRawPath().equals(path))
			throw new IllegalArgumentException("Application context path is invalid");
		return path;
	}

	private static String requiredSetting(String property, String environmentVariable) {
		String value = setting(property, environmentVariable);
		if (value == null)
			throw new IllegalArgumentException("Required OIDC setting is missing");
		return value;
	}

	private static String setting(String property, String environmentVariable) {
		String value = System.getProperty(property);
		if (value == null || value.isBlank())
			value = System.getenv(environmentVariable);
		if (value == null || value.isBlank())
			return null;
		return value.trim();
	}
}