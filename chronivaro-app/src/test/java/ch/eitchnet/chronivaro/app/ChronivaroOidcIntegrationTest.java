package ch.eitchnet.chronivaro.app;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import li.strolch.privilege.model.Certificate;
import li.strolch.privilege.model.Usage;
import li.strolch.privilege.model.internal.ExternalIdentityBinding;
import li.strolch.runtime.privilege.PrivilegeHandler;
import li.strolch.testbase.runtime.RuntimeMock;
import li.strolch.utils.helper.FileHelper;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.io.File;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.URI;
import java.net.URLDecoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.MessageDigest;
import java.security.interfaces.RSAPrivateKey;
import java.security.interfaces.RSAPublicKey;
import java.time.Instant;
import java.util.Arrays;
import java.util.Base64;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.*;

public class ChronivaroOidcIntegrationTest {
	private static final String TARGET_PATH = "target/ChronivaroOidcIntegrationTest";
	private static final String SOURCE_PATH = "src/test/resources/runtime";
	private static final String CLIENT_ID = "chronivaro-test-client";
	private static final String CLIENT_SECRET = "chronivaro-test-secret";
	private static final String[] SYSTEM_PROPERTIES = {
			"chronivaro.publicOrigin",
			"chronivaro.allowInsecureLoopback",
			"chronivaro.oidc.enabled",
			"chronivaro.oidc.issuer",
			"chronivaro.oidc.clientId",
			"chronivaro.oidc.clientSecret"
	};

	private ChronivaroApp app;
	private TestOidcProvider provider;
	private final Map<String, String> previousProperties = new HashMap<>();

	@Before
	public void setUp() throws Exception {
		for (String key : SYSTEM_PROPERTIES)
			this.previousProperties.put(key, System.getProperty(key));
		File targetDir = new File(TARGET_PATH);
		if (targetDir.exists())
			FileHelper.deleteFile(targetDir, true);
		new RuntimeMock().mockRuntime(TARGET_PATH, SOURCE_PATH);
	}

	@After
	public void tearDown() {
		if (this.app != null) {
			this.app.stop();
			this.app = null;
		}
		if (this.provider != null) {
			this.provider.stop();
			this.provider = null;
		}
		this.previousProperties.forEach((key, value) -> {
			if (value == null)
				System.clearProperty(key);
			else
				System.setProperty(key, value);
		});
		File targetDir = new File(TARGET_PATH);
		if (targetDir.exists())
			FileHelper.deleteFile(targetDir, true);
	}

