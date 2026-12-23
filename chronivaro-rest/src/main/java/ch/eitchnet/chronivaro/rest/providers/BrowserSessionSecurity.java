package ch.eitchnet.chronivaro.rest.providers;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.ws.rs.container.ContainerRequestContext;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.net.InetAddress;
import java.net.URI;
import java.net.URISyntaxException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;

import static li.strolch.rest.StrolchRestfulConstants.STROLCH_AUTHORIZATION;

public final class BrowserSessionSecurity {
	public static final String AUTHORIZATION_COOKIE = STROLCH_AUTHORIZATION;
	public static final String PRE_AUTH_COOKIE = "chronivaroBrowser";
	public static final String CSRF_HEADER = "X-CSRF-Token";
	private static final String ORIGIN_PROPERTY = "chronivaro.publicOrigin";
	private static final String ALLOW_INSECURE_LOOPBACK_PROPERTY = "chronivaro.allowInsecureLoopback";
	private static final byte[] CSRF_SECRET = new byte[32];
	private static final SecureRandom RANDOM = new SecureRandom();

	static {
		RANDOM.nextBytes(CSRF_SECRET);
	}

	private BrowserSessionSecurity() {
	}

	public static String createBrowserId() {
		byte[] bytes = new byte[32];
		RANDOM.nextBytes(bytes);
		return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
	}

	public static String createCsrfToken(HttpServletRequest request, String binding) {
		return createCsrfToken(binding, getBrowserOrigin(request));
	}

	private static String createCsrfToken(String binding, String origin) {
		if (binding == null || binding.isBlank())
			throw new IllegalArgumentException("CSRF binding must not be empty");
		if (origin == null)
			throw new IllegalStateException("The browser origin is invalid or could not be determined");

		byte[] nonce = new byte[32];
		RANDOM.nextBytes(nonce);
		String encodedNonce = Base64.getUrlEncoder().withoutPadding().encodeToString(nonce);
		return encodedNonce + "." + sign(binding, encodedNonce, origin);
	}

	public static boolean isValidCsrfRequest(ContainerRequestContext request, String binding) {
		String origin = getBrowserOrigin(request);
		return binding != null && isExactOrigin(request.getHeaderString("Origin"), origin)
				&& isValidCsrfToken(binding, request.getHeaderString(CSRF_HEADER), origin);
	}

	public static boolean isValidCsrfRequest(HttpServletRequest request, String binding) {
		String origin = getBrowserOrigin(request);
		return binding != null && isExactOrigin(request.getHeader("Origin"), origin)
				&& isValidCsrfToken(binding, request.getHeader(CSRF_HEADER), origin);
	}

	public static String getCookie(HttpServletRequest request, String cookieName) {
		jakarta.servlet.http.Cookie[] cookies = request.getCookies();
		if (cookies == null)
			return null;

		String value = null;
		for (jakarta.servlet.http.Cookie cookie : cookies) {
			if (cookieName.equals(cookie.getName())) {
				if (value != null)
					return null;
				value = cookie.getValue();
			}
		}
		return value;
	}

	public static String getConfiguredOrigin() {
		String configuredOrigin = configuredOriginSetting();
		if (configuredOrigin == null)
			return null;

		try {
			URI uri = URI.create(configuredOrigin.trim());
			String scheme = uri.getScheme();
			String host = uri.getHost();
			if (scheme == null || host == null || uri.getRawUserInfo() != null || uri.getRawQuery() != null
					|| uri.getRawFragment() != null || (uri.getRawPath() != null && !uri.getRawPath().isEmpty()))
				return null;

			return normalizeOrigin(scheme, host, uri.getPort());
		} catch (IllegalArgumentException e) {
			return null;
		}
	}

	public static String getBrowserOrigin(HttpServletRequest request) {
		if (configuredOriginSetting() != null)
			return getConfiguredOrigin();
		return normalizeOrigin(request.getScheme(), request.getServerName(), request.getServerPort());
	}

	private static String getBrowserOrigin(ContainerRequestContext request) {
		if (configuredOriginSetting() != null)
			return getConfiguredOrigin();
		URI baseUri = request.getUriInfo().getBaseUri();
		return normalizeOrigin(baseUri.getScheme(), baseUri.getHost(), baseUri.getPort());
	}

