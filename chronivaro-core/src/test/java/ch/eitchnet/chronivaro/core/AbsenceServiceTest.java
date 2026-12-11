package ch.eitchnet.chronivaro.core;

import ch.eitchnet.chronivaro.core.model.ChronivaroVersionHelper;
import ch.eitchnet.chronivaro.core.model.MonthSummary;
import ch.eitchnet.chronivaro.core.model.VacationHelper;
import ch.eitchnet.chronivaro.core.service.ApproveAbsenceService;
import ch.eitchnet.chronivaro.core.service.CancelAbsenceService;
import ch.eitchnet.chronivaro.core.service.MonthSummaryService;
import ch.eitchnet.chronivaro.core.service.RejectAbsenceService;
import ch.eitchnet.chronivaro.core.service.RequestAbsenceService;
import ch.eitchnet.chronivaro.core.service.SubmitAbsenceService;
import ch.eitchnet.chronivaro.core.service.UpdateAbsenceService;
import li.strolch.model.Resource;
import li.strolch.persistence.api.StrolchTransaction;
import li.strolch.privilege.model.Certificate;
import li.strolch.privilege.model.UserRep;
import li.strolch.privilege.model.UserState;
import li.strolch.service.StringArgument;
import li.strolch.service.api.ServiceHandler;
import li.strolch.service.api.ServiceResult;
import li.strolch.testbase.runtime.RuntimeMock;
import org.junit.AfterClass;
import org.junit.BeforeClass;
import org.junit.Test;

import java.time.YearMonth;
import java.time.ZonedDateTime;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import static ch.eitchnet.chronivaro.core.ChronivaroTestHelper.createEmployee;
import static ch.eitchnet.chronivaro.core.model.ChronivaroConstants.*;
import static java.util.Collections.emptyMap;
import static java.util.Collections.emptySet;
import static org.junit.Assert.*;

public class AbsenceServiceTest {

	private static RuntimeMock runtimeMock;
	private static Certificate certificate;

	@BeforeClass
	public static void beforeClass() {
		runtimeMock = new RuntimeMock().mockRuntime("target/" + AbsenceServiceTest.class.getSimpleName(),
				"src/test/resources");
		runtimeMock.startContainer();
		certificate = runtimeMock.login("admin", "admin");

		try (StrolchTransaction tx = runtimeMock.openUserTx(certificate, false)) {
			ChronivaroTestHelper.createAbsenceType(tx, "SICK", "Sick");
			tx.commitOnClose();
		}
	}

	@AfterClass
	public static void afterClass() {
		if (runtimeMock != null)
			runtimeMock.destroyRuntime();
	}

	@Test
	public void shouldRequestAndApproveAbsence() {
		String employeeId = "emp4";

		try (StrolchTransaction tx = runtimeMock.openUserTx(certificate, false)) {
			Resource employee = createEmployee(tx, employeeId, "Jane Doe");
			Resource schedule = tx.getResourceByRelation(employee, PARAM_CURRENT_SCHEDULE, true);
			schedule.setInteger(PARAM_DAILY_TARGET_MINUTES + "Monday", 480);
			tx.update(schedule);

			// Add initial vacation entitlement
			Resource entry = tx.getResourceTemplate(TYPE_VACATION_ACCOUNT_ENTRY, true);
			entry.setName("Entitlement");
			entry.setRelation(PARAM_EMPLOYEE, employee);
			entry.setDate(PARAM_DATE, ZonedDateTime.parse("2026-01-01T00:00:00Z"));
			entry.setString(PARAM_VACATION_TYPE, VACATION_ENTITLEMENT);
			entry.setInteger(PARAM_VALUE, 20 * 480); // 20 days
			tx.add(entry);

			tx.commitOnClose();
		}

		ServiceHandler serviceHandler = runtimeMock.getServiceHandler();

		// Request Absence
		RequestAbsenceService.RequestAbsenceArgument reqArg = new RequestAbsenceService.RequestAbsenceArgument();
		reqArg.employeeId = employeeId;
		reqArg.absenceTypeCode = "VACATION";
		reqArg.start = ZonedDateTime.parse("2026-02-02T00:00:00+01:00[Europe/Zurich]"); // Monday
		reqArg.end = ZonedDateTime.parse("2026-02-02T23:59:59+01:00[Europe/Zurich]");
		reqArg.durationType = DURATION_FULL_DAY;
		ServiceResult reqResult = serviceHandler.doService(certificate, new RequestAbsenceService(), reqArg);
		assertTrue(reqResult.getMessage(), reqResult.isOk());

		String absenceId;
		try (StrolchTransaction tx = runtimeMock.openUserTx(certificate, true)) {
			Resource absence = tx
					.streamResources(TYPE_ABSENCE)
					.filter(a -> a.getRelationId(PARAM_EMPLOYEE).equals(employeeId))
					.findFirst()
					.orElseThrow();
			absenceId = absence.getId();
			assertEquals(STATE_SUBMITTED, absence.getString(PARAM_STATE));
		}

		// Approve Absence
		ServiceResult appResult = serviceHandler.doService(certificate, new ApproveAbsenceService(),
				new StringArgument(absenceId));
		assertTrue(appResult.getMessage(), appResult.isOk());

		// Verify Balance
		try (StrolchTransaction tx = runtimeMock.openUserTx(certificate, true)) {
			Resource absence = tx.getResourceBy(TYPE_ABSENCE, absenceId, true);
			assertEquals(STATE_APPROVED, absence.getString(PARAM_STATE));

			int balance = VacationHelper.getVacationBalance(tx, employeeId, ZonedDateTime.now());
			assertEquals((20 - 1) * 480, balance);
		}
	}

	@Test
	public void shouldRejectAbsence() {
		String employeeId = "emp5";

		try (StrolchTransaction tx = runtimeMock.openUserTx(certificate, false)) {
			createEmployee(tx, employeeId, "Jack Doe");

			tx.commitOnClose();
		}

		ServiceHandler serviceHandler = runtimeMock.getServiceHandler();

		// Request Absence
		RequestAbsenceService.RequestAbsenceArgument reqArg = new RequestAbsenceService.RequestAbsenceArgument();
		reqArg.employeeId = employeeId;
		reqArg.absenceTypeCode = "SICK";
		reqArg.start = ZonedDateTime.parse("2026-03-02T00:00:00+01:00[Europe/Zurich]");
		reqArg.end = ZonedDateTime.parse("2026-03-02T23:59:59+01:00[Europe/Zurich]");
		reqArg.durationType = DURATION_FULL_DAY;
		ServiceResult reqResult = serviceHandler.doService(certificate, new RequestAbsenceService(), reqArg);
		assertTrue(reqResult.getMessage(), reqResult.isOk());

		String absenceId;
		try (StrolchTransaction tx = runtimeMock.openUserTx(certificate, true)) {
			Resource absence = tx
					.streamResources(TYPE_ABSENCE)
					.filter(a -> a.getRelationId(PARAM_EMPLOYEE).equals(employeeId))
					.findFirst()
					.orElseThrow();
			absenceId = absence.getId();
		}

		// Reject Absence - Missing Comment
		RejectAbsenceService.RejectAbsenceArgument rejArg = new RejectAbsenceService.RejectAbsenceArgument();
		rejArg.absenceId = absenceId;
		ServiceResult rejResult = serviceHandler.doService(certificate, new RejectAbsenceService(), rejArg);
		assertFalse("Should fail without comment", rejResult.isOk());

		// Reject Absence - Success
		rejArg.comment = "Not allowed";
		rejResult = serviceHandler.doService(certificate, new RejectAbsenceService(), rejArg);
		assertTrue(rejResult.getMessage(), rejResult.isOk());

		// Verify Rejection
		try (StrolchTransaction tx = runtimeMock.openUserTx(certificate, true)) {
			Resource absence = tx.getResourceBy(TYPE_ABSENCE, absenceId, true);
			assertEquals(STATE_REJECTED, absence.getString(PARAM_STATE));
			assertEquals("Not allowed", absence.getString(PARAM_COMMENT));
		}

		// Reject Absence - Invalid State (already rejected)
		rejResult = serviceHandler.doService(certificate, new RejectAbsenceService(), rejArg);
		assertFalse("Should fail if not in SUBMITTED state", rejResult.isOk());
	}

