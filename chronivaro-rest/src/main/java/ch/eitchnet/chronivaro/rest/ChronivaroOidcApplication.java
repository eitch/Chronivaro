package ch.eitchnet.chronivaro.rest;

import ch.eitchnet.chronivaro.rest.providers.BrowserSessionSecurity;
import ch.eitchnet.chronivaro.rest.resource.BrowserSessionResource;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.ws.rs.WebApplicationException;
import jakarta.ws.rs.core.HttpHeaders;
import jakarta.ws.rs.core.NewCookie;
import jakarta.ws.rs.core.Response;
import li.strolch.oidc.VerifiedOidcIdentity;
import li.strolch.oidc.web.OidcWebApplication;
import li.strolch.oidc.web.OidcWebLoginResult;
import li.strolch.privilege.model.Certificate;
import li.strolch.privilege.model.internal.ExternalIdentityBinding;
import li.strolch.rest.RestfulStrolchComponent;
import li.strolch.runtime.sessions.StrolchSessionHandler;

import java.util.List;

import static li.strolch.rest.StrolchRestfulConstants.STROLCH_AUTHORIZATION;
import static li.strolch.rest.StrolchRestfulConstants.STROLCH_CERTIFICATE;
import static li.strolch.rest.helper.RestfulHelper.getRemoteIp;

public final class ChronivaroOidcApplication implements OidcWebApplication {
	@Override
	public NewCookie validateLoginRequest(HttpServletRequest request, HttpHeaders headers) {
		List<String> authorization = headers.getRequestHeader(HttpHeaders.AUTHORIZATION);
		if (authorization != null && !authorization.isEmpty())
			throw new WebApplicationException(Response.status(Response.Status.UNAUTHORIZED).build());

		String authToken = emptyToNull(BrowserSessionSecurity.getCookie(request, STROLCH_AUTHORIZATION));
		String browserId = emptyToNull(
				BrowserSessionSecurity.getCookie(request, BrowserSessionSecurity.PRE_AUTH_COOKIE));
		if (authToken != null && browserId != null)
			throw new WebApplicationException(Response.status(Response.Status.FORBIDDEN).build());

		String binding = authToken != null ? authToken : browserId;
		if (!BrowserSessionSecurity.isValidCsrfRequest(request, binding))
			throw new WebApplicationException(Response.status(Response.Status.FORBIDDEN).build());

		if (authToken == null)
			return null;

		StrolchSessionHandler sessionHandler = sessionHandler();
		Certificate certificate = sessionHandler.validate(authToken, getRemoteIp(request));
		Object requestCertificate = request.getAttribute(STROLCH_CERTIFICATE);
		if (requestCertificate instanceof Certificate filteredCertificate
				&& !filteredCertificate.getSessionId().equals(certificate.getSessionId()))
			throw new WebApplicationException(Response.status(Response.Status.UNAUTHORIZED).build());
		sessionHandler.invalidate(certificate);
		return BrowserSessionResource.expireSessionCookie(request);
	}

	@Override
	public OidcWebLoginResult authenticate(VerifiedOidcIdentity identity, HttpServletRequest request) {
		try {
			ExternalIdentityBinding binding = new ExternalIdentityBinding(identity.issuer(), identity.subject());
			Certificate certificate = sessionHandler().authenticateLinkedIdentity(binding, getRemoteIp(request));
			if (certificate.getUserRoles().isEmpty()) {
				sessionHandler().invalidate(certificate);
				return OidcWebLoginResult.denied();
			}
			return OidcWebLoginResult.authorized(BrowserSessionResource.createSessionCookie(request, certificate));
		} catch (RuntimeException e) {
			return OidcWebLoginResult.denied();
		}
	}

	private static StrolchSessionHandler sessionHandler() {
		return RestfulStrolchComponent.getInstance().getSessionHandler();
	}

	private static String emptyToNull(String value) {
		return value == null || value.isBlank() ? null : value;
	}
}