package ch.eitchnet.chronivaro.core.model;

import ch.eitchnet.chronivaro.core.service.MonthSummaryService;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import li.strolch.model.Resource;
import li.strolch.persistence.api.StrolchTransaction;

import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static ch.eitchnet.chronivaro.core.model.ChronivaroConstants.*;
import static ch.eitchnet.chronivaro.core.model.ChronivaroVersionHelper.initVersion;

public class PeriodHelper {

	public static String getPeriodId(String employeeId, YearMonth yearMonth) {
		return PERIOD_ID_PREFIX + employeeId + "-" + yearMonth;
	}

	public static Optional<Resource> findPeriod(StrolchTransaction tx, String employeeId, YearMonth yearMonth) {
		String periodId = getPeriodId(employeeId, yearMonth);
		Resource period = tx.getResourceBy(TYPE_TIME_PERIOD, periodId, false);
		if (period != null)
			return Optional.of(period);

		return tx
				.streamResources(TYPE_TIME_PERIOD)
				.filter(p -> employeeId.equals(p.getRelationId(PARAM_EMPLOYEE)))
				.filter(p -> yearMonth.toString().equals(p.getString(PARAM_YEAR_MONTH)))
				.findFirst();
	}

	public static Resource getPeriod(StrolchTransaction tx, String employeeId, YearMonth yearMonth,
			boolean assertExists) {
		Optional<Resource> period = findPeriod(tx, employeeId, yearMonth);
		if (period.isPresent())
			return period.get();
		if (assertExists)
			throw new IllegalStateException("Time period " + yearMonth + " for employee " + employeeId + " not found!");
		return null;
	}

	public static Resource getOrCreatePeriod(StrolchTransaction tx, String employeeId, YearMonth yearMonth) {
		Optional<Resource> existing = findPeriod(tx, employeeId, yearMonth);
		if (existing.isPresent())
			return existing.get();

		Resource employee = ChronivaroModelHelper.getEmployee(tx, employeeId);
		Resource period = tx.getResourceTemplate(TYPE_TIME_PERIOD, true);
		period.setId(getPeriodId(employeeId, yearMonth));
		String empName = employee.hasParameter(PARAM_FIRSTNAME) && employee.hasParameter(PARAM_LASTNAME) ?
				employee.getString(PARAM_FIRSTNAME) + " " + employee.getString(PARAM_LASTNAME) : employee.getName();
		period.setName("Period " + yearMonth + " (" + empName + ")");
		period.setString(PARAM_YEAR_MONTH, yearMonth.toString());
		period.setString(PARAM_STATE, STATE_OPEN);
		period.setRelation(PARAM_EMPLOYEE, employee);
		initVersion(period, tx);
		tx.add(period);
		return period;
	}

	public static boolean isPeriodClosed(StrolchTransaction tx, String employeeId, LocalDate date) {
		YearMonth ym = YearMonth.from(date);
		Optional<Resource> period = findPeriod(tx, employeeId, ym);
		if (period.isEmpty())
			return false;
		String state = period.get().getString(PARAM_STATE);
		return STATE_SUBMITTED.equals(state) || STATE_APPROVED.equals(state) || STATE_LOCKED.equals(state);
	}

	public static void assertPeriodOpen(StrolchTransaction tx, String employeeId, LocalDate date) {
		YearMonth ym = YearMonth.from(date);
		Optional<Resource> period = findPeriod(tx, employeeId, ym);
		if (period.isPresent()) {
			String state = period.get().getString(PARAM_STATE);
			if (STATE_SUBMITTED.equals(state) || STATE_APPROVED.equals(state) || STATE_LOCKED.equals(state)) {
				throw new IllegalStateException(
						"Cannot modify records for period " + ym + " in state " + state + ". Reopening is required.");
			}
		}
	}

	public static String createCalculationSnapshot(StrolchTransaction tx, String employeeId, YearMonth yearMonth) {
		MonthSummary summary = MonthSummaryService.calculateMonthSummary(tx, employeeId, yearMonth);
		return serializeCalculationSnapshot(summary);
	}

