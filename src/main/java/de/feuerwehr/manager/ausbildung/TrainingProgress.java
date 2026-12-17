package de.feuerwehr.manager.ausbildung;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Fortschritt einer Stufe: ein Nachweis-Haken erfüllt den ganzen Abschnitt. */
public final class TrainingProgress {

    private TrainingProgress() {}

    public record Piece(long id, String sectionKey, boolean waiver) {}

    public record Score(int done, int total, int percent, boolean complete, Set<Long> openIds, Set<Long> waivedIds) {}

    public static Score score(List<Piece> pieces, Set<Long> achievedIds) {
        Map<String, List<Piece>> bySection = new LinkedHashMap<>();
        for (Piece piece : pieces) {
            bySection.computeIfAbsent(piece.sectionKey(), key -> new ArrayList<>()).add(piece);
        }
        int total = 0;
        int done = 0;
        Set<Long> openIds = new LinkedHashSet<>();
        Set<Long> waivedIds = new LinkedHashSet<>();
        for (List<Piece> section : bySection.values()) {
            boolean waiverDone = section.stream()
                    .anyMatch(piece -> piece.waiver() && achievedIds.contains(piece.id()));
            for (Piece piece : section) {
                if (piece.waiver()) {
                    continue;
                }
                total++;
                if (waiverDone || achievedIds.contains(piece.id())) {
                    done++;
                    if (waiverDone && !achievedIds.contains(piece.id())) {
                        waivedIds.add(piece.id());
                    }
                } else {
                    openIds.add(piece.id());
                }
            }
        }
        int percent = total == 0 ? 0 : (int) Math.round(done * 100.0 / total);
        return new Score(done, total, percent, total > 0 && done == total, openIds, waivedIds);
    }
}
