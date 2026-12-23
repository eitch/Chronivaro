package ch.eitchnet.chronivaro.rest.resource;

import ch.eitchnet.chronivaro.rest.providers.BrowserSessionSecurity;
import ch.eitchnet.chronivaro.rest.ChronivaroOidcRegistration;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.Context;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.NewCookie;
import jakarta.ws.rs.core.Response;
import li.strolch.privilege.model.Certificate;
import li.strolch.rest.RestfulStrolchComponent;
import li.strolch.runtime.sessions.StrolchSessionHandler;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.concurrent.TimeUnit;

import static li.strolch.rest.StrolchRestfulConstants.STROLCH_AUTHORIZATION;
import static li.strolch.rest.StrolchRestfulConstants.STROLCH_CERTIFICATE;
import static li.strolch.rest.helper.RestfulHelper.getRemoteIp;

@Path("chronivaro/v1/browser-session")
@Produces(MediaType.APPLICATION_JSON)
public class BrowserSessionResource {
	private static final String CSRF_TOKEN = "csrfToken";
	private static final int PRE_AUTH_COOKIE_MAX_AGE = -1;

	@GET
	public Response bootstrap(@Context HttpServletRequest request) {
		if (BrowserSessionSecurity.getBrowserOrigin(request) == null)
			return error(request, Response.Status.SERVICE_UNAVAILABLE,
					"Browser origin is invalid or could not be determined");

		StrolchSessionHandler sessionHandler = sessionHandler();
		String source = getRemoteIp(request);
		String authToken = BrowserSessionSecurity.getCookie(request, STROLCH_AUTHORIZATION);
		Certificate certificate = null;
		if (authToken != null && !authToken.isBlank()) {
			try {
				certificate = sessionHandler.validate(authToken, source);
			} catch (Exception e) {
				return anonymousResponse(request, true);
			}
		}

		String csrfBinding;
		NewCookie[] cookies;
		if (certificate == null) {
			String browserId = BrowserSessionSecurity.getCookie(request, BrowserSessionSecurity.PRE_AUTH_COOKIE);
			if (browserId == null || browserId.isBlank())
				browserId = BrowserSessionSecurity.createBrowserId();
			csrfBinding = browserId;
			cookies = new NewCookie[]{createCookie(request, BrowserSessionSecurity.PRE_AUTH_COOKIE, browserId,
					PRE_AUTH_COOKIE_MAX_AGE, true)};
		} else {
			csrfBinding = authToken;
			cookies = new NewCookie[]{createCookie(request, STROLCH_AUTHORIZATION, authToken,
					getCookieMaxAge(certificate), true), expireCookie(request, BrowserSessionSecurity.PRE_AUTH_COOKIE, true)};
		}

		JsonObject response = certificate == null ? new JsonObject() : toSessionJson(certificate);
		response.addProperty("authenticated", certificate != null);
		response.addProperty(CSRF_TOKEN, BrowserSessionSecurity.createCsrfToken(request, csrfBinding));
		String oidcProviderId = ChronivaroOidcRegistration.registeredProviderId();
		response.addProperty("oidcEnabled", oidcProviderId != null);
		if (oidcProviderId != null)
			response.addProperty("oidcProviderId", oidcProviderId);
		return ok(request, response, withLegacyCookieExpirations(request, cookies));
	}

