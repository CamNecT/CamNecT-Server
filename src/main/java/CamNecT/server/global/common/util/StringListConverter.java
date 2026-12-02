package CamNecT.server.global.common.util;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.persistence.AttributeConverter;
import jakarta.persistence.Converter;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

@Converter
public class StringListConverter implements AttributeConverter<List<String>, String> {

    private static final String JSON_PREFIX = "~pl:j:";
    private static final String LEGACY_PREFIX = "~pl:l:";
    private static final ObjectMapper JSON = new ObjectMapper();

    @Override
    public String convertToDatabaseColumn(List<String> values) {
        if (values == null || values.isEmpty()) return "";
        String csv = String.join(",", values);
        if (!csv.startsWith("~pl:") && !csv.isBlank() && values.stream().noneMatch(value -> value.contains(",") || value.isEmpty())) {
            return csv;
        }
        try {
            return JSON_PREFIX + JSON.writeValueAsString(values);
        } catch (JsonProcessingException e) {
            throw new IllegalArgumentException("Cannot encode portfolio list", e);
        }
    }

    @Override
    public List<String> convertToEntityAttribute(String raw) {
        if (raw == null || raw.isBlank()) return new ArrayList<>();
        if (raw.startsWith(JSON_PREFIX)) {
            try {
                return JSON.readValue(raw.substring(JSON_PREFIX.length()), new TypeReference<ArrayList<String>>() {});
            } catch (JsonProcessingException e) {
                throw new IllegalArgumentException("Malformed portfolio list", e);
            }
        }
        String csv = raw.startsWith(LEGACY_PREFIX) ? raw.substring(LEGACY_PREFIX.length()) : raw;
        return new ArrayList<>(Arrays.asList(csv.split(",")));
    }
}
