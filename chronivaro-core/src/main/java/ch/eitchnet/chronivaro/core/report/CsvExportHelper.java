package ch.eitchnet.chronivaro.core.report;

import ch.eitchnet.chronivaro.core.model.*;
import li.strolch.model.Resource;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;

import static ch.eitchnet.chronivaro.core.model.ChronivaroConstants.*;

public class CsvExportHelper {

	public static final String UTF8_BOM = "\uFEFF";
	private static final DateTimeFormatter DATE_FORMATTER = DateTimeFormatter.ISO_LOCAL_DATE;
	private static final DateTimeFormatter DATE_TIME_FORMATTER = DateTimeFormatter.ISO_OFFSET_DATE_TIME;

	public static String escapeCsv(Object value) {
		if (value == null) {
			return "";
		}
		String str = value.toString();
		if (str.contains(",") || str.contains("\"") || str.contains("\n") || str.contains("\r")) {
			return "\"" + str.replace("\"", "\"\"") + "\"";
		}
		return str;
	}

	public static String formatDuration(int minutes) {
		int hours = Math.abs(minutes) / 60;
		int remainingMinutes = Math.abs(minutes) % 60;
		String prefix = minutes < 0 ? "-" : "";
		return String.format("%s%02d:%02d", prefix, hours, remainingMinutes);
	}

	public static String exportDayReportToCsv(DaySummary summary, Resource employee) {
		StringBuilder sb = new StringBuilder();
		sb.append(UTF8_BOM);

		String employeeId = employee != null ? employee.getId() : "";
		String employeeName = employee != null ? employee.getName() : "";
		appendCsvRow(sb, "EmployeeId", "EmployeeName", "Date", "DayOfWeek", "TargetMinutes", "ActualMinutes",
				"HolidayMinutes", "AbsenceMinutes", "UnpaidAbsenceMinutes", "ApprovedAbsenceMinutes", "DayBalanceMinutes",
				"FormattedDayBalance",
				"State", "StateLabel", "ReportStatus", "IsOff", "WorkingLocation", "DayBreakMinutes", "OnCallMinutes", "Breaks",
				"ActiveTimerId", "ActiveTimerStart", "ActiveTimerWorkingLocation", "ActiveTimerPreviousDay",
				"WorkEntryId", "StartTime", "EndTime", "DurationMinutes", "FormattedDuration", "Source", "CreatedBy",
				"Modified", "IsOnCall", "WorkEntryWorkingLocation");

		if (summary != null) {
			List<WorkEntryRange> workEntries = summary.workEntries();
			if (workEntries == null || workEntries.isEmpty())
				workEntries = java.util.Collections.singletonList(null);
			for (WorkEntryRange entry : workEntries) {
				List<Object> row = new ArrayList<>();
				row.add(employeeId);
				row.add(employeeName);
				appendDayFields(row, summary);
				appendWorkEntryFields(row, entry);
				appendCsvRow(sb, row);
			}
		}

		return sb.toString();
	}

	@SuppressWarnings("unused")
	public static String exportMonthReportToCsv(MonthSummary summary, String periodState, Resource employee) {
		StringBuilder sb = new StringBuilder();
		sb.append(UTF8_BOM);
		appendCsvRow(sb, "Date", "Status", "Target", "Actual", "BreakTime", "Balance");

		if (summary == null || summary.daySummaries() == null)
			return sb.toString();

		for (DaySummary day : summary.daySummaries()) {
			if (day == null)
				continue;

			boolean firstEntry = true;
			if (day.workEntries() != null) {
				for (WorkEntryRange entry : day.workEntries()) {
					if (entry == null)
						continue;
					appendMonthReportRow(sb, day, formatMonthDayStatus(day, employee, entry), firstEntry);
					firstEntry = false;
				}
			}
			if (firstEntry)
				appendMonthReportRow(sb, day, formatMonthDayStatus(day), true);
		}

		return sb.toString();
	}

