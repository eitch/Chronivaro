package ch.eitchnet.chronivaro.core.service;

import ch.eitchnet.chronivaro.core.model.*;
import li.strolch.model.Resource;
import li.strolch.persistence.api.StrolchTransaction;
import li.strolch.service.api.AbstractService;
import li.strolch.service.api.ServiceArgument;
import li.strolch.service.api.ServiceResult;
import li.strolch.utils.dbc.DBC;

import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static ch.eitchnet.chronivaro.core.model.ChronivaroConstants.*;
import static ch.eitchnet.chronivaro.core.model.ChronivaroVersionHelper.getVersion;
import static li.strolch.utils.helper.StringHelper.isNotEmpty;

public class MonthSummaryService
		extends AbstractService<MonthSummaryService.MonthSummaryArgument, MonthSummaryService.MonthSummaryResult> {

	public static class MonthSummaryArgument extends ServiceArgument {
		public String employeeId;
		public YearMonth yearMonth;
	}

	public static class MonthSummaryResult extends ServiceResult {
		public MonthSummary monthSummary;

		public MonthSummaryResult(MonthSummary monthSummary) {
			super(ServiceResult.success().getState());
			this.monthSummary = monthSummary;
		}

		public MonthSummaryResult() {
		}
	}

	@Override
	protected MonthSummaryResult internalDoService(MonthSummaryArgument arg) throws Exception {
		DBC.PRE.assertNotEmpty("employeeId must be set", arg.employeeId);
		DBC.PRE.assertNotNull("yearMonth must be set", arg.yearMonth);

		try (StrolchTransaction tx = openArgOrUserTx(arg)) {
			MonthSummary summary = getMonthSummary(tx, arg.employeeId, arg.yearMonth);
			return new MonthSummaryResult(summary);
		}
	}

	public static MonthSummary getMonthSummary(StrolchTransaction tx, String employeeId, YearMonth yearMonth) {
		Optional<Resource> periodOpt = PeriodHelper.findPeriod(tx, employeeId, yearMonth);
		if (periodOpt.isPresent()) {
			Resource period = periodOpt.get();
			String state = period.getString(PARAM_STATE);
			if ((STATE_APPROVED.equals(state) || STATE_LOCKED.equals(state)) && period.hasParameter(PARAM_CALCULATION_SNAPSHOT)) {
				String snapshot = period.getString(PARAM_CALCULATION_SNAPSHOT);
				if (isNotEmpty(snapshot)) {
					return PeriodHelper.parseCalculationSnapshot(snapshot);
				}
			}
		}
		return calculateMonthSummary(tx, employeeId, yearMonth);
	}

	public static MonthSummary calculateMonthSummary(StrolchTransaction tx, String employeeId, YearMonth yearMonth) {
		int totalTarget = 0;
		int totalActual = 0;
		int totalPaidAbsence = 0;
		int totalUnpaidAbsence = 0;
		int totalVacationAbsence = 0;
		int totalHoliday = 0;
		int totalOnCall = 0;
		List<DaySummary> daySummaries = new ArrayList<>();

		Resource employee = ChronivaroModelHelper.getEmployee(tx, employeeId);
		ZoneId zone = ChronivaroModelHelper.getEmployeeTimezone(employee);
		LocalDate today = LocalDate.now(zone);

		for (int day = 1; day <= yearMonth.lengthOfMonth(); day++) {
			LocalDate date = yearMonth.atDay(day);

			int target = ScheduleHelper.getTargetMinutes(tx, employeeId, date);
			int holiday = HolidayHelper.getHolidayMinutes(tx, employeeId, date);
			AbsenceHelper.DayAbsenceBreakdown breakdown = AbsenceHelper.getDayAbsenceBreakdown(tx, employeeId, date);
			int creditedAbsence = breakdown.totalCreditedMinutes();

			ZonedDateTime from = date.atStartOfDay(zone);
			ZonedDateTime to = date
					.plusDays(1)
					.atStartOfDay(zone)
					.minusNanos(1);
			List<Resource> entries = WorkEntryHelper.findWorkEntries(tx, employeeId, from, to);
			List<WorkEntryRange> ranges = new ArrayList<>();
			List<BreakRange> breaks = new ArrayList<>();
			int actual = 0;
			DayState state = DayState.NOT_WORKING;
			WorkingLocation workingLocation = null;
			DateTimeFormatter timeFormatter = DateTimeFormatter.ofPattern("HH:mm");
			ZonedDateTime lastEnd = null;

			for (Resource entry : entries) {
				ZonedDateTime start = entry.getDate(PARAM_START);
				ZonedDateTime end = entry.getDate(PARAM_END);
				boolean isActive = end.getYear() == 1970;
				if (isActive)
					state = DayState.WORKING;

				ZonedDateTime effectiveStart = start.isBefore(from) ? from : start;
				ZonedDateTime now = ZonedDateTime.now(effectiveStart.getZone());
				ZonedDateTime effectiveEnd = isActive ? (now.isBefore(to) ? now : to) :
						(end.isAfter(to) ? to : end);
				if (effectiveEnd.isAfter(effectiveStart)) {
					int duration = (int) java.time.Duration.between(effectiveStart, effectiveEnd).toMinutes();
					actual += duration;
					String source = entry.hasParameter(PARAM_SOURCE) ? entry.getString(PARAM_SOURCE) : null;
					String createdBy = entry.hasParameter(PARAM_CREATED_BY) ? entry.getString(PARAM_CREATED_BY) : null;
					boolean modified = getVersion(entry) > 0;
					boolean isOnCall = entry.hasParameter(PARAM_IS_ON_CALL) && entry.getBoolean(PARAM_IS_ON_CALL);
					WorkingLocation entryLocation = entry.hasParameter(PARAM_WORKING_LOCATION)
							? WorkingLocation.fromValue(entry.getString(PARAM_WORKING_LOCATION)) : null;
					if (workingLocation == null)
						workingLocation = entryLocation;
					if (isOnCall) {
						totalOnCall += duration;
					}
					ranges.add(new WorkEntryRange(entry.getId(), effectiveStart.format(timeFormatter),
							isActive ? "..." : effectiveEnd.format(timeFormatter), duration, source, createdBy, modified,
							isOnCall, entryLocation));
					if (lastEnd != null && start.isAfter(lastEnd)) {
						int breakDuration = (int) java.time.Duration.between(lastEnd, start).toMinutes();
						if (breakDuration > 0) {
							breaks.add(new BreakRange(lastEnd.format(timeFormatter), start.format(timeFormatter),
									breakDuration));
						}
					}
					lastEnd = end;
				}
			}

			totalTarget += target;
			totalActual += actual;
			totalPaidAbsence += breakdown.paidMinutes();
			totalUnpaidAbsence += breakdown.unpaidMinutes();
			totalVacationAbsence += breakdown.vacationMinutes();
			totalHoliday += holiday;

			ReportDayStatus reportStatus = ReportDayStatus.classify(date, today, target, actual, holiday,
					breakdown.totalAllMinutes());
			boolean isOff = reportStatus == ReportDayStatus.NO_WORK_REQUIRED;
			daySummaries.add(
					new DaySummary(date, state, state.getLabel(), target, actual, holiday, creditedAbsence, isOff,
							workingLocation, ranges, breaks, null, breakdown.unpaidMinutes(), reportStatus));
		}

		int totalCreditedAbsence = totalPaidAbsence + totalVacationAbsence;
		int initialBalance = calculateInitialBalance(tx, employeeId, yearMonth);
		int manualCorrections = 0;

		YearMonth currentYearMonth = YearMonth.from(today);

		int targetMinutesToDate;
		int actualMinutesToDate;
		int holidayMinutesToDate;
		int absenceMinutesToDate;
		int periodBalanceMinutes;
		int endBalanceMinutes;

		if (yearMonth.isBefore(currentYearMonth)) {
			// Past closed period: encompasses full month
			targetMinutesToDate = totalTarget;
			actualMinutesToDate = totalActual;
			holidayMinutesToDate = totalHoliday;
			absenceMinutesToDate = totalCreditedAbsence;
			periodBalanceMinutes = totalActual + totalHoliday + totalCreditedAbsence - totalTarget;
			endBalanceMinutes = initialBalance + periodBalanceMinutes + manualCorrections;
		} else if (yearMonth.isAfter(currentYearMonth)) {
			// Future month: 0 passed so far
			targetMinutesToDate = 0;
			actualMinutesToDate = 0;
			holidayMinutesToDate = 0;
			absenceMinutesToDate = 0;
			periodBalanceMinutes = 0;
			endBalanceMinutes = initialBalance + manualCorrections;
		} else {
			// Current in-progress month: calculate balance as of yesterday (date < today)
			int targetToDate = 0;
			int actualToDate = 0;
			int holidayToDate = 0;
			int absenceToDate = 0;

			for (DaySummary ds : daySummaries) {
				if (ds.date().isBefore(today)) {
					targetToDate += ds.targetMinutes();
					actualToDate += ds.actualMinutes();
					holidayToDate += ds.holidayMinutes();
					absenceToDate += ds.absenceMinutes();
				}
			}

			targetMinutesToDate = targetToDate;
			actualMinutesToDate = actualToDate;
			holidayMinutesToDate = holidayToDate;
			absenceMinutesToDate = absenceToDate;
			periodBalanceMinutes = actualToDate + holidayToDate + absenceToDate - targetToDate;
			endBalanceMinutes = initialBalance + periodBalanceMinutes + manualCorrections;
		}

		return new MonthSummary(employeeId, yearMonth, totalTarget, totalActual, totalPaidAbsence, totalUnpaidAbsence,
				totalVacationAbsence, totalHoliday, totalCreditedAbsence, initialBalance, manualCorrections, totalOnCall,
				targetMinutesToDate, actualMinutesToDate, holidayMinutesToDate, absenceMinutesToDate,
				periodBalanceMinutes, endBalanceMinutes, daySummaries);
	}

	public static int calculateInitialBalance(StrolchTransaction tx, String employeeId, YearMonth targetYearMonth) {
		Resource employee = ChronivaroModelHelper.getEmployee(tx, employeeId);
		LocalDate joinDate = ChronivaroModelHelper.getJoinDate(employee);
		YearMonth earliestActiveMonth = YearMonth.from(joinDate);

		Optional<Resource> scheduleOpt = ScheduleHelper.findScheduleVersion(tx, employeeId);
		if (scheduleOpt.isPresent()) {
			YearMonth schedYm = YearMonth.from(scheduleOpt.get().getDate(PARAM_VALID_FROM).toLocalDate());
			if (schedYm.isAfter(earliestActiveMonth)) {
				earliestActiveMonth = schedYm;
			}
		}

		Optional<LocalDate> earliestSchedDate = tx.streamResources(TYPE_EMPLOYMENT_SCHEDULE)
				.filter(r -> employeeId.equals(r.getRelationId(PARAM_EMPLOYEE)))
				.map(r -> r.getDate(PARAM_VALID_FROM).toLocalDate())
				.min(LocalDate::compareTo);
		if (earliestSchedDate.isPresent()) {
			YearMonth schedYm = YearMonth.from(earliestSchedDate.get());
			if (schedYm.isAfter(earliestActiveMonth)) {
				earliestActiveMonth = schedYm;
			}
		}

		YearMonth minCheckYm = earliestActiveMonth.minusMonths(1);
		if (targetYearMonth.isBefore(earliestActiveMonth)) {
			return 0;
		}

		// Look backwards from targetYearMonth - 1 to find the nearest approved/locked period snapshot
		YearMonth checkYm = targetYearMonth.minusMonths(1);
		YearMonth snapshotYm = null;
		int startingBalance = 0;

		while (!checkYm.isBefore(minCheckYm)) {
			Optional<Resource> periodOpt = PeriodHelper.findPeriod(tx, employeeId, checkYm);
			if (periodOpt.isPresent()) {
				Resource period = periodOpt.get();
				String state = period.getString(PARAM_STATE);
				if ((STATE_APPROVED.equals(state) || STATE_LOCKED.equals(state)) && period.hasParameter(PARAM_CALCULATION_SNAPSHOT)) {
					String snapshot = period.getString(PARAM_CALCULATION_SNAPSHOT);
					if (isNotEmpty(snapshot)) {
						MonthSummary snapSummary = PeriodHelper.parseCalculationSnapshot(snapshot);
						startingBalance = snapSummary.getEndBalance();
						snapshotYm = checkYm;
						break;
					}
				}
			}
			checkYm = checkYm.minusMonths(1);
		}

		YearMonth startMonth = snapshotYm != null ? snapshotYm.plusMonths(1) : earliestActiveMonth;
		int accumulatedBalance = startingBalance;

		for (YearMonth ym = startMonth; ym.isBefore(targetYearMonth); ym = ym.plusMonths(1)) {
			accumulatedBalance += calculateMonthNetVariance(tx, employee, ym);
		}

		return accumulatedBalance;
	}

	private static int calculateMonthNetVariance(StrolchTransaction tx, Resource employee, YearMonth yearMonth) {
		String employeeId = employee.getId();
		ZoneId zone = ChronivaroModelHelper.getEmployeeTimezone(employee);

		int target = 0;
		int actual = 0;
		int holiday = 0;
		int creditedAbsence = 0;

		for (int day = 1; day <= yearMonth.lengthOfMonth(); day++) {
			LocalDate date = yearMonth.atDay(day);
			target += ScheduleHelper.getTargetMinutes(tx, employeeId, date);
			holiday += HolidayHelper.getHolidayMinutes(tx, employeeId, date);
			creditedAbsence += AbsenceHelper.getAbsenceMinutes(tx, employeeId, date);

			ZonedDateTime from = date.atStartOfDay(zone);
			ZonedDateTime to = date.plusDays(1).atStartOfDay(zone).minusNanos(1);
			List<Resource> entries = WorkEntryHelper.findWorkEntries(tx, employeeId, from, to);
			for (Resource entry : entries) {
				ZonedDateTime start = entry.getDate(PARAM_START);
				ZonedDateTime end = entry.getDate(PARAM_END);
				boolean isActive = end.getYear() == 1970;
				ZonedDateTime effectiveStart = start.isBefore(from) ? from : start;
				ZonedDateTime now = ZonedDateTime.now(effectiveStart.getZone());
				ZonedDateTime effectiveEnd = isActive ? (now.isBefore(to) ? now : to) :
						(end.isAfter(to) ? to : end);
				if (effectiveEnd.isAfter(effectiveStart)) {
					actual += (int) java.time.Duration.between(effectiveStart, effectiveEnd).toMinutes();
				}
			}
		}

		return actual + holiday + creditedAbsence - target;
	}

	@Override
	public MonthSummaryArgument getArgumentInstance() {
		return new MonthSummaryArgument();
	}

	@Override
	public MonthSummaryResult getResultInstance() {
		return new MonthSummaryResult();
	}
}
