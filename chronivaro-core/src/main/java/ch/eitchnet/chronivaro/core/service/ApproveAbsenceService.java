package ch.eitchnet.chronivaro.core.service;

import ch.eitchnet.chronivaro.core.model.ChronivaroAuditHelper;
import ch.eitchnet.chronivaro.core.model.ChronivaroModelHelper;
import ch.eitchnet.chronivaro.core.model.VacationHelper;
import ch.eitchnet.chronivaro.core.notification.ChronivaroNotificationHelper;
import ch.eitchnet.chronivaro.core.notification.Notification;
import li.strolch.model.Resource;
import li.strolch.persistence.api.StrolchTransaction;
import li.strolch.service.StringArgument;
import li.strolch.service.api.ServiceResult;
import li.strolch.utils.dbc.DBC;

import java.util.List;

import static ch.eitchnet.chronivaro.core.model.ChronivaroConstants.*;
import static ch.eitchnet.chronivaro.core.model.ChronivaroVersionHelper.bumpVersion;

public class ApproveAbsenceService extends AbstractChronivaroService<StringArgument, ServiceResult> {

	public static class ApproveAbsenceArgument extends StringArgument {
		public boolean acceptFutureEntitlement;

		public ApproveAbsenceArgument() {
		}

		public ApproveAbsenceArgument(String absenceId, boolean acceptFutureEntitlement) {
			super(absenceId);
			this.acceptFutureEntitlement = acceptFutureEntitlement;
		}
	}

	@Override
	protected ServiceResult internalDoService(StringArgument arg) throws Exception {
		DBC.PRE.assertNotEmpty("absenceId must be set", arg.value);

		List<Notification> notifications;
		try (StrolchTransaction tx = openArgOrUserTx(arg).rollbackOnFailure()) {
			Resource absence = tx.getResourceBy(TYPE_ABSENCE, arg.value, true).getClone();

			if (!absence.getString(PARAM_STATE).equals(STATE_SUBMITTED)) {
				throw new IllegalStateException("Absence is not in state SUBMITTED!");
			}

			String employeeId = absence.getRelationId(PARAM_EMPLOYEE);
			Resource employee = ChronivaroModelHelper.getEmployee(tx, employeeId);
			ChronivaroModelHelper.assertCanManageEmployee(tx, employeeId);

			absence.setString(PARAM_STATE, STATE_APPROVED);
			bumpVersion(absence, tx);
			tx.update(absence);
			ChronivaroAuditHelper.audit(tx, TYPE_ABSENCE, absence.getId(), AUDIT_ACTION_APPROVE,
					"Approved " + absence.getName() + " for employee " + employee.getString(PARAM_PERSONAL_NUMBER));

			// If it's a vacation absence, check balance and create a vacation account entry
			if (VacationHelper.isVacationAbsence(tx, absence)) {
				VacationHelper.VacationUsageAllocation allocation = VacationHelper.getVacationUsageAllocation(tx,
						employeeId, absence);
				boolean acceptFutureEntitlement = arg instanceof ApproveAbsenceArgument approveArg
						&& approveArg.acceptFutureEntitlement;
				VacationHelper.assertSufficientVacationBalance(employeeId, allocation, acceptFutureEntitlement);
				VacationHelper.createVacationUsageEntries(tx, employeeId, absence, allocation,
						"Vacation usage for absence " + absence.getId());
			}

			notifications = ChronivaroNotificationHelper.absenceDecision(tx, getAgent(), employeeId,
					absence.getDate(PARAM_START), absence.getDate(PARAM_END), "approved", tx.getCertificate().getUserId(),
					tx.getCertificate().getUsername());
			tx.commitOnClose();
		}

		dispatchNotifications(notifications);
		return ServiceResult.success();
	}

	@Override
	public StringArgument getArgumentInstance() {
		return new StringArgument();
	}

	@Override
	public ServiceResult getResultInstance() {
		return new ServiceResult();
	}
}
