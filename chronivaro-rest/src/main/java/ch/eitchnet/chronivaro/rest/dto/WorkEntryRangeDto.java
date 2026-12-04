package ch.eitchnet.chronivaro.rest.dto;

import ch.eitchnet.chronivaro.core.model.WorkingLocation;

public record WorkEntryRangeDto(String id, String start, String end, int durationMinutes,
								String source, String createdBy, boolean modified, boolean isOnCall,
								WorkingLocation workingLocation) {

	public WorkEntryRangeDto(String id, String start, String end, int durationMinutes,
			String source, String createdBy, boolean modified, boolean isOnCall) {
		this(id, start, end, durationMinutes, source, createdBy, modified, isOnCall, null);
	}

	public WorkEntryRangeDto(String id, String start, String end, int durationMinutes,
							String source, String createdBy, boolean modified) {
		this(id, start, end, durationMinutes, source, createdBy, modified, false, null);
	}

	public WorkEntryRangeDto(String id, String start, String end, int durationMinutes) {
		this(id, start, end, durationMinutes, null, null, false, false, null);
	}
}