	private static void appendMonthReportRow(StringBuilder sb, DaySummary day, String status, boolean includeDailyTotals) {
		appendCsvRow(sb,
				day.date() != null ? day.date().format(DATE_FORMATTER) : "",
				status,
				includeDailyTotals ? formatDuration(day.targetMinutes()) : "",
				includeDailyTotals ? formatDuration(day.actualMinutes()) : "",
				includeDailyTotals ? formatDuration(day.getBreakMinutes()) : "",
				includeDailyTotals ? formatDuration(day.getBalance()) : "");
	}

	private static String formatMonthDayStatus(DaySummary day) {
		ReportDayStatus reportStatus = day.reportStatus();
		if (reportStatus == null && day.date() != null)
			reportStatus = ReportDayStatus.classify(day.date(), LocalDate.now(), day.targetMinutes(),
					day.actualMinutes(), day.holidayMinutes(), day.getApprovedAbsenceMinutes());
		return reportStatus != null ? reportStatus.name() : (day.stateLabel() != null ? day.stateLabel() : "");
}

	private static String formatMonthDayStatus(DaySummary day, Resource employee, WorkEntryRange entry) {
		String status = formatMonthDayStatus(day);
		StringBuilder formatted = new StringBuilder(status);
		if (!status.isEmpty())
			formatted.append(": ");
		String employeeId = employee != null ? employee.getId() : null;
		String employeeName = employee != null ? employee.getName() : null;
		formatted.append(entry.start()).append("-").append(entry.end())
				.append(" (").append(formatDuration(entry.durationMinutes())).append(")");
		WorkingLocation location = entry.workingLocation() != null ? entry.workingLocation() : day.workingLocation();
		if (location != null)
			formatted.append(" - ").append(location.name());

		List<String> details = new ArrayList<>();
		if (entry.source() != null && !entry.source().isBlank())
			details.add(entry.source());
		if (entry.modified())
			details.add("Modified");
		if (entry.isOnCall())
			details.add("On-call");
		if (entry.createdBy() != null && !entry.createdBy().isBlank()
				&& !entry.createdBy().equals(employeeId) && !entry.createdBy().equals(employeeName))
			details.add("Created by: " + entry.createdBy());
		if (!details.isEmpty())
			formatted.append(" [").append(String.join(", ", details)).append("]");
		return formatted.toString();
	}

	private static void appendDayFields(List<Object> row, DaySummary day) {
		if (day == null) {
			for (int i = 0; i < 22; i++)
				row.add("");
			return;
		}
		row.add(day.date());
		row.add(day.date() != null ? day.date().getDayOfWeek().name() : "");
		row.add(day.targetMinutes());
		row.add(day.actualMinutes());
		row.add(day.holidayMinutes());
		row.add(day.absenceMinutes());
		row.add(day.unpaidAbsenceMinutes());
		row.add(day.getApprovedAbsenceMinutes());
		row.add(day.getBalance());
		row.add(formatDuration(day.getBalance()));
		row.add(day.state() != null ? day.state().name() : "");
		row.add(day.stateLabel());
		row.add(day.reportStatus() != null ? day.reportStatus().name() : "");
		row.add(day.isOff());
		row.add(day.workingLocation() != null ? day.workingLocation().name() : "");
		row.add(day.getBreakMinutes());
		row.add(day.getOnCallMinutes());
		row.add(formatBreaks(day.breaks()));
		DaySummary.ActiveTimer activeTimer = day.activeTimer();
		row.add(activeTimer != null ? activeTimer.id() : "");
		row.add(activeTimer != null && activeTimer.start() != null
				? activeTimer.start().format(DateTimeFormatter.ISO_ZONED_DATE_TIME) : "");
		row.add(activeTimer != null && activeTimer.workingLocation() != null
				? activeTimer.workingLocation().name() : "");
		row.add(activeTimer != null ? activeTimer.isPreviousDay() : "");
	}

	private static void appendWorkEntryFields(List<Object> row, WorkEntryRange entry) {
		if (entry == null) {
			for (int i = 0; i < 10; i++)
				row.add("");
			return;
		}
		row.add(entry.id());
		row.add(entry.start());
		row.add(entry.end());
		row.add(entry.durationMinutes());
		row.add(formatDuration(entry.durationMinutes()));
		row.add(entry.source());
		row.add(entry.createdBy());
		row.add(entry.modified());
		row.add(entry.isOnCall());
		row.add(entry.workingLocation() != null ? entry.workingLocation().name() : "");
	}