	@Test
	public void shouldCancelOwnAbsence() {
		String employeeId = "emp6";
		String userId = "user6";
		Certificate userCert;

		try (StrolchTransaction tx = runtimeMock.openUserTx(certificate, false)) {
			Resource employee = createEmployee(tx, employeeId, "Jill Doe");
			employee.setString(PARAM_USER_ID, userId);
			employee.setString(PARAM_USERNAME, "jill");
			tx.update(employee);

			Resource schedule = tx.getResourceByRelation(employee, PARAM_CURRENT_SCHEDULE, true);
			schedule.setInteger(PARAM_DAILY_TARGET_MINUTES + "Wednesday", 480);
			tx.update(schedule);

			// Add initial vacation entitlement
			Resource entry = tx.getResourceTemplate(TYPE_VACATION_ACCOUNT_ENTRY, true);
			entry.setName("Entitlement");
			entry.setRelation(PARAM_EMPLOYEE, employee);
			entry.setDate(PARAM_DATE, ZonedDateTime.parse("2026-01-01T00:00:00Z"));
			entry.setString(PARAM_VACATION_TYPE, VACATION_ENTITLEMENT);
			entry.setInteger(PARAM_VALUE, 20 * 480); // 20 days
			tx.add(entry);

			tx.commitOnClose();

			UserRep userRep = new UserRep(null, userId, "Jill", "Doe", UserState.ENABLED, emptySet(),
					Set.of(ROLE_EMPLOYEE, ROLE_MODEL_ACCESSOR), Locale.of("de", "CH"), emptyMap(), null);
			runtimeMock.getPrivilegeHandler().getPrivilegeHandler().addUser(certificate, userRep, userId.toCharArray());
			userCert = runtimeMock.login(userId, userId);
		}

		ServiceHandler serviceHandler = runtimeMock.getServiceHandler();

		// 1. Request Absence (Submitted)
		RequestAbsenceService.RequestAbsenceArgument reqArg = new RequestAbsenceService.RequestAbsenceArgument();
		reqArg.employeeId = employeeId;
		reqArg.absenceTypeCode = "VACATION";
		reqArg.start = ZonedDateTime.parse("2026-04-01T00:00:00+02:00[Europe/Zurich]"); // Wednesday
		reqArg.end = ZonedDateTime.parse("2026-04-01T23:59:59+02:00[Europe/Zurich]");
		reqArg.durationType = DURATION_FULL_DAY;
		ServiceResult reqResult = serviceHandler.doService(userCert, new RequestAbsenceService(), reqArg);
		assertTrue(reqResult.getMessage(), reqResult.isOk());

		String absenceId;
		try (StrolchTransaction tx = runtimeMock.openUserTx(certificate, true)) {
			Resource absence = tx
					.streamResources(TYPE_ABSENCE)
					.filter(a -> a.getRelationId(PARAM_EMPLOYEE).equals(employeeId))
					.findFirst()
					.orElseThrow();
			absenceId = absence.getId();
		}

		// 2. Cancel Absence (Self-service)
		ServiceResult cancelResult = serviceHandler.doService(userCert, new CancelAbsenceService(),
				new StringArgument(absenceId));
		assertTrue(cancelResult.getMessage(), cancelResult.isOk());

		try (StrolchTransaction tx = runtimeMock.openUserTx(certificate, true)) {
			Resource absence = tx.getResourceBy(TYPE_ABSENCE, absenceId, true);
			assertEquals(STATE_CANCELLED, absence.getString(PARAM_STATE));
		}

		// 3. Request another one and Approve it
		reqArg.start = ZonedDateTime.parse("2026-04-08T00:00:00+02:00[Europe/Zurich]");
		reqArg.end = ZonedDateTime.parse("2026-04-08T23:59:59+02:00[Europe/Zurich]");
		reqResult = serviceHandler.doService(userCert, new RequestAbsenceService(), reqArg);
		assertTrue(reqResult.getMessage(), reqResult.isOk());

		try (StrolchTransaction tx = runtimeMock.openUserTx(certificate, true)) {
			absenceId = tx
					.streamResources(TYPE_ABSENCE)
					.filter(a -> a.getRelationId(PARAM_EMPLOYEE).equals(employeeId))
					.filter(a -> a.getString(PARAM_STATE).equals(STATE_SUBMITTED))
					.findFirst()
					.orElseThrow()
					.getId();
		}

		serviceHandler.doService(certificate, new ApproveAbsenceService(), new StringArgument(absenceId));

		// Check balance before cancellation
		try (StrolchTransaction tx = runtimeMock.openUserTx(certificate, true)) {
			int balance = VacationHelper.getVacationBalance(tx, employeeId, ZonedDateTime.now());
			assertEquals("Balance should be reduced by 1 day", (20 - 1) * 480, balance);
		}

		// 4. Cancel Approved Absence
		cancelResult = serviceHandler.doService(userCert, new CancelAbsenceService(), new StringArgument(absenceId));
		assertTrue(cancelResult.getMessage(), cancelResult.isOk());

		// Check balance after cancellation
		try (StrolchTransaction tx = runtimeMock.openUserTx(certificate, true)) {
			int balance = VacationHelper.getVacationBalance(tx, employeeId, ZonedDateTime.now());
			assertEquals("Balance should be restored", 20 * 480, balance);

			Resource absence = tx.getResourceBy(TYPE_ABSENCE, absenceId, true);
			assertEquals(STATE_CANCELLED, absence.getString(PARAM_STATE));
		}
	}

	@Test
	public void shouldEnforceCommentRequired() {
		String employeeId = "emp-comment-req";
		String absenceTypeCode = "TRAINING";

		try (StrolchTransaction tx = runtimeMock.openUserTx(certificate, false)) {
			createEmployee(tx, employeeId, "Comment Emp");
			tx.commitOnClose();
		}

		ServiceHandler serviceHandler = runtimeMock.getServiceHandler();

		// 1. Request without comment -> should fail
		RequestAbsenceService.RequestAbsenceArgument reqArg = new RequestAbsenceService.RequestAbsenceArgument();
		reqArg.employeeId = employeeId;
		reqArg.absenceTypeCode = absenceTypeCode;
		reqArg.start = ZonedDateTime.parse("2026-05-04T00:00:00+02:00[Europe/Zurich]");
		reqArg.end = ZonedDateTime.parse("2026-05-04T23:59:59+02:00[Europe/Zurich]");
		reqArg.durationType = DURATION_FULL_DAY;
		ServiceResult failResult1 = serviceHandler.doService(certificate, new RequestAbsenceService(), reqArg);
		assertTrue("Should fail when comment is null", failResult1.isNok());

		// 2. Request with blank comment -> should fail
		reqArg.comment = "   ";
		ServiceResult failResult2 = serviceHandler.doService(certificate, new RequestAbsenceService(), reqArg);
		assertTrue("Should fail when comment is blank", failResult2.isNok());

		// 3. Request with valid comment -> should succeed
		reqArg.comment = "Attending Java Conference";
		ServiceResult okResult = serviceHandler.doService(certificate, new RequestAbsenceService(), reqArg);
		assertTrue(okResult.getMessage(), okResult.isOk());
	}

	@Test
	public void shouldEnforceAllowedDurationTypes() {
		String employeeId = "emp-dur-types";
		String absenceTypeCode = "DOCTOR";

		try (StrolchTransaction tx = runtimeMock.openUserTx(certificate, false)) {
			createEmployee(tx, employeeId, "Duration Emp");

			Resource doctor = tx.getResourceTemplate(TYPE_ABSENCE_TYPE, true);
			doctor.setId(absenceTypeCode);
			doctor.setName("Doctor Appointment");
			doctor.setString(PARAM_CODE, absenceTypeCode);
			doctor.setStringList(PARAM_DURATION_TYPES, java.util.List.of(DURATION_HOURS, DURATION_HALF_DAY));
			tx.add(doctor);

			tx.commitOnClose();
		}

		ServiceHandler serviceHandler = runtimeMock.getServiceHandler();

		// 1. Request with disallowed duration FULL_DAY -> should fail
		RequestAbsenceService.RequestAbsenceArgument reqArg = new RequestAbsenceService.RequestAbsenceArgument();
		reqArg.employeeId = employeeId;
		reqArg.absenceTypeCode = absenceTypeCode;
		reqArg.start = ZonedDateTime.parse("2026-05-05T00:00:00+02:00[Europe/Zurich]");
		reqArg.end = ZonedDateTime.parse("2026-05-05T23:59:59+02:00[Europe/Zurich]");
		reqArg.durationType = DURATION_FULL_DAY;
		ServiceResult failResult = serviceHandler.doService(certificate, new RequestAbsenceService(), reqArg);
		assertTrue("FULL_DAY should be rejected", failResult.isNok());

		// 2. Request with allowed duration HOURS -> should succeed
		reqArg.durationType = DURATION_HOURS;
		reqArg.minutes = 120;
		ServiceResult okResult = serviceHandler.doService(certificate, new RequestAbsenceService(), reqArg);
		assertTrue(okResult.getMessage(), okResult.isOk());
	}