	@Test
	public void shouldAuthenticateTheLinkedLocalUserFromTheVerifiedOidcIdentity() throws Exception {
		this.provider = new TestOidcProvider();
		String contextPath = "/tenant";
		String origin = startApp(contextPath, this.provider.issuer());
		linkIdentity(this.provider.issuer(), "verified-subject");

		HttpClient httpClient = HttpClient.newHttpClient();
		BrowserSession browserSession = bootstrap(httpClient, origin, contextPath);
		assertTrue(browserSession.oidcEnabled());
		assertEquals("corporate", browserSession.providerId());
		HttpResponse<String> passwordLogin = passwordLogin(httpClient, origin, contextPath, browserSession);
		String oldAuthCookie = cookieValue(passwordLogin, "strolch.authorization");
		JsonObject passwordSession = JsonParser.parseString(passwordLogin.body()).getAsJsonObject();

		HttpResponse<String> login = startOidc(httpClient, origin, contextPath, oldAuthCookie,
				passwordSession.get("csrfToken").getAsString());
		assertEquals(200, login.statusCode());
		assertFalse(login.body().contains("authToken"));
		assertFalse(login.headers().firstValue("Authorization").isPresent());
		assertTrue("OIDC initiation must expire the existing browser session",
				login.headers().allValues("Set-Cookie").stream()
						.anyMatch(value -> value.startsWith("strolch.authorization=") && value.contains("Max-Age=0")));
		JsonObject loginResult = JsonParser.parseString(login.body()).getAsJsonObject();
		URI authorizationUri = URI.create(loginResult.get("authorizationUri").getAsString());
		Map<String, String> authorizationParameters = parseQuery(authorizationUri.getRawQuery());
		assertEquals(origin + contextPath + "/rest/strolch/oidc/callback",
				authorizationParameters.get("redirect_uri"));
		assertEquals("S256", authorizationParameters.get("code_challenge_method"));
		this.provider.setAuthorization(authorizationParameters.get("nonce"),
				authorizationParameters.get("code_challenge"), "verified-subject");
		String transactionCookie = cookieValue(login, "StrolchOidcTransaction");
		String transactionSetCookie = cookieSetHeader(login, "StrolchOidcTransaction");
		assertTrue(transactionSetCookie.contains("HttpOnly"));
		assertTrue(transactionSetCookie.contains("SameSite=Lax"));

		URI callbackUri = callbackUri(origin, contextPath, authorizationParameters.get("state"));
		HttpRequest callbackRequest = HttpRequest.newBuilder(callbackUri)
				.header("Cookie", transactionCookie)
				.GET().build();
		HttpResponse<String> callback = httpClient.send(callbackRequest, HttpResponse.BodyHandlers.ofString());
		assertEquals(303, callback.statusCode());
		assertEquals(URI.create(origin + contextPath + "/#sso-success"),
				callback.headers().firstValue("Location").map(URI::create).orElseThrow());
		assertFalse(callback.body().contains("authToken"));
		assertFalse(callback.headers().firstValue("Authorization").isPresent());
		String authCookie = cookieValue(callback, "strolch.authorization");
		String authSetCookie = cookieSetHeader(callback, "strolch.authorization");
		assertTrue(authSetCookie.contains("HttpOnly"));
		assertTrue(authSetCookie.contains("SameSite=Strict"));
		assertFalse(authSetCookie.contains("Secure"));

		HttpResponse<String> metadataResponse = httpClient.send(HttpRequest.newBuilder(URI.create(origin + contextPath
				+ "/rest/chronivaro/v1/browser-session"))
				.header("Cookie", authCookie)
				.GET().build(), HttpResponse.BodyHandlers.ofString());
		assertEquals(200, metadataResponse.statusCode());
		JsonObject metadata = JsonParser.parseString(metadataResponse.body()).getAsJsonObject();
		assertTrue(metadata.get("authenticated").getAsBoolean());
		assertEquals(passwordSession.get("userId").getAsString(), metadata.get("userId").getAsString());
		assertTrue(metadata.getAsJsonArray("roles").toString().contains("Administrator"));
		assertFalse(metadata.getAsJsonArray("roles").toString().contains("InjectedRole"));
		assertFalse(metadataResponse.body().contains("authToken"));
		assertNotNull(browserSession.csrfToken());
		assertTrue(this.provider.lastVerifierWasValid());
		assertTrue(this.provider.lastAuthorization().startsWith("Basic "));

		HttpResponse<String> oldSession = httpClient.send(HttpRequest.newBuilder(URI.create(origin + contextPath
				+ "/rest/chronivaro/v1/admin/configuration"))
				.header("Cookie", oldAuthCookie)
				.GET().build(), HttpResponse.BodyHandlers.ofString());
		assertEquals(401, oldSession.statusCode());
	}

	@Test
	public void shouldDenyAnUnlinkedOidcSubjectWithoutIssuingASession() throws Exception {
		this.provider = new TestOidcProvider();
		String contextPath = "";
		String origin = startApp(contextPath, this.provider.issuer());
		HttpClient httpClient = HttpClient.newHttpClient();
		BrowserSession browserSession = bootstrap(httpClient, origin, contextPath);
		HttpResponse<String> login = startOidc(httpClient, origin, contextPath, browserSession.browserCookie(),
				browserSession.csrfToken());
		assertEquals(200, login.statusCode());
		Map<String, String> authorizationParameters = parseQuery(
				URI.create(JsonParser.parseString(login.body()).getAsJsonObject()
						.get("authorizationUri").getAsString()).getRawQuery());
		this.provider.setAuthorization(authorizationParameters.get("nonce"),
				authorizationParameters.get("code_challenge"), "not-linked");
		String transactionCookie = cookieValue(login, "StrolchOidcTransaction");

		HttpResponse<String> callback = httpClient.send(HttpRequest.newBuilder(
					callbackUri(origin, contextPath, authorizationParameters.get("state")))
				.header("Cookie", transactionCookie)
				.GET().build(), HttpResponse.BodyHandlers.ofString());
		assertEquals(303, callback.statusCode());
		assertEquals(URI.create(origin + "/#sso-denied"),
				callback.headers().firstValue("Location").map(URI::create).orElseThrow());
		assertFalse(callback.headers().allValues("Set-Cookie").stream()
				.anyMatch(value -> value.startsWith("strolch.authorization=") && !value.contains("Max-Age=0")));
	}