	private static String formatBreaks(List<BreakRange> breaks) {
		if (breaks == null || breaks.isEmpty())
			return "[]";
		StringBuilder json = new StringBuilder("[");
		for (int i = 0; i < breaks.size(); i++) {
			if (i > 0)
				json.append(',');
			BreakRange brk = breaks.get(i);
			json.append("{\"start\":\"").append(escapeJson(brk.start())).append("\",\"end\":\"")
					.append(escapeJson(brk.end())).append("\",\"durationMinutes\":").append(brk.durationMinutes())
					.append(",\"formattedDuration\":\"").append(formatDuration(brk.durationMinutes())).append("\"}");
		}
		return json.append(']').toString();
	}

	private static String escapeJson(String value) {
		if (value == null)
			return "";
		StringBuilder escaped = new StringBuilder();
		for (int i = 0; i < value.length(); i++) {
			char character = value.charAt(i);
			switch (character) {
				case '"' -> escaped.append("\\\"");
				case '\\' -> escaped.append("\\\\");
				case '\b' -> escaped.append("\\b");
				case '\f' -> escaped.append("\\f");
				case '\n' -> escaped.append("\\n");
				case '\r' -> escaped.append("\\r");
				case '\t' -> escaped.append("\\t");
				default -> {
					if (character < 0x20)
						escaped.append(String.format("\\u%04x", (int) character));
					else
						escaped.append(character);
				}
			}
		}
		return escaped.toString();
	}

	private static void appendCsvRow(StringBuilder sb, Object... values) {
		appendCsvRow(sb, List.of(values));
	}

	private static void appendCsvRow(StringBuilder sb, List<?> values) {
		for (int i = 0; i < values.size(); i++) {
			if (i > 0)
				sb.append(',');
			sb.append(escapeCsv(values.get(i)));
		}
		sb.append('\n');
	}

	public static String exportVacationReportToCsv(VacationAccountSummary summary, List<Resource> entries, Resource employee, int year) {
		StringBuilder sb = new StringBuilder();
		sb.append(UTF8_BOM);

		String employeeId = employee != null ? employee.getId() : (summary != null ? summary.employeeId() : "");
		String employeeName = employee != null ? employee.getName() : "";

		// Summary Section
		sb.append("EmployeeId,EmployeeName,Year,AnnualEntitlementMinutes,CarryOverMinutes,CorrectionsMinutes,UsageMinutes,RemainingBalanceMinutes,FormattedRemainingBalance\n");
		if (summary != null) {
			sb.append(escapeCsv(employeeId)).append(",");
			sb.append(escapeCsv(employeeName)).append(",");
			sb.append(summary.year()).append(",");
			sb.append(summary.entitlementMinutes()).append(",");
			sb.append(summary.carryOverMinutes()).append(",");
			sb.append(summary.correctionsMinutes()).append(",");
			sb.append(summary.usageMinutes()).append(",");
			sb.append(summary.remainingMinutes()).append(",");
			sb.append(escapeCsv(formatDuration(summary.remainingMinutes()))).append("\n\n");
		} else {
			sb.append(escapeCsv(employeeId)).append(",");
			sb.append(escapeCsv(employeeName)).append(",");
			sb.append(year).append(",");
			sb.append("0,0,0,0,0,");
			sb.append(escapeCsv(formatDuration(0))).append("\n\n");
		}

		// Journal Entries Section
		sb.append("JournalEntries:\n");
		sb.append("EntryId,Date,Type,AmountMinutes,FormattedAmount,Source,Comment,CreatedBy\n");
		if (entries != null) {
			for (Resource entry : entries) {
				String entryId = entry.getId();
				String date = entry.hasParameter(PARAM_DATE) ? entry.getDate(PARAM_DATE).toLocalDate().toString() : "";
				String type = entry.hasParameter(PARAM_VACATION_TYPE) ? entry.getString(PARAM_VACATION_TYPE) : "";
				int amount = entry.hasParameter(PARAM_VALUE) ? entry.getInteger(PARAM_VALUE) : 0;
				String source = entry.hasRelation(PARAM_ABSENCE) ? entry.getRelationId(PARAM_ABSENCE) : "";
				String comment = entry.hasParameter(PARAM_COMMENT) ? entry.getString(PARAM_COMMENT) : "";
				String createdBy = entry.hasParameter(PARAM_CREATED_BY) ? entry.getString(PARAM_CREATED_BY) : "";

				sb.append(escapeCsv(entryId)).append(",");
				sb.append(escapeCsv(date)).append(",");
				sb.append(escapeCsv(type)).append(",");
				sb.append(amount).append(",");
				sb.append(escapeCsv(formatDuration(amount))).append(",");
				sb.append(escapeCsv(source)).append(",");
				sb.append(escapeCsv(comment)).append(",");
				sb.append(escapeCsv(createdBy)).append("\n");
			}
		}

		return sb.toString();
	}

