package ch.eitchnet.chronivaro.core.model;

import li.strolch.model.Resource;
import li.strolch.persistence.api.StrolchTransaction;

import java.time.LocalDate;
import java.util.Map;
import java.util.TreeMap;

import static ch.eitchnet.chronivaro.core.model.ChronivaroConstants.*;

public class AbsenceHelper {

	public record DayAbsenceBreakdown(int paidMinutes, int unpaidMinutes, int vacationMinutes) {
		public int totalCreditedMinutes() {
			return paidMinutes + vacationMinutes;
		}

		public int totalAllMinutes() {
			return paidMinutes + unpaidMinutes + vacationMinutes;
		}
	}

	public static DayAbsenceBreakdown getDayAbsenceBreakdown(StrolchTransaction tx, String employeeId, LocalDate date) {
		int paid = 0;
		int unpaid = 0;
		int vacation = 0;

		java.util.List<Resource> absences = tx
				.streamResources(TYPE_ABSENCE)
				.filter(a -> a.getRelationId(PARAM_EMPLOYEE).equals(employeeId))
				.filter(a -> a.getString(PARAM_STATE).equals(STATE_APPROVED))
				.filter(a -> {
					LocalDate start = a.getDate(PARAM_START).toLocalDate();
					LocalDate end = a.getDate(PARAM_END).toLocalDate();
					return !date.isBefore(start) && !date.isAfter(end);
				})
				.toList();

		for (Resource a : absences) {
			Resource absenceType = tx.getResourceByRelation(a, PARAM_ABSENCE_TYPE, false);
			String typeCode = absenceType == null ? null :
					absenceType.hasParameter(PARAM_CODE) ? absenceType.getString(PARAM_CODE) : absenceType.getId();
			if (isHolidayAbsenceType(tx, absenceType, typeCode)) {
				vacation += getVacationMinutesForDay(tx, employeeId, a, date);
				continue;
			}

			int min = calculateMinutesForDay(tx, employeeId, a, date);
			if (min <= 0)
				continue;

			if (absenceType != null && absenceType.hasParameter(PARAM_REDUCE_VACATION_CREDIT) && absenceType.getBoolean(
					PARAM_REDUCE_VACATION_CREDIT)) {
				vacation += min;
			} else if (absenceType != null && (
					(absenceType.hasParameter(PARAM_PAID) && absenceType.getBoolean(PARAM_PAID)) || (
							absenceType.hasParameter(PARAM_COUNT_AS_TARGET_TIME) && absenceType.getBoolean(
									PARAM_COUNT_AS_TARGET_TIME)))) {
				paid += min;
			} else if (absenceType != null && (
					!absenceType.hasParameter(PARAM_PAID) || !absenceType.getBoolean(PARAM_PAID)) && (
					!absenceType.hasParameter(PARAM_COUNT_AS_TARGET_TIME) || !absenceType.getBoolean(
							PARAM_COUNT_AS_TARGET_TIME))) {
				unpaid += min;
			} else {
				paid += min;
			}
		}

		return new DayAbsenceBreakdown(paid, unpaid, vacation);
	}

	public static int getAbsenceMinutes(StrolchTransaction tx, String employeeId, LocalDate date) {
		return getDayAbsenceBreakdown(tx, employeeId, date).totalCreditedMinutes();
	}

	public static int getVacationMinutes(StrolchTransaction tx, String employeeId, Resource absence) {
		return getVacationMinutesByYear(tx, employeeId, absence).values().stream().mapToInt(Integer::intValue).sum();
	}

	public static Map<Integer, Integer> getVacationMinutesByYear(StrolchTransaction tx, String employeeId,
			Resource absence) {
		LocalDate start = absence.getDate(PARAM_START).toLocalDate();
		LocalDate end = absence.getDate(PARAM_END).toLocalDate();
		Map<Integer, Integer> minutesByYear = new TreeMap<>();
		for (int year = start.getYear(); year <= end.getYear(); year++)
			minutesByYear.put(year, 0);

		for (LocalDate date = start; !date.isAfter(end); date = date.plusDays(1)) {
			int year = date.getYear();
			int minutes = getVacationMinutesForDay(tx, employeeId, absence, date);
			minutesByYear.merge(year, minutes, Integer::sum);
		}
		return minutesByYear;
	}