	@Test
	public void shouldHandleDraftAbsenceLifecycle() {
		String employeeId = "emp-draft-test";
		String absenceTypeCode = "SPECIAL_LEAVE";

		try (StrolchTransaction tx = runtimeMock.openUserTx(certificate, false)) {
			createEmployee(tx, employeeId, "Draft Emp");

			Resource special = tx.getResourceTemplate(TYPE_ABSENCE_TYPE, true);
			special.setId(absenceTypeCode);
			special.setName("Special Leave");
			special.setString(PARAM_CODE, absenceTypeCode);
			special.setBoolean(PARAM_COMMENT_REQUIRED, true);
			tx.add(special);

			tx.commitOnClose();
		}

		ServiceHandler serviceHandler = runtimeMock.getServiceHandler();

		// 1. Create draft without comment -> should succeed
		RequestAbsenceService.RequestAbsenceArgument reqArg = new RequestAbsenceService.RequestAbsenceArgument();
		reqArg.employeeId = employeeId;
		reqArg.absenceTypeCode = absenceTypeCode;
		reqArg.start = ZonedDateTime.parse("2026-05-06T00:00:00+02:00[Europe/Zurich]");
		reqArg.end = ZonedDateTime.parse("2026-05-06T23:59:59+02:00[Europe/Zurich]");
		reqArg.durationType = DURATION_FULL_DAY;
		reqArg.asDraft = true;
		li.strolch.service.StringResult createDraftResult = serviceHandler.doService(certificate,
				new RequestAbsenceService(), reqArg);
		assertTrue(createDraftResult.getMessage(), createDraftResult.isOk());
		String absenceId = createDraftResult.getValue();

		try (StrolchTransaction tx = runtimeMock.openUserTx(certificate, true)) {
			Resource absence = tx.getResourceBy(TYPE_ABSENCE, absenceId, true);
			assertEquals(STATE_DRAFT, absence.getString(PARAM_STATE));
		}

		// 2. Try to submit draft while comment is missing -> should fail
		ServiceResult submitFail = serviceHandler.doService(certificate, new SubmitAbsenceService(),
				new StringArgument(absenceId));
		assertTrue("Submit should fail when comment is required but missing", submitFail.isNok());

		// 3. Update draft to add comment -> should succeed
		UpdateAbsenceService.UpdateAbsenceArgument updArg = new UpdateAbsenceService.UpdateAbsenceArgument();
		updArg.absenceId = absenceId;
		updArg.comment = "Moving house";
		ServiceResult updResult = serviceHandler.doService(certificate, new UpdateAbsenceService(), updArg);
		assertTrue(updResult.getMessage(), updResult.isOk());

		// 4. Submit draft -> should succeed
		ServiceResult submitOk = serviceHandler.doService(certificate, new SubmitAbsenceService(),
				new StringArgument(absenceId));
		assertTrue(submitOk.getMessage(), submitOk.isOk());

		try (StrolchTransaction tx = runtimeMock.openUserTx(certificate, true)) {
			Resource absence = tx.getResourceBy(TYPE_ABSENCE, absenceId, true);
			assertEquals(STATE_SUBMITTED, absence.getString(PARAM_STATE));
			assertEquals("Moving house", absence.getString(PARAM_COMMENT));
		}

		// 5. Try to submit already submitted absence -> should fail
		ServiceResult submitAgain = serviceHandler.doService(certificate, new SubmitAbsenceService(),
				new StringArgument(absenceId));
		assertTrue("Cannot submit already submitted absence", submitAgain.isNok());
	}

	@Test
	public void shouldCancelDraftAbsenceWithoutVacationRefund() {
		String employeeId = "emp-draft-cancel-test";
		String absenceTypeCode = "VACATION";

		try (StrolchTransaction tx = runtimeMock.openUserTx(certificate, false)) {
			createEmployee(tx, employeeId, "Draft Cancel Emp");
			tx.commitOnClose();
		}

		ServiceHandler serviceHandler = runtimeMock.getServiceHandler();

		// 1. Create draft vacation absence
		RequestAbsenceService.RequestAbsenceArgument reqArg = new RequestAbsenceService.RequestAbsenceArgument();
		reqArg.employeeId = employeeId;
		reqArg.absenceTypeCode = absenceTypeCode;
		reqArg.start = ZonedDateTime.parse("2026-06-01T00:00:00+02:00[Europe/Zurich]");
		reqArg.end = ZonedDateTime.parse("2026-06-02T23:59:59+02:00[Europe/Zurich]");
		reqArg.durationType = DURATION_FULL_DAY;
		reqArg.asDraft = true;
		li.strolch.service.StringResult createDraftResult = serviceHandler.doService(certificate,
				new RequestAbsenceService(), reqArg);
		assertTrue(createDraftResult.getMessage(), createDraftResult.isOk());
		String absenceId = createDraftResult.getValue();

		// 2. Cancel draft absence
		ServiceResult cancelResult = serviceHandler.doService(certificate, new CancelAbsenceService(),
				new StringArgument(absenceId));
		assertTrue(cancelResult.getMessage(), cancelResult.isOk());

		// 3. Verify state is CANCELLED and no vacation journal entries exist for this absence
		try (StrolchTransaction tx = runtimeMock.openUserTx(certificate, true)) {
			Resource absence = tx.getResourceBy(TYPE_ABSENCE, absenceId, true);
			assertEquals(STATE_CANCELLED, absence.getString(PARAM_STATE));

			boolean hasVacationRefund = tx
					.streamResources(TYPE_VACATION_ACCOUNT_ENTRY)
					.anyMatch(entry -> entry.hasRelation(PARAM_ABSENCE) && absenceId.equals(
							entry.getRelationId(PARAM_ABSENCE)));
			assertFalse("Cancelling draft must not create vacation refund journal entry", hasVacationRefund);
		}
	}

	@Test
	public void shouldPreventOverlappingAbsences() {
		String employeeId = "emp-overlap-test";

		try (StrolchTransaction tx = runtimeMock.openUserTx(certificate, false)) {
			createEmployee(tx, employeeId, "Overlap Emp");
			tx.commitOnClose();
		}

		ServiceHandler serviceHandler = runtimeMock.getServiceHandler();

		// 1. First absence: May 11 to May 13
		RequestAbsenceService.RequestAbsenceArgument req1 = new RequestAbsenceService.RequestAbsenceArgument();
		req1.employeeId = employeeId;
		req1.absenceTypeCode = "VACATION";
		req1.start = ZonedDateTime.parse("2026-05-11T00:00:00+02:00[Europe/Zurich]");
		req1.end = ZonedDateTime.parse("2026-05-13T23:59:59+02:00[Europe/Zurich]");
		req1.durationType = DURATION_FULL_DAY;
		li.strolch.service.StringResult res1 = serviceHandler.doService(certificate, new RequestAbsenceService(), req1);
		assertTrue(res1.getMessage(), res1.isOk());
		String firstAbsenceId = res1.getValue();

		// 2. Overlapping absence: May 12 to May 15 -> should fail
		RequestAbsenceService.RequestAbsenceArgument req2 = new RequestAbsenceService.RequestAbsenceArgument();
		req2.employeeId = employeeId;
		req2.absenceTypeCode = "VACATION";
		req2.start = ZonedDateTime.parse("2026-05-12T00:00:00+02:00[Europe/Zurich]");
		req2.end = ZonedDateTime.parse("2026-05-15T23:59:59+02:00[Europe/Zurich]");
		req2.durationType = DURATION_FULL_DAY;
		li.strolch.service.StringResult res2 = serviceHandler.doService(certificate, new RequestAbsenceService(), req2);
		assertTrue("Overlapping absence must fail", res2.isNok());
		String msg = res2.getMessage();
		assertTrue("Error message must contain 'Absence overlaps with an existing active absence:' but was: " + msg,
				msg.contains("Absence overlaps with an existing active absence:"));
		assertTrue("Error message must contain date range '2026-05-11 - 2026-05-13' but was: " + msg,
				msg.contains("2026-05-11 - 2026-05-13"));
		assertTrue("Error message must contain state 'SUBMITTED' but was: " + msg, msg.contains("SUBMITTED"));
		assertTrue("Error message must contain 'id: " + firstAbsenceId + "' but was: " + msg,
				msg.contains("id: " + firstAbsenceId));
	}

