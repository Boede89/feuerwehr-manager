package de.feuerwehr.manager.ausbildung;

import java.io.Serializable;

public record AwardPrompt(long personId, String personName, String level, String levelLabel, String courseName)
        implements Serializable {}
