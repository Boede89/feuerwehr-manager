package de.feuerwehr.manager.berichte;

import java.util.ArrayList;
import java.util.List;

public record PersonDamageDetails(List<PersonDamageEntry> persons) {

    public static PersonDamageDetails empty() {
        return new PersonDamageDetails(List.of());
    }

    public PersonDamageDetails normalized(int rescuedCount, int injuredCount, int recoveredCount, int deadCount) {
        int minCount = Math.max(
                Math.max(Math.max(0, rescuedCount), Math.max(0, injuredCount)),
                Math.max(Math.max(0, recoveredCount), Math.max(0, deadCount)));
        List<PersonDamageEntry> items = persons != null ? new ArrayList<>(persons) : new ArrayList<>();
        while (items.size() > minCount && isEmpty(items.get(items.size() - 1))) {
            items.remove(items.size() - 1);
        }
        while (items.size() < minCount) {
            items.add(PersonDamageEntry.empty());
        }
        return new PersonDamageDetails(items);
    }

    private static boolean isEmpty(PersonDamageEntry entry) {
        return entry == null
                || ((entry.name() == null || entry.name().isBlank())
                        && (entry.address() == null || entry.address().isBlank())
                        && (entry.birthdate() == null || entry.birthdate().isBlank()));
    }
}