	@Test
	public void shouldAllowManagerToCreateAndDirectApproveAbsenceForEmployee() {
		String employeeId = "emp-manager-abs-test";
		String supervisorId = "supervisor-abs-test";
		String supervisorUserId = "sup-user-abs";
		Certificate supervisorCert;

		try (StrolchTransaction tx = runtimeMock.openUserTx(certificate, false)) {
			Resource supervisor = createEmployee(tx, supervisorId, "Supervisor User");
			supervisor.setString(PARAM_USER_ID, supervisorUserId);
			supervisor.setString(PARAM_USERNAME, "sup-user-abs");
			tx.update(supervisor);

			Resource employee = createEmployee(tx, employeeId, "Subordinate Employee");

			Resource team = tx.getResourceTemplate(TYPE_TEAM, true);
			team.setId("team-abs-mgmt");
			team.setName("Absence Management Team");
			team.setRelation(PARAM_LEADER, supervisor);
			tx.add(team);

			supervisor.setRelation(PARAM_PRIMARY_TEAM, team);
			tx.update(supervisor);
			employee.setRelation(PARAM_PRIMARY_TEAM, team);
			tx.update(employee);

			// Add schedule and vacation entitlement for employee
			Resource schedule = tx.getResourceByRelation(employee, PARAM_CURRENT_SCHEDULE, true);
			schedule.setInteger(PARAM_DAILY_TARGET_MINUTES + "Thursday", 480);
			tx.update(schedule);

			Resource entry = tx.getResourceTemplate(TYPE_VACATION_ACCOUNT_ENTRY, true);
			entry.setName("Initial Entitlement");
			entry.setRelation(PARAM_EMPLOYEE, employee);
			entry.setDate(PARAM_DATE, ZonedDateTime.parse("2026-01-01T00:00:00Z"));
			entry.setString(PARAM_VACATION_TYPE, VACATION_ENTITLEMENT);
			entry.setInteger(PARAM_VALUE, 10 * 480);
			tx.add(entry);

			tx.commitOnClose();

			UserRep userRep = new UserRep(null, supervisorUserId, "Sup", "User", UserState.ENABLED, emptySet(),
					Set.of(ROLE_SUPERVISOR, ROLE_EMPLOYEE, ROLE_MODEL_ACCESSOR), Locale.of("de", "CH"), emptyMap(),
					null);
			runtimeMock
					.getPrivilegeHandler()
					.getPrivilegeHandler()
					.addUser(certificate, userRep, supervisorUserId.toCharArray());
			supervisorCert = runtimeMock.login(supervisorUserId, supervisorUserId);
		}

		ServiceHandler serviceHandler = runtimeMock.getServiceHandler();

		// 1. Supervisor creates direct-approved absence for subordinate
		RequestAbsenceService.RequestAbsenceArgument reqArg = new RequestAbsenceService.RequestAbsenceArgument();
		reqArg.employeeId = employeeId;
		reqArg.absenceTypeCode = "VACATION";
		reqArg.start = ZonedDateTime.parse("2026-07-02T00:00:00+02:00[Europe/Zurich]"); // Thursday
		reqArg.end = ZonedDateTime.parse("2026-07-02T23:59:59+02:00[Europe/Zurich]");
		reqArg.durationType = DURATION_FULL_DAY;
		reqArg.directApprove = true;
		reqArg.comment = "Approved directly by supervisor";

		li.strolch.service.StringResult result = serviceHandler.doService(supervisorCert, new RequestAbsenceService(),
				reqArg);
		assertTrue(result.getMessage(), result.isOk());
		String absenceId = result.getValue();

		try (StrolchTransaction tx = runtimeMock.openUserTx(certificate, true)) {
			Resource absence = tx.getResourceBy(TYPE_ABSENCE, absenceId, true);
			assertEquals(STATE_APPROVED, absence.getString(PARAM_STATE));
			assertEquals("sup-user-abs", absence.getString(PARAM_CREATED_BY));

			// Verify vacation account usage entry was booked
			int balance = VacationHelper.getVacationBalance(tx, employeeId, ZonedDateTime.now());
			assertEquals("Vacation balance should be deducted by 1 day (480 mins)", 9 * 480, balance);
		}

		// 2. Supervisor cannot self-approve own absence directly
		RequestAbsenceService.RequestAbsenceArgument selfArg = new RequestAbsenceService.RequestAbsenceArgument();
		selfArg.employeeId = supervisorId;
		selfArg.absenceTypeCode = "VACATION";
		selfArg.start = ZonedDateTime.parse("2026-07-09T00:00:00+02:00[Europe/Zurich]");
		selfArg.end = ZonedDateTime.parse("2026-07-09T23:59:59+02:00[Europe/Zurich]");
		selfArg.durationType = DURATION_FULL_DAY;
		selfArg.directApprove = true;

		li.strolch.service.StringResult selfResult = serviceHandler.doService(supervisorCert,
				new RequestAbsenceService(), selfArg);
		assertTrue("Supervisor cannot direct self-approve", selfResult.isNok());

		// 3. Supervisor cannot self-approve own submitted absence via ApproveAbsenceService
		selfArg.directApprove = false;
		li.strolch.service.StringResult submitResult = serviceHandler.doService(supervisorCert,
				new RequestAbsenceService(), selfArg);
		assertTrue(submitResult.getMessage(), submitResult.isOk());
		String supervisorAbsenceId = submitResult.getValue();

		ServiceResult approveSelfResult = serviceHandler.doService(supervisorCert, new ApproveAbsenceService(),
				new StringArgument(supervisorAbsenceId));
		assertTrue("Supervisor cannot self-approve own absence via ApproveAbsenceService", approveSelfResult.isNok());

		// 4. Admin CAN direct self-approve own absence
		String adminEmpId = "emp-admin-direct-test";
		try (StrolchTransaction tx = runtimeMock.openUserTx(certificate, false)) {
			Resource adminEmp = createEmployee(tx, adminEmpId, "Admin Direct Test");
			adminEmp.setString(PARAM_USER_ID, "admin");
			adminEmp.setString(PARAM_USERNAME, "admin");
			tx.update(adminEmp);

			Resource schedule = tx.getResourceByRelation(adminEmp, PARAM_CURRENT_SCHEDULE, true);
			schedule.setInteger(PARAM_DAILY_TARGET_MINUTES + "Thursday", 480);
			tx.update(schedule);

			Resource entry = tx.getResourceTemplate(TYPE_VACATION_ACCOUNT_ENTRY, true);
			entry.setName("Initial Entitlement");
			entry.setRelation(PARAM_EMPLOYEE, adminEmp);
			entry.setDate(PARAM_DATE, ZonedDateTime.parse("2026-01-01T00:00:00Z"));
			entry.setString(PARAM_VACATION_TYPE, VACATION_ENTITLEMENT);
			entry.setInteger(PARAM_VALUE, 10 * 480);
			tx.add(entry);

			tx.commitOnClose();
		}

		RequestAbsenceService.RequestAbsenceArgument adminDirectArg
				= new RequestAbsenceService.RequestAbsenceArgument();
		adminDirectArg.employeeId = adminEmpId;
		adminDirectArg.absenceTypeCode = "VACATION";
		adminDirectArg.start = ZonedDateTime.parse("2026-07-16T00:00:00+02:00[Europe/Zurich]");
		adminDirectArg.end = ZonedDateTime.parse("2026-07-16T23:59:59+02:00[Europe/Zurich]");
		adminDirectArg.durationType = DURATION_FULL_DAY;
		adminDirectArg.directApprove = true;

		li.strolch.service.StringResult adminDirectRes = serviceHandler.doService(certificate,
				new RequestAbsenceService(), adminDirectArg);
		assertTrue(adminDirectRes.getMessage(), adminDirectRes.isOk());

		// 5. HR user without admin role cannot self-approve own absence
		String hrEmpId = "hr-self-emp-test";
		String hrUserId = "hr-user-self-test";
		Certificate hrCert;
		try (StrolchTransaction tx = runtimeMock.openUserTx(certificate, false)) {
			Resource hrEmp = createEmployee(tx, hrEmpId, "HR Self Test");
			hrEmp.setString(PARAM_USER_ID, hrUserId);
			hrEmp.setString(PARAM_USERNAME, hrUserId);
			hrEmp.setRelation(PARAM_PRIMARY_TEAM, tx.getResourceBy(TYPE_TEAM, "team-abs-mgmt", true));
			tx.update(hrEmp);

			Resource schedule = tx.getResourceByRelation(hrEmp, PARAM_CURRENT_SCHEDULE, true);
			schedule.setInteger(PARAM_DAILY_TARGET_MINUTES + "Thursday", 480);
			tx.update(schedule);

			Resource entry = tx.getResourceTemplate(TYPE_VACATION_ACCOUNT_ENTRY, true);
			entry.setName("Initial Entitlement");
			entry.setRelation(PARAM_EMPLOYEE, hrEmp);
			entry.setDate(PARAM_DATE, ZonedDateTime.parse("2026-01-01T00:00:00Z"));
			entry.setString(PARAM_VACATION_TYPE, VACATION_ENTITLEMENT);
			entry.setInteger(PARAM_VALUE, 10 * 480);
			tx.add(entry);

			tx.commitOnClose();

			UserRep userRep = new UserRep(null, hrUserId, "HR", "User", UserState.ENABLED, emptySet(),
					Set.of(ROLE_HR, ROLE_EMPLOYEE, ROLE_MODEL_ACCESSOR), Locale.of("de", "CH"), emptyMap(), null);
			runtimeMock
					.getPrivilegeHandler()
					.getPrivilegeHandler()
					.addUser(certificate, userRep, hrUserId.toCharArray());
			hrCert = runtimeMock.login(hrUserId, hrUserId);
		}

		RequestAbsenceService.RequestAbsenceArgument hrDirectArg = new RequestAbsenceService.RequestAbsenceArgument();
		hrDirectArg.employeeId = hrEmpId;
		hrDirectArg.absenceTypeCode = "VACATION";
		hrDirectArg.start = ZonedDateTime.parse("2026-07-23T00:00:00+02:00[Europe/Zurich]");
		hrDirectArg.end = ZonedDateTime.parse("2026-07-23T23:59:59+02:00[Europe/Zurich]");
		hrDirectArg.durationType = DURATION_FULL_DAY;
		hrDirectArg.directApprove = true;

		li.strolch.service.StringResult hrDirectRes = serviceHandler.doService(hrCert, new RequestAbsenceService(),
				hrDirectArg);
		assertTrue("HR without admin role cannot direct self-approve", hrDirectRes.isNok());

		hrDirectArg.directApprove = false;
		li.strolch.service.StringResult hrSubmitRes = serviceHandler.doService(hrCert, new RequestAbsenceService(),
				hrDirectArg);
		assertTrue(hrSubmitRes.getMessage(), hrSubmitRes.isOk());

		ServiceResult hrApproveSelfRes = serviceHandler.doService(hrCert, new ApproveAbsenceService(),
				new StringArgument(hrSubmitRes.getValue()));
		assertTrue("HR without admin role cannot approve own absence", hrApproveSelfRes.isNok());
	}