	@Test
	public void shouldLinkConfirmLoginAndUnlinkTheExistingLocalAccount() throws Exception {
		this.provider = new TestOidcProvider();
		String contextPath = "/tenant";
		String origin = startApp(contextPath, this.provider.issuer());
		HttpClient httpClient = HttpClient.newHttpClient();

		BrowserSession firstBrowser = bootstrap(httpClient, origin, contextPath);
		HttpResponse<String> firstLogin = passwordLogin(httpClient, origin, contextPath, firstBrowser);
		String firstAuthCookie = cookieValue(firstLogin, "strolch.authorization");
		String firstCsrf = JsonParser.parseString(firstLogin.body()).getAsJsonObject()
				.get("csrfToken").getAsString();
		BrowserSession secondBrowser = bootstrap(httpClient, origin, contextPath);
		HttpResponse<String> secondLogin = passwordLogin(httpClient, origin, contextPath, secondBrowser);
		String secondAuthCookie = cookieValue(secondLogin, "strolch.authorization");

		JsonObject badLinkRequest = new JsonObject();
		badLinkRequest.addProperty("providerId", "corporate");
		badLinkRequest.addProperty("password", "wrong-password");
		HttpResponse<String> badLink = httpClient.send(HttpRequest.newBuilder(URI.create(origin + contextPath
				+ "/rest/strolch/oidc/link/start"))
			.header("Origin", origin)
			.header("Cookie", firstAuthCookie)
			.header("X-CSRF-Token", firstCsrf)
			.header("Content-Type", "application/json")
			.POST(HttpRequest.BodyPublishers.ofString(badLinkRequest.toString())).build(),
				HttpResponse.BodyHandlers.ofString());
		assertEquals(403, badLink.statusCode());
		assertFalse(badLink.headers().allValues("Set-Cookie").stream()
				.anyMatch(value -> value.startsWith("StrolchOidcLinkTransaction_")));

		JsonObject linkRequestBody = new JsonObject();
		linkRequestBody.addProperty("providerId", "corporate");
		linkRequestBody.addProperty("password", "admin");
		HttpResponse<String> linkStart = httpClient.send(HttpRequest.newBuilder(URI.create(origin + contextPath
				+ "/rest/strolch/oidc/link/start"))
			.header("Origin", origin)
			.header("Cookie", firstAuthCookie)
			.header("X-CSRF-Token", firstCsrf)
			.header("Content-Type", "application/json")
			.POST(HttpRequest.BodyPublishers.ofString(linkRequestBody.toString())).build(),
				HttpResponse.BodyHandlers.ofString());
		assertEquals(linkStart.body(), 200, linkStart.statusCode());
		JsonObject linkStartJson = JsonParser.parseString(linkStart.body()).getAsJsonObject();
		URI linkAuthorizationUri = URI.create(linkStartJson.get("authorizationUri").getAsString());
		Map<String, String> linkParameters = parseQuery(linkAuthorizationUri.getRawQuery());
		assertEquals(origin + contextPath + "/rest/strolch/oidc/link/callback",
				linkParameters.get("redirect_uri"));
		this.provider.setAuthorization(linkParameters.get("nonce"), linkParameters.get("code_challenge"),
				"self-linked-subject");
		String transactionCookie = cookieValueWithPrefix(linkStart, "StrolchOidcLinkTransaction_");
		HttpResponse<String> linkCallback = httpClient.send(HttpRequest.newBuilder(
					callbackUri(origin, contextPath, linkParameters.get("state"), "/rest/strolch/oidc/link/callback"))
			.header("Cookie", transactionCookie)
			.GET().build(), HttpResponse.BodyHandlers.ofString());
		assertEquals(303, linkCallback.statusCode());
		assertEquals(URI.create(origin + contextPath + "/"),
				linkCallback.headers().firstValue("Location").map(URI::create).orElseThrow());
		assertFalse(linkCallback.headers().allValues("Set-Cookie").stream()
				.anyMatch(value -> value.startsWith("strolch.authorization=") && !value.contains("Max-Age=0")));
		String confirmationCookie = cookieValueWithPrefix(linkCallback, "StrolchOidcLinkConfirmation_");

		HttpResponse<String> pendingResponse = httpClient.send(HttpRequest.newBuilder(URI.create(origin + contextPath
				+ "/rest/strolch/oidc/link/pending"))
			.header("Cookie", firstAuthCookie)
			.GET().build(), HttpResponse.BodyHandlers.ofString());
		assertEquals(200, pendingResponse.statusCode());
		JsonObject pendingStage = JsonParser.parseString(pendingResponse.body()).getAsJsonArray().get(0).getAsJsonObject();
		assertEquals("corporate", pendingStage.get("providerId").getAsString());
		String stageId = pendingStage.get("stageId").getAsString();
		assertTrue(this.provider.lastVerifierWasValid());

		JsonObject confirmBody = new JsonObject();
		confirmBody.addProperty("stageId", stageId);
		confirmBody.addProperty("confirm", true);
		HttpResponse<String> confirm = httpClient.send(HttpRequest.newBuilder(URI.create(origin + contextPath
				+ "/rest/strolch/oidc/link/confirm"))
			.header("Origin", origin)
			.header("Cookie", firstAuthCookie + "; " + confirmationCookie)
			.header("X-CSRF-Token", firstCsrf)
			.header("Content-Type", "application/json")
			.POST(HttpRequest.BodyPublishers.ofString(confirmBody.toString())).build(),
				HttpResponse.BodyHandlers.ofString());
		assertEquals(confirm.body(), 204, confirm.statusCode());
		assertFalse(confirm.body().contains("self-linked-subject"));
		assertEquals(401, authorizedConfiguration(httpClient, origin, contextPath, firstAuthCookie).statusCode());
		assertEquals(401, authorizedConfiguration(httpClient, origin, contextPath, secondAuthCookie).statusCode());
		HttpResponse<String> revokedBootstrap = httpClient.send(HttpRequest.newBuilder(URI.create(origin + contextPath
				+ "/rest/chronivaro/v1/browser-session"))
			.header("Cookie", firstAuthCookie)
			.GET().build(), HttpResponse.BodyHandlers.ofString());
		assertEquals(200, revokedBootstrap.statusCode());
		assertFalse(JsonParser.parseString(revokedBootstrap.body()).getAsJsonObject()
				.get("authenticated").getAsBoolean());

		this.app.stop();
		this.app = null;
		origin = startApp(contextPath, this.provider.issuer());
		assertEquals(401, authorizedConfiguration(httpClient, origin, contextPath, firstAuthCookie).statusCode());
		assertEquals(401, authorizedConfiguration(httpClient, origin, contextPath, secondAuthCookie).statusCode());

		BrowserSession reloginBrowser = bootstrap(httpClient, origin, contextPath);
		HttpResponse<String> oidcLogin = startOidc(httpClient, origin, contextPath, reloginBrowser.browserCookie(),
				reloginBrowser.csrfToken());
		Map<String, String> loginParameters = parseQuery(URI.create(JsonParser.parseString(oidcLogin.body())
				.getAsJsonObject().get("authorizationUri").getAsString()).getRawQuery());
		this.provider.setAuthorization(loginParameters.get("nonce"), loginParameters.get("code_challenge"),
				"self-linked-subject");
		HttpResponse<String> oidcCallback = httpClient.send(HttpRequest.newBuilder(
					callbackUri(origin, contextPath, loginParameters.get("state")))
			.header("Cookie", cookieValue(oidcLogin, "StrolchOidcTransaction"))
			.GET().build(), HttpResponse.BodyHandlers.ofString());
		assertEquals(303, oidcCallback.statusCode());
		assertEquals(URI.create(origin + contextPath + "/#sso-success"),
				 oidcCallback.headers().firstValue("Location").map(URI::create).orElseThrow());
		String linkedAuthCookie = cookieValue(oidcCallback, "strolch.authorization");
		HttpResponse<String> linkedMetadata = httpClient.send(HttpRequest.newBuilder(URI.create(origin + contextPath
				+ "/rest/chronivaro/v1/browser-session"))
			.header("Cookie", linkedAuthCookie)
			.GET().build(), HttpResponse.BodyHandlers.ofString());
		assertTrue(JsonParser.parseString(linkedMetadata.body()).getAsJsonObject().get("authenticated").getAsBoolean());

		String currentCsrf = JsonParser.parseString(linkedMetadata.body()).getAsJsonObject()
				.get("csrfToken").getAsString();
		JsonObject unlinkBody = new JsonObject();
		unlinkBody.addProperty("issuer", this.provider.issuer());
		unlinkBody.addProperty("subject", "self-linked-subject");
		unlinkBody.addProperty("password", "admin");
		HttpResponse<String> unlinkResponse = httpClient.send(HttpRequest.newBuilder(URI.create(origin + contextPath
				+ "/rest/strolch/oidc/link/unlink"))
			.header("Origin", origin)
			.header("Cookie", linkedAuthCookie)
			.header("X-CSRF-Token", currentCsrf)
			.header("Content-Type", "application/json")
			.POST(HttpRequest.BodyPublishers.ofString(unlinkBody.toString())).build(),
				HttpResponse.BodyHandlers.ofString());
		assertEquals(unlinkResponse.body(), 204, unlinkResponse.statusCode());
		assertEquals(401, authorizedConfiguration(httpClient, origin, contextPath, linkedAuthCookie).statusCode());

		BrowserSession anonymousBrowser = bootstrap(httpClient, origin, contextPath);
		HttpResponse<String> deniedLogin = startOidc(httpClient, origin, contextPath, anonymousBrowser.browserCookie(),
				anonymousBrowser.csrfToken());
		Map<String, String> deniedParameters = parseQuery(URI.create(JsonParser.parseString(deniedLogin.body())
				.getAsJsonObject().get("authorizationUri").getAsString()).getRawQuery());
		this.provider.setAuthorization(deniedParameters.get("nonce"), deniedParameters.get("code_challenge"),
				"self-linked-subject");
		HttpResponse<String> deniedCallback = httpClient.send(HttpRequest.newBuilder(
					callbackUri(origin, contextPath, deniedParameters.get("state")))
			.header("Cookie", cookieValue(deniedLogin, "StrolchOidcTransaction"))
			.GET().build(), HttpResponse.BodyHandlers.ofString());
		assertEquals(303, deniedCallback.statusCode());
		assertEquals(URI.create(origin + contextPath + "/#sso-denied"),
				deniedCallback.headers().firstValue("Location").map(URI::create).orElseThrow());
	}

