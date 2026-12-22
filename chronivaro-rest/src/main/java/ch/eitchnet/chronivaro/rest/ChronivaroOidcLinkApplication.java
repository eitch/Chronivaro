package ch.eitchnet.chronivaro.rest;

import ch.eitchnet.chronivaro.rest.providers.BrowserSessionSecurity;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.ws.rs.core.HttpHeaders;
import li.strolch.oidc.VerifiedOidcIdentity;
import li.strolch.oidc.web.OidcWebIdentityBinding;
import li.strolch.oidc.web.OidcWebLinkApplication;
import li.strolch.oidc.web.OidcWebLinkSession;
import li.strolch.privilege.model.Certificate;
import li.strolch.privilege.model.internal.ExternalIdentityBinding;
import li.strolch.rest.RestfulStrolchComponent;
import li.strolch.runtime.privilege.PrivilegeHandler;
import li.strolch.runtime.sessions.StrolchSessionHandler;

import java.time.Instant;
import java.util.List;
import java.util.concurrent.TimeUnit;

import static li.strolch.rest.StrolchRestfulConstants.STROLCH_AUTHORIZATION;
import static li.strolch.rest.StrolchRestfulConstants.STROLCH_CERTIFICATE;
import static li.strolch.rest.helper.RestfulHelper.getRemoteIp;

public final class ChronivaroOidcLinkApplication implements OidcWebLinkApplication {
	private final String providerId;

	public ChronivaroOidcLinkApplication(String providerId) {
		this.providerId = providerId;
	}

	@Override
	public OidcWebLinkSession beginLink(HttpServletRequest request, HttpHeaders headers, String providerId,
			char[] password) {
		if (!this.providerId.equals(providerId))
			throw new SecurityException("OIDC provider is not allowed");
		Certificate certificate = requireCertificate(request, headers, true);
		privilegeHandler().reauthenticateLocalAccount(certificate, password);
		return toLinkSession(certificate);
	}

	@Override
	public OidcWebLinkSession currentLinkSession(HttpServletRequest request, HttpHeaders headers) {
		return toLinkSession(requireCertificate(request, headers, false));
	}

	@Override
	public void confirmLink(HttpServletRequest request, HttpHeaders headers, OidcWebLinkSession initiatingSession,
			VerifiedOidcIdentity identity) {
		if (!BrowserSessionSecurity.isValidCsrfRequest(request,
				BrowserSessionSecurity.getCookie(request, STROLCH_AUTHORIZATION)))
			throw new SecurityException("Invalid origin or CSRF token");
		Certificate certificate = requireCertificate(request, headers, false);
		OidcWebLinkSession currentSession = toLinkSession(certificate);
		if (!sameSession(initiatingSession, currentSession) || !Instant.now().isBefore(initiatingSession.expiresAt()))
			throw new SecurityException("The initiating session is no longer active");
		ExternalIdentityBinding binding = new ExternalIdentityBinding(identity.issuer(), identity.subject());
		privilegeHandler().linkLocalIdentity(certificate, binding);
	}

	@Override
	public List<OidcWebIdentityBinding> listLinkedIdentities(HttpServletRequest request, HttpHeaders headers) {
		Certificate certificate = requireCertificate(request, headers, false);
		return privilegeHandler().getLocalIdentityBindings(certificate).stream()
				.map(binding -> new OidcWebIdentityBinding(binding.issuer(), binding.subject()))
				.toList();
	}

	@Override
	public void unlinkIdentity(HttpServletRequest request, HttpHeaders headers, OidcWebIdentityBinding binding,
			char[] password) {
		if (!BrowserSessionSecurity.isValidCsrfRequest(request,
				BrowserSessionSecurity.getCookie(request, STROLCH_AUTHORIZATION)))
			throw new SecurityException("Invalid origin or CSRF token");
		Certificate certificate = requireCertificate(request, headers, false);
		privilegeHandler().unlinkLocalIdentity(certificate,
				new ExternalIdentityBinding(binding.issuer(), binding.subject()), password);
	}

	private static Certificate requireCertificate(HttpServletRequest request, HttpHeaders headers, boolean requireCsrf) {
		List<String> authorization = headers.getRequestHeader(HttpHeaders.AUTHORIZATION);
		if (authorization != null && !authorization.isEmpty())
			throw new SecurityException("Browser linking requires a cookie session");
		String authToken = BrowserSessionSecurity.getCookie(request, STROLCH_AUTHORIZATION);
		if (authToken == null || authToken.isBlank())
			throw new SecurityException("Browser session is missing");
		if (requireCsrf && !BrowserSessionSecurity.isValidCsrfRequest(request, authToken))
			throw new SecurityException("Invalid origin or CSRF token");

		Certificate requestCertificate = (Certificate) request.getAttribute(STROLCH_CERTIFICATE);
		if (requestCertificate == null)
			throw new SecurityException("Browser session is missing");
		Certificate certificate = sessionHandler().validate(authToken, getRemoteIp(request));
		if (!certificate.getSessionId().equals(requestCertificate.getSessionId())
				|| !certificate.getUserId().equals(requestCertificate.getUserId()))
			throw new SecurityException("Browser session is no longer active");
		return certificate;
	}

	private static OidcWebLinkSession toLinkSession(Certificate certificate) {
		StrolchSessionHandler sessionHandler = sessionHandler();
		long minutes = certificate.isKeepAlive() ? sessionHandler.getSessionMaxKeepAliveMinutes()
				: sessionHandler.getSessionTtlMinutes();
		Instant expiry = Instant.now().plusSeconds(TimeUnit.MINUTES.toSeconds(minutes));
		return new OidcWebLinkSession(certificate.getUserId(), certificate.getSessionId(), expiry);
	}

	private static boolean sameSession(OidcWebLinkSession expected, OidcWebLinkSession actual) {
		return expected != null && expected.userId().equals(actual.userId())
				&& expected.sessionId().equals(actual.sessionId());
	}

	private static PrivilegeHandler privilegeHandler() {
		return RestfulStrolchComponent.getInstance().getPrivilegeHandler();
	}

	private static StrolchSessionHandler sessionHandler() {
		return RestfulStrolchComponent.getInstance().getSessionHandler();
	}
}