	public static String exportTeamReportToCsv(TeamReport teamReport) {
		StringBuilder sb = new StringBuilder();
		sb.append(UTF8_BOM);

		sb.append("EmployeeId,EmployeeName,TeamId,YearMonth,TargetMinutes,ActualMinutes,HolidayMinutes,AbsenceMinutes,InitialBalanceMinutes,PeriodBalanceMinutes,EndBalanceMinutes,FormattedEndBalance,PeriodState,MissingBookingsCount\n");
		if (teamReport != null && teamReport.employeeSummaries() != null) {
			for (TeamReport.TeamEmployeeSummary emp : teamReport.employeeSummaries()) {
				sb.append(escapeCsv(emp.employeeId())).append(",");
				sb.append(escapeCsv(emp.employeeName())).append(",");
				sb.append(escapeCsv(emp.teamId())).append(",");
				sb.append(escapeCsv(emp.yearMonth())).append(",");
				sb.append(emp.targetMinutes()).append(",");
				sb.append(emp.actualMinutes()).append(",");
				sb.append(emp.holidayMinutes()).append(",");
				sb.append(emp.absenceMinutes()).append(",");
				sb.append(emp.initialBalanceMinutes()).append(",");
				sb.append(emp.periodBalanceMinutes()).append(",");
				sb.append(emp.endBalanceMinutes()).append(",");
				sb.append(escapeCsv(formatDuration(emp.endBalanceMinutes()))).append(",");
				sb.append(escapeCsv(emp.periodState())).append(",");
				sb.append(emp.missingBookingsCount()).append("\n");
			}
		}

		return sb.toString();
	}

	public static String exportAbsenceReportToCsv(List<AbsenceReportItem> items) {
		StringBuilder sb = new StringBuilder();
		sb.append(UTF8_BOM);

		sb.append("AbsenceId,EmployeeId,EmployeeName,AbsenceTypeCode,AbsenceTypeName,StartDate,EndDate,DurationType,DayPart,Minutes,FormattedDuration,State,Paid,Comment,SubmittedAt,ApprovedAt,ApprovedBy\n");
		if (items != null) {
			for (AbsenceReportItem item : items) {
				sb.append(escapeCsv(item.id())).append(",");
				sb.append(escapeCsv(item.employeeId())).append(",");
				sb.append(escapeCsv(item.employeeName())).append(",");
				sb.append(escapeCsv(item.absenceTypeCode())).append(",");
				sb.append(escapeCsv(item.absenceTypeName())).append(",");
				sb.append(escapeCsv(item.start() != null ? item.start().format(DATE_FORMATTER) : "")).append(",");
				sb.append(escapeCsv(item.end() != null ? item.end().format(DATE_FORMATTER) : "")).append(",");
				sb.append(escapeCsv(item.durationType() != null ? item.durationType() : "")).append(",");
				sb.append(escapeCsv(item.dayPart() != null ? item.dayPart() : "")).append(",");
				sb.append(item.minutes()).append(",");
				sb.append(escapeCsv(formatDuration(item.minutes()))).append(",");
				sb.append(escapeCsv(item.state() != null ? item.state() : "")).append(",");
				sb.append(item.paid()).append(",");
				sb.append(escapeCsv(item.comment())).append(",");
				sb.append(escapeCsv(item.submittedAt() != null ? item.submittedAt().format(DATE_TIME_FORMATTER) : "")).append(",");
				sb.append(escapeCsv(item.approvedAt() != null ? item.approvedAt().format(DATE_TIME_FORMATTER) : "")).append(",");
				sb.append(escapeCsv(item.approvedBy())).append("\n");
			}
		}

		return sb.toString();
	}

