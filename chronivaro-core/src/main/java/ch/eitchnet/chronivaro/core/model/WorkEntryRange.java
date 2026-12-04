package ch.eitchnet.chronivaro.core.model;

public record WorkEntryRange(String id, String start, String end, int durationMinutes,
							 String source, String createdBy, boolean modified, boolean isOnCall,
							 WorkingLocation workingLocation) {

	public WorkEntryRange(String id, String start, String end, int durationMinutes,
			String source, String createdBy, boolean modified, boolean isOnCall) {
		this(id, start, end, durationMinutes, source, createdBy, modified, isOnCall, null);
	}

	public WorkEntryRange(String id, String start, String end, int durationMinutes,
						  String source, String createdBy, boolean modified) {
		this(id, start, end, durationMinutes, source, createdBy, modified, false, null);
	}

	public WorkEntryRange(String id, String start, String end, int durationMinutes) {
		this(id, start, end, durationMinutes, null, null, false, false, null);
	}
}