	@Test
	public void shouldAllowSupervisorAndHRToCorrectApprovedAbsence() {
		String employeeId = "emp-correct-abs-test";
		String supervisorId = "supervisor-correct-test";
		String supervisorUserId = "sup-user-correct";
		Certificate supervisorCert;

		try (StrolchTransaction tx = runtimeMock.openUserTx(certificate, false)) {
			Resource supervisor = createEmployee(tx, supervisorId, "Supervisor Correct User");
			supervisor.setString(PARAM_USER_ID, supervisorUserId);
			supervisor.setString(PARAM_USERNAME, "sup-user-correct");
			tx.update(supervisor);

			Resource employee = createEmployee(tx, employeeId, "Subordinate For Correct");

			Resource team = tx.getResourceTemplate(TYPE_TEAM, true);
			team.setId("team-abs-correct");
			team.setName("Absence Correct Team");
			team.setRelation(PARAM_LEADER, supervisor);
			tx.add(team);

			supervisor.setRelation(PARAM_PRIMARY_TEAM, team);
			tx.update(supervisor);
			employee.setRelation(PARAM_PRIMARY_TEAM, team);
			tx.update(employee);

			// Add schedule: Monday and Tuesday 480 mins each
			Resource schedule = tx.getResourceByRelation(employee, PARAM_CURRENT_SCHEDULE, true);
			schedule.setInteger(PARAM_DAILY_TARGET_MINUTES + "Monday", 480);
			schedule.setInteger(PARAM_DAILY_TARGET_MINUTES + "Tuesday", 480);
			tx.update(schedule);

			// Add initial vacation entitlement: 10 days
			Resource entry = tx.getResourceTemplate(TYPE_VACATION_ACCOUNT_ENTRY, true);
			entry.setName("Initial Entitlement");
			entry.setRelation(PARAM_EMPLOYEE, employee);
			entry.setDate(PARAM_DATE, ZonedDateTime.parse("2026-01-01T00:00:00Z"));
			entry.setString(PARAM_VACATION_TYPE, VACATION_ENTITLEMENT);
			entry.setInteger(PARAM_VALUE, 10 * 480);
			tx.add(entry);

			tx.commitOnClose();

			UserRep userRep = new UserRep(null, supervisorUserId, "Sup", "Correct", UserState.ENABLED, emptySet(),
					Set.of(ROLE_SUPERVISOR, ROLE_EMPLOYEE, ROLE_MODEL_ACCESSOR), Locale.of("de", "CH"), emptyMap(),
					null);
			runtimeMock
					.getPrivilegeHandler()
					.getPrivilegeHandler()
					.addUser(certificate, userRep, supervisorUserId.toCharArray());
			supervisorCert = runtimeMock.login(supervisorUserId, supervisorUserId);
		}

		ServiceHandler serviceHandler = runtimeMock.getServiceHandler();

		// 1. Create an approved vacation absence for Monday only (2026-08-03)
		RequestAbsenceService.RequestAbsenceArgument reqArg = new RequestAbsenceService.RequestAbsenceArgument();
		reqArg.employeeId = employeeId;
		reqArg.absenceTypeCode = "VACATION";
		reqArg.start = ZonedDateTime.parse("2026-08-03T00:00:00+02:00[Europe/Zurich]"); // Monday
		reqArg.end = ZonedDateTime.parse("2026-08-03T23:59:59+02:00[Europe/Zurich]");
		reqArg.durationType = DURATION_FULL_DAY;
		reqArg.directApprove = true;

		li.strolch.service.StringResult result = serviceHandler.doService(supervisorCert, new RequestAbsenceService(),
				reqArg);
		assertTrue(result.getMessage(), result.isOk());
		String absenceId = result.getValue();

		try (StrolchTransaction tx = runtimeMock.openUserTx(certificate, true)) {
			Resource absence = tx.getResourceBy(TYPE_ABSENCE, absenceId, true);
			assertEquals(STATE_APPROVED, absence.getString(PARAM_STATE));
			assertEquals(0, ChronivaroVersionHelper.getVersion(absence));
			int balance = VacationHelper.getVacationBalance(tx, employeeId, ZonedDateTime.now());
			assertEquals(9 * 480, balance);
		}

		// 2. Supervisor corrects the approved absence to extend to Tuesday (2026-08-03 to 2026-08-04)
		UpdateAbsenceService.UpdateAbsenceArgument updateArg = new UpdateAbsenceService.UpdateAbsenceArgument();
		updateArg.absenceId = absenceId;
		updateArg.absenceTypeCode = "VACATION";
		updateArg.start = ZonedDateTime.parse("2026-08-03T00:00:00+02:00[Europe/Zurich]");
		updateArg.end = ZonedDateTime.parse("2026-08-04T23:59:59+02:00[Europe/Zurich]"); // Monday + Tuesday = 2 days
		updateArg.durationType = DURATION_FULL_DAY;
		updateArg.comment = "Extended by supervisor";

		ServiceResult updateResult = serviceHandler.doService(supervisorCert, new UpdateAbsenceService(), updateArg);
		assertTrue(updateResult.getMessage(), updateResult.isOk());

		try (StrolchTransaction tx = runtimeMock.openUserTx(certificate, true)) {
			Resource absence = tx.getResourceBy(TYPE_ABSENCE, absenceId, true);
			assertEquals(STATE_APPROVED, absence.getString(PARAM_STATE));
			assertTrue("Absence must be marked as modified (version > 0)",
					ChronivaroVersionHelper.getVersion(absence) > 0);
			assertEquals("Extended by supervisor", absence.getString(PARAM_COMMENT));

			// Verify vacation balance was recalculated (now deducted 2 days = 8 days left)
			int balance = VacationHelper.getVacationBalance(tx, employeeId, ZonedDateTime.now());
			assertEquals(8 * 480, balance);
		}
	}

	@Test
	public void shouldAllowAdminToCorrectOwnApprovedAbsence() {
		String adminEmployeeId = "emp-admin-self-correct";
		String adminUserId = "admin";

		try (StrolchTransaction tx = runtimeMock.openUserTx(certificate, false)) {
			Resource adminEmp = createEmployee(tx, adminEmployeeId, "Admin User");
			adminEmp.setString(PARAM_USER_ID, adminUserId);
			adminEmp.setString(PARAM_USERNAME, adminUserId);
			tx.update(adminEmp);

			// Add schedule: Wednesday and Thursday 480 mins each
			Resource schedule = tx.getResourceByRelation(adminEmp, PARAM_CURRENT_SCHEDULE, true);
			schedule.setInteger(PARAM_DAILY_TARGET_MINUTES + "Wednesday", 480);
			schedule.setInteger(PARAM_DAILY_TARGET_MINUTES + "Thursday", 480);
			tx.update(schedule);

			// Add initial vacation entitlement: 10 days
			Resource entry = tx.getResourceTemplate(TYPE_VACATION_ACCOUNT_ENTRY, true);
			entry.setName("Initial Entitlement");
			entry.setRelation(PARAM_EMPLOYEE, adminEmp);
			entry.setDate(PARAM_DATE, ZonedDateTime.parse("2026-01-01T00:00:00Z"));
			entry.setString(PARAM_VACATION_TYPE, VACATION_ENTITLEMENT);
			entry.setInteger(PARAM_VALUE, 10 * 480);
			tx.add(entry);

			tx.commitOnClose();
		}

		ServiceHandler serviceHandler = runtimeMock.getServiceHandler();

		// 1. Admin creates absence request and approves it
		RequestAbsenceService.RequestAbsenceArgument reqArg = new RequestAbsenceService.RequestAbsenceArgument();
		reqArg.employeeId = adminEmployeeId;
		reqArg.absenceTypeCode = "VACATION";
		reqArg.start = ZonedDateTime.parse("2026-08-05T00:00:00+02:00[Europe/Zurich]"); // Wednesday
		reqArg.end = ZonedDateTime.parse("2026-08-05T23:59:59+02:00[Europe/Zurich]");
		reqArg.durationType = DURATION_FULL_DAY;

		li.strolch.service.StringResult result = serviceHandler.doService(certificate, new RequestAbsenceService(),
				reqArg);
		assertTrue(result.getMessage(), result.isOk());
		String absenceId = result.getValue();

		ServiceResult approveResult = serviceHandler.doService(certificate, new ApproveAbsenceService(),
				new StringArgument(absenceId));
		assertTrue(approveResult.getMessage(), approveResult.isOk());

		try (StrolchTransaction tx = runtimeMock.openUserTx(certificate, true)) {
			Resource absence = tx.getResourceBy(TYPE_ABSENCE, absenceId, true);
			assertEquals(STATE_APPROVED, absence.getString(PARAM_STATE));
			int balance = VacationHelper.getVacationBalance(tx, adminEmployeeId, ZonedDateTime.now());
			assertEquals(9 * 480, balance);
		}

		// 2. Admin corrects own approved absence to extend to Thursday (2026-08-05 to 2026-08-06)
		UpdateAbsenceService.UpdateAbsenceArgument updateArg = new UpdateAbsenceService.UpdateAbsenceArgument();
		updateArg.absenceId = absenceId;
		updateArg.absenceTypeCode = "VACATION";
		updateArg.start = ZonedDateTime.parse("2026-08-05T00:00:00+02:00[Europe/Zurich]");
		updateArg.end = ZonedDateTime.parse(
				"2026-08-06T23:59:59+02:00[Europe/Zurich]"); // Wednesday + Thursday = 2 days
		updateArg.durationType = DURATION_FULL_DAY;
		updateArg.comment = "Extended by admin self";

		ServiceResult updateResult = serviceHandler.doService(certificate, new UpdateAbsenceService(), updateArg);
		assertTrue(updateResult.getMessage(), updateResult.isOk());

		try (StrolchTransaction tx = runtimeMock.openUserTx(certificate, true)) {
			Resource absence = tx.getResourceBy(TYPE_ABSENCE, absenceId, true);
			assertEquals(STATE_APPROVED, absence.getString(PARAM_STATE));
			assertTrue("Absence must be marked as modified (version > 0)",
					ChronivaroVersionHelper.getVersion(absence) > 0);
			assertEquals("Extended by admin self", absence.getString(PARAM_COMMENT));

			// Verify vacation balance was recalculated (now deducted 2 days = 8 days left)
			int balance = VacationHelper.getVacationBalance(tx, adminEmployeeId, ZonedDateTime.now());
			assertEquals(8 * 480, balance);
		}
	}