	@POST
	@Path("login")
	@Consumes(MediaType.APPLICATION_JSON)
	public Response login(@Context HttpServletRequest request, String data) {
		if (!BrowserSessionSecurity.isValidCsrfRequest(request,
				BrowserSessionSecurity.getCookie(request, BrowserSessionSecurity.PRE_AUTH_COOKIE)))
			return error(request, Response.Status.FORBIDDEN, "Invalid origin or CSRF token");

		JsonObject input;
		try {
			input = com.google.gson.JsonParser.parseString(data).getAsJsonObject();
		} catch (Exception e) {
			return error(request, Response.Status.BAD_REQUEST, "Invalid login request");
		}

		String username = input.has("username") && !input.get("username").isJsonNull()
				? input.get("username").getAsString() : "";
		String encodedPassword = input.has("password") && !input.get("password").isJsonNull()
				? input.get("password").getAsString() : "";
		if (username.isBlank() || encodedPassword.isBlank())
			return error(request, Response.Status.BAD_REQUEST, "Username and password are required");

		char[] password;
		try {
			password = new String(Base64.getDecoder().decode(encodedPassword), StandardCharsets.UTF_8).toCharArray();
		} catch (IllegalArgumentException e) {
			return error(request, Response.Status.BAD_REQUEST, "Invalid login request");
		}

		StrolchSessionHandler sessionHandler = sessionHandler();
		String source = getRemoteIp(request);
		try {
			String oldToken = BrowserSessionSecurity.getCookie(request, STROLCH_AUTHORIZATION);
			if (oldToken != null && !oldToken.isBlank()) {
				try {
					sessionHandler.invalidate(sessionHandler.validate(oldToken, source));
				} catch (Exception ignored) {
					// An expired browser session needs no additional invalidation.
				}
			}

			boolean keepAlive = input.has("keepAlive") && input.get("keepAlive").getAsBoolean();
			Certificate certificate = sessionHandler.authenticate(username, password, source,
					li.strolch.privilege.model.Usage.ANY, keepAlive);
			String authToken = certificate.getAuthToken();
			JsonObject response = toSessionJson(certificate);
			response.addProperty("authenticated", true);
			response.addProperty(CSRF_TOKEN, BrowserSessionSecurity.createCsrfToken(request, authToken));
			return ok(request, response, withLegacyCookieExpirations(request,
					createCookie(request, STROLCH_AUTHORIZATION, authToken, getCookieMaxAge(certificate), true),
					expireCookie(request, BrowserSessionSecurity.PRE_AUTH_COOKIE, true)));
		} catch (Exception e) {
			return error(request, Response.Status.UNAUTHORIZED, "Invalid username or password");
		} finally {
			Arrays.fill(password, '\0');
		}
	}

	@POST
	@Path("refresh")
	public Response refresh(@Context HttpServletRequest request) {
		Certificate certificate = (Certificate) request.getAttribute(STROLCH_CERTIFICATE);
		if (certificate == null)
			return error(request, Response.Status.UNAUTHORIZED, "User is not authenticated");
		if (!sessionHandler().isRefreshAllowed())
			return error(request, Response.Status.FORBIDDEN, "Session refresh is disabled");

		try {
			Certificate refreshed = sessionHandler().refreshSession(certificate, getRemoteIp(request));
			String authToken = refreshed.getAuthToken();
			JsonObject response = toSessionJson(refreshed);
			response.addProperty("authenticated", true);
			response.addProperty(CSRF_TOKEN, BrowserSessionSecurity.createCsrfToken(request, authToken));
			return ok(request, response, withLegacyCookieExpirations(request,
					createCookie(request, STROLCH_AUTHORIZATION, authToken, getCookieMaxAge(refreshed), true)));
		} catch (Exception e) {
			return error(request, Response.Status.UNAUTHORIZED, "Session refresh failed");
		}
	}

	@POST
	@Path("logout")
	public Response logout(@Context HttpServletRequest request) {
		Certificate certificate = (Certificate) request.getAttribute(STROLCH_CERTIFICATE);
		if (certificate != null)
			sessionHandler().invalidate(certificate);

		String browserId = BrowserSessionSecurity.createBrowserId();
		JsonObject response = new JsonObject();
		response.addProperty("authenticated", false);
		response.addProperty(CSRF_TOKEN, BrowserSessionSecurity.createCsrfToken(request, browserId));
		return ok(request, response, withLegacyCookieExpirations(request,
				expireCookie(request, STROLCH_AUTHORIZATION, true),
				createCookie(request, BrowserSessionSecurity.PRE_AUTH_COOKIE, browserId, PRE_AUTH_COOKIE_MAX_AGE, true)));
	}