	public static String exportOnCallReportToCsv(OnCallReport report) {
		StringBuilder sb = new StringBuilder();
		sb.append(UTF8_BOM);

		// Summary section
		sb.append("Context,From,To,TotalPeriodsCount,TotalWorkEntriesCount,TotalWorkEntryMinutes,FormattedTotalDuration\n");
		if (report != null) {
			sb.append(escapeCsv(report.context())).append(",");
			sb.append(escapeCsv(report.from() != null ? report.from().format(DATE_FORMATTER) : "")).append(",");
			sb.append(escapeCsv(report.to() != null ? report.to().format(DATE_FORMATTER) : "")).append(",");
			sb.append(report.totalPeriodsCount()).append(",");
			sb.append(report.totalWorkEntriesCount()).append(",");
			sb.append(report.totalWorkEntryMinutes()).append(",");
			sb.append(escapeCsv(formatDuration(report.totalWorkEntryMinutes()))).append("\n\n");

			// Periods section
			sb.append("OnCallPeriods:\n");
			sb.append("PeriodId,EmployeeId,EmployeeName,StartDate,StartTime,EndDate,EndTime,Comment,CreatedBy\n");
			if (report.periods() != null) {
				for (OnCallReport.OnCallPeriodItem p : report.periods()) {
					sb.append(escapeCsv(p.id())).append(",");
					sb.append(escapeCsv(p.employeeId())).append(",");
					sb.append(escapeCsv(p.employeeName())).append(",");
					sb.append(escapeCsv(p.startDate() != null ? p.startDate().format(DATE_FORMATTER) : "")).append(",");
					sb.append(escapeCsv(p.startTime())).append(",");
					sb.append(escapeCsv(p.endDate() != null ? p.endDate().format(DATE_FORMATTER) : "")).append(",");
					sb.append(escapeCsv(p.endTime())).append(",");
					sb.append(escapeCsv(p.comment())).append(",");
					sb.append(escapeCsv(p.createdBy())).append("\n");
				}
			}
			sb.append("\n");

			// Work entries section
			sb.append("OnCallWorkEntries:\n");
			sb.append("WorkEntryId,EmployeeId,EmployeeName,Date,StartTime,EndTime,DurationMinutes,FormattedDuration,Source,Comment,CreatedBy,Modified\n");
			if (report.workEntries() != null) {
				for (OnCallReport.OnCallWorkEntryItem w : report.workEntries()) {
					sb.append(escapeCsv(w.id())).append(",");
					sb.append(escapeCsv(w.employeeId())).append(",");
					sb.append(escapeCsv(w.employeeName())).append(",");
					sb.append(escapeCsv(w.date() != null ? w.date().format(DATE_FORMATTER) : "")).append(",");
					sb.append(escapeCsv(w.start() != null ? w.start().format(DATE_TIME_FORMATTER) : "")).append(",");
					sb.append(escapeCsv(w.end() != null ? w.end().format(DATE_TIME_FORMATTER) : "")).append(",");
					sb.append(w.durationMinutes()).append(",");
					sb.append(escapeCsv(formatDuration(w.durationMinutes()))).append(",");
					sb.append(escapeCsv(w.source())).append(",");
					sb.append(escapeCsv(w.comment())).append(",");
					sb.append(escapeCsv(w.createdBy())).append(",");
					sb.append(w.modified()).append("\n");
				}
			}
		}

		return sb.toString();
	}
}