	@Test
	public void shouldDeductOnlyScheduledNonHolidayMinutesForBothApprovalPaths() {
		String submittedEmployeeId = "emp-holiday-week-approved";
		String submittedAbsenceId = createHolidayWeekAbsence(submittedEmployeeId, false);
		ServiceHandler serviceHandler = runtimeMock.getServiceHandler();
		ServiceResult approveResult = serviceHandler.doService(certificate, new ApproveAbsenceService(),
				new StringArgument(submittedAbsenceId));
		assertTrue(approveResult.getMessage(), approveResult.isOk());

		String directEmployeeId = "emp-holiday-week-direct";
		String directAbsenceId = createHolidayWeekAbsence(directEmployeeId, true);

		assertHolidayWeekVacationUsage(submittedEmployeeId, submittedAbsenceId);
		assertHolidayWeekVacationUsage(directEmployeeId, directAbsenceId);
	}

	@Test
	public void shouldCapVacationAtRemainingMinutesOnPartialHolidays() {
		String employeeId = "emp-partial-holiday-vacation";
		try (StrolchTransaction tx = runtimeMock.openUserTx(certificate, false)) {
			createHolidayWeekEmployee(tx, employeeId);
			Resource calendar = tx.getResourceBy(TYPE_HOLIDAY_CALENDAR, "calendar-" + employeeId, true);
			addHoliday(tx, calendar, "holiday-partial-full-day", "2027-01-04T00:00:00Z", 0.25);
			addHoliday(tx, calendar, "holiday-partial-half-day", "2027-01-05T00:00:00Z", 0.25);
			addHoliday(tx, calendar, "holiday-partial-hours", "2027-01-07T00:00:00Z", 0.5);

			Resource vacationType = tx.getResourceBy(TYPE_ABSENCE_TYPE, "VACATION", true);
			vacationType.setStringList(PARAM_DURATION_TYPES,
					List.of(DURATION_HALF_DAY, DURATION_FULL_DAY, DURATION_HOURS));
			tx.update(vacationType);
			tx.commitOnClose();
		}

		ServiceHandler serviceHandler = runtimeMock.getServiceHandler();
		String fullDayAbsence = requestVacationAbsence(serviceHandler, employeeId, "2027-01-04", DURATION_FULL_DAY, 0);
		String halfDayAbsence = requestVacationAbsence(serviceHandler, employeeId, "2027-01-05", DURATION_HALF_DAY, 0);
		String hourlyAbsence = requestVacationAbsence(serviceHandler, employeeId, "2027-01-07", DURATION_HOURS, 360);

		try (StrolchTransaction tx = runtimeMock.openUserTx(certificate, true)) {
			assertEquals(360, vacationUsageMinutes(tx, employeeId, fullDayAbsence));
			assertEquals(240, vacationUsageMinutes(tx, employeeId, halfDayAbsence));
			assertEquals(240, vacationUsageMinutes(tx, employeeId, hourlyAbsence));

			MonthSummary summary = MonthSummaryService.calculateMonthSummary(tx, employeeId, YearMonth.of(2027, 1));
			assertEquals(480, summary.totalHolidayMinutes());
			assertEquals(840, summary.vacationMinutes());
		}
	}

	@Test
	public void shouldUseCreditedNextYearVacationForCrossYearAbsence() {
		String employeeId = "emp-cross-year-borrow";
		String absenceId = createCrossYearVacationAbsence(employeeId, 240, 960);
		ServiceHandler serviceHandler = runtimeMock.getServiceHandler();

		ServiceResult withoutConfirmation = serviceHandler.doService(certificate, new ApproveAbsenceService(),
				new ApproveAbsenceService.ApproveAbsenceArgument(absenceId, false));
		assertFalse(withoutConfirmation.getMessage(), withoutConfirmation.isOk());
		assertTrue(withoutConfirmation.getMessage(), withoutConfirmation.getMessage().contains("confirmation"));
		try (StrolchTransaction tx = runtimeMock.openUserTx(certificate, true)) {
			assertEquals(STATE_SUBMITTED, tx.getResourceBy(TYPE_ABSENCE, absenceId, true).getString(PARAM_STATE));
		}

		ServiceResult approveResult = serviceHandler.doService(certificate, new ApproveAbsenceService(),
				new ApproveAbsenceService.ApproveAbsenceArgument(absenceId, true));
		assertTrue(approveResult.getMessage(), approveResult.isOk());

		try (StrolchTransaction tx = runtimeMock.openUserTx(certificate, true)) {
			assertEquals(-240, vacationUsageForYear(tx, employeeId, absenceId, 2026));
			assertEquals(-720, vacationUsageForYear(tx, employeeId, absenceId, 2027));
			assertEquals(0, VacationHelper.getVacationAccountSummary(tx, employeeId, 2026).remainingMinutes());
			assertEquals(240, VacationHelper.getVacationAccountSummary(tx, employeeId, 2027).remainingMinutes());
		}

		ServiceResult cancelResult = serviceHandler.doService(certificate, new CancelAbsenceService(),
				new StringArgument(absenceId));
		assertTrue(cancelResult.getMessage(), cancelResult.isOk());
		try (StrolchTransaction tx = runtimeMock.openUserTx(certificate, true)) {
			assertEquals(240, VacationHelper.getVacationAccountSummary(tx, employeeId, 2026).remainingMinutes());
			assertEquals(1200, VacationHelper.getVacationAccountSummary(tx, employeeId, 2027).remainingMinutes());
		}
	}

	@Test
	public void shouldRequireCreditedNextYearEntitlementForCrossYearBorrowing() {
		String employeeId = "emp-cross-year-no-entitlement";
		String absenceId = createCrossYearVacationAbsence(employeeId, 240, null);
		ServiceResult result = runtimeMock.getServiceHandler().doService(certificate, new ApproveAbsenceService(),
				new ApproveAbsenceService.ApproveAbsenceArgument(absenceId, true));

		assertFalse(result.getMessage(), result.isOk());
		assertTrue(result.getMessage(), result.getMessage().contains("2027"));
		assertTrue(result.getMessage(), result.getMessage().contains("entitlement"));
	}

	@Test
	public void shouldRejectCrossYearBorrowingWhenNextYearBalanceIsInsufficient() {
		String employeeId = "emp-cross-year-insufficient-entitlement";
		String absenceId = createCrossYearVacationAbsence(employeeId, 240, 700);
		ServiceResult result = runtimeMock.getServiceHandler().doService(certificate, new ApproveAbsenceService(),
				new ApproveAbsenceService.ApproveAbsenceArgument(absenceId, true));

		assertFalse(result.getMessage(), result.isOk());
		assertTrue(result.getMessage(), result.getMessage().contains("20 minutes"));
	}

