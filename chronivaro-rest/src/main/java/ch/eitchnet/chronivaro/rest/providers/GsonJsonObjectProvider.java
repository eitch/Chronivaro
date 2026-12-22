package ch.eitchnet.chronivaro.rest.providers;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import jakarta.ws.rs.BadRequestException;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.ext.MessageBodyReader;
import jakarta.ws.rs.ext.Provider;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.lang.annotation.Annotation;
import java.lang.reflect.Type;
import java.nio.charset.StandardCharsets;

@Provider
@Consumes(MediaType.APPLICATION_JSON)
public class GsonJsonObjectProvider implements MessageBodyReader<JsonObject> {
	@Override
	public boolean isReadable(Class<?> type, Type genericType, Annotation[] annotations, MediaType mediaType) {
		return JsonObject.class.isAssignableFrom(type);
	}

	@Override
	public JsonObject readFrom(Class<JsonObject> type, Type genericType, Annotation[] annotations, MediaType mediaType,
			jakarta.ws.rs.core.MultivaluedMap<String, String> httpHeaders, InputStream entityStream) throws IOException {
		try (InputStreamReader reader = new InputStreamReader(entityStream, StandardCharsets.UTF_8)) {
			var json = JsonParser.parseReader(reader);
			if (!json.isJsonObject())
				throw new BadRequestException("A JSON object is required");
			return json.getAsJsonObject();
		} catch (com.google.gson.JsonParseException e) {
			throw new BadRequestException("Invalid JSON object", e);
		}
	}
}