	public static boolean isSecureCookie(HttpServletRequest request) {
		String origin = getBrowserOrigin(request);
		return origin == null || origin.startsWith("https://");
	}

	public static boolean isInsecureLoopbackAllowed(HttpServletRequest request) {
		if (!isInsecureLoopbackOriginConfigured())
			return false;

		try {
			return InetAddress.getByName(request.getRemoteAddr()).isLoopbackAddress();
		} catch (Exception e) {
			return false;
		}
	}

	public static boolean isInsecureLoopbackOriginConfigured() {
		String allow = System.getProperty(ALLOW_INSECURE_LOOPBACK_PROPERTY);
		if (allow == null || allow.isBlank())
			allow = System.getenv("CHRONIVARO_ALLOW_INSECURE_LOOPBACK");
		if (!Boolean.parseBoolean(allow))
			return false;

		String origin = getConfiguredOrigin();
		if (origin == null || !origin.startsWith("http://"))
			return false;

		try {
			URI uri = URI.create(origin);
			String host = uri.getHost();
			boolean originIsLoopback = "localhost".equalsIgnoreCase(host) || "127.0.0.1".equals(host)
					|| "::1".equals(host) || "[::1]".equals(host);
			return originIsLoopback;
		} catch (Exception e) {
			return false;
		}
	}

	private static String configuredOriginSetting() {
		String configuredOrigin = System.getProperty(ORIGIN_PROPERTY);
		if (configuredOrigin == null || configuredOrigin.isBlank())
			configuredOrigin = System.getenv("CHRONIVARO_PUBLIC_ORIGIN");
		if (configuredOrigin == null || configuredOrigin.isBlank())
			return null;
		return configuredOrigin.trim();
	}

	private static String normalizeOrigin(String scheme, String host, int port) {
		if (scheme == null || host == null || port < -1 || port > 65535)
			return null;

		scheme = scheme.toLowerCase();
		if (!"http".equals(scheme) && !"https".equals(scheme))
			return null;

		if (host.startsWith("[") && host.endsWith("]"))
			host = host.substring(1, host.length() - 1);
		host = host.toLowerCase();
		try {
			URI uri = new URI(scheme, null, host, port, null, null, null);
			if (uri.getHost() == null)
				return null;
			boolean defaultPort = ("http".equals(scheme) && port == 80)
					|| ("https".equals(scheme) && port == 443);
			String authority = host.contains(":") ? "[" + host + "]" : host;
			return scheme + "://" + authority + (port < 0 || defaultPort ? "" : ":" + port);
		} catch (URISyntaxException e) {
			return null;
		}
	}

	private static boolean isExactOrigin(String origin, String expectedOrigin) {
		return expectedOrigin != null && expectedOrigin.equals(origin);
	}

	private static boolean isValidCsrfToken(String binding, String token, String origin) {
		if (token == null || origin == null)
			return false;

		int separator = token.indexOf('.');
		if (separator <= 0 || separator != token.lastIndexOf('.'))
			return false;

		String nonce = token.substring(0, separator);
		String signature = token.substring(separator + 1);
		try {
			Base64.getUrlDecoder().decode(nonce);
			byte[] actual = Base64.getUrlDecoder().decode(signature);
			byte[] expected = Base64.getUrlDecoder().decode(sign(binding, nonce, origin));
			return MessageDigest.isEqual(expected, actual);
		} catch (IllegalArgumentException e) {
			return false;
		}
	}

	private static String sign(String binding, String nonce, String origin) {
		try {
			Mac mac = Mac.getInstance("HmacSHA256");
			mac.init(new SecretKeySpec(CSRF_SECRET, "HmacSHA256"));
			byte[] signature = mac.doFinal((binding + "\n" + origin + "\n" + nonce).getBytes(java.nio.charset.StandardCharsets.UTF_8));
			return Base64.getUrlEncoder().withoutPadding().encodeToString(signature);
		} catch (Exception e) {
			throw new IllegalStateException("Failed to create CSRF signature", e);
		}
	}
}