	public static NewCookie createSessionCookie(HttpServletRequest request, Certificate certificate) {
		return createCookie(request, STROLCH_AUTHORIZATION, certificate.getAuthToken(), getCookieMaxAge(certificate), true);
	}

	public static NewCookie expireSessionCookie(HttpServletRequest request) {
		return expireCookie(request, STROLCH_AUTHORIZATION, true);
	}

	private static JsonObject toSessionJson(Certificate certificate) {
		JsonObject response = new JsonObject();
		response.addProperty("userId", certificate.getUserId());
		response.addProperty("username", certificate.getUsername());
		response.addProperty("firstname", certificate.getFirstname());
		response.addProperty("lastname", certificate.getLastname());
		response.addProperty("locale", certificate.getLocale().toLanguageTag());
		response.addProperty("keepAlive", certificate.isKeepAlive());
		response.addProperty("refreshAllowed", sessionHandler().isRefreshAllowed());
		JsonArray roles = new JsonArray();
		certificate.getUserRoles().forEach(roles::add);
		response.add("roles", roles);
		return response;
	}

	private static Response anonymousResponse(HttpServletRequest request, boolean clearAuthorization) {
		String browserId = BrowserSessionSecurity.createBrowserId();
		JsonObject response = new JsonObject();
		response.addProperty("authenticated", false);
		response.addProperty(CSRF_TOKEN, BrowserSessionSecurity.createCsrfToken(request, browserId));
		if (clearAuthorization)
			return ok(request, response, withLegacyCookieExpirations(request,
					expireCookie(request, STROLCH_AUTHORIZATION, true),
					createCookie(request, BrowserSessionSecurity.PRE_AUTH_COOKIE, browserId,
							PRE_AUTH_COOKIE_MAX_AGE, true)));
		return ok(request, response, withLegacyCookieExpirations(request,
				createCookie(request, BrowserSessionSecurity.PRE_AUTH_COOKIE, browserId, PRE_AUTH_COOKIE_MAX_AGE, true)));
	}

	private static Response ok(HttpServletRequest request, JsonObject entity, NewCookie... cookies) {
		Response.ResponseBuilder response = Response.ok(entity.toString(), MediaType.APPLICATION_JSON)
				.header("Cache-Control", "no-store")
				.header("Pragma", "no-cache");
		if (cookies != null) {
			for (NewCookie cookie : cookies) {
				if (cookie != null)
					response.cookie(cookie);
			}
		}
		return response.build();
	}

	private static Response error(HttpServletRequest request, Response.Status status, String message) {
		JsonObject entity = new JsonObject();
		entity.addProperty("msg", message);
		return Response.status(status)
				.type(MediaType.APPLICATION_JSON)
				.entity(entity.toString())
				.header("Cache-Control", "no-store")
				.build();
	}

	private static StrolchSessionHandler sessionHandler() {
		return RestfulStrolchComponent.getInstance().getSessionHandler();
	}

	private static int getCookieMaxAge(Certificate certificate) {
		StrolchSessionHandler sessionHandler = sessionHandler();
		if (certificate.isKeepAlive())
			return (int) TimeUnit.MINUTES.toSeconds(sessionHandler.getSessionMaxKeepAliveMinutes());
		return RestfulStrolchComponent.getInstance().getCookieMaxAge();
	}

	private static NewCookie createCookie(HttpServletRequest request, String name, String value, int maxAge,
			boolean httpOnly) {
		return cookieBuilder(request, name, value)
				.maxAge(maxAge)
				.httpOnly(httpOnly)
				.secure(BrowserSessionSecurity.isSecureCookie(request))
				.sameSite(NewCookie.SameSite.STRICT)
				.build();
	}

