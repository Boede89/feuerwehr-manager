package de.feuerwehr.manager.berichte;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class PersonDamageDetailsSupportTest {

    @Test
    void parseAcceptsEmptyBirthdateAndPersistsNames() {
        String json =
                "{\"rescued\":[{\"name\":\"Max Mustermann\",\"address\":\"Musterstraße 1\",\"birthdate\":\"\"}],"
                        + "\"injured\":[],\"recovered\":[],\"dead\":[]}";

        PersonDamageDetails details = PersonDamageDetailsSupport.parse(json);

        assertThat(details.persons()).hasSize(1);
        assertThat(details.persons().get(0).name()).isEqualTo("Max Mustermann");
        assertThat(details.persons().get(0).address()).isEqualTo("Musterstraße 1");
        assertThat(details.persons().get(0).birthdate()).isNull();

        String serialized = PersonDamageDetailsSupport.serialize(details.normalized(1, 0, 0, 0));
        assertThat(serialized).contains("Max Mustermann");
        assertThat(serialized).contains("Musterstraße 1");
        assertThat(serialized).contains("\"persons\"");
    }

    @Test
    void parseDeduplicatesSamePersonAcrossLegacyCategories() {
        String json =
                "{\"rescued\":[{\"name\":\"Max Mustermann\",\"address\":\"Musterstraße 1\",\"birthdate\":\"\"}],"
                        + "\"injured\":[{\"name\":\"Max Mustermann\",\"address\":\"Musterstraße 1\",\"birthdate\":\"\"}],"
                        + "\"recovered\":[],\"dead\":[]}";

        PersonDamageDetails details = PersonDamageDetailsSupport.parse(json).normalized(1, 1, 0, 0);

        assertThat(details.persons()).hasSize(1);
        assertThat(details.persons().get(0).name()).isEqualTo("Max Mustermann");
    }

    @Test
    void normalizedUsesHighestCountAndKeepsFilledExtras() {
        PersonDamageDetails details = new PersonDamageDetails(java.util.List.of(
                new PersonDamageEntry("A", null, null),
                new PersonDamageEntry("B", null, null),
                PersonDamageEntry.empty()));

        PersonDamageDetails normalized = details.normalized(1, 1, 0, 0);

        assertThat(normalized.persons()).hasSize(2);
        assertThat(normalized.persons().get(0).name()).isEqualTo("A");
        assertThat(normalized.persons().get(1).name()).isEqualTo("B");
    }

    @Test
    void parseReadsUnifiedPersonsPayload() {
        String json = "{\"persons\":[{\"name\":\"Erika\",\"address\":\"\",\"birthdate\":\"\"}]}";

        PersonDamageDetails details = PersonDamageDetailsSupport.parse(json).normalized(2, 0, 0, 0);

        assertThat(details.persons()).hasSize(2);
        assertThat(details.persons().get(0).name()).isEqualTo("Erika");
        assertThat(details.persons().get(1).name()).isNull();
    }
}
