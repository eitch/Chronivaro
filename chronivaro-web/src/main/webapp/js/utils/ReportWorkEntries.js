import Format from './Format.js';
import I18n from '../i18n/I18n.js';

function escapeHtml(value) {
	return String(value ?? '').replace(/[&<>"']/g, character => ({
		'&': '&amp;',
		'<': '&lt;',
		'>': '&gt;',
		'"': '&quot;',
		'\'': '&#39;'
	})[character]);
}

function badge(className, label) {
	return `<span class="report-work-entry-badge badge ${className}">${escapeHtml(label)}</span>`;
}

export default function renderReportWorkEntries(entries, fallbackLocation, period) {
	if (!Array.isArray(entries) || entries.length === 0) {
		return '';
	}

	const cardsHtml = entries.map(entry => {
		const location = entry.workingLocation || fallbackLocation;
		const locationText = location ? I18n.t(`enums.workingLocation.${location}`, {}, location) : '-';
		const badges = [];
		if (entry.source === 'MANUAL') badges.push(badge('badge-manual', I18n.t('times.manualBadge')));
		if (entry.source === 'TIMER') badges.push(badge('badge-timer', I18n.t('times.timerBadge')));
		if (entry.modified) badges.push(badge('badge-modified', I18n.t('times.modifiedBadge')));
		if (entry.isOnCall) badges.push(badge('badge-on-call', I18n.t('times.onCallBadge')));

		const start = entry.start ? escapeHtml(entry.start) : '-';
		const end = entry.end
				? escapeHtml(entry.end)
				: `<span class="report-work-entry-open">${escapeHtml(I18n.t('reports.inProgress'))}</span>`;
		const duration = entry.durationMinutes === undefined || entry.durationMinutes === null
				? '-'
				: Format.duration(entry.durationMinutes);
		const isModified = entry.modified ? ' report-work-entry-modified' : '';
		const hasExternalCreator = entry.createdBy && period &&
				entry.createdBy !== period.employeeId &&
				entry.createdBy !== period.username &&
				entry.createdBy !== (period.employeeName || '');
		const createdBy = hasExternalCreator
				? `<span class="report-work-entry-creator">${escapeHtml(I18n.t('times.createdBy', { user: entry.createdBy }))}</span>`
				: '';

		return `
			<div class="report-work-entry${isModified}">
				<div class="report-work-entry-main">
					<span class="report-work-entry-time">${start} <span aria-hidden="true">–</span> ${end}</span>
					<span class="report-work-entry-duration">${escapeHtml(duration)}</span>
				</div>
				<div class="report-work-entry-meta">
					<span class="report-work-entry-location">${escapeHtml(locationText)}</span>
					${badges.join('')}
				</div>
				${createdBy}
			</div>
		`;
	}).join('');

	return `<div class="report-work-entries">${cardsHtml}</div>`;
}