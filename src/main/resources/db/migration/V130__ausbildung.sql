-- Grundlagenausbildung: Kompetenzen, Nachweise, Lehrgangs-Zuordnung

CREATE TABLE training_competencies (
    id                    BIGINT AUTO_INCREMENT PRIMARY KEY,
    unit_id               BIGINT       NOT NULL,
    level                 VARCHAR(8)   NOT NULL,
    section_key           VARCHAR(64)  NOT NULL,
    section_title         VARCHAR(160) NOT NULL,
    section_sort          INT          NOT NULL DEFAULT 0,
    item_number           INT          NULL,
    title                 TEXT         NOT NULL,
    sort_order            INT          NOT NULL DEFAULT 0,
    active                BOOLEAN      NOT NULL DEFAULT TRUE,
    from_booklet          BOOLEAN      NOT NULL DEFAULT FALSE,
    section_waiver        BOOLEAN      NOT NULL DEFAULT FALSE,
    booklet_code          VARCHAR(80)  NULL,
    test_data             BOOLEAN      NOT NULL DEFAULT FALSE,
    production_source_id  BIGINT       NULL,
    created_at            TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at            TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    CONSTRAINT fk_training_comp_unit FOREIGN KEY (unit_id) REFERENCES units (id) ON DELETE CASCADE,
    CONSTRAINT fk_training_comp_source FOREIGN KEY (production_source_id) REFERENCES training_competencies (id) ON DELETE SET NULL
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE INDEX idx_training_comp_unit ON training_competencies (unit_id, level, sort_order);
CREATE UNIQUE INDEX uk_training_comp_booklet ON training_competencies (unit_id, booklet_code, test_data);

CREATE TABLE training_achievements (
    id                    BIGINT AUTO_INCREMENT PRIMARY KEY,
    unit_id               BIGINT       NOT NULL,
    person_id             BIGINT       NOT NULL,
    competency_id         BIGINT       NOT NULL,
    trainer_name          VARCHAR(255) NOT NULL,
    trainer_person_id     BIGINT       NULL,
    achieved_on           DATE         NOT NULL,
    attendance_report_id  BIGINT       NULL,
    created_by_user_id    BIGINT       NULL,
    test_data             BOOLEAN      NOT NULL DEFAULT FALSE,
    created_at            TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at            TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    CONSTRAINT fk_training_ach_unit FOREIGN KEY (unit_id) REFERENCES units (id) ON DELETE CASCADE,
    CONSTRAINT fk_training_ach_person FOREIGN KEY (person_id) REFERENCES persons (id) ON DELETE CASCADE,
    CONSTRAINT fk_training_ach_comp FOREIGN KEY (competency_id) REFERENCES training_competencies (id) ON DELETE CASCADE,
    CONSTRAINT fk_training_ach_trainer FOREIGN KEY (trainer_person_id) REFERENCES persons (id) ON DELETE SET NULL,
    CONSTRAINT fk_training_ach_report FOREIGN KEY (attendance_report_id) REFERENCES attendance_reports (id) ON DELETE SET NULL,
    CONSTRAINT fk_training_ach_user FOREIGN KEY (created_by_user_id) REFERENCES users (id) ON DELETE SET NULL,
    CONSTRAINT uk_training_ach_person_comp UNIQUE (person_id, competency_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE INDEX idx_training_ach_person ON training_achievements (person_id);

CREATE TABLE training_award_decisions (
    id          BIGINT AUTO_INCREMENT PRIMARY KEY,
    person_id   BIGINT      NOT NULL,
    level       VARCHAR(8)  NOT NULL,
    created_at  TIMESTAMP   NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT fk_training_award_person FOREIGN KEY (person_id) REFERENCES persons (id) ON DELETE CASCADE,
    CONSTRAINT uk_training_award_person_level UNIQUE (person_id, level)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE unit_training_settings (
    id             BIGINT AUTO_INCREMENT PRIMARY KEY,
    unit_id        BIGINT NOT NULL,
    tm1_course_id  BIGINT NULL,
    tm2_course_id  BIGINT NULL,
    CONSTRAINT fk_training_settings_unit FOREIGN KEY (unit_id) REFERENCES units (id) ON DELETE CASCADE,
    CONSTRAINT fk_training_settings_tm1 FOREIGN KEY (tm1_course_id) REFERENCES courses (id) ON DELETE SET NULL,
    CONSTRAINT fk_training_settings_tm2 FOREIGN KEY (tm2_course_id) REFERENCES courses (id) ON DELETE SET NULL,
    CONSTRAINT uk_training_settings_unit UNIQUE (unit_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

ALTER TABLE person_course_completions
    ADD COLUMN training_awarded_level VARCHAR(8) NULL AFTER completed_on;
