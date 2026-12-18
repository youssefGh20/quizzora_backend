create table question_proposals (
    id uuid primary key,
    owner_id uuid not null references accounts,
    source varchar(20) not null check (source in ('EXCEL', 'AI_THEME', 'AI_PDF')),
    reference varchar(200) not null,
    question_count integer not null check (question_count between 1 and 100),
    expires_at timestamptz not null,
    approved_at timestamptz,
    quiz_id uuid references quizzes,
    check ((approved_at is null) = (quiz_id is null))
);
create index question_proposals_expiry on question_proposals (expires_at) where approved_at is null;
