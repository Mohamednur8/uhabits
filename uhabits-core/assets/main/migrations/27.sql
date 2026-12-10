alter table Habits add column modified_at integer not null default 0;
alter table Repetitions add column modified_at integer not null default 0;
create table if not exists DeletedHabits (uuid text primary key, deleted_at integer not null);
