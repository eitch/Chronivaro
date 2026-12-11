package ch.eitchnet.chronivaro.core;

import ch.eitchnet.chronivaro.core.service.AddVacationCorrectionService;
import ch.eitchnet.chronivaro.core.service.CorrectWorkEntryService;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import li.strolch.model.Resource;
import li.strolch.persistence.api.StrolchTransaction;
import li.strolch.privilege.model.Certificate;
import li.strolch.service.api.ServiceHandler;
import li.strolch.service.api.ServiceResult;
import li.strolch.testbase.runtime.RuntimeMock;
import org.junit.AfterClass;
import org.junit.BeforeClass;
import org.junit.Test;

import java.time.ZonedDateTime;
import java.util.List;

import static ch.eitchnet.chronivaro.core.ChronivaroTestHelper.createEmployee;
import static ch.eitchnet.chronivaro.core.ChronivaroTestHelper.createWorkEntry;
import static ch.eitchnet.chronivaro.core.model.ChronivaroConstants.*;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class ManualCorrectionServiceTest {

	private static RuntimeMock runtimeMock;
	private static Certificate certificate;

	@BeforeClass
	public static void beforeClass() {
		runtimeMock = new RuntimeMock().mockRuntime("target/" + ManualCorrectionServiceTest.class.getSimpleName(),
				"src/test/resources");
		runtimeMock.startContainer();
		certificate = runtimeMock.login("admin", "admin");
	}

	@AfterClass
	public static void afterClass() {
		if (runtimeMock != null)
			runtimeMock.destroyRuntime();
	}

	@Test
	public void shouldAddVacationCorrection() {
		String employeeId = "emp_vac";
		try (StrolchTransaction tx = runtimeMock.openUserTx(certificate, false)) {
			createEmployee(tx, employeeId, "Vacation Employee");
			tx.commitOnClose();
		}

		ServiceHandler serviceHandler = runtimeMock.getServiceHandler();
		AddVacationCorrectionService.AddVacationCorrectionArgument arg
				= new AddVacationCorrectionService.AddVacationCorrectionArgument();
		arg.employeeId = employeeId;
		arg.value = 480;
		arg.comment = "Manual addition";

		ServiceResult result = serviceHandler.doService(certificate, new AddVacationCorrectionService(), arg);
		assertTrue(result.getMessage(), result.isOk());

		try (StrolchTransaction tx = runtimeMock.openUserTx(certificate, true)) {
			List<Resource> entries = tx
					.streamResources(TYPE_VACATION_ACCOUNT_ENTRY)
					.filter(e -> e.getRelationId(PARAM_EMPLOYEE).equals(employeeId))
					.toList();
			assertEquals(1, entries.size());
			assertEquals(480, entries.getFirst().getInteger(PARAM_VALUE));
			assertEquals(VACATION_CORRECTION, entries.getFirst().getString(PARAM_VACATION_TYPE));

			// Check Audit
			List<Resource> audits = tx
					.streamResources(TYPE_AUDIT_EVENT)
					.filter(e -> e.getString(PARAM_ELEMENT_TYPE).equals(TYPE_VACATION_ACCOUNT_ENTRY))
					.toList();
			assertEquals(1, audits.size());
		}
	}

	@Test
	public void shouldCorrectWorkEntry() {
		String employeeId = "emp_work";
		ZonedDateTime start = ZonedDateTime.parse("2026-08-08T08:00:00+02:00[Europe/Zurich]");
		ZonedDateTime end = ZonedDateTime.parse("2026-08-08T12:00:00+02:00[Europe/Zurich]");

		String workEntryId;
		try (StrolchTransaction tx = runtimeMock.openUserTx(certificate, false)) {
			Resource employee = createEmployee(tx, employeeId, "Work Employee");
			Resource workEntry = createWorkEntry(tx, employee, start, end);
			workEntry.setString(PARAM_COMMENT, "Before correction");
			workEntry.setBoolean(PARAM_IS_ON_CALL, false);
			workEntryId = workEntry.getId();
			tx.commitOnClose();
		}

		final String finalWorkEntryId = workEntryId;

		ServiceHandler serviceHandler = runtimeMock.getServiceHandler();
		CorrectWorkEntryService.CorrectWorkEntryArgument arg = new CorrectWorkEntryService.CorrectWorkEntryArgument();
		arg.workEntryId = workEntryId;
		arg.start = start.plusHours(1);
		arg.end = end.plusHours(1);
		arg.comment = "Manual correction";

		ServiceResult result = serviceHandler.doService(certificate, new CorrectWorkEntryService(), arg);
		assertTrue(result.getMessage(), result.isOk());

		try (StrolchTransaction tx = runtimeMock.openUserTx(certificate, true)) {
			Resource workEntry = tx.getResourceBy(TYPE_WORK_ENTRY, workEntryId, true);
			assertEquals(start.plusHours(1), workEntry.getDate(PARAM_START));
			assertEquals(end.plusHours(1), workEntry.getDate(PARAM_END));
			assertEquals(SOURCE_MANUAL, workEntry.getString(PARAM_SOURCE));

			// Check Audit (should have 1 unified CORRECT action event)
			List<Resource> audits = tx
					.streamResources(TYPE_AUDIT_EVENT)
					.filter(e -> e.getString(PARAM_ELEMENT_TYPE).equals(TYPE_WORK_ENTRY) && e
							.getString(PARAM_ELEMENT_ID)
							.equals(finalWorkEntryId))
					.toList();
			assertEquals(1, audits.size());
			assertEquals(AUDIT_ACTION_CORRECT, audits.getFirst().getString(PARAM_ACTION));

			JsonObject details = correctionDetails(audits.getFirst());
			assertEquals(false, details.get("splitAtMidnight").getAsBoolean());
			assertSnapshot(details.getAsJsonObject("before"), start.toOffsetDateTime().toString(),
					end.toOffsetDateTime().toString(), "Before correction",
					"OFFICE", false);
			assertSnapshot(details.getAsJsonObject("after"), start.plusHours(1).toOffsetDateTime().toString(),
					end.plusHours(1).toOffsetDateTime().toString(),
					"Manual correction", null, false);
		}
	}

	@Test
	public void shouldStoreStructuredDetailsForRunningWorkEntry() {
		String employeeId = "emp_running_work";
		ZonedDateTime start = ZonedDateTime.parse("2026-08-09T08:00:00Z");
		ZonedDateTime unsetEnd = ZonedDateTime.parse("1970-01-01T00:00:00Z");

		String workEntryId;
		try (StrolchTransaction tx = runtimeMock.openUserTx(certificate, false)) {
			Resource employee = createEmployee(tx, employeeId, "Running Work Employee");
			Resource workEntry = createWorkEntry(tx, employee, start, unsetEnd);
			workEntry.setString(PARAM_COMMENT, "Before running correction");
			workEntry.setBoolean(PARAM_IS_ON_CALL, false);
			workEntryId = workEntry.getId();
			tx.commitOnClose();
		}

		CorrectWorkEntryService.CorrectWorkEntryArgument arg = new CorrectWorkEntryService.CorrectWorkEntryArgument();
		arg.workEntryId = workEntryId;
		arg.start = start.plusMinutes(15);
		arg.comment = "Running correction";

		ServiceResult result = runtimeMock.getServiceHandler()
				.doService(certificate, new CorrectWorkEntryService(), arg);
		assertTrue(result.getMessage(), result.isOk());

		try (StrolchTransaction tx = runtimeMock.openUserTx(certificate, true)) {
			Resource audit = tx
					.streamResources(TYPE_AUDIT_EVENT)
					.filter(e -> e.getString(PARAM_ELEMENT_TYPE).equals(TYPE_WORK_ENTRY))
					.filter(e -> e.getString(PARAM_ELEMENT_ID).equals(workEntryId))
					.findFirst()
					.orElseThrow();
			JsonObject details = correctionDetails(audit);
			assertEquals(false, details.get("splitAtMidnight").getAsBoolean());
			assertSnapshot(details.getAsJsonObject("before"), start.toString(), null,
					"Before running correction", "OFFICE", false);
			assertSnapshot(details.getAsJsonObject("after"), start.plusMinutes(15).toString(), null,
					"Running correction", null, false);
		}
	}

	@Test
	public void shouldStoreStructuredDetailsForMidnightSplitCorrection() {
		String employeeId = "emp_split_work";
		ZonedDateTime start = ZonedDateTime.parse("2026-08-10T22:00:00Z");
		ZonedDateTime oldEnd = start.plusHours(1);
		ZonedDateTime correctedEnd = start.plusHours(4);
		ZonedDateTime midnight = start.toLocalDate().plusDays(1).atStartOfDay(start.getZone());

		String workEntryId;
		try (StrolchTransaction tx = runtimeMock.openUserTx(certificate, false)) {
			Resource employee = createEmployee(tx, employeeId, "Split Work Employee");
			Resource workEntry = createWorkEntry(tx, employee, start, oldEnd);
			workEntry.setString(PARAM_COMMENT, "Before split correction");
			workEntry.setBoolean(PARAM_IS_ON_CALL, false);
			workEntryId = workEntry.getId();
			tx.commitOnClose();
		}

		CorrectWorkEntryService.CorrectWorkEntryArgument arg = new CorrectWorkEntryService.CorrectWorkEntryArgument();
		arg.workEntryId = workEntryId;
		arg.start = start;
		arg.end = correctedEnd;
		arg.comment = "Split correction";
		arg.workingLocation = ch.eitchnet.chronivaro.core.model.WorkingLocation.HOME_OFFICE;
		arg.isOnCall = true;

		ServiceResult result = runtimeMock.getServiceHandler()
				.doService(certificate, new CorrectWorkEntryService(), arg);
		assertTrue(result.getMessage(), result.isOk());

		try (StrolchTransaction tx = runtimeMock.openUserTx(certificate, true)) {
			Resource audit = tx
					.streamResources(TYPE_AUDIT_EVENT)
					.filter(e -> e.getString(PARAM_ELEMENT_TYPE).equals(TYPE_WORK_ENTRY))
					.filter(e -> e.getString(PARAM_ELEMENT_ID).equals(workEntryId))
					.findFirst()
					.orElseThrow();
			JsonObject details = correctionDetails(audit);
			assertEquals(true, details.get("splitAtMidnight").getAsBoolean());
			assertSnapshot(details.getAsJsonObject("before"), start.toString(), oldEnd.toString(),
					"Before split correction", "OFFICE", false);
			assertSnapshot(details.getAsJsonObject("after"), start.toString(), midnight.toString(), "Split correction",
					"HOME_OFFICE", true);
		}
	}

	private static JsonObject correctionDetails(Resource audit) {
		JsonObject details = JsonParser.parseString(audit.getString(PARAM_DETAILS)).getAsJsonObject();
		assertEquals("work-entry-correction", details.get("type").getAsString());
		assertEquals(1, details.get("version").getAsInt());
		return details;
	}

	private static void assertSnapshot(JsonObject snapshot, String start, String end, String comment, String location,
			Boolean isOnCall) {
		assertEquals(start, snapshot.get("start").getAsString());
		assertEquals(end == null ? JsonNull.INSTANCE : JsonParser.parseString('"' + end + '"'), snapshot.get("end"));
		assertEquals(comment == null ? JsonNull.INSTANCE : JsonParser.parseString('"' + comment + '"'),
				snapshot.get("comment"));
		assertEquals(location == null ? JsonNull.INSTANCE : JsonParser.parseString('"' + location + '"'),
				snapshot.get("workingLocation"));
		assertEquals(isOnCall == null ? JsonNull.INSTANCE : JsonParser.parseString(isOnCall.toString()),
				snapshot.get("isOnCall"));
	}
}
