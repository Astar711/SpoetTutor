-- Stable keyset order within a pupil or instructor and for a single task state.
ALTER TABLE teaching_assignment
    ADD INDEX ix_assignment_child (child,id),
    ADD INDEX ix_assignment_teacher (teacher,id),
    ADD INDEX ix_assignment_state (state,id);
ALTER TABLE teaching_standard ADD INDEX ix_standard_season (season,id);
ALTER TABLE teaching_record
    ADD INDEX ix_growth_child (child,id),
    ADD INDEX ix_growth_kind (kind,id),
    ADD INDEX ix_growth_previous (child,kind,standard_id,title,unit,id);
