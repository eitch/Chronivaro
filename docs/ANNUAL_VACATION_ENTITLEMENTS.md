# Annual Vacation Entitlements

Chronivaro automatically creates annual vacation entitlement journal entries on 1 November for the following calendar
year. The scheduled job runs at midnight in the `Europe/Zurich` time zone.

Administrators can create the upcoming year's entitlements early from **Admin → Configuration → Annual Vacation
Entitlements**. The action uses the same service as the scheduled job and reports how many entries it created.

The existing annual entitlement calculation is used for every employee whose employment overlaps the target year. This
preserves the configured annual allowance, employment-rate and schedule-based prorating, and existing journal/audit
behavior. Employees whose employment does not overlap the year are ignored. If an entitlement already exists for an
employee and year, it is left unchanged; repeated or overlapping executions therefore do not create duplicate entries.
Entitlement journal dates remain governed by the existing calculation rules, including a 1 January effective date for
employees employed at the start of the year.

The administrator action is available through `POST /rest/chronivaro/v1/admin/configuration/vacation-entitlements` and
returns the target year plus created, existing, eligible, and ignored employee counts. Access is protected by the
`CreateAnnualVacationEntitlementsService` privilege.