	@Test
	public void shouldReconcileStaleCarryOverSnapshotAndBookedFutureUsage() {
		String employeeId = "emp-cross-year-stale-carry-over";
		try (StrolchTransaction tx = runtimeMock.openUserTx(certificate, false)) {
			createHolidayWeekEmployee(tx, employeeId);
		tx.commitOnClose();
		}

		try (StrolchTransaction tx = runtimeMock.openUserTx(certificate, false)) {
			Resource employee = tx.getResourceBy(TYPE_EMPLOYEE, employeeId, true);
			Resource currentEntitlement = VacationHelper.findEntitlementEntry(tx, employeeId, 2026)
					.orElseThrow()
					.getClone();
			currentEntitlement.setInteger(PARAM_VALUE, 480);
			tx.update(currentEntitlement);

			addVacationAccountEntry(tx, employee, "Existing 2026 usage", "2026-12-01T00:00:00+01:00[Europe/Zurich]",
					VACATION_USAGE, -240);
			addVacationAccountEntry(tx, employee, "Vacation Carry-Over 2027 (Stale)",
					"2027-01-01T00:00:00+01:00[Europe/Zurich]",
					VACATION_CARRY_OVER, 480);
			addVacationAccountEntry(tx, employee, "2027 entitlement", "2027-01-01T00:00:00+01:00[Europe/Zurich]",
					VACATION_ENTITLEMENT, 960);
			addVacationAccountEntry(tx, employee, "Already booked 2027 usage",
					"2027-01-05T00:00:00+01:00[Europe/Zurich]", VACATION_USAGE, -100);

			Resource calendar = tx.getResourceBy(TYPE_HOLIDAY_CALENDAR, "calendar-" + employeeId, true);
			addHoliday(tx, calendar, "holiday-new-year-stale-" + employeeId, "2027-01-01T00:00:00Z", 1.0);
			tx.commitOnClose();
		}

		try (StrolchTransaction tx = runtimeMock.openUserTx(certificate, true)) {
			assertEquals(1100, VacationHelper.getVacationAccountSummary(tx, employeeId, 2027).remainingMinutes());
		}

		String absenceId = requestCrossYearVacationAbsence(employeeId);
		ServiceResult result = runtimeMock.getServiceHandler().doService(certificate, new ApproveAbsenceService(),
				new ApproveAbsenceService.ApproveAbsenceArgument(absenceId, true));
		assertTrue(result.getMessage(), result.isOk());

		try (StrolchTransaction tx = runtimeMock.openUserTx(certificate, true)) {
			assertEquals(-240, vacationUsageForYear(tx, employeeId, absenceId, 2026));
			assertEquals(-720, vacationUsageForYear(tx, employeeId, absenceId, 2027));
			assertEquals(0, VacationHelper.getVacationAccountSummary(tx, employeeId, 2026).remainingMinutes());
			assertEquals(140, VacationHelper.getVacationAccountSummary(tx, employeeId, 2027).remainingMinutes());
		}
	}

	@Test
	public void shouldNotAllowDirectApprovalToBorrowFutureEntitlement() {
		String employeeId = "emp-cross-year-direct-approval";
		prepareCrossYearVacationEmployee(employeeId, 240, 960);

		RequestAbsenceService.RequestAbsenceArgument arg = new RequestAbsenceService.RequestAbsenceArgument();
		arg.employeeId = employeeId;
		arg.absenceTypeCode = "VACATION";
		arg.start = ZonedDateTime.parse("2026-12-31T00:00:00+01:00[Europe/Zurich]");
		arg.end = ZonedDateTime.parse("2027-01-04T23:59:59+01:00[Europe/Zurich]");
		arg.durationType = DURATION_FULL_DAY;
		arg.directApprove = true;
		li.strolch.service.StringResult result = runtimeMock.getServiceHandler()
				.doService(certificate, new RequestAbsenceService(), arg);

		assertFalse(result.getMessage(), result.isOk());
		assertTrue(result.getMessage(), result.getMessage().contains("Direct approval cannot borrow"));
		try (StrolchTransaction tx = runtimeMock.openUserTx(certificate, true)) {
			assertEquals(0, tx.streamResources(TYPE_ABSENCE)
					.filter(absence -> employeeId.equals(absence.getRelationId(PARAM_EMPLOYEE)))
					.count());
		}
	}

	@Test
	public void shouldHandleSingleDayAbsenceDuringDaylightSavingTime() {
		String employeeId = "emp-dst-test";

		try (StrolchTransaction tx = runtimeMock.openUserTx(certificate, false)) {
			Resource emp = createEmployee(tx, employeeId, "DST Tester");
			Resource schedule = tx.getResourceByRelation(emp, PARAM_CURRENT_SCHEDULE, true);
			schedule.setInteger(PARAM_DAILY_TARGET_MINUTES + "Wednesday", 480);
			schedule.setInteger(PARAM_DAILY_TARGET_MINUTES + "Thursday", 480);
			tx.update(schedule);

			Resource entry = tx.getResourceTemplate(TYPE_VACATION_ACCOUNT_ENTRY, true);
			entry.setName("Entitlement");
			entry.setRelation(PARAM_EMPLOYEE, emp);
			entry.setDate(PARAM_DATE, ZonedDateTime.parse("2026-01-01T00:00:00Z"));
			entry.setString(PARAM_VACATION_TYPE, VACATION_ENTITLEMENT);
			entry.setInteger(PARAM_VALUE, 10 * 480);
			tx.add(entry);

			tx.commitOnClose();
		}

		ServiceHandler serviceHandler = runtimeMock.getServiceHandler();

		// Request a single day absence in July (DST = UTC+2 in Europe/Zurich) with +01:00 offset payload
		RequestAbsenceService.RequestAbsenceArgument reqArg = new RequestAbsenceService.RequestAbsenceArgument();
		reqArg.employeeId = employeeId;
		reqArg.absenceTypeCode = "VACATION";
		reqArg.start = ZonedDateTime.parse("2026-07-15T00:00:00+01:00"); // July 15 (Wednesday)
		reqArg.end = ZonedDateTime.parse("2026-07-15T23:59:59.999+01:00");
		reqArg.durationType = DURATION_FULL_DAY;
		reqArg.directApprove = true;

		li.strolch.service.StringResult result = serviceHandler.doService(certificate, new RequestAbsenceService(),
				reqArg);
		assertTrue(result.getMessage(), result.isOk());
		String absenceId = result.getValue();

		try (StrolchTransaction tx = runtimeMock.openUserTx(certificate, true)) {
			Resource absence = tx.getResourceBy(TYPE_ABSENCE, absenceId, true);
			assertEquals(STATE_APPROVED, absence.getString(PARAM_STATE));

			// Verify start and end dates in local date representation are both exactly 2026-07-15
			assertEquals(java.time.LocalDate.of(2026, 7, 15), absence.getDate(PARAM_START).toLocalDate());
			assertEquals(java.time.LocalDate.of(2026, 7, 15), absence.getDate(PARAM_END).toLocalDate());

			// Verify vacation balance is deducted for exactly 1 day (480 minutes), leaving 9 days
			int balance = VacationHelper.getVacationBalance(tx, employeeId, ZonedDateTime.now());
			assertEquals(9 * 480, balance);
		}
	}

	private String createHolidayWeekAbsence(String employeeId, boolean directApprove) {
		try (StrolchTransaction tx = runtimeMock.openUserTx(certificate, false)) {
			createHolidayWeekEmployee(tx, employeeId);
			Resource calendar = tx.getResourceBy(TYPE_HOLIDAY_CALENDAR, "calendar-" + employeeId, true);
			addHoliday(tx, calendar, "holiday-new-year-" + employeeId, "2027-01-01T00:00:00Z", 1.0);
			tx.commitOnClose();
		}

		ServiceHandler serviceHandler = runtimeMock.getServiceHandler();
		RequestAbsenceService.RequestAbsenceArgument arg = new RequestAbsenceService.RequestAbsenceArgument();
		arg.employeeId = employeeId;
		arg.absenceTypeCode = "VACATION";
		arg.start = ZonedDateTime.parse("2026-12-28T00:00:00+01:00[Europe/Zurich]");
		arg.end = ZonedDateTime.parse("2027-01-01T23:59:59+01:00[Europe/Zurich]");
		arg.durationType = DURATION_FULL_DAY;
		arg.directApprove = directApprove;
		li.strolch.service.StringResult result = serviceHandler.doService(certificate, new RequestAbsenceService(),
				arg);
		assertTrue(result.getMessage(), result.isOk());
		return result.getValue();
	}

