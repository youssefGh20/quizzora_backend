do $$
declare
    fk record;
begin
    for fk in
        select c.conrelid::regclass as table_name, c.conname as constraint_name
        from pg_constraint c
        where c.contype = 'f'
          and (
              (c.conrelid = 'quizzes'::regclass and c.confrelid = 'quiz_versions'::regclass)
              or (c.conrelid = 'quiz_versions'::regclass and c.confrelid = 'quizzes'::regclass)
              or (c.conrelid = 'assignments'::regclass and c.confrelid = 'quiz_versions'::regclass)
              or (c.conrelid = 'attempts'::regclass and c.confrelid in (
                  'quizzes'::regclass,
                  'quiz_versions'::regclass,
                  'assignments'::regclass
              ))
              or (c.conrelid = 'live_rooms'::regclass and c.confrelid = 'quiz_versions'::regclass)
              or (c.conrelid = 'live_players'::regclass and c.confrelid = 'live_rooms'::regclass)
              or (c.conrelid = 'live_answers'::regclass and c.confrelid in (
                  'live_rooms'::regclass,
                  'live_players'::regclass
              ))
              or (c.conrelid = 'question_proposals'::regclass and c.confrelid = 'quizzes'::regclass)
          )
    loop
        execute format('alter table %s drop constraint %I', fk.table_name, fk.constraint_name);
    end loop;
end $$;

alter table quizzes
    add constraint quizzes_published_version
    foreign key (id, published_id) references quiz_versions (quiz_id, id)
    deferrable initially deferred;

alter table quiz_versions
    add constraint quiz_versions_quiz_id_fkey
    foreign key (quiz_id) references quizzes (id) on delete cascade;

alter table assignments
    add constraint assignments_version_id_fkey
    foreign key (version_id) references quiz_versions (id) on delete cascade;

alter table attempts
    add constraint attempts_quiz_id_fkey
    foreign key (quiz_id) references quizzes (id) on delete cascade;

alter table attempts
    add constraint attempts_version_id_fkey
    foreign key (version_id) references quiz_versions (id) on delete cascade;

alter table attempts
    add constraint attempts_assignment_id_fkey
    foreign key (assignment_id) references assignments (id) on delete cascade;

alter table attempts
    add constraint attempts_quiz_id_version_id_fkey
    foreign key (quiz_id, version_id) references quiz_versions (quiz_id, id) on delete cascade;

alter table attempts
    add constraint attempts_assignment_id_version_id_fkey
    foreign key (assignment_id, version_id) references assignments (id, version_id) on delete cascade;

alter table live_rooms
    add constraint live_rooms_version_id_fkey
    foreign key (version_id) references quiz_versions (id) on delete cascade;

alter table live_players
    add constraint live_players_room_id_fkey
    foreign key (room_id) references live_rooms (id) on delete cascade;

alter table live_answers
    add constraint live_answers_room_id_fkey
    foreign key (room_id) references live_rooms (id) on delete cascade;

alter table live_answers
    add constraint live_answers_player_id_fkey
    foreign key (player_id) references live_players (id) on delete cascade;

alter table live_answers
    add constraint live_answers_room_id_player_id_fkey
    foreign key (room_id, player_id) references live_players (room_id, id) on delete cascade;

alter table question_proposals
    add constraint question_proposals_quiz_id_fkey
    foreign key (quiz_id) references quizzes (id) on delete cascade;
