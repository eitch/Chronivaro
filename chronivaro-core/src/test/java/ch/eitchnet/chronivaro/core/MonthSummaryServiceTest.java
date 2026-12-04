package ch.eitchnet.chronivaro.core;

import ch.eitchnet.chronivaro.core.model.ChronivaroModelHelper;
import ch.eitchnet.chronivaro.core.model.DayState;
import ch.eitchnet.chronivaro.core.model.MonthSummary;
import ch.eitchnet.chronivaro.core.model.PeriodHelper;
import ch.eitchnet.chronivaro.core.model.ReportDayStatus;
import ch.eitchnet.chronivaro.core.model.WorkEntryRange;
import ch.eitchnet.chronivaro.core.model.WorkingLocation;
import ch.eitchnet.chronivaro.core.service.MonthSummaryService;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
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
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.YearMonth;
import java.time.ZonedDateTime;
import java.util.List;
import java.util.Set;

import static ch.eitchnet.chronivaro.core.ChronivaroTestHelper.createEmployee;
import static ch.eitchnet.chronivaro.core.ChronivaroTestHelper.createWorkEntry;
import static ch.eitchnet.chronivaro.core.model.ChronivaroConstants.*;
import static org.junit.Assert.assertEquals;

public class MonthSummaryServiceTest {

	private static RuntimeMock runtimeMock;
	private static Certificate certificate;

