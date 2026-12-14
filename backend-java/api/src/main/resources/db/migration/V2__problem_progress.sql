-- Question tracker: each user's progress on sheet problems (by LeetCode slug).
create table problem_progress (
    user_id       uuid         not null references users (id) on delete cascade,
    problem       varchar(120) not null,               -- LeetCode slug, e.g. two-sum
    solved_at     timestamp with time zone,            -- null: not solved
    solved_source varchar(20),                         -- manual | leetcode
    revisit       boolean      not null default false, -- starred for revision
    note          varchar(2000),
    code          text,                                -- the user's saved solution
    updated_at    timestamp with time zone not null,
    primary key (user_id, problem)
);
