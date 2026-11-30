# race-results-api

[![CI](https://github.com/DujoBenja/race-results-api/actions/workflows/ci.yml/badge.svg)](https://github.com/DujoBenja/race-results-api/actions/workflows/ci.yml)

A read-only HTTP API over horse-racing results for the UK and Ireland: races and their
results, horses with their pedigrees, and statistics on how each sire's progeny run.
Written in Scala 3 with ZIO, zio-http, doobie and PostgreSQL.

It ships with a synthetic two-season dataset, so it runs end to end without any outside
data.

## Try it

You need JDK 17 or newer and [sbt](https://www.scala-sbt.org/).

```bash
sbt dev
```

This starts a throwaway PostgreSQL inside the JVM, applies the migrations, loads 1,115
races with 10,585 runs, and serves the API on port 8080. There is no Docker to start and
no database to install.

```bash
curl 'localhost:8080/sires?raceType=flat&limit=1'
```

```json
[
  {
    "sire": { "id": 25, "name": "Noble Nectar" },
    "stats": {
      "runners": 15, "winners": 9, "runs": 159, "wins": 32, "placed": 65,
      "strikeRate": 0.2013, "winnersToRunners": 0.6000
    }
  }
]
```

`/sires/25/progeny-stats?raceType=flat` splits the same runs by distance:

| Band | Runs | Wins | Strike rate |
|---|---|---|---|
| Sprint, 5f to 6f | 42 | 6 | 14.3% |
| Mile, 7f to 1m 1f | 35 | 7 | 20.0% |
| Middle, 1m 2f to 1m 5f | 51 | 13 | 25.5% |
| Staying, 1m 6f and further | 31 | 6 | 19.4% |

The generator gave this stallion a preference for middle distances, which most of his
foals inherit, and then threw that information away. The API never sees it, yet the
statistics show it again. [A test](src/test/scala/racing/IntegrationSpec.scala) checks
that pattern across all 26 stallions. In this dataset their progeny win 14.0% of Flat runs
in the sire's preferred band and 7.9% outside it, and 24 of the 26 show it individually.

Interactive documentation (Swagger UI, loaded from a CDN) is at
<http://localhost:8080/docs>, and the OpenAPI document at `/openapi.json`.

## Endpoints

| Request | Returns |
|---|---|
| `GET /races?from=&to=&course=&limit=&after=` | Races, newest first, one page at a time |
| `GET /races/{id}` | One race with its full result |
| `GET /horses?name=&limit=` | Horses whose name starts with the given text |
| `GET /horses/{id}` | A horse with its sire, dam, damsire and career record |
| `GET /horses/{id}/form?limit=` | A horse's runs, most recent first |
| `GET /sires?minRuns=&raceType=&limit=` | Sires ranked by the strike rate of their progeny |
| `GET /sires/{id}/progeny-stats?raceType=` | A sire's progeny record, overall and by distance band |
| `GET /health` | Whether the service can reach its database |

Errors are JSON with a `message`: 400 for an invalid request, 404 for an unknown id.

## Design notes

**The contract is a value.** [`Endpoints.scala`](src/main/scala/racing/api/Endpoints.scala)
declares every path, parameter, response and error as a typed value. The handlers must
match those types to compile, and the OpenAPI document is generated from the same
definitions, so the documentation cannot drift from the behaviour.

**Statistics are computed in SQL, in one pass.** Progeny records use
`count(*) filter (where ...)` and `count(distinct ...)`, and `GROUPING SETS` returns one
row per distance band plus an overall row from a single scan. The overall row is not the
sum of the bands, because one horse can run in several of them. The band boundaries live
in one place, the [`DistanceBand`](src/main/scala/racing/domain/Distance.scala) enum. The
SQL `CASE` expression is generated from it, and a test checks that SQL and Scala agree at
every boundary.

**Pagination follows the index.** The race listing is paged by key, not by offset: the
cursor is the `(date, off time, id)` of the last race returned, and the next page is
`where (race_date, off_time, id) < (?, ?, ?)`. That matches the listing index, so page 500
costs the same as page 1 and stays correct while new results arrive. A test reads the
query plan and fails if the listing ever sorts or scans the table.

**The database guards its own rules.** A runner has a finishing position exactly when it
finished. A horse cannot be its own parent. Courses, horses and races carry unique natural
keys, which is what an importer needs to load results idempotently.

**Failures are split by whose fault they are.** An invalid parameter or an unknown id is
an expected outcome: a typed error value that becomes a 400 or 404 with a JSON body. A
failing database call is a defect on the server's side and becomes a 500. Handlers never
catch what they cannot handle.

**Tests run against a real PostgreSQL.** The repositories, the schema constraints and the
HTTP layer are tested on a PostgreSQL server started inside the test JVM, so `sbt test`
needs no Docker and no setup. Those tests use a small hand-written fixture whose statistics
can be worked out on paper. Cursors and distances have property-based tests.

**Sample data is reproducible.** The same seed always produces the same dataset, whether
it is loaded by `sbt dev` on macOS or by the Docker image on Linux.

## Data model

```mermaid
erDiagram
    COURSES ||--o{ RACES : hosts
    RACES ||--|{ RUNNERS : "is contested by"
    HORSES ||--o{ RUNNERS : "runs as"
    HORSES |o--o{ HORSES : "is sire or dam of"

    COURSES {
        bigint id PK
        text name UK
        text country
    }
    HORSES {
        bigint id PK
        text name
        smallint foaled
        text sex
        bigint sire_id FK
        bigint dam_id FK
    }
    RACES {
        bigint id PK
        bigint course_id FK
        date race_date
        time off_time
        text race_type
        integer distance_yards
        text going
    }
    RUNNERS {
        bigint race_id PK
        bigint horse_id PK
        smallint finish_position
        text outcome
        numeric starting_price
    }
```

The schema is one Flyway migration:
[`V1__race_results_schema.sql`](src/main/resources/db/migration/V1__race_results_schema.sql).

## Layout

```
src/main/scala/racing/
  domain/     pure model: ids, distances and bands, cursors, the read models
  db/         doobie queries, column mappings, connection pool, migrations
  api/        endpoint declarations, handlers, JSON schemas
  sample/     the synthetic dataset and its loader
  config/     settings read from environment variables
  App.scala   what the service does: migrate, serve, seed
  Main.scala  wiring for production
src/test/scala/racing/
  domain/, sample/      unit and property tests
  IntegrationSpec.scala repositories and HTTP against PostgreSQL
  support/              the embedded database and the fixture
  dev/DevServer.scala   the `sbt dev` entry point
```

## Running with Docker

```bash
docker compose up --build
```

```bash
docker compose run --rm api seed
```

The first command starts PostgreSQL and the API, which applies its migrations on startup.
The second loads the sample dataset; it does nothing if the database already holds races.

| Variable | Default | Meaning |
|---|---|---|
| `HTTP_PORT` | `8080` | Port the API listens on |
| `DATABASE_URL` | `jdbc:postgresql://localhost:5432/racing` | JDBC URL |
| `DATABASE_USER` | `racing` | Database user |
| `DATABASE_PASSWORD` | `racing` | Database password |
| `DATABASE_POOL_SIZE` | `8` | Maximum connections in the pool |

## Development

| Command | What it does |
|---|---|
| `sbt dev` | Run the service with an in-process database and sample data |
| `sbt test` | Run all tests |
| `sbt check` | Check formatting, then run all tests; this is what CI runs |
| `sbt scalafmtAll` | Format the code |

## Scope and limits

- The API only reads. Importing results is a separate job, and the unique keys in the
  schema are there for it.
- All data is synthetic. Courses and horse names are invented, and any resemblance to real
  horses is coincidental.
- "Placed" means finished in the first three, a simplification of each-way place terms.
- In a dead heat, the race listing names one of the winners; the full result lists both.
- There is no authentication and no rate limiting.

## Licence

[MIT](LICENSE).
