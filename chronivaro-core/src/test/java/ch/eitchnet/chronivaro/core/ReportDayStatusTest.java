package ch.eitchnet.chronivaro.core;

import ch.eitchnet.chronivaro.core.model.ReportDayStatus;
import org.junit.Test;

import java.time.LocalDate;

import static org.junit.Assert.assertEquals;

public class ReportDayStatusTest {

	@Test
	public void shouldClassifyWorkAbsenceMissingPendingAndDaysThatCanBeIgnored() {
		LocalDate today = LocalDate.of(2026, 8, 3);
		LocalDate yesterday = today.minusDays(1);

		assertEquals(ReportDayStatus.WORKED_WITH_ABSENCE,
				ReportDayStatus.classify(yesterday, today, 480, 240, 240, 240));
		assertEquals(ReportDayStatus.WORKED, ReportDayStatus.classify(yesterday, today, 480, 240, 0, 0));
		assertEquals(ReportDayStatus.SCHEDULED_ABSENCE,
				ReportDayStatus.classify(yesterday, today, 480, 0, 0, 240));
		assertEquals(ReportDayStatus.MISSING, ReportDayStatus.classify(yesterday, today, 480, 0, 0, 0));
		assertEquals(ReportDayStatus.MISSING, ReportDayStatus.classify(yesterday, today, 480, 0, 240, 0));
		LocalDate pastScheduledWeekend = LocalDate.of(2026, 8, 1);
		LocalDate futureScheduledWeekend = LocalDate.of(2026, 8, 8);
		assertEquals(ReportDayStatus.MISSING, ReportDayStatus.classify(pastScheduledWeekend, today, 480, 0, 0, 0));
		assertEquals(ReportDayStatus.PENDING, ReportDayStatus.classify(futureScheduledWeekend, today, 480, 0, 0, 0));
		assertEquals(ReportDayStatus.PENDING, ReportDayStatus.classify(today, today, 480, 0, 0, 0));
		assertEquals(ReportDayStatus.PENDING, ReportDayStatus.classify(today.plusDays(1), today, 480, 0, 0, 0));
		assertEquals(ReportDayStatus.NO_WORK_REQUIRED, ReportDayStatus.classify(yesterday, today, 0, 0, 0, 0));
		assertEquals(ReportDayStatus.NO_WORK_REQUIRED, ReportDayStatus.classify(yesterday, today, 480, 0, 480, 0));
	}
}
