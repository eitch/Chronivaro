package ch.eitchnet.chronivaro.core.model;

import ch.eitchnet.chronivaro.core.service.PresenceService;

import java.time.LocalDate;
import java.time.ZonedDateTime;
import java.util.List;

public record DaySummary(LocalDate date, DayState state, String stateLabel, int targetMinutes, int actualMinutes,
							 int holidayMinutes, int absenceMinutes, boolean isOff, WorkingLocation workingLocation,
							 List<WorkEntryRange> workEntries,
							 List<BreakRange> breaks,
							 ActiveTimer activeTimer, int unpaidAbsenceMinutes, ReportDayStatus reportStatus) {

	public DaySummary(LocalDate date, DayState state, String stateLabel, int targetMinutes, int actualMinutes,
			int holidayMinutes, int absenceMinutes, boolean isOff, WorkingLocation workingLocation,
			List<WorkEntryRange> workEntries, List<BreakRange> breaks, ActiveTimer activeTimer) {
		this(date, state, stateLabel, targetMinutes, actualMinutes, holidayMinutes, absenceMinutes, isOff,
				workingLocation, workEntries, breaks, activeTimer, 0,
				ReportDayStatus.classify(date, LocalDate.now(), targetMinutes, actualMinutes, holidayMinutes, absenceMinutes));
	}

	public DaySummary(LocalDate date, DayState state, String stateLabel, int targetMinutes, int actualMinutes,
					  int holidayMinutes, int absenceMinutes, boolean isOff, WorkingLocation workingLocation,
					  List<WorkEntryRange> workEntries,
					  List<BreakRange> breaks) {
		this(date, state, stateLabel, targetMinutes, actualMinutes, holidayMinutes, absenceMinutes, isOff,
				workingLocation, workEntries, breaks, null);
	}

	public int getBalance() {
		return actualMinutes + holidayMinutes + absenceMinutes - targetMinutes;
	}

	public int getApprovedAbsenceMinutes() {
		return absenceMinutes + unpaidAbsenceMinutes;
	}

	public int getBreakMinutes() {
		if (breaks == null || breaks.isEmpty())
			return 0;
		return breaks.stream().mapToInt(BreakRange::durationMinutes).sum();
	}

	public int getOnCallMinutes() {
		if (workEntries == null || workEntries.isEmpty())
			return 0;
		return workEntries.stream().filter(WorkEntryRange::isOnCall).mapToInt(WorkEntryRange::durationMinutes).sum();
	}

	public record ActiveTimer(String id, ZonedDateTime start, WorkingLocation workingLocation, boolean isPreviousDay) {
	}
}
