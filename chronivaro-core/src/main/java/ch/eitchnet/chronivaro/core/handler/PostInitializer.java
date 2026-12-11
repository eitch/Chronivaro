package ch.eitchnet.chronivaro.core.handler;

import ch.eitchnet.chronivaro.core.jobs.CreateAnnualVacationEntitlementsJob;
import ch.eitchnet.chronivaro.core.jobs.GenerateSampleDataJob;
import li.strolch.agent.api.ComponentContainer;
import li.strolch.agent.impl.SimplePostInitializer;
import li.strolch.job.JobMode;
import li.strolch.job.StrolchJobsHandler;

import java.time.ZoneId;
import java.time.ZonedDateTime;

public class PostInitializer extends SimplePostInitializer {

	public PostInitializer(ComponentContainer container, String componentName) {
		super(container, componentName);
	}

	@Override
	public void start() throws Exception {

		StrolchJobsHandler jobsHandler = getComponent(StrolchJobsHandler.class);
		String jobName = GenerateSampleDataJob.class.getSimpleName();
		if (jobsHandler.hasJob(jobName)) {
			runAsAgent(ctx -> {
				String source = PostInitializer.class.getSimpleName();
				jobsHandler.getJob(ctx.getCertificate(), source, jobName).runNow();
			});
		}

		String entitlementJobId = CreateAnnualVacationEntitlementsJob.JOB_ID;
		if (!jobsHandler.hasJob(entitlementJobId)) {
			CreateAnnualVacationEntitlementsJob job = new CreateAnnualVacationEntitlementsJob(getAgent(), entitlementJobId,
					entitlementJobId, JobMode.Recurring);
			job.setCronExpression(CreateAnnualVacationEntitlementsJob.CRON_EXPRESSION,
					ZonedDateTime.now(ZoneId.of("Europe/Zurich")).plusMinutes(1));
			jobsHandler.register(job).schedule();
		}
		CreateAnnualVacationEntitlementsJob startupJob = new CreateAnnualVacationEntitlementsJob(getAgent(),
					entitlementJobId + "-startup", "Create annual vacation entitlements at startup", JobMode.Once);
		startupJob.runNow();

		super.start();
	}
}