	private Resource createHolidayWeekEmployee(StrolchTransaction tx, String employeeId) {
		Resource employee = createEmployee(tx, employeeId, "Holiday Week " + employeeId);
		Resource schedule = tx.getResourceByRelation(employee, PARAM_CURRENT_SCHEDULE, true);
		schedule.setInteger(PARAM_DAILY_TARGET_MINUTES + "Monday", 480);
		schedule.setInteger(PARAM_DAILY_TARGET_MINUTES + "Tuesday", 480);
		schedule.setInteger(PARAM_DAILY_TARGET_MINUTES + "Wednesday", 0);
		schedule.setInteger(PARAM_DAILY_TARGET_MINUTES + "Thursday", 480);
		schedule.setInteger(PARAM_DAILY_TARGET_MINUTES + "Friday", 480);
		tx.update(schedule);

		Resource calendar = tx.getResourceTemplate(TYPE_HOLIDAY_CALENDAR, true);
		calendar.setId("calendar-" + employeeId);
		calendar.setName("Calendar " + employeeId);
		tx.add(calendar);

		Resource location = tx.getResourceTemplate(TYPE_LOCATION, true);
		location.setId("location-" + employeeId);
		location.setName("Location " + employeeId);
		location.setRelation(PARAM_HOLIDAY_CALENDAR, calendar);
		tx.add(location);
		employee.setRelation(PARAM_LOCATION, location);
		tx.update(employee);

		Resource entitlement = tx.getResourceTemplate(TYPE_VACATION_ACCOUNT_ENTRY, true);
		entitlement.setName("Entitlement " + employeeId);
		entitlement.setRelation(PARAM_EMPLOYEE, employee);
		entitlement.setDate(PARAM_DATE, ZonedDateTime.parse("2026-01-01T00:00:00Z"));
		entitlement.setString(PARAM_VACATION_TYPE, VACATION_ENTITLEMENT);
		entitlement.setInteger(PARAM_VALUE, 10 * 480);
		tx.add(entitlement);
		return employee;
	}

	private String createCrossYearVacationAbsence(String employeeId, int currentYearBalance,
			Integer nextYearEntitlement) {
		prepareCrossYearVacationEmployee(employeeId, currentYearBalance, nextYearEntitlement);
		return requestCrossYearVacationAbsence(employeeId);
	}

	private void prepareCrossYearVacationEmployee(String employeeId, int currentYearBalance,
			Integer nextYearEntitlement) {
		try (StrolchTransaction tx = runtimeMock.openUserTx(certificate, false)) {
			createHolidayWeekEmployee(tx, employeeId);
			tx.commitOnClose();
		}

		try (StrolchTransaction tx = runtimeMock.openUserTx(certificate, false)) {
			Resource employee = tx.getResourceBy(TYPE_EMPLOYEE, employeeId, true);
			Resource currentYearEntitlement = tx.streamResources(TYPE_VACATION_ACCOUNT_ENTRY)
					.filter(entry -> employeeId.equals(entry.getRelationId(PARAM_EMPLOYEE)))
					.filter(entry -> VACATION_ENTITLEMENT.equals(entry.getString(PARAM_VACATION_TYPE)))
					.filter(entry -> entry.getDate(PARAM_DATE).getYear() == 2026)
					.findFirst()
					.orElseThrow()
					.getClone();
			currentYearEntitlement.setInteger(PARAM_VALUE, currentYearBalance);
			tx.update(currentYearEntitlement);

			if (nextYearEntitlement != null) {
				Resource nextYearEntry = tx.getResourceTemplate(TYPE_VACATION_ACCOUNT_ENTRY, true);
				nextYearEntry.setName("Entitlement " + employeeId + " 2027");
				nextYearEntry.setRelation(PARAM_EMPLOYEE, employee);
				nextYearEntry.setDate(PARAM_DATE,
						ZonedDateTime.parse("2027-01-01T00:00:00+01:00[Europe/Zurich]"));
				nextYearEntry.setString(PARAM_VACATION_TYPE, VACATION_ENTITLEMENT);
				nextYearEntry.setInteger(PARAM_VALUE, nextYearEntitlement);
				tx.add(nextYearEntry);
			}

			Resource calendar = tx.getResourceBy(TYPE_HOLIDAY_CALENDAR, "calendar-" + employeeId, true);
			addHoliday(tx, calendar, "holiday-new-year-" + employeeId, "2027-01-01T00:00:00Z", 1.0);
			tx.commitOnClose();
		}
	}

	private String requestCrossYearVacationAbsence(String employeeId) {
		return requestCrossYearVacationAbsence(employeeId, false);
	}

	private String requestCrossYearVacationAbsence(String employeeId, boolean directApprove) {
		RequestAbsenceService.RequestAbsenceArgument arg = new RequestAbsenceService.RequestAbsenceArgument();
		arg.employeeId = employeeId;
		arg.absenceTypeCode = "VACATION";
		arg.start = ZonedDateTime.parse("2026-12-31T00:00:00+01:00[Europe/Zurich]");
		arg.end = ZonedDateTime.parse("2027-01-04T23:59:59+01:00[Europe/Zurich]");
		arg.durationType = DURATION_FULL_DAY;
		arg.directApprove = directApprove;
		li.strolch.service.StringResult result = runtimeMock.getServiceHandler()
				.doService(certificate, new RequestAbsenceService(), arg);
		assertTrue(result.getMessage(), result.isOk());
		return result.getValue();
	}

	private void addVacationAccountEntry(StrolchTransaction tx, Resource employee, String name, String date,
			String vacationType, int minutes) {
		Resource entry = tx.getResourceTemplate(TYPE_VACATION_ACCOUNT_ENTRY, true);
		entry.setName(name);
		entry.setRelation(PARAM_EMPLOYEE, employee);
		entry.setDate(PARAM_DATE, ZonedDateTime.parse(date));
		entry.setString(PARAM_VACATION_TYPE, vacationType);
		entry.setInteger(PARAM_VALUE, minutes);
		tx.add(entry);
	}

	private int vacationUsageForYear(StrolchTransaction tx, String employeeId, String absenceId, int year) {
		return tx.streamResources(TYPE_VACATION_ACCOUNT_ENTRY)
				.filter(entry -> employeeId.equals(entry.getRelationId(PARAM_EMPLOYEE)))
				.filter(entry -> entry.hasRelation(PARAM_ABSENCE) && absenceId.equals(entry.getRelationId(PARAM_ABSENCE)))
				.filter(entry -> VACATION_USAGE.equals(entry.getString(PARAM_VACATION_TYPE)))
				.filter(entry -> entry.getDate(PARAM_DATE).getYear() == year)
				.mapToInt(entry -> entry.getInteger(PARAM_VALUE))
				.sum();
	}

	private void addHoliday(StrolchTransaction tx, Resource calendar, String holidayId, String date, double factor) {
		Resource holiday = tx.getResourceTemplate(TYPE_HOLIDAY, true);
		holiday.setId(holidayId);
		holiday.setName("Holiday " + holidayId);
		holiday.setRelation(PARAM_HOLIDAY_CALENDAR, calendar);
		holiday.setDate(PARAM_DATE, ZonedDateTime.parse(date));
		holiday.setDouble(PARAM_CREDIT_FACTOR, factor);
		tx.add(holiday);
	}

	private String requestVacationAbsence(ServiceHandler serviceHandler, String employeeId, String date,
			String durationType, int minutes) {
		RequestAbsenceService.RequestAbsenceArgument arg = new RequestAbsenceService.RequestAbsenceArgument();
		arg.employeeId = employeeId;
		arg.absenceTypeCode = "VACATION";
		arg.start = ZonedDateTime.parse(date + "T00:00:00+01:00[Europe/Zurich]");
		arg.end = ZonedDateTime.parse(date + "T23:59:59+01:00[Europe/Zurich]");
		arg.durationType = durationType;
		arg.minutes = minutes;
		arg.directApprove = true;
		li.strolch.service.StringResult result = serviceHandler.doService(certificate, new RequestAbsenceService(),
				arg);
		assertTrue(result.getMessage(), result.isOk());
		return result.getValue();
	}

	private void assertHolidayWeekVacationUsage(String employeeId, String absenceId) {
		try (StrolchTransaction tx = runtimeMock.openUserTx(certificate, true)) {
			assertEquals(1440, vacationUsageMinutes(tx, employeeId, absenceId));
			MonthSummary december = MonthSummaryService.calculateMonthSummary(tx, employeeId, YearMonth.of(2026, 12));
			assertEquals(1440, december.vacationMinutes());
			MonthSummary january = MonthSummaryService.calculateMonthSummary(tx, employeeId, YearMonth.of(2027, 1));
			assertEquals(480, january.totalHolidayMinutes());
			assertEquals(0, january.vacationMinutes());
		}
	}

	private int vacationUsageMinutes(StrolchTransaction tx, String employeeId, String absenceId) {
		return tx
				.streamResources(TYPE_VACATION_ACCOUNT_ENTRY)
				.filter(entry -> entry.getRelationId(PARAM_EMPLOYEE).equals(employeeId))
				.filter(entry -> entry.hasRelation(PARAM_ABSENCE) && entry
						.getRelationId(PARAM_ABSENCE)
						.equals(absenceId))
				.filter(entry -> VACATION_USAGE.equals(entry.getString(PARAM_VACATION_TYPE)))
				.mapToInt(entry -> entry.getInteger(PARAM_VALUE))
				.sum() * -1;
	}
}
