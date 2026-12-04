package ch.eitchnet.chronivaro.core.model;

import java.time.LocalDate;

public enum ReportDayStatus {
	WORKED,
	WORKED_WITH_ABSENCE,
	SCHEDULED_ABSENCE,
	MISSING,
	PENDING,
	NO_WORK_REQUIRED;

	public static ReportDayStatus classify(LocalDate date, LocalDate today, int targetMinutes, int actualMinutes,
			int holidayMinutes, int approvedAbsenceMinutes) {
		if (actualMinutes > 0 && approvedAbsenceMinutes > 0)
			return WORKED_WITH_ABSENCE;
		if (actualMinutes > 0)
			return WORKED;
		if (targetMinutes <= 0 || (holidayMinutes > 0 && holidayMinutes >= targetMinutes))
			return NO_WORK_REQUIRED;
		if (approvedAbsenceMinutes > 0)
			return SCHEDULED_ABSENCE;
		return date.isBefore(today) ? MISSING : PENDING;
	}
}
