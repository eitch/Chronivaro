package ch.eitchnet.chronivaro.core;

import ch.eitchnet.chronivaro.core.model.VacationHelper;
import ch.eitchnet.chronivaro.core.service.CreateAnnualVacationEntitlementsService;
import li.strolch.persistence.api.StrolchTransaction;
import li.strolch.privilege.model.Certificate;
import li.strolch.service.api.ServiceHandler;
import li.strolch.testbase.runtime.RuntimeMock;
import org.junit.AfterClass;
import org.junit.BeforeClass;
import org.junit.Test;

import java.time.LocalDate;
import java.time.ZoneId;

import static ch.eitchnet.chronivaro.core.ChronivaroTestHelper.createEmployee;
import static ch.eitchnet.chronivaro.core.model.ChronivaroConstants.*;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class CreateAnnualVacationEntitlementsServiceTest {

	private static RuntimeMock runtimeMock;
	private static Certificate certificate;

	@BeforeClass
	public static void beforeClass() {
		runtimeMock = new RuntimeMock().mockRuntime("target/" + CreateAnnualVacationEntitlementsServiceTest.class
				.getSimpleName(), "src/test/resources");
		runtimeMock.startContainer();
		certificate = runtimeMock.login("admin", "admin");
	}

	@AfterClass
	public static void afterClass() {
		if (certificate != null)
			runtimeMock.logout(certificate);
		if (runtimeMock != null)
			runtimeMock.destroyRuntime();
	}

	@Test
	public void shouldCreateCurrentAndNextYearEntitlementsIdempotently() {
		String employeeId = "emp-annual-entitlement-job";
		try (StrolchTransaction tx = runtimeMock.openUserTx(certificate, false)) {
			createEmployee(tx, employeeId, "Annual Entitlement Employee");
			tx.commitOnClose();
		}

		int currentYear = LocalDate.now(ZoneId.of("Europe/Zurich")).getYear();
		ServiceHandler serviceHandler = runtimeMock.getServiceHandler();
		CreateAnnualVacationEntitlementsService.CreateAnnualVacationEntitlementsResult firstResult =
				serviceHandler.doService(certificate, new CreateAnnualVacationEntitlementsService(),
						new CreateAnnualVacationEntitlementsService.CreateAnnualVacationEntitlementsArgument());
		assertTrue(firstResult.getMessage(), firstResult.isOk());
		assertEquals(currentYear + 1, firstResult.targetYear);

		try (StrolchTransaction tx = runtimeMock.openUserTx(certificate, true)) {
			assertTrue(VacationHelper.findEntitlementEntry(tx, employeeId, currentYear).isPresent());
			assertTrue(VacationHelper.findEntitlementEntry(tx, employeeId, currentYear + 1).isPresent());
		}

		CreateAnnualVacationEntitlementsService.CreateAnnualVacationEntitlementsResult secondResult =
				serviceHandler.doService(certificate, new CreateAnnualVacationEntitlementsService(),
						new CreateAnnualVacationEntitlementsService.CreateAnnualVacationEntitlementsArgument());
		assertTrue(secondResult.getMessage(), secondResult.isOk());
		assertEquals(0, secondResult.createdEntriesCount);

		try (StrolchTransaction tx = runtimeMock.openUserTx(certificate, true)) {
			assertEquals(1, tx.streamResources(TYPE_VACATION_ACCOUNT_ENTRY)
					.filter(entry -> employeeId.equals(entry.getRelationId(
							PARAM_EMPLOYEE)))
					.filter(entry -> VACATION_ENTITLEMENT.equals(entry.getString(PARAM_VACATION_TYPE)))
					.filter(entry -> entry.getDate(PARAM_DATE).getYear() == currentYear + 1)
					.count());
		}
	}
}