	public static int getVacationMinutesForDay(StrolchTransaction tx, String employeeId, Resource absence,
			LocalDate date) {
		int targetMinutes = ScheduleHelper.getTargetMinutes(tx, employeeId, date);
		if (targetMinutes <= 0)
			return 0;

		int requestedMinutes = calculateMinutesForDay(tx, employeeId, absence, date);
		int availableMinutes = Math.max(0, targetMinutes - HolidayHelper.getHolidayMinutes(tx, employeeId, date));
		return Math.max(0, Math.min(requestedMinutes, availableMinutes));
	}

	private static int calculateMinutesForDay(StrolchTransaction tx, String employeeId, Resource absence,
			LocalDate date) {
		String durationType = absence.getString(PARAM_DURATION_TYPE);
		int targetMinutes = ScheduleHelper.getTargetMinutes(tx, employeeId, date);

		if (targetMinutes == 0)
			return 0;

		return switch (durationType) {
			case DURATION_FULL_DAY -> targetMinutes;
			case DURATION_HALF_DAY -> (int) Math.round(targetMinutes / 2.0);
			case DURATION_HOURS -> absence.getInteger(PARAM_MINUTES);
			default -> 0;
		};
	}

	public static Resource getAbsenceType(StrolchTransaction tx, String absenceTypeCode) {
		return tx
				.streamResources(TYPE_ABSENCE_TYPE)
				.filter(t -> t.getString(PARAM_CODE).equalsIgnoreCase(absenceTypeCode))
				.findFirst()
				.orElseThrow(() -> new IllegalArgumentException("Absence type not found: " + absenceTypeCode));
	}

	public static void validateCommentRequired(Resource absenceType, String comment) {
		if (absenceType.hasParameter(PARAM_COMMENT_REQUIRED) && absenceType.getBoolean(PARAM_COMMENT_REQUIRED)) {
			if (comment == null || comment.trim().isEmpty()) {
				throw new IllegalArgumentException(
						"Comment is required for absence type " + absenceType.getString(PARAM_CODE));
			}
		}
	}

	public static void validateDurationType(Resource absenceType, String durationType) {
		if (absenceType.hasParameter(PARAM_DURATION_TYPES) && durationType != null) {
			java.util.List<String> allowed = absenceType.getStringList(PARAM_DURATION_TYPES);
			if (allowed != null && !allowed.isEmpty()) {
				boolean match = allowed.stream().anyMatch(a -> a.equalsIgnoreCase(durationType));
				if (!match) {
					throw new IllegalArgumentException("Duration type "
							+ durationType
							+ " is not allowed for absence type "
							+ absenceType.getString(PARAM_CODE));
				}
			}
		}
	}

	public static void validateNoOverlap(StrolchTransaction tx, String employeeId, java.time.ZonedDateTime start,
			java.time.ZonedDateTime end, String excludeId) {
		LocalDate startDate = start.toLocalDate();
		LocalDate endDate = end.toLocalDate();

		java.util.List<Resource> overlapping = tx
				.streamResources(TYPE_ABSENCE)
				.filter(a -> a.getRelationId(PARAM_EMPLOYEE).equals(employeeId))
				.filter(a -> excludeId == null || !a.getId().equals(excludeId))
				.filter(a -> {
					String state = a.getString(PARAM_STATE);
					return state.equals(STATE_SUBMITTED) || state.equals(STATE_APPROVED);
				})
				.filter(a -> {
					LocalDate aStart = a.getDate(PARAM_START).toLocalDate();
					LocalDate aEnd = a.getDate(PARAM_END).toLocalDate();
					return !startDate.isAfter(aEnd) && !endDate.isBefore(aStart);
				})
				.toList();

		if (!overlapping.isEmpty()) {
			String details = overlapping
					.stream()
					.map(a -> formatAbsence(tx, a))
					.collect(java.util.stream.Collectors.joining(", "));
			throw new IllegalArgumentException("Absence overlaps with an existing active absence: " + details);
		}
	}