	@Test
	public void shouldKeepPasswordLoginAvailableWhenProviderDiscoveryFails() throws Exception {
		int unavailablePort = availablePort();
		String issuer = "http://127.0.0.1:" + unavailablePort + "/issuer";
		String origin = startApp("", issuer);
		HttpClient httpClient = HttpClient.newHttpClient();
		BrowserSession browserSession = bootstrap(httpClient, origin, "");
		assertFalse(browserSession.oidcEnabled());
		HttpResponse<String> passwordLogin = passwordLogin(httpClient, origin, "", browserSession);
		assertEquals(200, passwordLogin.statusCode());
		assertFalse(passwordLogin.body().contains("authToken"));

		HttpResponse<String> oidcLogin = httpClient.send(HttpRequest.newBuilder(URI.create(origin
				+ "/rest/strolch/oidc/login"))
			.header("Origin", origin)
			.header("Cookie", browserSession.browserCookie())
			.header("X-CSRF-Token", browserSession.csrfToken())
			.POST(HttpRequest.BodyPublishers.noBody()).build(), HttpResponse.BodyHandlers.ofString());
		assertEquals(404, oidcLogin.statusCode());
	}

	@Test
	public void shouldRedirectToFixedFailureViewWhenProviderRejectsTheCode() throws Exception {
		this.provider = new TestOidcProvider();
		String origin = startApp("", this.provider.issuer());
		HttpClient httpClient = HttpClient.newHttpClient();
		BrowserSession browserSession = bootstrap(httpClient, origin, "");
		HttpResponse<String> login = startOidc(httpClient, origin, "", browserSession.browserCookie(),
				browserSession.csrfToken());
		Map<String, String> authorizationParameters = parseQuery(
				URI.create(JsonParser.parseString(login.body()).getAsJsonObject()
						.get("authorizationUri").getAsString()).getRawQuery());
		this.provider.setAuthorization(authorizationParameters.get("nonce"),
				authorizationParameters.get("code_challenge"), "unknown-subject");
		this.provider.setTokenStatus(503);
		HttpResponse<String> callback = httpClient.send(HttpRequest.newBuilder(
					callbackUri(origin, "", authorizationParameters.get("state")))
				.header("Cookie", cookieValue(login, "StrolchOidcTransaction"))
				.GET().build(), HttpResponse.BodyHandlers.ofString());
		assertEquals(303, callback.statusCode());
		assertEquals(URI.create(origin + "/#sso-failed"),
				callback.headers().firstValue("Location").map(URI::create).orElseThrow());
		assertFalse(callback.headers().allValues("Set-Cookie").stream()
				.anyMatch(value -> value.startsWith("strolch.authorization=") && !value.contains("Max-Age=0")));
	}