	@BeforeClass
	public static void beforeClass() {
		runtimeMock = new RuntimeMock().mockRuntime("target/" + MonthSummaryServiceTest.class.getSimpleName(),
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
	public void shouldCalculateMonthSummaryWithActiveEntry() {
		String employeeId = "empMonth";
		LocalDate today = LocalDate.now();
		YearMonth yearMonth = YearMonth.from(today);

		try (StrolchTransaction tx = runtimeMock.openUserTx(certificate, false)) {
			Resource employee = createEmployee(tx, employeeId, "Month Doe");
			employee = tx.readLock(employee);
			employee.setString(PARAM_TIMEZONE, "Europe/Zurich");
			tx.update(employee);

			// Active Work Entry: started 15 minutes ago
			ZonedDateTime start = ZonedDateTime
					.now(ChronivaroModelHelper.getEmployeeTimezone(employee))
					.minusMinutes(15);
			createWorkEntry(tx, employee, start, ZonedDateTime.parse("1970-01-01T00:00:00+01:00"));

			tx.commitOnClose();
		}

		ServiceHandler serviceHandler = runtimeMock.getServiceHandler();
		MonthSummaryService.MonthSummaryArgument arg = new MonthSummaryService.MonthSummaryArgument();
		arg.employeeId = employeeId;
		arg.yearMonth = yearMonth;

		MonthSummaryService.MonthSummaryResult result = serviceHandler.doService(certificate, new MonthSummaryService(),
				arg);
		assertEquals(ServiceResult.success().getState(), result.getState());

		MonthSummary summary = result.monthSummary;
		assertEquals(15, summary.totalActualMinutes());
		assertEquals(DayState.WORKING, summary.daySummaries().get(today.getDayOfMonth() - 1).state());
		assertEquals(DayState.WORKING.getLabel(), summary.daySummaries().get(today.getDayOfMonth() - 1).stateLabel());
		assertEquals(15, summary.daySummaries().get(today.getDayOfMonth() - 1).actualMinutes());
	}

	@Test
	public void shouldCalculateToDateBalanceAsOfYesterdayForCurrentMonth() {
		String employeeId = "empToDate";
		LocalDate today = LocalDate.now();
		YearMonth currentYm = YearMonth.from(today);

		try (StrolchTransaction tx = runtimeMock.openUserTx(certificate, false)) {
			Resource employee = createEmployee(tx, employeeId, "ToDate Doe");
			employee = tx.readLock(employee);
			employee.setString(PARAM_TIMEZONE, "Europe/Zurich");
			tx.update(employee);

			// Work entries on day 1 if today is > day 1, or past/future
			LocalDate day1 = currentYm.atDay(1);
			if (today.getDayOfMonth() > 1) {
				ZonedDateTime startDay1 = day1.atTime(8, 0).atZone(java.time.ZoneId.of("Europe/Zurich"));
				ZonedDateTime endDay1 = day1.atTime(17, 0).atZone(java.time.ZoneId.of("Europe/Zurich"));
				createWorkEntry(tx, employee, startDay1, endDay1);
			}

			tx.commitOnClose();
		}

		ServiceHandler serviceHandler = runtimeMock.getServiceHandler();
		MonthSummaryService.MonthSummaryArgument arg = new MonthSummaryService.MonthSummaryArgument();
		arg.employeeId = employeeId;
		arg.yearMonth = currentYm;

		MonthSummaryService.MonthSummaryResult result = serviceHandler.doService(certificate, new MonthSummaryService(), arg);
		assertEquals(ServiceResult.success().getState(), result.getState());

		MonthSummary summary = result.monthSummary;

		int expectedTargetToDate = 0;
		int expectedActualToDate = 0;
		for (int d = 1; d < today.getDayOfMonth(); d++) {
			expectedTargetToDate += summary.daySummaries().get(d - 1).targetMinutes();
			expectedActualToDate += summary.daySummaries().get(d - 1).actualMinutes();
		}

		assertEquals(expectedTargetToDate, summary.targetMinutesToDate());
		assertEquals(expectedActualToDate, summary.actualMinutesToDate());
		assertEquals(expectedActualToDate - expectedTargetToDate, summary.getPeriodBalance());
		assertEquals(summary.initialBalanceMinutes() + (expectedActualToDate - expectedTargetToDate), summary.getEndBalance());
	}

	@Test
	public void shouldIncludeWorkLocationsBreakTotalsAndUnpaidAbsenceInMonthSummary() {
		String employeeId = "empMonthDetails";
		ZoneId zone = ZoneId.of("Europe/Zurich");
		YearMonth yearMonth = YearMonth.now(zone).minusMonths(2);
		LocalDate monday = yearMonth.atDay(1);
		while (monday.getDayOfWeek() != java.time.DayOfWeek.MONDAY || monday.getDayOfMonth() == yearMonth.lengthOfMonth()) {
			monday = monday.plusDays(1);
		}
		LocalDate tuesday = monday.plusDays(1);

		try (StrolchTransaction tx = runtimeMock.openUserTx(certificate, false)) {
			Resource employee = createEmployee(tx, employeeId, "Month Details Doe");
			employee.setString(PARAM_TIMEZONE, zone.getId());
			Resource schedule = tx.getResourceByRelation(employee, PARAM_CURRENT_SCHEDULE, true);
			schedule.setInteger(PARAM_DAILY_TARGET_MINUTES + "Monday", 480);
			schedule.setInteger(PARAM_DAILY_TARGET_MINUTES + "Tuesday", 480);
			tx.update(schedule);
			tx.update(employee);

			createWorkEntry(tx, employee,
					ZonedDateTime.of(monday, LocalTime.of(8, 0), zone),
					ZonedDateTime.of(monday, LocalTime.of(12, 0), zone));
			Resource homeEntry = createWorkEntry(tx, employee,
					ZonedDateTime.of(monday, LocalTime.of(13, 0), zone),
					ZonedDateTime.of(monday, LocalTime.of(17, 0), zone));
			homeEntry.setString(PARAM_WORKING_LOCATION, WorkingLocation.HOME_OFFICE.name());
			tx.update(homeEntry);

			Resource absenceType = ChronivaroTestHelper.createAbsenceType(tx, "UNPAID_MONTH_TEST", "Unpaid leave");
			absenceType.setBoolean(PARAM_PAID, false);
			absenceType.setBoolean(PARAM_COUNT_AS_TARGET_TIME, false);
			tx.update(absenceType);
			Resource absence = tx.getResourceTemplate(TYPE_ABSENCE, true);
			absence.setId("absence-" + employeeId);
			absence.setName("Unpaid day off");
			absence.setRelation(PARAM_EMPLOYEE, employee);
			absence.setRelation(PARAM_ABSENCE_TYPE, absenceType);
			absence.setDate(PARAM_START, tuesday.atStartOfDay(zone));
			absence.setDate(PARAM_END, tuesday.plusDays(1).atStartOfDay(zone).minusNanos(1));
			absence.setString(PARAM_DURATION_TYPE, DURATION_FULL_DAY);
			absence.setString(PARAM_STATE, STATE_APPROVED);
			tx.add(absence);
			tx.commitOnClose();
		}

		MonthSummary summary;
		try (StrolchTransaction tx = runtimeMock.openUserTx(certificate, true)) {
			summary = MonthSummaryService.calculateMonthSummary(tx, employeeId, yearMonth);
		}

		var workedDay = summary.daySummaries().get(monday.getDayOfMonth() - 1);
		assertEquals(ReportDayStatus.WORKED, workedDay.reportStatus());
		assertEquals(WorkingLocation.OFFICE, workedDay.workEntries().get(0).workingLocation());
		assertEquals(WorkingLocation.HOME_OFFICE, workedDay.workEntries().get(1).workingLocation());
		assertEquals(60, workedDay.getBreakMinutes());
		assertEquals(60, summary.getTotalBreakMinutes());

		var absenceDay = summary.daySummaries().get(tuesday.getDayOfMonth() - 1);
		assertEquals(480, absenceDay.unpaidAbsenceMinutes());
		assertEquals(ReportDayStatus.SCHEDULED_ABSENCE, absenceDay.reportStatus());
	}

	@Test
	public void shouldRoundTripNewSnapshotFieldsAndReadLegacyLocationFallback() {
		LocalDate date = LocalDate.of(2026, 8, 3);
		var day = new ch.eitchnet.chronivaro.core.model.DaySummary(date, DayState.NOT_WORKING, "Not working", 480, 60,
				0, 0, false, WorkingLocation.OFFICE,
				List.of(new WorkEntryRange("entry", "08:00", "09:00", 60, null, null, false, false,
						WorkingLocation.REMOTE)),
				List.of(new ch.eitchnet.chronivaro.core.model.BreakRange("09:00", "09:15", 15)), null, 30,
				ReportDayStatus.WORKED);
		MonthSummary summary = new MonthSummary("emp-snapshot", YearMonth.of(2026, 8), 480, 60, 0, 30, 0, 0,
				0, 0, 0, 0, List.of(day));

		assertEquals("period-emp-snapshot-2026-08",
				PeriodHelper.getPeriodId("emp-snapshot", YearMonth.of(2026, 8)));
		String snapshotJson = PeriodHelper.serializeCalculationSnapshot(summary);
		JsonObject snapshot = JsonParser.parseString(snapshotJson).getAsJsonObject();
		assertEquals(Set.of("employeeId", "yearMonth", "totalTargetMinutes", "totalActualMinutes", "paidAbsenceMinutes",
				"unpaidAbsenceMinutes", "vacationMinutes", "totalHolidayMinutes", "totalAbsenceMinutes", "totalOnCallMinutes",
				"targetMinutesToDate", "actualMinutesToDate", "holidayMinutesToDate", "absenceMinutesToDate",
				"periodBalanceMinutes", "initialBalanceMinutes", "manualCorrectionsMinutes", "finalBalanceMinutes",
				"endBalanceMinutes", "calculatedAt", "daySummaries"), snapshot.keySet());
		JsonObject dayJson = snapshot.getAsJsonArray("daySummaries").get(0).getAsJsonObject();
		assertEquals(Set.of("date", "state", "stateLabel", "targetMinutes", "actualMinutes", "holidayMinutes",
				"absenceMinutes", "unpaidAbsenceMinutes", "reportStatus", "isOff", "workingLocation", "workEntries", "breaks"),
				dayJson.keySet());
		JsonObject entryJson = dayJson.getAsJsonArray("workEntries").get(0).getAsJsonObject();
		assertEquals(Set.of("id", "start", "end", "durationMinutes", "modified", "isOnCall", "workingLocation"),
				entryJson.keySet());
		JsonObject breakJson = dayJson.getAsJsonArray("breaks").get(0).getAsJsonObject();
		assertEquals(Set.of("start", "end", "durationMinutes"), breakJson.keySet());

		MonthSummary roundTripped = PeriodHelper.parseCalculationSnapshot(snapshotJson);
		var restoredDay = roundTripped.daySummaries().get(0);
		assertEquals(ReportDayStatus.WORKED, restoredDay.reportStatus());
		assertEquals(30, restoredDay.unpaidAbsenceMinutes());
		assertEquals(WorkingLocation.REMOTE, restoredDay.workEntries().get(0).workingLocation());
		assertEquals(15, roundTripped.getTotalBreakMinutes());

		String legacySnapshot = """
				{
				  "employeeId":"old",
				  "yearMonth":"2026-08",
				  "daySummaries":[{
				    "date":"2026-08-03",
				    "state":"NOT_WORKING",
				    "stateLabel":"Not working",
				    "targetMinutes":480,
				    "actualMinutes":480,
				    "holidayMinutes":0,
				    "absenceMinutes":0,
				    "isOff":false,
				    "workingLocation":"OFFICE",
				    "workEntries":[{
				      "id":"legacy-entry",
				      "start":"08:00",
				      "end":"16:00",
				      "durationMinutes":480
				    }],
				    "breaks":[]
				  }]
				}
				""";
		var legacyDay = PeriodHelper.parseCalculationSnapshot(legacySnapshot).daySummaries().get(0);
		assertEquals(WorkingLocation.OFFICE, legacyDay.workEntries().get(0).workingLocation());
		assertEquals(ReportDayStatus.WORKED, legacyDay.reportStatus());
		assertEquals(0, legacyDay.unpaidAbsenceMinutes());
	}
}