	private static NewCookie expireCookie(HttpServletRequest request, String name, boolean httpOnly) {
		return cookieBuilder(request, name, "")
				.maxAge(0)
				.httpOnly(httpOnly)
				.secure(BrowserSessionSecurity.isSecureCookie(request))
				.sameSite(NewCookie.SameSite.STRICT)
				.build();
	}

	private static NewCookie.Builder cookieBuilder(HttpServletRequest request, String name, String value) {
		RestfulStrolchComponent restful = RestfulStrolchComponent.getInstance();
		String contextPath = request.getContextPath();
		String componentPath = restful.isPathSet() ? restful.getPath() : "/";
		if (!componentPath.startsWith("/"))
			componentPath = "/" + componentPath;
		String path = (contextPath == null ? "" : contextPath) + componentPath;
		NewCookie.Builder builder = new NewCookie.Builder(name);
		builder.value(value);
		builder.path(path);
		if (restful.isDomainSet())
			builder.domain(restful.getDomain());
		return builder;
	}

	private static NewCookie[] withLegacyCookieExpirations(HttpServletRequest request, NewCookie... cookies) {
		List<NewCookie> responseCookies = new ArrayList<>(List.of(cookies));
		NewCookie[] legacyExpirations = createLegacyCookieExpirations(request, cookies);
		responseCookies.addAll(List.of(legacyExpirations));
		return responseCookies.toArray(NewCookie[]::new);
	}

	private static NewCookie[] createLegacyCookieExpirations(HttpServletRequest request, NewCookie[] replacementCookies) {
		RestfulStrolchComponent restful = RestfulStrolchComponent.getInstance();
		String origin = BrowserSessionSecurity.getBrowserOrigin(request);
		if (origin == null)
			return new NewCookie[0];
		String domain = restful.isDomainSet() ? restful.getDomain()
				: URI.create(origin).getHost();
		String path = restful.isPathSet() ? restful.getPath() : "/";
		if (!path.startsWith("/"))
			path = "/" + path;

		NewCookie[] legacyCookies;
		try {
			legacyCookies = new NewCookie[]{legacyExpiredCookie(request, STROLCH_AUTHORIZATION, path, domain),
					legacyExpiredCookie(request, li.strolch.rest.StrolchRestfulConstants.STROLCH_AUTHORIZATION_EXPIRATION_DATE,
							path, domain)};
		} catch (IllegalArgumentException e) {
			return new NewCookie[0];
		}
		String requestHost = URI.create(origin).getHost();
		return Arrays.stream(legacyCookies)
				.filter(legacyCookie -> !replacesSameCookie(legacyCookie, replacementCookies, requestHost))
				.toArray(NewCookie[]::new);
	}

	private static boolean replacesSameCookie(NewCookie legacyCookie, NewCookie[] replacementCookies, String requestHost) {
		return Arrays.stream(replacementCookies)
				.filter(Objects::nonNull)
				.anyMatch(replacementCookie -> Objects.equals(legacyCookie.getName(), replacementCookie.getName())
						&& Objects.equals(legacyCookie.getPath(), replacementCookie.getPath())
						&& Objects.equals(effectiveCookieDomain(legacyCookie, requestHost),
							effectiveCookieDomain(replacementCookie, requestHost)));
	}

	private static String effectiveCookieDomain(NewCookie cookie, String requestHost) {
		String domain = cookie.getDomain();
		if (domain == null || domain.isBlank())
			domain = requestHost;
		return domain.toLowerCase(Locale.ROOT).replaceFirst("^\\.+", "");
	}

	private static NewCookie legacyExpiredCookie(HttpServletRequest request, String name, String path, String domain) {
		return new NewCookie.Builder(name)
				.value("")
				.path(path)
				.domain(domain)
				.maxAge(0)
				.expiry(new Date(0))
				.httpOnly(false)
				.secure(BrowserSessionSecurity.isSecureCookie(request))
				.sameSite(NewCookie.SameSite.STRICT)
				.build();
	}
}