	@Test
	public void shouldRejectAnOidcCallbackWithMismatchedState() throws Exception {
		this.provider = new TestOidcProvider();
		String origin = startApp("", this.provider.issuer());
		HttpClient httpClient = HttpClient.newHttpClient();
		BrowserSession browserSession = bootstrap(httpClient, origin, "");
		HttpResponse<String> login = startOidc(httpClient, origin, "", browserSession.browserCookie(),
				browserSession.csrfToken());
		String transactionCookie = cookieValue(login, "StrolchOidcTransaction");
		HttpResponse<String> callback = httpClient.send(HttpRequest.newBuilder(
					callbackUri(origin, "", "incorrect-state"))
				.header("Cookie", transactionCookie)
				.GET().build(), HttpResponse.BodyHandlers.ofString());
		assertEquals(303, callback.statusCode());
		assertEquals(URI.create(origin + "/#sso-failed"),
				callback.headers().firstValue("Location").map(URI::create).orElseThrow());
		assertNull(this.provider.lastAuthorization());
	}

	private String startApp(String contextPath, String issuer) throws Exception {
		int port = availablePort();
		String origin = "http://127.0.0.1:" + port;
		System.setProperty("chronivaro.publicOrigin", origin);
		System.setProperty("chronivaro.allowInsecureLoopback", "true");
		System.setProperty("chronivaro.oidc.enabled", "true");
		System.setProperty("chronivaro.oidc.issuer", issuer);
		System.setProperty("chronivaro.oidc.clientId", CLIENT_ID);
		System.setProperty("chronivaro.oidc.clientSecret", CLIENT_SECRET);
		this.app = new ChronivaroApp(new ChronivaroAppConfig(true, "127.0.0.1", port, contextPath, null, TARGET_PATH,
				"dev"));
		this.app.start();
		return origin;
	}

