package de.feuerwehr.manager.ausbildung;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class TrainingCourseMatchTest {

    @Test
    void erkenntGleichenLehrgangUeberSchattenUndNamen() {
        assertTrue(TrainingCourseMatch.sameCourse(8L, 3L, "Kopie", 3L, null, "TM1"));
        assertTrue(TrainingCourseMatch.sameCourse(9L, null, "TM 1", 4L, null, "tm-1"));
        assertFalse(TrainingCourseMatch.sameCourse(9L, null, "Maschinist", 4L, null, "TM1"));
    }

    @Test
    void erkenntAlteTmNamenNurFuerDiePassendeStufe() {
        assertTrue(TrainingCourseMatch.nameLooksLikeLevel("TM1", TrainingLevel.TM1));
        assertTrue(TrainingCourseMatch.nameLooksLikeLevel("Truppmann Teil 1", TrainingLevel.TM1));
        assertTrue(TrainingCourseMatch.nameLooksLikeLevel("Grundlagenausbildung Basis", TrainingLevel.TM1));
        assertFalse(TrainingCourseMatch.nameLooksLikeLevel("TM1", TrainingLevel.TM2));
        assertFalse(TrainingCourseMatch.nameLooksLikeLevel("TM10", TrainingLevel.TM1));
        assertTrue(TrainingCourseMatch.nameLooksLikeLevel("Truppmann 2", TrainingLevel.TM2));
        assertTrue(TrainingCourseMatch.nameLooksLikeLevel("Grundausbildung Aufbau", TrainingLevel.TM2));
        assertFalse(TrainingCourseMatch.nameLooksLikeLevel("Truppführer", TrainingLevel.TM1));
    }
}
