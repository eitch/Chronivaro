package ch.eitchnet.chronivaro.core.service;

import ch.eitchnet.chronivaro.core.model.ChronivaroModelHelper;
import ch.eitchnet.chronivaro.core.model.VacationHelper;
import li.strolch.model.Resource;
import li.strolch.persistence.api.StrolchTransaction;
import li.strolch.service.api.AbstractService;
import li.strolch.service.api.ServiceArgument;
import li.strolch.service.api.ServiceResult;
import li.strolch.service.api.ServiceResultState;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Optional;

import static ch.eitchnet.chronivaro.core.model.ChronivaroConstants.*;

public class CreateAnnualVacationEntitlementsService extends
		AbstractService<CreateAnnualVacationEntitlementsService.CreateAnnualVacationEntitlementsArgument,
				CreateAnnualVacationEntitlementsService.CreateAnnualVacationEntitlementsResult> {

	public static class CreateAnnualVacationEntitlementsArgument extends ServiceArgument {
		public CreateAnnualVacationEntitlementsArgument() {
		}
	}

	public static class CreateAnnualVacationEntitlementsResult extends ServiceResult {
		public int targetYear;
		public int eligibleEmployeesCount;
		public int createdEntriesCount;
		public int existingEntriesCount;
		public int ignoredEmployeesCount;

		public CreateAnnualVacationEntitlementsResult() {
			super(ServiceResultState.SUCCESS);
		}
	}

	@Override
	protected CreateAnnualVacationEntitlementsResult internalDoService(CreateAnnualVacationEntitlementsArgument arg)
			throws Exception {
		int targetYear = LocalDate.now(ZoneId.of("Europe/Zurich")).getYear() + 1;
		LocalDate yearStart = LocalDate.of(targetYear, 1, 1);
		LocalDate yearEnd = LocalDate.of(targetYear, 12, 31);
		CreateAnnualVacationEntitlementsResult result = new CreateAnnualVacationEntitlementsResult();
		result.targetYear = targetYear;

		try (StrolchTransaction tx = openArgOrUserTx(arg).rollbackOnFailure()) {
			for (Resource employee : tx.streamResources(TYPE_EMPLOYEE).toList()) {
				employee = tx.readLock(employee);
				LocalDate joinDate = ChronivaroModelHelper.getJoinDate(employee);
				Optional<LocalDate> exitDate = ChronivaroModelHelper.getExitDate(employee);
				if (joinDate.isAfter(yearEnd) || exitDate.filter(date -> date.isBefore(yearStart)).isPresent()) {
					result.ignoredEmployeesCount++;
					continue;
				}

				result.eligibleEmployeesCount++;
				if (VacationHelper.findEntitlementEntry(tx, employee.getId(), targetYear).isPresent()) {
					result.existingEntriesCount++;
					continue;
				}

				Optional<String> entryId = VacationHelper.creditOrRecalculateEntitlement(tx, employee.getId(),
						targetYear, false, "annual entitlement creation");
				if (entryId.isPresent())
					result.createdEntriesCount++;
			}

			tx.commitOnClose();
		}

		return result;
	}

	@Override
	public CreateAnnualVacationEntitlementsArgument getArgumentInstance() {
		return new CreateAnnualVacationEntitlementsArgument();
	}

	@Override
	public CreateAnnualVacationEntitlementsResult getResultInstance() {
		return new CreateAnnualVacationEntitlementsResult();
	}
}