	private void linkIdentity(String issuer, String subject) {
		PrivilegeHandler privilegeHandler = this.app.getAgent().getContainer().getComponent(PrivilegeHandler.class);
		char[] password = "admin".toCharArray();
		try {
			Certificate certificate = privilegeHandler.authenticate("admin", password, "127.0.0.1", Usage.ANY, false);
			privilegeHandler.linkLocalIdentity(certificate, new ExternalIdentityBinding(issuer, subject));
		} finally {
			Arrays.fill(password, '\0');
		}
	}

	private static BrowserSession bootstrap(HttpClient client, String origin, String contextPath) throws Exception {
		URI uri = URI.create(origin + contextPath + "/rest/chronivaro/v1/browser-session");
		HttpResponse<String> response = client.send(HttpRequest.newBuilder(uri).GET().build(),
				HttpResponse.BodyHandlers.ofString());
		assertEquals(200, response.statusCode());
		JsonObject json = JsonParser.parseString(response.body()).getAsJsonObject();
		return new BrowserSession(cookieValue(response, "chronivaroBrowser"), json.get("csrfToken").getAsString(),
				json.get("oidcEnabled").getAsBoolean(),
				json.has("oidcProviderId") ? json.get("oidcProviderId").getAsString() : null);
	}

	private static HttpResponse<String> passwordLogin(HttpClient client, String origin, String contextPath,
			BrowserSession session) throws Exception {
		JsonObject input = new JsonObject();
		input.addProperty("username", "admin");
		input.addProperty("password", Base64.getEncoder().encodeToString("admin".getBytes(StandardCharsets.UTF_8)));
		return client.send(HttpRequest.newBuilder(URI.create(origin + contextPath
				+ "/rest/chronivaro/v1/browser-session/login"))
			.header("Origin", origin)
			.header("Cookie", session.browserCookie())
			.header("X-CSRF-Token", session.csrfToken())
			.header("Content-Type", "application/json")
			.POST(HttpRequest.BodyPublishers.ofString(input.toString())).build(), HttpResponse.BodyHandlers.ofString());
	}