	public static String serializeCalculationSnapshot(MonthSummary summary) {
		JsonObject json = new JsonObject();
		json.addProperty(SNAPSHOT_EMPLOYEE_ID, summary.employeeId());
		json.addProperty(SNAPSHOT_YEAR_MONTH, summary.yearMonth().toString());
		json.addProperty(SNAPSHOT_TOTAL_TARGET_MINUTES, summary.totalTargetMinutes());
		json.addProperty(SNAPSHOT_TOTAL_ACTUAL_MINUTES, summary.totalActualMinutes());
		json.addProperty(SNAPSHOT_PAID_ABSENCE_MINUTES, summary.paidAbsenceMinutes());
		json.addProperty(SNAPSHOT_UNPAID_ABSENCE_MINUTES, summary.unpaidAbsenceMinutes());
		json.addProperty(SNAPSHOT_VACATION_MINUTES, summary.vacationMinutes());
		json.addProperty(SNAPSHOT_TOTAL_HOLIDAY_MINUTES, summary.totalHolidayMinutes());
		json.addProperty(SNAPSHOT_TOTAL_ABSENCE_MINUTES, summary.totalAbsenceMinutes());
		json.addProperty(SNAPSHOT_TOTAL_ON_CALL_MINUTES, summary.totalOnCallMinutes());
		json.addProperty(SNAPSHOT_TARGET_MINUTES_TO_DATE, summary.targetMinutesToDate());
		json.addProperty(SNAPSHOT_ACTUAL_MINUTES_TO_DATE, summary.actualMinutesToDate());
		json.addProperty(SNAPSHOT_HOLIDAY_MINUTES_TO_DATE, summary.holidayMinutesToDate());
		json.addProperty(SNAPSHOT_ABSENCE_MINUTES_TO_DATE, summary.absenceMinutesToDate());
		json.addProperty(SNAPSHOT_PERIOD_BALANCE_MINUTES, summary.getPeriodBalance());
		json.addProperty(SNAPSHOT_INITIAL_BALANCE_MINUTES, summary.initialBalanceMinutes());
		json.addProperty(SNAPSHOT_MANUAL_CORRECTIONS_MINUTES, summary.manualCorrectionsMinutes());
		json.addProperty(SNAPSHOT_FINAL_BALANCE_MINUTES, summary.getEndBalance());
		json.addProperty(SNAPSHOT_END_BALANCE_MINUTES, summary.getEndBalance());
		json.addProperty(SNAPSHOT_CALCULATED_AT, ZonedDateTime.now().toString());

		if (summary.daySummaries() != null) {
			JsonArray dayArray = new JsonArray();
			for (DaySummary ds : summary.daySummaries()) {
				JsonObject dayJson = new JsonObject();
				dayJson.addProperty(SNAPSHOT_DATE, ds.date().toString());
				dayJson.addProperty(SNAPSHOT_STATE,
						ds.state() != null ? ds.state().name() : DayState.NOT_WORKING.name());
				dayJson.addProperty(SNAPSHOT_STATE_LABEL, ds.stateLabel());
				dayJson.addProperty(SNAPSHOT_TARGET_MINUTES, ds.targetMinutes());
				dayJson.addProperty(SNAPSHOT_ACTUAL_MINUTES, ds.actualMinutes());
				dayJson.addProperty(SNAPSHOT_HOLIDAY_MINUTES, ds.holidayMinutes());
				dayJson.addProperty(SNAPSHOT_ABSENCE_MINUTES, ds.absenceMinutes());
				dayJson.addProperty(SNAPSHOT_UNPAID_ABSENCE_MINUTES, ds.unpaidAbsenceMinutes());
				if (ds.reportStatus() != null)
					dayJson.addProperty(SNAPSHOT_REPORT_STATUS, ds.reportStatus().name());
				dayJson.addProperty(SNAPSHOT_IS_OFF, ds.isOff());
				if (ds.workingLocation() != null) {
					dayJson.addProperty(SNAPSHOT_WORKING_LOCATION, ds.workingLocation().name());
				}
				if (ds.workEntries() != null && !ds.workEntries().isEmpty()) {
					JsonArray weArray = new JsonArray();
					for (WorkEntryRange we : ds.workEntries()) {
						JsonObject weObj = new JsonObject();
						weObj.addProperty(SNAPSHOT_ID, we.id());
						weObj.addProperty(SNAPSHOT_START, we.start());
						weObj.addProperty(SNAPSHOT_END, we.end());
						weObj.addProperty(SNAPSHOT_DURATION_MINUTES, we.durationMinutes());
						if (we.source() != null)
							weObj.addProperty(SNAPSHOT_SOURCE, we.source());
						if (we.createdBy() != null)
							weObj.addProperty(SNAPSHOT_CREATED_BY, we.createdBy());
						weObj.addProperty(SNAPSHOT_MODIFIED, we.modified());
						weObj.addProperty(SNAPSHOT_IS_ON_CALL, we.isOnCall());
						if (we.workingLocation() != null)
							weObj.addProperty(SNAPSHOT_WORKING_LOCATION, we.workingLocation().name());
						weArray.add(weObj);
					}
					dayJson.add(SNAPSHOT_WORK_ENTRIES, weArray);
				}
				if (ds.breaks() != null && !ds.breaks().isEmpty()) {
					JsonArray bArray = new JsonArray();
					for (BreakRange b : ds.breaks()) {
						JsonObject bObj = new JsonObject();
						bObj.addProperty(SNAPSHOT_START, b.start());
						bObj.addProperty(SNAPSHOT_END, b.end());
						bObj.addProperty(SNAPSHOT_DURATION_MINUTES, b.durationMinutes());
						bArray.add(bObj);
					}
					dayJson.add(SNAPSHOT_BREAKS, bArray);
				}
				dayArray.add(dayJson);
			}
			json.add(SNAPSHOT_DAY_SUMMARIES, dayArray);
		}

		return json.toString();
	}

