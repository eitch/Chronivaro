package ch.eitchnet.chronivaro.rest.dto;

import ch.eitchnet.chronivaro.core.model.DayState;
import ch.eitchnet.chronivaro.core.model.ReportDayStatus;
import ch.eitchnet.chronivaro.core.model.WorkingLocation;
import ch.eitchnet.chronivaro.core.service.PresenceService;

import java.time.LocalDate;
import java.util.List;

public record DaySummaryDto(LocalDate date, DayState state, String stateLabel, int targetMinutes, int actualMinutes, int holidayMinutes,
							int absenceMinutes, boolean isOff, int balance, int onCallMinutes, WorkingLocation workingLocation,
							List<WorkEntryRangeDto> workEntries,
							List<BreakRangeDto> breaks,
							ActiveTimerDto activeTimer, int unpaidAbsenceMinutes, int approvedAbsenceMinutes,
							ReportDayStatus reportStatus, int breakMinutes) {

	public DaySummaryDto(LocalDate date, DayState state, String stateLabel, int targetMinutes, int actualMinutes,
			int holidayMinutes, int absenceMinutes, boolean isOff, int balance, int onCallMinutes,
			WorkingLocation workingLocation, List<WorkEntryRangeDto> workEntries, List<BreakRangeDto> breaks,
			ActiveTimerDto activeTimer) {
		this(date, state, stateLabel, targetMinutes, actualMinutes, holidayMinutes, absenceMinutes, isOff, balance,
				onCallMinutes, workingLocation, workEntries, breaks, activeTimer, 0, absenceMinutes, null,
				breaks == null ? 0 : breaks.stream().mapToInt(BreakRangeDto::durationMinutes).sum());
	}

	public DaySummaryDto(LocalDate date, DayState state, String stateLabel, int targetMinutes, int actualMinutes,
						 int holidayMinutes, int absenceMinutes, boolean isOff, int balance,
						 WorkingLocation workingLocation, List<WorkEntryRangeDto> workEntries,
						 List<BreakRangeDto> breaks) {
		this(date, state, stateLabel, targetMinutes, actualMinutes, holidayMinutes, absenceMinutes, isOff, balance,
				0, workingLocation, workEntries, breaks, null, 0, absenceMinutes, null,
				breaks == null ? 0 : breaks.stream().mapToInt(BreakRangeDto::durationMinutes).sum());
	}
}
