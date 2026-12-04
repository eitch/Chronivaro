package ch.eitchnet.chronivaro.core;

import ch.eitchnet.chronivaro.core.model.ChronivaroModelHelper;
import ch.eitchnet.chronivaro.core.model.DayState;
import ch.eitchnet.chronivaro.core.model.DaySummary;
import ch.eitchnet.chronivaro.core.model.WorkingLocation;
import ch.eitchnet.chronivaro.core.service.DaySummaryService;
import li.strolch.model.Resource;
import li.strolch.persistence.api.StrolchTransaction;
import li.strolch.privilege.model.Certificate;
import li.strolch.service.api.ServiceHandler;
import li.strolch.service.api.ServiceResult;
import li.strolch.testbase.runtime.RuntimeMock;
import org.junit.AfterClass;
import org.junit.BeforeClass;
import org.junit.Test;

import java.time.LocalDate;
import java.time.ZonedDateTime;

import static ch.eitchnet.chronivaro.core.ChronivaroTestHelper.createEmployee;
import static ch.eitchnet.chronivaro.core.ChronivaroTestHelper.createWorkEntry;
import static ch.eitchnet.chronivaro.core.model.ChronivaroConstants.*;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

public class DaySummaryServiceTest {

	private static RuntimeMock runtimeMock;
	private static Certificate certificate;

	@BeforeClass
	public static void beforeClass() {
		runtimeMock = new RuntimeMock().mockRuntime("target/" + DaySummaryServiceTest.class.getSimpleName(),
				"src/test/resources");
		runtimeMock.startContainer();
		certificate = runtimeMock.login("admin", "admin");
	}

	@AfterClass
	public static void afterClass() {
		if (runtimeMock != null)
			runtimeMock.destroyRuntime();
	}

	@Test
	public void shouldCalculateDaySummary() {
		String employeeId = "emp3";
		LocalDate date = LocalDate.of(2026, 2, 2); // Monday

		try (StrolchTransaction tx = runtimeMock.openUserTx(certificate, false)) {
			Resource employee = createEmployee(tx, employeeId, "Jack Doe");
			employee = tx.readLock(employee);
			employee.setString(PARAM_TIMEZONE, "Europe/Zurich");
			tx.update(employee);

			Resource schedule = tx.readLock(tx.getResourceByRelation(employee, PARAM_CURRENT_SCHEDULE, true));
			schedule.setInteger(PARAM_DAILY_TARGET_MINUTES + "Monday", 480);
			tx.update(schedule);

			// Work Entry 1: 08:00 - 12:00
			createWorkEntry(tx, employee, ZonedDateTime.parse("2026-02-02T08:00:00+01:00[Europe/Zurich]"),
					ZonedDateTime.parse("2026-02-02T12:00:00+01:00[Europe/Zurich]"));

			// Work Entry 2: 13:00 - 17:00
			createWorkEntry(tx, employee, ZonedDateTime.parse("2026-02-02T13:00:00+01:00[Europe/Zurich]"),
					ZonedDateTime.parse("2026-02-02T17:00:00+01:00[Europe/Zurich]"));

			tx.commitOnClose();
		}

		ServiceHandler serviceHandler = runtimeMock.getServiceHandler();
		DaySummaryService.DaySummaryArgument arg = new DaySummaryService.DaySummaryArgument();
		arg.employeeId = employeeId;
		arg.date = date;

		DaySummaryService.DaySummaryResult result = serviceHandler.doService(certificate, new DaySummaryService(), arg);
		assertEquals(ServiceResult.success().getState(), result.getState());

		DaySummary summary = result.daySummary;
		assertEquals(DayState.NOT_WORKING, summary.state());
		assertEquals(DayState.NOT_WORKING.getLabel(), summary.stateLabel());
		assertEquals(480, summary.targetMinutes());
		assertEquals(480, summary.actualMinutes());
		assertEquals(0, summary.holidayMinutes());
		assertEquals(0, summary.absenceMinutes());
		assertEquals(0, summary.getBalance());
		assertEquals(2, summary.workEntries().size());
		assertEquals(WorkingLocation.OFFICE, summary.workEntries().getFirst().workingLocation());
		assertEquals(1, summary.breaks().size());
		assertEquals(60, summary.breaks().getFirst().durationMinutes());
	}

