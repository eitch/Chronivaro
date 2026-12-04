package ch.eitchnet.chronivaro.core.report;

import ch.eitchnet.chronivaro.core.model.*;
import li.strolch.model.Resource;
import org.junit.Test;

import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static ch.eitchnet.chronivaro.core.model.ChronivaroConstants.TYPE_EMPLOYEE;
import static org.junit.Assert.*;

public class CsvExportHelperTest {

	@Test
	public void shouldExportDayReportAsOneCompleteRowPerWorkEntry() {
		DaySummary summary = day(LocalDate.of(2026, 3, 2), 480, 390,
				List.of(
						new WorkEntryRange("entry,1", "09:00", "12:00", 180, "MANUAL", "supervisor,one", true, true,
								WorkingLocation.OFFICE),
						new WorkEntryRange("entry-2", "12:30", "...", 210, "TIMER", null, false, false,
								WorkingLocation.REMOTE)),
				List.of(new BreakRange("12:00", "12:30", 30)),
				new DaySummary.ActiveTimer("active-1", ZonedDateTime.parse("2026-03-02T12:30:00+01:00[Europe/Zurich]"),
						WorkingLocation.REMOTE, false));
		Resource employee = new Resource("emp-1", "Ada, Employee", TYPE_EMPLOYEE);

		List<List<String>> rows = parseCsv(CsvExportHelper.exportDayReportToCsv(summary, employee));
		assertEquals(3, rows.size());
		Map<String, Integer> columns = columns(rows.getFirst());
		assertRectangular(rows, columns.size());
		for (int rowIndex = 1; rowIndex < rows.size(); rowIndex++) {
			List<String> row = rows.get(rowIndex);
			assertEquals("emp-1", value(row, columns, "EmployeeId"));
			assertEquals("Ada, Employee", value(row, columns, "EmployeeName"));
			assertEquals("480", value(row, columns, "TargetMinutes"));
			assertEquals("390", value(row, columns, "ActualMinutes"));
			assertEquals("25", value(row, columns, "ApprovedAbsenceMinutes"));
			assertEquals("2026-03-02", value(row, columns, "Date"));
			assertEquals("Working, split", value(row, columns, "StateLabel"));
			assertEquals("30", value(row, columns, "DayBreakMinutes"));
			assertEquals("180", value(row, columns, "OnCallMinutes"));
			assertEquals("active-1", value(row, columns, "ActiveTimerId"));
			assertEquals("Europe/Zurich", ZonedDateTime.parse(value(row, columns, "ActiveTimerStart")).getZone().getId());
			assertEquals("[{\"start\":\"12:00\",\"end\":\"12:30\",\"durationMinutes\":30,\"formattedDuration\":\"00:30\"}]",
					value(row, columns, "Breaks"));
		}
		assertEquals("entry,1", value(rows.get(1), columns, "WorkEntryId"));
		assertEquals("MANUAL", value(rows.get(1), columns, "Source"));
		assertEquals("supervisor,one", value(rows.get(1), columns, "CreatedBy"));
		assertEquals("true", value(rows.get(1), columns, "Modified"));
		assertEquals("true", value(rows.get(1), columns, "IsOnCall"));
		assertEquals("OFFICE", value(rows.get(1), columns, "WorkEntryWorkingLocation"));
		assertEquals("entry-2", value(rows.get(2), columns, "WorkEntryId"));
		assertEquals("TIMER", value(rows.get(2), columns, "Source"));
		assertEquals("", value(rows.get(2), columns, "CreatedBy"));
		assertEquals("false", value(rows.get(2), columns, "Modified"));
		assertEquals("REMOTE", value(rows.get(2), columns, "WorkEntryWorkingLocation"));
	}