	private static HttpResponse<String> startOidc(HttpClient client, String origin, String contextPath, String cookie,
			String csrfToken) throws Exception {
		return client.send(HttpRequest.newBuilder(URI.create(origin + contextPath + "/rest/strolch/oidc/login"))
			.header("Origin", origin)
			.header("Cookie", cookie)
			.header("X-CSRF-Token", csrfToken)
			.POST(HttpRequest.BodyPublishers.noBody()).build(), HttpResponse.BodyHandlers.ofString());
	}

	private static URI callbackUri(String origin, String contextPath, String state) {
		return callbackUri(origin, contextPath, state, "/rest/strolch/oidc/callback");
	}

	private static URI callbackUri(String origin, String contextPath, String state, String callbackPath) {
		return URI.create(origin + contextPath + callbackPath + "?state=" + state + "&code=authorization-code");
	}

	private static HttpResponse<String> authorizedConfiguration(HttpClient client, String origin, String contextPath,
			String authCookie) throws Exception {
		return client.send(HttpRequest.newBuilder(URI.create(origin + contextPath
				+ "/rest/chronivaro/v1/admin/configuration"))
			.header("Cookie", authCookie)
			.GET().build(), HttpResponse.BodyHandlers.ofString());
	}

	private static int availablePort() throws IOException {
		try (ServerSocket socket = new ServerSocket(0, 0, InetAddress.getByName("127.0.0.1"))) {
			return socket.getLocalPort();
		}
	}

	private static String cookieValue(HttpResponse<?> response, String name) {
		return response.headers().allValues("Set-Cookie").stream()
				.filter(value -> value.startsWith(name + "="))
				.map(value -> value.substring(0, value.indexOf(';')))
				.findFirst().orElseThrow(() -> new AssertionError("Missing Set-Cookie for " + name));
	}

	private static String cookieSetHeader(HttpResponse<?> response, String name) {
		return response.headers().allValues("Set-Cookie").stream()
				.filter(value -> value.startsWith(name + "="))
				.findFirst().orElseThrow(() -> new AssertionError("Missing Set-Cookie for " + name));
	}

	private static String cookieValueWithPrefix(HttpResponse<?> response, String prefix) {
		return response.headers().allValues("Set-Cookie").stream()
				.filter(value -> value.startsWith(prefix))
				.map(value -> value.substring(0, value.indexOf(';')))
				.findFirst().orElseThrow(() -> new AssertionError("Missing Set-Cookie starting with " + prefix));
	}

	private static Map<String, String> parseQuery(String query) {
		Map<String, String> parameters = new HashMap<>();
		for (String part : query.split("&", -1)) {
			String[] keyValue = part.split("=", 2);
			parameters.put(URLDecoder.decode(keyValue[0], StandardCharsets.UTF_8),
					keyValue.length == 1 ? "" : URLDecoder.decode(keyValue[1], StandardCharsets.UTF_8));
		}
		return parameters;
	}

	private record BrowserSession(String browserCookie, String csrfToken, boolean oidcEnabled, String providerId) {
	}

	private final class TestOidcProvider {
		private final HttpServer server;
		private final String issuer;
		private final KeyPair signingKey;
		private String nonce;
		private String codeChallenge;
		private String subject;
		private String lastVerifier;
		private String lastAuthorization;
		private int tokenStatus = 200;

