package de.feuerwehr.manager.ausbildung;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

class TrainingProgressTest {

    @Test
    void waiverErfuelltDenAbschnitt() {
        List<TrainingProgress.Piece> pieces = List.of(
                new TrainingProgress.Piece(1, "erste-hilfe", false),
                new TrainingProgress.Piece(2, "erste-hilfe", false),
                new TrainingProgress.Piece(9, "erste-hilfe", true),
                new TrainingProgress.Piece(3, "brand", false));
        TrainingProgress.Score score = TrainingProgress.score(pieces, Set.of(9L));
        assertEquals(2, score.done());
        assertEquals(3, score.total());
        assertEquals(67, score.percent());
        assertFalse(score.complete());
        assertTrue(score.waivedIds().contains(1L));
        assertTrue(score.openIds().contains(3L));
    }

    @Test
    void allePunkteSchliessenDieStufeAb() {
        List<TrainingProgress.Piece> pieces = List.of(
                new TrainingProgress.Piece(1, "a", false),
                new TrainingProgress.Piece(2, "a", false));
        TrainingProgress.Score score = TrainingProgress.score(pieces, Set.of(1L, 2L));
        assertTrue(score.complete());
        assertEquals(100, score.percent());
    }

    @Test
    void heftEnthaeltTm1UndTm2OhneLeereTitel() {
        assertTrue(BookletCatalog.seeds().stream().anyMatch(seed -> seed.level() == TrainingLevel.TM1));
        assertTrue(BookletCatalog.seeds().stream().anyMatch(seed -> seed.level() == TrainingLevel.TM2 && seed.sectionWaiver()));
        assertTrue(BookletCatalog.seeds().stream().noneMatch(seed -> seed.title() == null || seed.title().isBlank()));
        assertTrue(BookletCatalog.seeds().stream().noneMatch(seed -> "vertiefung".equals(seed.sectionKey())));
    }
}
