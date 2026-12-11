package ch.eitchnet.chronivaro.core.service;

import ch.eitchnet.chronivaro.core.model.*;
import com.google.gson.JsonObject;
import li.strolch.exception.StrolchModelException;
import li.strolch.model.Resource;
import li.strolch.persistence.api.StrolchTransaction;
import li.strolch.service.api.AbstractService;
import li.strolch.service.api.ServiceArgument;
import li.strolch.service.api.ServiceResult;
import li.strolch.utils.dbc.DBC;

import java.time.ZonedDateTime;
import java.util.Optional;

import static ch.eitchnet.chronivaro.core.model.ChronivaroConstants.*;
import static ch.eitchnet.chronivaro.core.model.ChronivaroVersionHelper.bumpVersion;
import static ch.eitchnet.chronivaro.core.model.ChronivaroVersionHelper.initVersion;
import static java.text.MessageFormat.format;

public class CorrectWorkEntryService
		extends AbstractService<CorrectWorkEntryService.CorrectWorkEntryArgument, ServiceResult> {

	private static final String CORRECTION_DETAILS_TYPE = "work-entry-correction";
	private static final int CORRECTION_DETAILS_VERSION = 1;

	@Override
	protected ServiceResult internalDoService(CorrectWorkEntryArgument arg) throws Exception {
		DBC.PRE.assertNotEmpty("workEntryId must be set", arg.workEntryId);
		DBC.PRE.assertNotNull("start must be set", arg.start);

		try (StrolchTransaction tx = openArgOrUserTx(arg)) {
			Resource workEntry = tx.getResourceBy(TYPE_WORK_ENTRY, arg.workEntryId, true).getClone();
			String employeeId = workEntry.getRelationId(PARAM_EMPLOYEE);
			Resource employee = tx.getResourceBy(TYPE_EMPLOYEE, employeeId, true);

			ZonedDateTime oldStart = workEntry.getDate(PARAM_START);
			ZonedDateTime oldEnd = workEntry.getDate(PARAM_END);
			if (oldEnd != null && oldEnd.getYear() == 1970)
				oldEnd = null;
			JsonObject before = createCorrectionSnapshot(workEntry);

			if (oldEnd != null && arg.end == null) {
				throw new IllegalArgumentException("Work entry end time must be set for completed entries!");
			}

			PeriodHelper.assertPeriodOpen(tx, employeeId, oldStart.toLocalDate());
			if (!arg.start.toLocalDate().equals(oldStart.toLocalDate())) {
				PeriodHelper.assertPeriodOpen(tx, employeeId, arg.start.toLocalDate());
			}

			boolean isAdminOrHr = tx.getPrivilegeContext().hasRole(ROLE_HR) || tx
					.getPrivilegeContext()
					.hasRole(ROLE_ADMIN) || tx.getPrivilegeContext().hasRole(ROLE_ADMINISTRATOR);

			if (!isAdminOrHr) {
				Optional<Resource> callerEmployee = ChronivaroModelHelper.findEmployeeByUser(tx,
						tx.getCertificate().getUserId());
				boolean isSelf = callerEmployee.isPresent() && callerEmployee.get().getId().equals(employeeId);

				if (isSelf) {
					ZonedDateTime now = ZonedDateTime.now(ChronivaroModelHelper.getEmployeeTimezone(employee));
					if (arg.start.isAfter(now)) {
						throw new StrolchModelException("Start time cannot be in the future.");
					}
					if (oldEnd == null && arg.end != null && arg.end.isAfter(now)) {
						throw new StrolchModelException("End time cannot be in the future.");
					}
				} else {
					// Not self, check supervisor permission
					ChronivaroModelHelper.assertCanManageEmployee(tx, employeeId);
				}
			}

			if (!arg.start.toLocalDate().equals(oldStart.toLocalDate())) {
				Resource oldWorkDay = tx.getResourceBy(TYPE_WORK_DAY, workEntry.getRelationId(PARAM_WORK_DAY), true);
				Resource newWorkDay = WorkDayHelper.getOrCreateWorkDay(tx, employee, arg.start);

				oldWorkDay.getStringListP(BAG_RELATIONS, PARAM_WORK_ENTRIES).removeValue(workEntry.getId());
				newWorkDay.addRelation(PARAM_WORK_ENTRIES, workEntry);
				workEntry.setRelation(PARAM_WORK_DAY, newWorkDay);

				tx.update(oldWorkDay);
				tx.update(newWorkDay);
			}

			if (arg.end == null) {
				WorkEntryHelper.validateNoOverlap(tx, employeeId, arg.start, null, workEntry.getId());

				workEntry.setDate(PARAM_START, arg.start);
				workEntry.setString(PARAM_COMMENT, arg.comment != null ? arg.comment.trim() : "");
				if (!workEntry.hasParameter(PARAM_SOURCE) || workEntry.getString(PARAM_SOURCE).isBlank()) {
					workEntry.setString(PARAM_SOURCE, SOURCE_MANUAL);
				}
				workEntry.setString(PARAM_WORKING_LOCATION,
						arg.workingLocation == null ? "" : arg.workingLocation.name());
				if (arg.isOnCall != null) {
					workEntry.setBoolean(PARAM_IS_ON_CALL, arg.isOnCall);
				}

				Resource scheduleVersion = ScheduleHelper
						.findScheduleVersion(tx, employeeId, arg.start.toLocalDate())
						.orElseThrow(() -> new IllegalStateException(
								format("No schedule version found for employee {0} on {1}",
										employee.getString(PARAM_PERSONAL_NUMBER), arg.start.toLocalDate())));
				workEntry.setRelation(PARAM_SCHEDULE, scheduleVersion);

				bumpVersion(workEntry, tx);
				tx.update(workEntry);

				String auditComment = arg.comment != null && !arg.comment.isBlank() ? arg.comment :
						"Work entry corrected";
				ChronivaroAuditHelper.audit(tx, TYPE_WORK_ENTRY, workEntry.getId(), AUDIT_ACTION_CORRECT, auditComment,
						createCorrectionDetails(before, workEntry, false));
			} else {
				if (arg.end.isBefore(arg.start) || arg.end.isEqual(arg.start)) {
					throw new IllegalArgumentException("Work entry end time must be after start time!");
				}

				boolean spansMidnight = arg.end.toLocalDate().equals(arg.start.toLocalDate().plusDays(1));
				if (!arg.start.toLocalDate().equals(arg.end.toLocalDate()) && !spansMidnight) {
					throw new IllegalArgumentException(
							"Work entry must start and end on the same day or end on the next day!");
				}

				if (spansMidnight) {
					PeriodHelper.assertPeriodOpen(tx, employeeId, arg.end.toLocalDate());
				}

				if (spansMidnight) {
					ZonedDateTime midnight = arg.start.toLocalDate().plusDays(1).atStartOfDay(arg.start.getZone());

					WorkEntryHelper.validateNoOverlap(tx, employeeId, arg.start, midnight, workEntry.getId());

					WorkEntryHelper.validateNoOverlap(tx, employeeId, midnight, arg.end, null);

					// 1. Update first entry up to midnight
					workEntry.setDate(PARAM_START, arg.start);
					workEntry.setDate(PARAM_END, midnight);
					workEntry.setString(PARAM_COMMENT, arg.comment != null ? arg.comment.trim() : "");
					if (!workEntry.hasParameter(PARAM_SOURCE) || workEntry.getString(PARAM_SOURCE).isBlank()) {
						workEntry.setString(PARAM_SOURCE, SOURCE_MANUAL);
					}
					workEntry.setString(PARAM_WORKING_LOCATION,
							arg.workingLocation == null ? "" : arg.workingLocation.name());
					if (arg.isOnCall != null) {
						workEntry.setBoolean(PARAM_IS_ON_CALL, arg.isOnCall);
					}

					Resource scheduleVersion = ScheduleHelper
							.findScheduleVersion(tx, employeeId, arg.start.toLocalDate())
							.orElseThrow(() -> new IllegalStateException("No schedule version found for employee "
									+ employeeId
									+ " on "
									+ arg.start.toLocalDate()));
					workEntry.setRelation(PARAM_SCHEDULE, scheduleVersion);

					bumpVersion(workEntry, tx);
					tx.update(workEntry);

					String auditComment = arg.comment != null && !arg.comment.isBlank() ? arg.comment :
							"Work entry corrected";
					ChronivaroAuditHelper.audit(tx, TYPE_WORK_ENTRY, workEntry.getId(), AUDIT_ACTION_CORRECT,
							auditComment,
							createCorrectionDetails(before, workEntry, true));

					// 2. Create second entry on next day
					Resource nextWorkDay = WorkDayHelper.getOrCreateWorkDay(tx, employee, arg.end);
					Resource nextWorkEntry = tx.getResourceTemplate(TYPE_WORK_ENTRY, true);
					nextWorkEntry.setName("WorkEntry " + midnight);
					nextWorkEntry.setRelation(PARAM_EMPLOYEE, employee);
					nextWorkEntry.setRelation(PARAM_WORK_DAY, nextWorkDay);
					nextWorkEntry.setDate(PARAM_START, midnight);
					nextWorkEntry.setDate(PARAM_END, arg.end);
					nextWorkEntry.setString(PARAM_SOURCE, SOURCE_MANUAL);
					nextWorkEntry.setString(PARAM_CREATED_BY, tx.getCertificate().getUsername());
					nextWorkEntry.setString(PARAM_COMMENT, arg.comment != null ? arg.comment.trim() : "");
					nextWorkEntry.setString(PARAM_WORKING_LOCATION,
							arg.workingLocation == null ? "" : arg.workingLocation.name());
					if (arg.isOnCall != null) {
						nextWorkEntry.setBoolean(PARAM_IS_ON_CALL, arg.isOnCall);
					} else if (workEntry.hasParameter(PARAM_IS_ON_CALL)) {
						nextWorkEntry.setBoolean(PARAM_IS_ON_CALL, workEntry.getBoolean(PARAM_IS_ON_CALL));
					}

					Resource nextScheduleVersion = ScheduleHelper
							.findScheduleVersion(tx, employeeId, arg.end.toLocalDate())
							.orElseThrow(() -> new IllegalStateException(
									format("No schedule version found for employee {0} on {1}",
											employee.getString(PARAM_PERSONAL_NUMBER), arg.end.toLocalDate())));
					nextWorkEntry.setRelation(PARAM_SCHEDULE, nextScheduleVersion);

					initVersion(nextWorkEntry, tx);
					tx.add(nextWorkEntry);
					nextWorkDay.addRelation(PARAM_WORK_ENTRIES, nextWorkEntry);
					tx.update(nextWorkDay);

					ChronivaroAuditHelper.audit(tx, TYPE_WORK_ENTRY, nextWorkEntry.getId(), AUDIT_ACTION_CREATE,
							auditComment,
							format("Created split work entry for employee {0} from {1} to {2} following work entry correction {3}",
									employee.getString(PARAM_PERSONAL_NUMBER), midnight, arg.end, workEntry.getId()));
				} else {
					WorkEntryHelper.validateNoOverlap(tx, employeeId, arg.start, arg.end, workEntry.getId());

					workEntry.setDate(PARAM_START, arg.start);
					workEntry.setDate(PARAM_END, arg.end);
					workEntry.setString(PARAM_COMMENT, arg.comment != null ? arg.comment.trim() : "");
					if (!workEntry.hasParameter(PARAM_SOURCE) || workEntry.getString(PARAM_SOURCE).isBlank()) {
						workEntry.setString(PARAM_SOURCE, SOURCE_MANUAL);
					}
					workEntry.setString(PARAM_WORKING_LOCATION,
							arg.workingLocation == null ? "" : arg.workingLocation.name());
					if (arg.isOnCall != null) {
						workEntry.setBoolean(PARAM_IS_ON_CALL, arg.isOnCall);
					}

					Resource scheduleVersion = ScheduleHelper
							.findScheduleVersion(tx, employeeId, arg.start.toLocalDate())
							.orElseThrow(() -> new IllegalStateException(
									format("No schedule version found for employee {0} on {1}",
											employee.getString(PARAM_PERSONAL_NUMBER), arg.start.toLocalDate())));
					workEntry.setRelation(PARAM_SCHEDULE, scheduleVersion);

					bumpVersion(workEntry, tx);
					tx.update(workEntry);

					String auditComment = arg.comment != null && !arg.comment.isBlank() ? arg.comment :
							"Work entry corrected";
					ChronivaroAuditHelper.audit(tx, TYPE_WORK_ENTRY, workEntry.getId(), AUDIT_ACTION_CORRECT,
							auditComment,
							createCorrectionDetails(before, workEntry, false));
				}
			}

			tx.commitOnClose();
		}

		return ServiceResult.success();
	}

	@Override
	public CorrectWorkEntryArgument getArgumentInstance() {
		return new CorrectWorkEntryArgument();
	}

	@Override
	public ServiceResult getResultInstance() {
		return new ServiceResult();
	}

	private static String createCorrectionDetails(JsonObject before, Resource workEntry, boolean splitAtMidnight) {
		JsonObject details = new JsonObject();
		details.addProperty("type", CORRECTION_DETAILS_TYPE);
		details.addProperty("version", CORRECTION_DETAILS_VERSION);
		details.addProperty("splitAtMidnight", splitAtMidnight);
		details.add("before", before);
		details.add("after", createCorrectionSnapshot(workEntry));
		return details.toString();
	}

	private static JsonObject createCorrectionSnapshot(Resource workEntry) {
		JsonObject snapshot = new JsonObject();
		ZonedDateTime start = workEntry.getDate(PARAM_START);
		ZonedDateTime end = workEntry.getDate(PARAM_END);
		if (end != null && end.getYear() == 1970)
			end = null;

		snapshot.addProperty("start", start == null ? null : start.toOffsetDateTime().toString());
		snapshot.addProperty("end", end == null ? null : end.toOffsetDateTime().toString());
		snapshot.addProperty("comment", getOptionalString(workEntry, PARAM_COMMENT));
		snapshot.addProperty("workingLocation", getOptionalString(workEntry, PARAM_WORKING_LOCATION));
		snapshot.addProperty("isOnCall", workEntry.hasParameter(PARAM_IS_ON_CALL) ?
				workEntry.getBoolean(PARAM_IS_ON_CALL) : null);
		return snapshot;
	}

	private static String getOptionalString(Resource workEntry, String paramName) {
		if (!workEntry.hasParameter(paramName) || workEntry.isParamEmpty(paramName))
			return null;
		return workEntry.getString(paramName);
	}

	public static class CorrectWorkEntryArgument extends ServiceArgument {
		public String workEntryId;
		public ZonedDateTime start;
		public ZonedDateTime end;
		public String comment;
		public WorkingLocation workingLocation;
		public Boolean isOnCall;
	}
}