	public static String formatAbsence(StrolchTransaction tx, Resource absence) {
		LocalDate aStart = absence.getDate(PARAM_START).toLocalDate();
		LocalDate aEnd = absence.getDate(PARAM_END).toLocalDate();
		String dateStr = aStart.isEqual(aEnd) ? aStart.toString() : aStart + " - " + aEnd;

		Resource absenceType = tx.getResourceByRelation(absence, PARAM_ABSENCE_TYPE, false);
		String typeName;
		if (absenceType != null) {
			if (absenceType.hasParameter(PARAM_NAME) && !absenceType.getString(PARAM_NAME).isBlank()) {
				typeName = absenceType.getString(PARAM_NAME);
			} else if (absenceType.getName() != null && !absenceType.getName().isBlank()) {
				typeName = absenceType.getName();
			} else if (absenceType.hasParameter(PARAM_CODE) && !absenceType.getString(PARAM_CODE).isBlank()) {
				typeName = absenceType.getString(PARAM_CODE);
			} else {
				typeName = absenceType.getId();
			}
		} else {
			typeName = absence.getRelationId(PARAM_ABSENCE_TYPE);
		}

		String durationType = absence.hasParameter(PARAM_DURATION_TYPE) ? absence.getString(PARAM_DURATION_TYPE) : null;
		String durationDetail = "";
		if (DURATION_HALF_DAY.equals(durationType)) {
			String dayPart = absence.hasParameter(PARAM_DAY_PART) ? absence.getString(PARAM_DAY_PART) : null;
			durationDetail = dayPart != null ? ", " + durationType + " " + dayPart : ", " + durationType;
		} else if (DURATION_HOURS.equals(durationType)) {
			int minutes = absence.hasParameter(PARAM_MINUTES) ? absence.getInteger(PARAM_MINUTES) : 0;
			durationDetail = minutes > 0 ? ", " + minutes + "m" : ", " + durationType;
		}

		String state = absence.hasParameter(PARAM_STATE) ? absence.getString(PARAM_STATE) : "";

		return typeName
				+ " ("
				+ dateStr
				+ durationDetail
				+ (state.isEmpty() ? "" : ", " + state)
				+ ", id: "
				+ absence.getId()
				+ ")";
	}

	public static boolean isHolidayAbsenceType(StrolchTransaction tx, Resource absType, String typeCode) {
		if (absType != null) {
			if (absType.hasParameter(PARAM_REDUCE_VACATION_CREDIT) && absType.getBoolean(
					PARAM_REDUCE_VACATION_CREDIT)) {
				return true;
			}
			String code = absType.hasParameter(PARAM_CODE) ? absType.getString(PARAM_CODE) : absType.getId();
			if (DEFAULT_VACATION_ABSENCE_TYPE_CODE.equalsIgnoreCase(code)
					|| "HOLIDAY".equalsIgnoreCase(code)
					|| "FERIEN".equalsIgnoreCase(code)) {
				return true;
			}
		}
		if (typeCode != null) {
			if (DEFAULT_VACATION_ABSENCE_TYPE_CODE.equalsIgnoreCase(typeCode)
					|| "HOLIDAY".equalsIgnoreCase(typeCode)
					|| "FERIEN".equalsIgnoreCase(typeCode)) {
				return true;
			}
		}
		Resource config = tx.getResourceBy(TYPE_GLOBAL_CONFIGURATION, "configuration", false);
		if (config != null && config.hasParameter(PARAM_VACATION_ABSENCE_TYPE_CODE)) {
			String vacationCode = config.getString(PARAM_VACATION_ABSENCE_TYPE_CODE);
			if (vacationCode != null && (
					vacationCode.equalsIgnoreCase(typeCode) || (
							absType != null && vacationCode.equalsIgnoreCase(absType.getId())))) {
				return true;
			}
		}
		return false;
	}
}
