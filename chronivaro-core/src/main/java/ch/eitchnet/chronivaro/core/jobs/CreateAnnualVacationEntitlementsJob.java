package ch.eitchnet.chronivaro.core.jobs;

import ch.eitchnet.chronivaro.core.service.CreateAnnualVacationEntitlementsService;
import li.strolch.agent.api.StrolchAgent;
import li.strolch.job.JobMode;
import li.strolch.job.StrolchJob;
import li.strolch.privilege.model.Certificate;
import li.strolch.privilege.model.PrivilegeContext;
import li.strolch.service.api.ServiceHandler;
import li.strolch.service.api.ServiceResult;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public class CreateAnnualVacationEntitlementsJob extends StrolchJob {

	public static final String JOB_ID = CreateAnnualVacationEntitlementsJob.class.getSimpleName();
	public static final String CRON_EXPRESSION = "0 1 * * *";

	private static final Logger logger = LoggerFactory.getLogger(CreateAnnualVacationEntitlementsJob.class);

	public CreateAnnualVacationEntitlementsJob(StrolchAgent agent, String id, String name, JobMode mode) {
		super(agent, id, name, mode);
	}

	@Override
	protected void execute(PrivilegeContext ctx) throws Exception {
		Certificate cert = ctx.getCertificate();
		ServiceHandler serviceHandler = getContainer().getComponent(ServiceHandler.class);
		ServiceResult serviceResult = serviceHandler.doService(cert, new CreateAnnualVacationEntitlementsService(),
				new CreateAnnualVacationEntitlementsService.CreateAnnualVacationEntitlementsArgument());
		if (!serviceResult.isOk()) {
			throw new IllegalStateException("Failed to create annual vacation entitlements: " + serviceResult.getMessage(),
					serviceResult.getRootCause());
		}

		CreateAnnualVacationEntitlementsService.CreateAnnualVacationEntitlementsResult result =
				(CreateAnnualVacationEntitlementsService.CreateAnnualVacationEntitlementsResult) serviceResult;
		logger.info("Processed annual vacation entitlements for {} employees ({} entries created, {} existing) "
				+ "for years {} and {}", result.eligibleEmployeesCount, result.createdEntriesCount,
				result.existingEntriesCount, result.targetYear - 1, result.targetYear);
	}
}