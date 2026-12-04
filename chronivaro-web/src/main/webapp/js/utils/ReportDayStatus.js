import I18n from '../i18n/I18n.js';

export function reportBreakTimeText() {
	const fallback = I18n.getLanguage() === 'de' ? 'Pausen' : 'Breaks';
	return I18n.t('reports.breakTime', {}, fallback);
}

function weekdayForIsoDate(date) {
	if (typeof date !== 'string') {
		return null;
	}

	const match = /^(\d{4})-(\d{2})-(\d{2})$/.exec(date);
	if (!match) {
		return null;
	}

	const year = Number(match[1]);
	const month = Number(match[2]);
	const day = Number(match[3]);
	const dateValue = new Date(0);
	dateValue.setUTCFullYear(year, month - 1, day);
	dateValue.setUTCHours(0, 0, 0, 0);

	if (dateValue.getUTCFullYear() !== year || dateValue.getUTCMonth() !== month - 1 || dateValue.getUTCDate() !== day) {
		return null;
	}

	return dateValue.getUTCDay() || 7;
}

export function reportWeekdayText(date) {
	const weekday = weekdayForIsoDate(date);
	return weekday ? I18n.t(`weekdays.${weekday}`) : '';
}

export default function reportDayStatusText(dayStatus, date) {
	const weekday = weekdayForIsoDate(date);
	if (dayStatus === 'NO_WORK_REQUIRED' && (weekday === 6 || weekday === 7)) {
		return I18n.t('calendar.weekend', {}, 'Weekend');
	}

	const noWorkRequiredFallback = I18n.getLanguage() === 'de' ? 'Keine Arbeit erforderlich' : 'No work required';
	const fallback = dayStatus === 'NO_WORK_REQUIRED' ? noWorkRequiredFallback : dayStatus;
	return I18n.t(`reports.dayStatuses.${dayStatus}`, {}, fallback);
}