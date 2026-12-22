package ch.eitchnet.chronivaro.web;

import ch.eitchnet.chronivaro.rest.ChronivaroRestfulClasses;
import ch.eitchnet.chronivaro.rest.ChronivaroOidcRegistration;
import jakarta.ws.rs.ApplicationPath;
import li.strolch.rest.RestfulStrolchComponent;
import org.glassfish.jersey.server.ResourceConfig;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import static ch.eitchnet.chronivaro.web.StartupListener.APP_NAME;

@ApplicationPath("rest")
public class RestfulApplication extends ResourceConfig {

	private static final Logger logger = LoggerFactory.getLogger(RestfulApplication.class);

	public RestfulApplication() {
		setApplicationName(APP_NAME);

		// register resources
		for (Class<?> clazz : ChronivaroRestfulClasses.getRestfulClasses()) {
			register(clazz);
		}

		// filters
		// log exceptions and return them as plain text to the caller
		// the JSON generated is in UTF-8
		for (Class<?> clazz : ChronivaroRestfulClasses.getProviderClasses()) {
			register(clazz);
		}
		ChronivaroOidcRegistration.create(ChronivaroOidcRegistration.configuredContextPath())
				.ifPresent(oidcResources -> {
					register(oidcResources.loginResource());
					register(oidcResources.linkResource());
				});

		RestfulStrolchComponent restfulComponent = RestfulStrolchComponent.getInstance();
		if (restfulComponent.isRestLoggingEntity())
			logger.warn("REST entity logging and tracing are disabled to protect authentication payloads and tokens");

		logger.info("Initialized REST application {} with {} classes, {} instances, {} resources and {} properties",
				getApplicationName(), getClasses().size(), getInstances().size(), getResources().size(),
				getProperties().size());
	}
}
