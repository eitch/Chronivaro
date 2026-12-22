package ch.eitchnet.chronivaro.rest.providers;

import jakarta.ws.rs.container.ContainerRequestContext;
import jakarta.ws.rs.core.Cookie;
import jakarta.ws.rs.core.HttpHeaders;
import jakarta.ws.rs.core.Response;
import li.strolch.rest.filters.AuthenticationRequestFilter;

import java.util.Set;

public class ChronivaroAuthenticationRequestFilter extends AuthenticationRequestFilter {
	private static final String BROWSER_SESSION_PATH = "chronivaro/v1/browser-session";

	@Override
	public void filter(ContainerRequestContext requestContext) {
		String authorization = requestContext.getHeaderString(HttpHeaders.AUTHORIZATION);
		Cookie sessionCookie = requestContext.getCookies().get(BrowserSessionSecurity.AUTHORIZATION_COOKIE);
		if (hasDuplicateCookie(requestContext, BrowserSessionSecurity.AUTHORIZATION_COOKIE)
				|| (sessionCookie != null && authorization != null && !authorization.isBlank())) {
			requestContext.abortWith(Response.status(Response.Status.BAD_REQUEST)
					.entity("Ambiguous authentication credentials")
					.build());
			return;
		}

		String method = requestContext.getMethod();
		boolean stateChanging = !"GET".equalsIgnoreCase(method) && !"HEAD".equalsIgnoreCase(method)
				&& !"OPTIONS".equalsIgnoreCase(method);
		Cookie browserCookie = requestContext.getCookies().get(BrowserSessionSecurity.PRE_AUTH_COOKIE);
		String path = requestContext.getUriInfo().getPath();
		boolean browserLogin = path.equals(BROWSER_SESSION_PATH + "/login");
		if (stateChanging && (sessionCookie != null || browserCookie != null || browserLogin)) {
			String binding = sessionCookie != null ? sessionCookie.getValue()
					: browserCookie != null ? browserCookie.getValue() : null;
			if (hasDuplicateCookie(requestContext, BrowserSessionSecurity.PRE_AUTH_COOKIE)
					|| !BrowserSessionSecurity.isValidCsrfRequest(requestContext, binding)) {
				requestContext.abortWith(Response.status(Response.Status.FORBIDDEN)
						.entity("Invalid origin or CSRF token")
						.build());
				return;
			}
		}
		if ("GET".equalsIgnoreCase(method) && BROWSER_SESSION_PATH.equals(path))
			return;

		super.filter(requestContext);
	}

	private static boolean hasDuplicateCookie(ContainerRequestContext requestContext, String cookieName) {
		String cookieHeader = requestContext.getHeaderString(HttpHeaders.COOKIE);
		if (cookieHeader == null)
			return false;

		int count = 0;
		for (String cookie : cookieHeader.split(";")) {
			if (cookie.stripLeading().startsWith(cookieName + "="))
				count++;
		}
		return count > 1;
	}

	@Override
	protected Set<String> getUnsecuredPaths() {
		Set<String> unsecuredPaths = super.getUnsecuredPaths();
		unsecuredPaths.add(BROWSER_SESSION_PATH);
		unsecuredPaths.add(BROWSER_SESSION_PATH + "/login");
		unsecuredPaths.add("chronivaro/v1/complete-registration");
		unsecuredPaths.add("chronivaro/v1/version");
		unsecuredPaths.add("chronivaro/v1/branding");
		unsecuredPaths.add("chronivaro/v1/branding/logo");
		unsecuredPaths.add("chronivaro/v1/system/branding");
		unsecuredPaths.add("chronivaro/v1/system/branding/logo");
		unsecuredPaths.add("chronivaro/v1/system/version");
		unsecuredPaths.add("chronivaro/v1/system/health");
		unsecuredPaths.add("chronivaro/v1/system/readiness");
		unsecuredPaths.add("chronivaro/v1/system/metrics");
		return unsecuredPaths;
	}
}
