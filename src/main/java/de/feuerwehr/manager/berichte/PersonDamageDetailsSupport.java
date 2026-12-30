package de.feuerwehr.manager.berichte;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import lombok.extern.slf4j.Slf4j;

@Slf4j
public final class PersonDamageDetailsSupport {

    private static final ObjectMapper MAPPER = new ObjectMapper()
            .findAndRegisterModules()
            .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false)
            .configure(DeserializationFeature.ACCEPT_EMPTY_STRING_AS_NULL_OBJECT, true);

    private static final String EMPTY_JSON = "{\"persons\":[]}";

    private PersonDamageDetailsSupport() {}

    public static PersonDamageDetails parse(String json) {
        if (json == null || json.isBlank()) {
            return PersonDamageDetails.empty();
        }
        try {
            JsonNode root = MAPPER.readTree(json);
            if (root != null && root.has("persons") && root.get("persons").isArray()) {
                return new PersonDamageDetails(parseEntries(root.get("persons")));
            }
            return new PersonDamageDetails(flattenLegacy(root));
        } catch (Exception e) {
            log.warn("Personenschaden-JSON konnte nicht gelesen werden: {}", e.getMessage());
            return PersonDamageDetails.empty();
        }
    }

    public static String serialize(PersonDamageDetails details) {
        if (details == null) {
            return EMPTY_JSON;
        }
        try {
            return MAPPER.writeValueAsString(details);
        } catch (Exception e) {
            log.warn("Personenschaden-JSON konnte nicht geschrieben werden: {}", e.getMessage());
            return EMPTY_JSON;
        }
    }

    public static String emptyJson() {
        return EMPTY_JSON;
    }

    private static List<PersonDamageEntry> flattenLegacy(JsonNode root) {
        List<PersonDamageEntry> persons = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();
        if (root == null) {
            return persons;
        }
        appendUniqueFilled(persons, seen, parseEntries(root.get("rescued")));
        appendUniqueFilled(persons, seen, parseEntries(root.get("injured")));
        appendUniqueFilled(persons, seen, parseEntries(root.get("recovered")));
        appendUniqueFilled(persons, seen, parseEntries(root.get("dead")));
        return persons;
    }

    private static void appendUniqueFilled(
            List<PersonDamageEntry> persons, Set<String> seen, List<PersonDamageEntry> entries) {
        for (PersonDamageEntry entry : entries) {
            if (!hasContent(entry)) {
                continue;
            }
            String key = identityKey(entry);
            if (!seen.add(key)) {
                continue;
            }
            persons.add(entry);
        }
    }

    private static boolean hasContent(PersonDamageEntry entry) {
        return entry != null
                && ((entry.name() != null && !entry.name().isBlank())
                        || (entry.address() != null && !entry.address().isBlank())
                        || (entry.birthdate() != null && !entry.birthdate().isBlank()));
    }

    private static String identityKey(PersonDamageEntry entry) {
        return normalize(entry.name()) + "\u0001" + normalize(entry.address()) + "\u0001" + normalize(entry.birthdate());
    }

    private static String normalize(String value) {
        return value == null ? "" : value.trim().toLowerCase(Locale.ROOT);
    }

    private static List<PersonDamageEntry> parseEntries(JsonNode arrayNode) {
        if (arrayNode == null || !arrayNode.isArray()) {
            return List.of();
        }
        List<PersonDamageEntry> entries = new ArrayList<>();
        for (JsonNode item : arrayNode) {
            entries.add(new PersonDamageEntry(
                    textValue(item, "name"),
                    textValue(item, "address"),
                    textValue(item, "birthdate")));
        }
        return entries;
    }

    private static String textValue(JsonNode item, String field) {
        if (item == null || item.isNull()) {
            return null;
        }
        JsonNode value = item.get(field);
        if (value == null || value.isNull()) {
            return null;
        }
        String text = value.asText();
        return text.isBlank() ? null : text;
    }
}