	@Test
	public void shouldCalculateDaySummaryWithActiveEntry() {
		String employeeId = "emp4";
		LocalDate date = LocalDate.now(); // Today

		try (StrolchTransaction tx = runtimeMock.openUserTx(certificate, false)) {
			Resource employee = createEmployee(tx, employeeId, "Jane Doe");
			employee = tx.readLock(employee);
			employee.setString(PARAM_TIMEZONE, "Europe/Zurich");
			tx.update(employee);

			Resource schedule = tx.readLock(tx.getResourceByRelation(employee, PARAM_CURRENT_SCHEDULE, true));
			schedule.setInteger(
					PARAM_DAILY_TARGET_MINUTES + date.getDayOfWeek().name().substring(0, 1).toUpperCase() + date
							.getDayOfWeek()
							.name()
							.substring(1)
							.toLowerCase(), 480);
			tx.update(schedule);

			// Active Work Entry: started 10 minutes ago
			ZonedDateTime start = ZonedDateTime
					.now(ChronivaroModelHelper.getEmployeeTimezone(employee))
					.minusMinutes(10);
			createWorkEntry(tx, employee, start, ZonedDateTime.parse("1970-01-01T00:00:00+01:00"));

			tx.commitOnClose();
		}

		ServiceHandler serviceHandler = runtimeMock.getServiceHandler();
		DaySummaryService.DaySummaryArgument arg = new DaySummaryService.DaySummaryArgument();
		arg.employeeId = employeeId;
		arg.date = date;

		DaySummaryService.DaySummaryResult result = serviceHandler.doService(certificate, new DaySummaryService(), arg);
		assertEquals(ServiceResult.success().getState(), result.getState());

		DaySummary summary = result.daySummary;
		assertEquals(DayState.WORKING, summary.state());
		assertEquals(DayState.WORKING.getLabel(), summary.stateLabel());
		assertEquals(480, summary.targetMinutes());
		// started 10 minutes ago, so should be around 10 minutes
		assertEquals(10, summary.actualMinutes());
		assertEquals(1, summary.workEntries().size());
		assertEquals("...", summary.workEntries().getFirst().end());
	}

	@Test
	public void shouldCalculateDaySummaryWithFallbackTargetMinutes() {
		String employeeId = "emp5";
		LocalDate date = LocalDate.of(2026, 2, 2); // Monday

		try (StrolchTransaction tx = runtimeMock.openUserTx(certificate, false)) {
			Resource employee = createEmployee(tx, employeeId, "Fallback Doe");
			employee = tx.readLock(employee);
			employee.setString(PARAM_TIMEZONE, "Europe/Zurich");
			tx.update(employee);

			Resource schedule = tx.readLock(tx.getResourceByRelation(employee, PARAM_CURRENT_SCHEDULE, true));
			// Only set the general dailyTargetMinutes
			schedule.setInteger(PARAM_DAILY_TARGET_MINUTES, 480);
			tx.update(schedule);

			tx.commitOnClose();
		}

		ServiceHandler serviceHandler = runtimeMock.getServiceHandler();
		DaySummaryService.DaySummaryArgument arg = new DaySummaryService.DaySummaryArgument();
		arg.employeeId = employeeId;
		arg.date = date;

		DaySummaryService.DaySummaryResult result = serviceHandler.doService(certificate, new DaySummaryService(), arg);
		assertEquals(ServiceResult.success().getState(), result.getState());

		DaySummary summary = result.daySummary;
		assertEquals(480, summary.targetMinutes());
	}

	@Test
	public void shouldCalculateDaySummaryWithActiveEntryFromPreviousDay() {
		String employeeId = "emp-prev-day";
		LocalDate today = LocalDate.now();

		try (StrolchTransaction tx = runtimeMock.openUserTx(certificate, false)) {
			Resource employee = createEmployee(tx, employeeId, "Previous Day Doe");
			employee = tx.readLock(employee);
			employee.setString(PARAM_TIMEZONE, "Europe/Zurich");
			tx.update(employee);

			Resource schedule = tx.readLock(tx.getResourceByRelation(employee, PARAM_CURRENT_SCHEDULE, true));
			schedule.setInteger(PARAM_DAILY_TARGET_MINUTES, 480);
			tx.update(schedule);

			// Active Work Entry started 2 days ago
			ZonedDateTime start = ZonedDateTime
					.now(ChronivaroModelHelper.getEmployeeTimezone(employee))
					.minusDays(2);
			createWorkEntry(tx, employee, start, ZonedDateTime.parse("1970-01-01T00:00:00+01:00"));

			tx.commitOnClose();
		}

		ServiceHandler serviceHandler = runtimeMock.getServiceHandler();
		DaySummaryService.DaySummaryArgument arg = new DaySummaryService.DaySummaryArgument();
		arg.employeeId = employeeId;
		arg.date = today;

		DaySummaryService.DaySummaryResult result = serviceHandler.doService(certificate, new DaySummaryService(), arg);
		assertEquals(ServiceResult.success().getState(), result.getState());

		DaySummary summary = result.daySummary;
		assertEquals(DayState.WORKING, summary.state());
		assertEquals(DayState.WORKING.getLabel(), summary.stateLabel());
		assertNotNull(summary.activeTimer());
		assertTrue(summary.activeTimer().isPreviousDay());
		// Today's actual minutes should be 0 because the timer was forgotten 2 days ago
		assertEquals(0, summary.actualMinutes());
		assertTrue(summary.workEntries().isEmpty());
	}
}