	@Test
	public void shouldRepeatMonthSummaryAndIncludeDaysWithoutWorkEntries() {
		DaySummary workedDay = day(LocalDate.of(2026, 3, 2), 480, 390,
				List.of(
						new WorkEntryRange("entry-1", "09:00", "12:00", 180, "MANUAL", "supervisor", true, true,
								WorkingLocation.OFFICE),
						new WorkEntryRange("entry-2", "12:30", "16:00", 210, "TIMER", null, false, false,
								WorkingLocation.REMOTE)),
				List.of(new BreakRange("12:00", "12:30", 30)), null);
		DaySummary noWorkDay = day(LocalDate.of(2026, 3, 3), 480, 0, List.of(), List.of(), null);
		MonthSummary summary = new MonthSummary("emp-1", YearMonth.of(2026, 3), 960, 390,
				300, 30, 60, 120, 330, 45, 15, 180,
				480, 180, 60, 150, -90, -30, List.of(workedDay, noWorkDay));
		Resource employee = new Resource("emp-1", "Ada Employee", TYPE_EMPLOYEE);

		List<List<String>> rows = parseCsv(CsvExportHelper.exportMonthReportToCsv(summary, "APPROVED", employee));
		assertEquals(4, rows.size());
		Map<String, Integer> columns = columns(rows.getFirst());
		assertRectangular(rows, columns.size());
		for (int rowIndex = 1; rowIndex < 3; rowIndex++) {
			List<String> row = rows.get(rowIndex);
			assertEquals("emp-1", value(row, columns, "EmployeeId"));
			assertEquals("Ada Employee", value(row, columns, "EmployeeName"));
			assertEquals("2026-03", value(row, columns, "YearMonth"));
			assertEquals("APPROVED", value(row, columns, "PeriodState"));
			assertEquals("960", value(row, columns, "TotalTargetMinutes"));
			assertEquals("30", value(row, columns, "TotalBreakMinutes"));
			assertEquals("-30", value(row, columns, "EndBalanceMinutes"));
			assertEquals("-120", value(row, columns, "FullPeriodBalanceMinutes"));
			assertEquals("-60", value(row, columns, "FullEndBalanceMinutes"));
			assertEquals("-90", value(row, columns, "BalanceToDateMinutes"));
			assertEquals("-30", value(row, columns, "EndBalanceToDateMinutes"));
			assertEquals("30", value(row, columns, "DayBreakMinutes"));
		}
		assertEquals("entry-1", value(rows.get(1), columns, "WorkEntryId"));
		assertEquals("entry-2", value(rows.get(2), columns, "WorkEntryId"));
		assertEquals("", value(rows.get(3), columns, "WorkEntryId"));
		assertEquals("2026-03-03", value(rows.get(3), columns, "Date"));
		assertEquals("0", value(rows.get(3), columns, "DayBreakMinutes"));
		assertEquals("[]", value(rows.get(3), columns, "Breaks"));
		assertEquals("", value(rows.get(3), columns, "WorkEntryWorkingLocation"));
		assertEquals("", value(rows.get(3), columns, "ActiveTimerPreviousDay"));
	}

	@Test
	public void shouldExportMonthSummaryRowWhenThereAreNoDays() {
		MonthSummary summary = new MonthSummary("emp-1", YearMonth.of(2026, 3), 0, 0, 0, 0, 0, 0, 0, 0, 0,
				List.of());
		Resource employee = new Resource("emp-1", "Ada Employee", TYPE_EMPLOYEE);

		List<List<String>> rows = parseCsv(CsvExportHelper.exportMonthReportToCsv(summary, null, employee));
		assertEquals(2, rows.size());
		Map<String, Integer> columns = columns(rows.getFirst());
		assertRectangular(rows, columns.size());
		assertEquals("2026-03", value(rows.get(1), columns, "YearMonth"));
		assertEquals("OPEN", value(rows.get(1), columns, "PeriodState"));
		assertEquals("", value(rows.get(1), columns, "Date"));
		assertEquals("", value(rows.get(1), columns, "WorkEntryId"));
	}

	private static DaySummary day(LocalDate date, int targetMinutes, int actualMinutes, List<WorkEntryRange> workEntries,
			List<BreakRange> breaks, DaySummary.ActiveTimer activeTimer) {
		return new DaySummary(date, DayState.WORKING, "Working, split", targetMinutes, actualMinutes,
				0, 15, false, WorkingLocation.OFFICE, workEntries, breaks, activeTimer, 10, ReportDayStatus.WORKED);
	}

	private static Map<String, Integer> columns(List<String> header) {
		Map<String, Integer> columns = new HashMap<>();
		for (int i = 0; i < header.size(); i++)
			columns.put(header.get(i), i);
		return columns;
	}

	private static String value(List<String> row, Map<String, Integer> columns, String column) {
		Integer index = columns.get(column);
		assertNotNull("Missing CSV column " + column, index);
		return row.get(index);
	}

	private static void assertRectangular(List<List<String>> rows, int width) {
		for (int i = 0; i < rows.size(); i++)
			assertEquals("CSV row " + i + " must have the header width", width, rows.get(i).size());
	}

	private static List<List<String>> parseCsv(String csv) {
		String content = csv.startsWith(CsvExportHelper.UTF8_BOM) ? csv.substring(1) : csv;
		List<List<String>> rows = new ArrayList<>();
		List<String> row = new ArrayList<>();
		StringBuilder field = new StringBuilder();
		boolean quoted = false;

		for (int i = 0; i < content.length(); i++) {
			char character = content.charAt(i);
			if (quoted) {
				if (character == '"' && i + 1 < content.length() && content.charAt(i + 1) == '"') {
					field.append('"');
					i++;
				} else if (character == '"') {
					quoted = false;
				} else {
					field.append(character);
				}
			} else if (character == '"') {
				quoted = true;
			} else if (character == ',') {
				row.add(field.toString());
				field.setLength(0);
			} else if (character == '\n') {
				row.add(field.toString());
				field.setLength(0);
				if (row.stream().anyMatch(value -> !value.isEmpty()))
					rows.add(row);
				row = new ArrayList<>();
			} else if (character != '\r') {
				field.append(character);
			}
		}
		if (field.length() > 0 || !row.isEmpty()) {
			row.add(field.toString());
			rows.add(row);
		}
		return rows;
	}
}