	public static MonthSummary parseCalculationSnapshot(String snapshotJson) {
		JsonObject json = JsonParser.parseString(snapshotJson).getAsJsonObject();
		String employeeId = json.has(SNAPSHOT_EMPLOYEE_ID) ? json.get(SNAPSHOT_EMPLOYEE_ID).getAsString() : "";
		YearMonth yearMonth = json.has(SNAPSHOT_YEAR_MONTH) ?
				YearMonth.parse(json.get(SNAPSHOT_YEAR_MONTH).getAsString()) : YearMonth.now();
		int totalTarget = json.has(SNAPSHOT_TOTAL_TARGET_MINUTES) ? json.get(SNAPSHOT_TOTAL_TARGET_MINUTES).getAsInt() :
				0;
		int totalActual = json.has(SNAPSHOT_TOTAL_ACTUAL_MINUTES) ? json.get(SNAPSHOT_TOTAL_ACTUAL_MINUTES).getAsInt() :
				0;
		int totalHoliday = json.has(SNAPSHOT_TOTAL_HOLIDAY_MINUTES) ?
				json.get(SNAPSHOT_TOTAL_HOLIDAY_MINUTES).getAsInt() : 0;
		int totalAbsence = json.has(SNAPSHOT_TOTAL_ABSENCE_MINUTES) ?
				json.get(SNAPSHOT_TOTAL_ABSENCE_MINUTES).getAsInt() : 0;
		int paidAbsence = json.has(SNAPSHOT_PAID_ABSENCE_MINUTES) ? json.get(SNAPSHOT_PAID_ABSENCE_MINUTES).getAsInt() :
				totalAbsence;
		int unpaidAbsence = json.has(SNAPSHOT_UNPAID_ABSENCE_MINUTES) ?
				json.get(SNAPSHOT_UNPAID_ABSENCE_MINUTES).getAsInt() : 0;
		int vacationMinutes = json.has(SNAPSHOT_VACATION_MINUTES) ? json.get(SNAPSHOT_VACATION_MINUTES).getAsInt() : 0;
		int initialBalance = json.has(SNAPSHOT_INITIAL_BALANCE_MINUTES) ?
				json.get(SNAPSHOT_INITIAL_BALANCE_MINUTES).getAsInt() : 0;
		int manualCorrections = json.has(SNAPSHOT_MANUAL_CORRECTIONS_MINUTES) ?
				json.get(SNAPSHOT_MANUAL_CORRECTIONS_MINUTES).getAsInt() : 0;
		int totalOnCall = json.has(SNAPSHOT_TOTAL_ON_CALL_MINUTES) ?
				json.get(SNAPSHOT_TOTAL_ON_CALL_MINUTES).getAsInt() : 0;
		int targetToDate = json.has(SNAPSHOT_TARGET_MINUTES_TO_DATE) ?
				json.get(SNAPSHOT_TARGET_MINUTES_TO_DATE).getAsInt() : totalTarget;
		int actualToDate = json.has(SNAPSHOT_ACTUAL_MINUTES_TO_DATE) ?
				json.get(SNAPSHOT_ACTUAL_MINUTES_TO_DATE).getAsInt() : totalActual;
		int holidayToDate = json.has(SNAPSHOT_HOLIDAY_MINUTES_TO_DATE) ?
				json.get(SNAPSHOT_HOLIDAY_MINUTES_TO_DATE).getAsInt() : totalHoliday;
		int absenceToDate = json.has(SNAPSHOT_ABSENCE_MINUTES_TO_DATE) ?
				json.get(SNAPSHOT_ABSENCE_MINUTES_TO_DATE).getAsInt() : totalAbsence;
		int periodBalance = json.has(SNAPSHOT_PERIOD_BALANCE_MINUTES) ?
				json.get(SNAPSHOT_PERIOD_BALANCE_MINUTES).getAsInt() :
				(actualToDate + holidayToDate + absenceToDate - targetToDate);
		int endBalance = json.has(SNAPSHOT_END_BALANCE_MINUTES) ? json.get(SNAPSHOT_END_BALANCE_MINUTES).getAsInt() : (
				json.has(SNAPSHOT_FINAL_BALANCE_MINUTES) ? json.get(SNAPSHOT_FINAL_BALANCE_MINUTES).getAsInt() :
						initialBalance + periodBalance + manualCorrections);

		List<DaySummary> daySummaries = new ArrayList<>();
		if (json.has(SNAPSHOT_DAY_SUMMARIES) && json.get(SNAPSHOT_DAY_SUMMARIES).isJsonArray()) {
			JsonArray dayArray = json.getAsJsonArray(SNAPSHOT_DAY_SUMMARIES);
			for (JsonElement elem : dayArray) {
				if (elem.isJsonObject()) {
					JsonObject d = elem.getAsJsonObject();
					LocalDate date = LocalDate.parse(d.get(SNAPSHOT_DATE).getAsString());
					DayState state = d.has(SNAPSHOT_STATE) ? DayState.valueOf(d.get(SNAPSHOT_STATE).getAsString()) :
							DayState.NOT_WORKING;
					String stateLabel = d.has(SNAPSHOT_STATE_LABEL) ? d.get(SNAPSHOT_STATE_LABEL).getAsString() :
							state.getLabel();
					int target = d.has(SNAPSHOT_TARGET_MINUTES) ? d.get(SNAPSHOT_TARGET_MINUTES).getAsInt() : 0;
					int actual = d.has(SNAPSHOT_ACTUAL_MINUTES) ? d.get(SNAPSHOT_ACTUAL_MINUTES).getAsInt() : 0;
					int holiday = d.has(SNAPSHOT_HOLIDAY_MINUTES) ? d.get(SNAPSHOT_HOLIDAY_MINUTES).getAsInt() : 0;
					int absence = d.has(SNAPSHOT_ABSENCE_MINUTES) ? d.get(SNAPSHOT_ABSENCE_MINUTES).getAsInt() : 0;
					int dayUnpaidAbsence = d.has(SNAPSHOT_UNPAID_ABSENCE_MINUTES) ?
							d.get(SNAPSHOT_UNPAID_ABSENCE_MINUTES).getAsInt() : 0;
					boolean isOff = d.has(SNAPSHOT_IS_OFF) && d.get(SNAPSHOT_IS_OFF).getAsBoolean();
					WorkingLocation loc =
							d.has(SNAPSHOT_WORKING_LOCATION) && !d.get(SNAPSHOT_WORKING_LOCATION).isJsonNull() ?
									WorkingLocation.valueOf(d.get(SNAPSHOT_WORKING_LOCATION).getAsString()) : null;
					ReportDayStatus reportStatus =
							d.has(SNAPSHOT_REPORT_STATUS) && !d.get(SNAPSHOT_REPORT_STATUS).isJsonNull() ?
									ReportDayStatus.valueOf(d.get(SNAPSHOT_REPORT_STATUS).getAsString()) :
									ReportDayStatus.classify(date, LocalDate.now(), target, actual, holiday,
											absence + dayUnpaidAbsence);
					List<WorkEntryRange> ranges = new ArrayList<>();
					if (d.has(SNAPSHOT_WORK_ENTRIES) && d.get(SNAPSHOT_WORK_ENTRIES).isJsonArray()) {
						for (JsonElement weElem : d.getAsJsonArray(SNAPSHOT_WORK_ENTRIES)) {
							if (weElem.isJsonObject()) {
								JsonObject weObj = weElem.getAsJsonObject();
								WorkingLocation entryLocation = weObj.has(SNAPSHOT_WORKING_LOCATION) && !weObj
										.get(SNAPSHOT_WORKING_LOCATION)
										.isJsonNull() ?
										WorkingLocation.valueOf(weObj.get(SNAPSHOT_WORKING_LOCATION).getAsString()) :
										loc;
								ranges.add(new WorkEntryRange(
										weObj.has(SNAPSHOT_ID) ? weObj.get(SNAPSHOT_ID).getAsString() : "",
										weObj.has(SNAPSHOT_START) ? weObj.get(SNAPSHOT_START).getAsString() : "",
										weObj.has(SNAPSHOT_END) ? weObj.get(SNAPSHOT_END).getAsString() : "",
										weObj.has(SNAPSHOT_DURATION_MINUTES) ?
												weObj.get(SNAPSHOT_DURATION_MINUTES).getAsInt() : 0,
										weObj.has(SNAPSHOT_SOURCE) ? weObj.get(SNAPSHOT_SOURCE).getAsString() : null,
										weObj.has(SNAPSHOT_CREATED_BY) ? weObj.get(SNAPSHOT_CREATED_BY).getAsString() :
												null,
										weObj.has(SNAPSHOT_MODIFIED) && weObj.get(SNAPSHOT_MODIFIED).getAsBoolean(),
										weObj.has(SNAPSHOT_IS_ON_CALL) && weObj.get(SNAPSHOT_IS_ON_CALL).getAsBoolean(),
										entryLocation));
							}
						}
					}
					List<BreakRange> breaks = new ArrayList<>();
					if (d.has(SNAPSHOT_BREAKS) && d.get(SNAPSHOT_BREAKS).isJsonArray()) {
						for (JsonElement bElem : d.getAsJsonArray(SNAPSHOT_BREAKS)) {
							if (bElem.isJsonObject()) {
								JsonObject bObj = bElem.getAsJsonObject();
								breaks.add(new BreakRange(
										bObj.has(SNAPSHOT_START) ? bObj.get(SNAPSHOT_START).getAsString() : "",
										bObj.has(SNAPSHOT_END) ? bObj.get(SNAPSHOT_END).getAsString() : "",
										bObj.has(SNAPSHOT_DURATION_MINUTES) ?
												bObj.get(SNAPSHOT_DURATION_MINUTES).getAsInt() : 0));
							}
						}
					}
					daySummaries.add(
							new DaySummary(date, state, stateLabel, target, actual, holiday, absence, isOff, loc,
									ranges, breaks, null, dayUnpaidAbsence, reportStatus));
				}
			}
		}

		return new MonthSummary(employeeId, yearMonth, totalTarget, totalActual, paidAbsence, unpaidAbsence,
				vacationMinutes, totalHoliday, totalAbsence, initialBalance, manualCorrections, totalOnCall,
				targetToDate, actualToDate, holidayToDate, absenceToDate, periodBalance, endBalance, daySummaries);
	}
}
