create table accounts (
    id uuid primary key,
    email varchar(254) not null unique,
    name varchar(80) not null,
    password_hash varchar(255) not null,
    role varchar(20) not null check (role in ('PARTICIPANT', 'CREATOR', 'TEACHER'))
);

create table quizzes (
    id uuid primary key,
    owner_id uuid not null references accounts,
    share_code varchar(16) not null unique,
    draft text not null,
    published_id uuid,
    updated_at timestamptz not null
);

create table quiz_versions (
    id uuid primary key,
    quiz_id uuid not null references quizzes,
    title varchar(120) not null,
    subject varchar(80) not null,
    difficulty varchar(16) not null check (difficulty in ('EASY', 'MEDIUM', 'HARD')),
    visibility varchar(16) not null check (visibility in ('PUBLIC', 'PRIVATE')),
    content text not null,
    published_at timestamptz not null,
    unique (quiz_id, id)
);
alter table quizzes add constraint quizzes_published_version
    foreign key (id, published_id) references quiz_versions (quiz_id, id);
create index quizzes_owner on quizzes (owner_id, updated_at);

create table study_groups (
    id uuid primary key,
    teacher_id uuid not null references accounts,
    name varchar(100) not null
);
create index study_groups_teacher on study_groups (teacher_id);

create table group_members (
    group_id uuid not null references study_groups,
    member_id uuid not null references accounts,
    primary key (group_id, member_id)
);
create index group_members_account on group_members (member_id);

create table assignments (
    id uuid primary key,
    group_id uuid not null references study_groups,
    version_id uuid not null references quiz_versions,
    unique (group_id, version_id),
    unique (id, version_id)
);

create table attempts (
    id uuid primary key,
    quiz_id uuid not null references quizzes,
    version_id uuid not null references quiz_versions,
    owner_id uuid not null references accounts,
    participant_id uuid not null references accounts,
    assignment_id uuid references assignments,
    started_at timestamptz not null,
    deadline timestamptz not null,
    submitted_at timestamptz,
    responses text not null,
    foreign key (quiz_id, version_id) references quiz_versions (quiz_id, id),
    foreign key (assignment_id, version_id) references assignments (id, version_id)
);
create index attempts_participant on attempts (participant_id, quiz_id, assignment_id);
create index attempts_owner on attempts (owner_id, submitted_at);
create index attempts_assignment on attempts (assignment_id, submitted_at);
create index attempts_popularity on attempts (quiz_id) where submitted_at is not null;
create index attempts_expiry on attempts (deadline) where submitted_at is null;

create table live_rooms (
    id uuid primary key,
    host_id uuid not null references accounts,
    version_id uuid not null references quiz_versions,
    code varchar(8) not null unique,
    state varchar(16) not null check (state in ('LOBBY', 'ACTIVE', 'REVEAL', 'FINISHED', 'CANCELLED')),
    question_index integer not null,
    question_seconds integer not null,
    question_started timestamptz,
    deadline timestamptz,
    created_at timestamptz not null,
    revision bigint not null
);
create index live_rooms_host on live_rooms (host_id, created_at);
create index live_rooms_expiry on live_rooms (deadline) where state = 'ACTIVE';

create table live_players (
    id uuid primary key,
    room_id uuid not null references live_rooms,
    account_id uuid not null references accounts,
    name varchar(80) not null,
    unique (room_id, account_id),
    unique (room_id, id)
);
create index live_players_account on live_players (account_id);

create table live_answers (
    id uuid primary key,
    room_id uuid not null references live_rooms,
    player_id uuid not null references live_players,
    question_index integer not null,
    points integer not null check (points between 0 and 1000),
    unique (player_id, question_index),
    foreign key (room_id, player_id) references live_players (room_id, id)
);
create index live_answers_room on live_answers (room_id, question_index);
