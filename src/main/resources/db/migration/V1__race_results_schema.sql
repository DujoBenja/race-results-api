-- Race results for UK and Irish racing.
--
-- Natural keys are declared as unique constraints so an importer can upsert on them:
-- a course by name, a horse by (name, year foaled), a race by (course, date, off time).

create table courses (
  id      bigint generated always as identity primary key,
  name    text not null unique,
  country text not null check (country in ('GB', 'IRE'))
);

-- Sires and dams are horses too, so a pedigree is a self-reference.
create table horses (
  id      bigint generated always as identity primary key,
  name    text not null,
  foaled  smallint not null check (foaled between 1950 and 2100),
  sex     text not null check (sex in ('colt', 'filly', 'gelding', 'horse', 'mare')),
  sire_id bigint references horses (id),
  dam_id  bigint references horses (id),
  unique (name, foaled),
  check (sire_id is distinct from id and dam_id is distinct from id)
);

-- Progeny lookups: "all horses by this sire" and "all horses out of this dam".
create index horses_sire_id_idx on horses (sire_id);
create index horses_dam_id_idx on horses (dam_id);

-- Case-insensitive prefix search on the name. text_pattern_ops lets LIKE 'abc%' use the index
-- whatever the database collation is.
create index horses_name_prefix_idx on horses (lower(name) text_pattern_ops);

create table races (
  id             bigint generated always as identity primary key,
  course_id      bigint not null references courses (id),
  race_date      date not null,
  off_time       time not null,
  name           text not null,
  race_type      text not null check (race_type in ('flat', 'hurdle', 'chase')),
  surface        text not null check (surface in ('turf', 'all_weather')),
  distance_yards integer not null check (distance_yards > 0),
  going          text not null check (going in (
                   'firm', 'good_to_firm', 'good', 'good_to_soft', 'soft', 'heavy',
                   'standard', 'standard_to_slow')),
  unique (course_id, race_date, off_time)
);

-- The listing order, newest first. It also serves keyset pagination on the same three columns.
create index races_listing_idx on races (race_date desc, off_time desc, id desc);

create table runners (
  race_id         bigint not null references races (id) on delete cascade,
  horse_id        bigint not null references horses (id),
  finish_position smallint check (finish_position >= 1),
  outcome         text not null check (outcome in ('finished', 'pulled_up', 'fell', 'unseated_rider')),
  starting_price  numeric(7, 2) not null check (starting_price > 1), -- decimal odds
  weight_lbs      smallint not null check (weight_lbs between 90 and 200),
  primary key (race_id, horse_id),
  -- A runner has a finishing position exactly when it finished.
  check ((outcome = 'finished') = (finish_position is not null))
);

-- A horse's form: all of its runs.
create index runners_horse_id_idx on runners (horse_id);