		private TestOidcProvider() throws Exception {
			KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
			generator.initialize(2048);
			this.signingKey = generator.generateKeyPair();
			this.server = HttpServer.create(new InetSocketAddress(InetAddress.getByName("127.0.0.1"), 0), 0);
			this.issuer = "http://127.0.0.1:" + this.server.getAddress().getPort() + "/issuer";
			this.server.createContext("/issuer/.well-known/openid-configuration", this::discovery);
			this.server.createContext("/jwks", this::jwks);
			this.server.createContext("/token", this::token);
			this.server.start();
		}

		private String issuer() {
			return this.issuer;
		}

		private void setAuthorization(String nonce, String codeChallenge, String subject) {
			this.nonce = nonce;
			this.codeChallenge = codeChallenge;
			this.subject = subject;
		}

		private void setTokenStatus(int status) {
			this.tokenStatus = status;
		}

		private void stop() {
			this.server.stop(0);
		}

		private String lastAuthorization() {
			return this.lastAuthorization;
		}

		private boolean lastVerifierWasValid() throws Exception {
			if (this.lastVerifier == null)
				return false;
			byte[] digest = MessageDigest.getInstance("SHA-256").digest(this.lastVerifier.getBytes(StandardCharsets.US_ASCII));
			String actual = Base64.getUrlEncoder().withoutPadding().encodeToString(digest);
			return actual.equals(this.codeChallenge);
		}

		private void discovery(HttpExchange exchange) throws IOException {
			String base = "http://127.0.0.1:" + this.server.getAddress().getPort();
			String json = "{" +
					"\"issuer\":\"" + this.issuer + "\", " +
					"\"authorization_endpoint\":\"" + base + "/authorize\", " +
					"\"token_endpoint\":\"" + base + "/token\", " +
					"\"jwks_uri\":\"" + base + "/jwks\", " +
					"\"response_types_supported\":[\"code\"], " +
					"\"subject_types_supported\":[\"public\"], " +
					"\"id_token_signing_alg_values_supported\":[\"RS256\"], " +
					"\"code_challenge_methods_supported\":[\"S256\"], " +
					"\"token_endpoint_auth_methods_supported\":[\"client_secret_basic\"]}";
			respond(exchange, 200, json);
		}

		private void jwks(HttpExchange exchange) throws IOException {
			RSAKey publicKey = new RSAKey.Builder((RSAPublicKey) this.signingKey.getPublic())
					.keyID("key-1").algorithm(JWSAlgorithm.RS256).build().toPublicJWK();
			respond(exchange, 200, new JWKSet(publicKey).toString());
		}

		private void token(HttpExchange exchange) throws IOException {
			if (this.tokenStatus != 200) {
				respond(exchange, this.tokenStatus, "{\"error\":\"provider_unavailable\"}");
				return;
			}
			this.lastAuthorization = exchange.getRequestHeaders().getFirst("Authorization");
			Map<String, String> form = parseQuery(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
			this.lastVerifier = form.get("code_verifier");
			try {
				if (!"authorization-code".equals(form.get("code")) || !lastVerifierWasValid()) {
					respond(exchange, 400, "{\"error\":\"invalid_grant\"}");
					return;
				}
				Instant now = Instant.now();
				JWTClaimsSet claims = new JWTClaimsSet.Builder()
						.issuer(this.issuer)
						.subject(this.subject)
						.audience(CLIENT_ID)
						.issueTime(Date.from(now))
						.expirationTime(Date.from(now.plusSeconds(120)))
						.claim("nonce", this.nonce)
						.claim("groups", List.of("InjectedRole"))
						.build();
				SignedJWT signedJWT = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.RS256).keyID("key-1").build(),
						claims);
				signedJWT.sign(new RSASSASigner((RSAPrivateKey) this.signingKey.getPrivate()));
				respond(exchange, 200, "{\"access_token\":\"test-access-token\",\"token_type\":\"Bearer\","
						+ "\"expires_in\":120,\"id_token\":\"" + signedJWT.serialize() + "\"}");
			} catch (Exception e) {
				respond(exchange, 500, "{\"error\":\"provider_error\"}");
			}
		}

		private void respond(HttpExchange exchange, int status, String body) throws IOException {
			byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
			exchange.getResponseHeaders().set("Content-Type", "application/json");
			exchange.sendResponseHeaders(status, bytes.length);
			try (var output = exchange.getResponseBody()) {
				output.write(bytes);
			}
		}
	}
}