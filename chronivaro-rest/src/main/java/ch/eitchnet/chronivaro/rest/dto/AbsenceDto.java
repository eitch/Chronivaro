package ch.eitchnet.chronivaro.rest.dto;

import java.time.ZonedDateTime;
import java.util.Map;

public record AbsenceDto(String id, String employeeId, String employeeName, String personalNumber, String teamName,
						 String absenceTypeCode, String absenceTypeName, ZonedDateTime start, ZonedDateTime end,
						 String durationType, String dayPart, Integer minutes, String comment, String state,
						 String createdBy, boolean modified, VacationAllocationPreview vacationAllocation,
						 boolean acceptFutureEntitlement) {

	public record VacationAllocationPreview(int totalMinutes, Map<Integer, Integer> requestedMinutesByYear,
			Map<Integer, Integer> chargedMinutesByYear, Map<Integer, Integer> borrowedMinutesByYear,
			int borrowedMinutes, Integer missingEntitlementYear, int insufficientMinutes) {
	}

	public AbsenceDto(String id, String employeeId, String employeeName, String personalNumber, String teamName,
			String absenceTypeCode, String absenceTypeName, ZonedDateTime start, ZonedDateTime end,
			String durationType, String dayPart, Integer minutes, String comment, String state,
			String createdBy, boolean modified) {
		this(id, employeeId, employeeName, personalNumber, teamName, absenceTypeCode, absenceTypeName, start, end,
				durationType, dayPart, minutes, comment, state, createdBy, modified, null, false);
	}

	public AbsenceDto(String id, String employeeId, String employeeName, String personalNumber, String teamName,
			String absenceTypeCode, String absenceTypeName, ZonedDateTime start, ZonedDateTime end,
			String durationType, String dayPart, Integer minutes, String comment, String state,
			String createdBy) {
		this(id, employeeId, employeeName, personalNumber, teamName, absenceTypeCode, absenceTypeName, start, end,
				durationType, dayPart, minutes, comment, state, createdBy, false, null, false);
	}

	public AbsenceDto(String id, String employeeId, String employeeName, String personalNumber, String teamName,
			String absenceTypeCode, String absenceTypeName, ZonedDateTime start, ZonedDateTime end,
			String durationType, String dayPart, Integer minutes, String comment, String state) {
		this(id, employeeId, employeeName, personalNumber, teamName, absenceTypeCode, absenceTypeName, start, end,
				durationType, dayPart, minutes, comment, state, null, false, null, false);
	}

	public AbsenceDto(String id, String employeeId, String absenceTypeCode, ZonedDateTime start, ZonedDateTime end,
			String durationType, String dayPart, Integer minutes, String comment, String state) {
		this(id, employeeId, null, null, null, absenceTypeCode, null, start, end, durationType, dayPart, minutes,
				comment, state, null, false, null, false);
	}
}
