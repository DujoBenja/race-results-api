package racing

import io.zonky.test.db.postgres.embedded.EmbeddedPostgres
import racing.api.{Api, ApiError}
import racing.api.JsonSchemas.{Health, given}
import racing.db.*
import racing.domain.*
import racing.sample.{SampleData, Seeder}
import racing.support.{Fixture, TestDatabase}
import zio.*
import zio.http.*
import zio.schema.Schema
import zio.schema.codec.JsonCodec
import zio.test.*

import java.time.LocalDate

/** Repositories and HTTP endpoints, exercised against a real PostgreSQL. */
object IntegrationSpec extends ZIOSpecDefault:

  private type Repositories = RaceRepository & HorseRepository & SireRepository
  private type FixtureEnv   = App.Db & Fixture & Repositories

  private val repositories = RaceRepository.live ++ HorseRepository.live ++ SireRepository.live

  private val fixtureEnv: ZLayer[EmbeddedPostgres, Throwable, FixtureEnv] =
    TestDatabase.database("fixture") >+> Fixture.layer >+> repositories

  // --- helpers ---------------------------------------------------------------------------------

  private def get(path: String): ZIO[Api.Env, Nothing, Response] =
    ZIO.scoped(Api.routes.runZIO(Request.get(URL.decode(path).toOption.get)))

  private def as[A: Schema](response: Response): Task[A] =
    response.body.asChunk.flatMap { bytes =>
      ZIO
        .fromEither(JsonCodec.schemaBasedBinaryCodec[A].decode(bytes))
        .mapError(e => RuntimeException(e.message))
    }

  private def names(races: List[RaceSummary]): List[String] = races.map(_.name)

  private val noFilter = RaceFilter(None, None, None)

  // --- repositories ----------------------------------------------------------------------------

  private val raceRepository = suite("RaceRepository")(
    test("lists races newest first, later off time first within a day") {
      for races <- ZIO.serviceWithZIO[RaceRepository](_.list(noFilter, 10, None))
      yield assertTrue(
        names(races) == List(
          "Members' Handicap",
          "Harvest Stakes",
          "Midsummer Handicap",
          "Spring Handicap",
          "Spring Maiden Stakes",
        )
      )
    },
    test("reports the field size and the winner of each race") {
      for races <- ZIO.serviceWithZIO[RaceRepository](_.list(noFilter, 10, None))
      yield assertTrue(
        races.map(_.runners) == List(4, 2, 3, 2, 4),
        races.flatMap(_.winner).map(_.name) ==
          List("Copper Coin", "Embassy Row", "Copper Coin", "100% Proof", "Ember Dawn"),
      )
    },
    test("continues after a cursor without repeating or skipping a race") {
      for
        repo   <- ZIO.service[RaceRepository]
        first  <- repo.list(noFilter, 2, None)
        second <- repo.list(noFilter, 2, Some(RaceCursor.of(first.last)))
        third  <- repo.list(noFilter, 2, Some(RaceCursor.of(second.last)))
      yield assertTrue(
        names(first) == List("Members' Handicap", "Harvest Stakes"),
        names(second) == List("Midsummer Handicap", "Spring Handicap"),
        names(third) == List("Spring Maiden Stakes"),
      )
    },
    test("filters by date range and by course") {
      for
        repo    <- ZIO.service[RaceRepository]
        fixture <- ZIO.service[Fixture]
        day = LocalDate.of(2025, 5, 10)
        onTheDay   <- repo.list(RaceFilter(Some(day), Some(day), None), 10, None)
        kilbrennan <- repo.list(RaceFilter(None, None, Some(fixture.course("Kilbrennan"))), 10, None)
      yield assertTrue(
        names(onTheDay) == List("Spring Handicap", "Spring Maiden Stakes"),
        names(kilbrennan) == List("Harvest Stakes", "Midsummer Handicap"),
      )
    },
    test("returns a result with finishers in order and non-finishers last") {
      for
        fixture <- ZIO.service[Fixture]
        detail  <- ZIO.serviceWithZIO[RaceRepository](_.find(fixture.race("mile"))).some
      yield assertTrue(
        detail.race.distance.text == "1m",
        detail.race.going == Going.GoodToFirm,
        detail.race.course == CourseRef(fixture.course("Kilbrennan"), "Kilbrennan", Country.IRE),
        detail.result.map(r => (r.horse.name, r.position, r.outcome)) == List(
          ("Copper Coin", Some(1), Outcome.Finished),
          ("Ember Dawn", Some(2), Outcome.Finished),
          ("Ember Flight", None, Outcome.PulledUp),
        ),
        detail.result.map(_.age) == List(5, 5, 5),
        detail.result.head.startingPrice == BigDecimal("4.00"),
      )
    },
    test("finds nothing for an unknown race id") {
      for missing <- ZIO.serviceWithZIO[RaceRepository](_.find(RaceId(987654321)))
      yield assertTrue(missing.isEmpty)
    },
  )

  private val horseRepository = suite("HorseRepository")(
    test("searches by name prefix, ignoring case") {
      for
        repo  <- ZIO.service[HorseRepository]
        ember <- repo.search("ember", 10)
        emb   <- repo.search("EMB", 10)
        two   <- repo.search("emb", 2)
      yield assertTrue(
        ember.map(_.name) == List("Ember Dawn", "Ember Flight"),
        emb.map(_.name) == List("Embassy Row", "Ember Dawn", "Ember Flight"),
        two.size == 2,
      )
    },
    test("treats % and _ in the search text as ordinary characters") {
      for
        repo       <- ZIO.service[HorseRepository]
        percent    <- repo.search("100%", 10)
        underscore <- repo.search("100_", 10)
      yield assertTrue(percent.map(_.name) == List("100% Proof"), underscore.isEmpty)
    },
    test("builds a profile with sire, dam, damsire and career record") {
      for
        fixture <- ZIO.service[Fixture]
        profile <- ZIO.serviceWithZIO[HorseRepository](_.profile(fixture.horse("Ember Dawn"))).some
      yield assertTrue(
        profile.sex == Sex.Filly,
        profile.foaled == 2020,
        profile.sire.map(_.name) == Some("Northern Ember"),
        profile.dam.map(_.name) == Some("Quiet Meadow"),
        profile.damsire.map(_.name) == Some("Old Admiral"),
        profile.career == CareerSummary(
          runs = 2,
          wins = 1,
          placed = 2,
          strikeRate = Some(BigDecimal("0.5000"))
        ),
      )
    },
    test("gives a horse that never ran an empty record and no strike rate") {
      for
        fixture <- ZIO.service[Fixture]
        profile <- ZIO.serviceWithZIO[HorseRepository](_.profile(fixture.horse("Old Admiral"))).some
      yield assertTrue(
        profile.sire.isEmpty,
        profile.dam.isEmpty,
        profile.damsire.isEmpty,
        profile.career == CareerSummary(0, 0, 0, None),
      )
    },
    test("lists form most recent first with the size of each field") {
      for
        fixture <- ZIO.service[Fixture]
        repo    <- ZIO.service[HorseRepository]
        form    <- repo.form(fixture.horse("Ember Flight"), 10).some
        recent  <- repo.form(fixture.horse("Ember Flight"), 2).some
      yield assertTrue(
        form.map(line => (line.course, line.distance.text, line.position, line.runners)) == List(
          ("Ashcombe Downs", "5f", Some(4), 4),
          ("Kilbrennan", "1m 6f", Some(2), 2),
          ("Kilbrennan", "1m", None, 3),
          ("Ashcombe Downs", "6f", Some(3), 4),
        ),
        form(2).outcome == Outcome.PulledUp,
        recent == form.take(2),
      )
    },
    test("tells an unknown horse apart from a horse without runs") {
      for
        fixture <- ZIO.service[Fixture]
        repo    <- ZIO.service[HorseRepository]
        unknown <- repo.form(HorseId(987654321), 10)
        unraced <- repo.form(fixture.horse("Misty Isle"), 10)
      yield assertTrue(unknown.isEmpty, unraced == Some(Nil))
    },
  )

  private val sireRepository = suite("SireRepository")(
    test("counts a sire's progeny overall: distinct horses and individual runs") {
      for
        fixture <- ZIO.service[Fixture]
        stats   <- ZIO
          .serviceWithZIO[SireRepository](_.progenyStats(fixture.horse("Northern Ember"), None))
          .some
      yield assertTrue(
        stats.sire.name == "Northern Ember",
        stats.overall == ProgenyStats.of(runners = 3, winners = 2, runs = 8, wins = 2, placed = 5),
        stats.overall.strikeRate == Some(BigDecimal("0.2500")),
        stats.overall.winnersToRunners == Some(BigDecimal("0.6667")),
      )
    },
    test("splits the same runs by distance band and lists every band") {
      for
        fixture <- ZIO.service[Fixture]
        stats   <- ZIO
          .serviceWithZIO[SireRepository](_.progenyStats(fixture.horse("Northern Ember"), None))
          .some
      yield assertTrue(
        stats.byDistance == List(
          BandStats(
            DistanceBand.Sprint,
            ProgenyStats.of(runners = 3, winners = 1, runs = 4, wins = 1, placed = 2)
          ),
          BandStats(
            DistanceBand.Mile,
            ProgenyStats.of(runners = 2, winners = 0, runs = 2, wins = 0, placed = 1)
          ),
          BandStats(DistanceBand.Middle, ProgenyStats.empty),
          BandStats(
            DistanceBand.Staying,
            ProgenyStats.of(runners = 2, winners = 1, runs = 2, wins = 1, placed = 2)
          ),
        ),
        // Distinct runners overlap between bands, which is why the overall row is computed separately.
        stats.byDistance.map(_.stats.runners).sum > stats.overall.runners,
        stats.byDistance.map(_.stats.runs).sum == stats.overall.runs,
      )
    },
    test("returns zeros for a horse without progeny and nothing for an unknown horse") {
      for
        fixture <- ZIO.service[Fixture]
        repo    <- ZIO.service[SireRepository]
        mare    <- repo.progenyStats(fixture.horse("Misty Isle"), None).some
        unknown <- repo.progenyStats(HorseId(987654321), None)
      yield assertTrue(
        mare.overall == ProgenyStats.empty,
        mare.byDistance.map(_.band) == DistanceBand.ascending,
        unknown.isEmpty,
      )
    },
    test("ranks sires by strike rate and applies the minimum number of runs") {
      for
        repo    <- ZIO.service[SireRepository]
        all     <- repo.leaderboard(minRuns = 1, limit = 10, raceType = None)
        proven  <- repo.leaderboard(minRuns = 5, limit = 10, raceType = None)
        topOnly <- repo.leaderboard(minRuns = 1, limit = 1, raceType = None)
      yield assertTrue(
        all.map(_.sire.name) == List("Copper Legend", "Northern Ember"),
        all.head.stats == ProgenyStats.of(runners = 1, winners = 1, runs = 3, wins = 2, placed = 3),
        proven.map(_.sire.name) == List("Northern Ember"),
        topOnly.map(_.sire.name) == List("Copper Legend"),
      )
    },
    test("counts only races of the requested type") {
      for
        fixture <- ZIO.service[Fixture]
        repo    <- ZIO.service[SireRepository]
        ember = fixture.horse("Northern Ember")
        all     <- repo.progenyStats(ember, None).some
        flat    <- repo.progenyStats(ember, Some(RaceType.Flat)).some
        hurdles <- repo.progenyStats(ember, Some(RaceType.Hurdle)).some
        ranking <- repo.leaderboard(minRuns = 1, limit = 10, raceType = Some(RaceType.Chase))
      yield assertTrue(
        flat == all, // every race in the fixture is on the Flat
        hurdles.overall == ProgenyStats.empty,
        hurdles.byDistance.forall(_.stats == ProgenyStats.empty),
        ranking.isEmpty,
      )
    },
    test("groups distances in SQL exactly as DistanceBand does in Scala") {
      import doobie.implicits.*
      import racing.db.Mappings.given
      import zio.interop.catz.*
      val yards = List(1, 1100, 1429, 1430, 1760, 2089, 2090, 2640, 2969, 2970, 5720)
      ZIO
        .serviceWithZIO[Database.Xa] { xa =>
          ZIO.foreach(yards) { y =>
            (fr"select" ++ SireRepository.bandOf(fr"$y::int")).query[DistanceBand].unique.transact(xa)
          }
        }
        .map(fromSql => assertTrue(fromSql == yards.map(DistanceBand.of)))
    },
  )

  // --- schema ----------------------------------------------------------------------------------

  /** Runs a statement that should be rejected and returns the SQLSTATE; whatever happens is rolled back. */
  private def rejected(statement: doobie.ConnectionIO[Int]): RIO[Database.Xa, Option[String]] =
    import doobie.implicits.*
    import zio.interop.catz.*
    ZIO.serviceWithZIO[Database.Xa] { xa =>
      val alwaysRollBack = doobie.Transactor.after.set(xa, doobie.HC.rollback)
      statement.attemptSqlState.transact(alwaysRollBack).map(_.left.toOption.map(_.value))
    }

  private val schema = suite("schema")(
    test("refuses a finishing position for a runner that did not finish, and the reverse") {
      import doobie.implicits.*
      for
        fixture <- ZIO.service[Fixture]
        race  = fixture.race("sameDay").value
        horse = fixture.horse("Old Admiral").value
        fell <- rejected(
          sql"""insert into runners (race_id, horse_id, finish_position, outcome, starting_price, weight_lbs)
                                  values ($race, $horse, 2, 'fell', 5.0, 126)""".update.run
        )
        noPlace <- rejected(
          sql"""insert into runners (race_id, horse_id, finish_position, outcome, starting_price, weight_lbs)
                                  values ($race, $horse, null, 'finished', 5.0, 126)""".update.run
        )
      yield assertTrue(fell == Some("23514"), noPlace == Some("23514")) // check_violation
    },
    test("refuses a horse as its own sire") {
      import doobie.implicits.*
      for
        fixture <- ZIO.service[Fixture]
        horse = fixture.horse("Old Admiral").value
        result <- rejected(sql"update horses set sire_id = id where id = $horse".update.run)
      yield assertTrue(result == Some("23514"))
    },
    test("refuses a second race at the same course, date and off time") {
      import doobie.implicits.*
      for
        fixture <- ZIO.service[Fixture]
        course = fixture.course("Ashcombe Downs").value
        result <- rejected(
          sql"""insert into races (course_id, race_date, off_time, name, race_type, surface, distance_yards, going)
                                  values ($course, '2025-05-10', '14:00', 'Duplicate', 'flat', 'turf', 1320, 'good')""".update.run
        )
      yield assertTrue(result == Some("23505")) // unique_violation
    },
  )

  // --- HTTP API --------------------------------------------------------------------------------

  private val httpApi = suite("HTTP API")(
    test("GET /health reports that the database is reachable") {
      for
        response <- get("/health")
        body     <- as[Health](response)
      yield assertTrue(response.status == Status.Ok, body == Health("ok", "up"))
    },
    test("GET /races pages through the listing with the `next` cursor") {
      for
        first  <- get("/races?limit=2").flatMap(as[RacePage])
        second <- get(s"/races?limit=2&after=${first.next.get}").flatMap(as[RacePage])
        third  <- get(s"/races?limit=2&after=${second.next.get}").flatMap(as[RacePage])
      yield assertTrue(
        names(first.items ++ second.items ++ third.items) == List(
          "Members' Handicap",
          "Harvest Stakes",
          "Midsummer Handicap",
          "Spring Handicap",
          "Spring Maiden Stakes",
        ),
        third.next.isEmpty,
      )
    },
    test("GET /races applies the date and course filters") {
      for
        fixture <- ZIO.service[Fixture]
        course = fixture.course("Kilbrennan").value
        page <- get(s"/races?from=2025-07-01&to=2025-12-31&course=$course").flatMap(as[RacePage])
      yield assertTrue(names(page.items) == List("Harvest Stakes"), page.next.isEmpty)
    },
    test("GET /races rejects a bad limit, a bad cursor and a reversed date range") {
      for
        limit  <- get("/races?limit=0")
        cursor <- get("/races?after=not-a-cursor")
        range  <- get("/races?from=2025-06-01&to=2025-05-01")
        reason <- as[ApiError.BadRequest](limit)
      yield assertTrue(
        limit.status == Status.BadRequest,
        cursor.status == Status.BadRequest,
        range.status == Status.BadRequest,
        reason.message == "limit must be between 1 and 100, got 0",
      )
    },
    test("answers a missing or mistyped parameter with the same JSON error as any other 400") {
      for
        limit   <- get("/races?limit=ten")
        date    <- get("/races?from=yesterday")
        missing <- get("/horses")
        reasons <- ZIO.foreach(List(limit, date, missing))(as[ApiError.BadRequest])
      yield assertTrue(
        List(limit, date, missing).forall(_.status == Status.BadRequest),
        reasons.map(_.message) == List(
          "query parameter 'limit' is not valid",
          "query parameter 'from' is not valid",
          "query parameter 'name' is required",
        ),
      )
    },
    test("GET /races/{id} returns the race as JSON") {
      for
        fixture  <- ZIO.service[Fixture]
        response <- get(s"/races/${fixture.race("staying").value}")
        json     <- response.body.asString
        detail   <- as[RaceDetail](response)
      yield assertTrue(
        response.status == Status.Ok,
        response.header(Header.ContentType).exists(_.mediaType == MediaType.application.json),
        detail.result.map(_.horse.name) == List("Embassy Row", "Ember Flight"),
        json.contains(""""distance":{"yards":3080,"furlongs":14.0,"text":"1m 6f"}"""),
        json.contains(""""going":"good_to_soft""""),
        json.contains(""""date":"2025-07-19""""),
      )
    },
    test("GET /races/{id} answers 404 for an unknown race") {
      for
        response <- get("/races/987654321")
        reason   <- as[ApiError.NotFound](response)
      yield assertTrue(response.status == Status.NotFound, reason.message == "no race with id 987654321")
    },
    test("GET /horses searches by name and insists on two characters") {
      for
        found    <- get("/horses?name=EMB").flatMap(as[List[HorseSummary]])
        tooShort <- get("/horses?name=e")
        missing  <- get("/horses")
      yield assertTrue(
        found.map(_.name) == List("Embassy Row", "Ember Dawn", "Ember Flight"),
        tooShort.status == Status.BadRequest,
        missing.status == Status.BadRequest,
      )
    },
    test("GET /horses/{id} and its form") {
      for
        fixture <- ZIO.service[Fixture]
        id = fixture.horse("Ember Flight").value
        profile <- get(s"/horses/$id").flatMap(as[HorseProfile])
        form    <- get(s"/horses/$id/form?limit=3").flatMap(as[List[FormLine]])
        unknown <- get("/horses/987654321/form")
      yield assertTrue(
        profile.name == "Ember Flight",
        profile.career.runs == 4,
        form.map(_.position) == List(Some(4), Some(2), None),
        unknown.status == Status.NotFound,
      )
    },
    test("GET /sires/{id}/progeny-stats publishes the rates and band labels") {
      for
        fixture  <- ZIO.service[Fixture]
        response <- get(s"/sires/${fixture.horse("Northern Ember").value}/progeny-stats")
        json     <- response.body.asString
        stats    <- as[SireStats](response)
      yield assertTrue(
        stats.overall.runs == 8,
        json.contains(""""strikeRate":0.25"""),
        json.contains(""""winnersToRunners":0.6667"""),
        json.contains(""""band":"staying","label":"1m 6f and further""""),
      )
    },
    test("GET /sires/{id}/progeny-stats filters by race type and rejects an unknown one") {
      for
        fixture <- ZIO.service[Fixture]
        id = fixture.horse("Northern Ember").value
        flat    <- get(s"/sires/$id/progeny-stats?raceType=flat").flatMap(as[SireStats])
        chase   <- get(s"/sires/$id/progeny-stats?raceType=chase").flatMap(as[SireStats])
        unknown <- get(s"/sires/$id/progeny-stats?raceType=steeplechase")
        reason  <- as[ApiError.BadRequest](unknown)
      yield assertTrue(
        flat.overall.runs == 8,
        chase.overall.runs == 0,
        unknown.status == Status.BadRequest,
        reason.message == "raceType must be one of flat, hurdle, chase, got 'steeplechase'",
      )
    },
    test("GET /sires ranks sires and validates minRuns") {
      for
        ranking <- get("/sires?minRuns=1").flatMap(as[List[SireRanking]])
        default <- get("/sires").flatMap(as[List[SireRanking]])
        invalid <- get("/sires?minRuns=0")
      yield assertTrue(
        ranking.map(_.sire.name) == List("Copper Legend", "Northern Ember"),
        default.isEmpty, // nobody in the fixture reaches the default of 20 runs
        invalid.status == Status.BadRequest,
      )
    },
    test("GET /openapi.json describes every endpoint, and /docs serves the Swagger UI") {
      for
        response <- get("/openapi.json")
        json     <- response.body.asString
        ui       <- get("/docs")
      yield assertTrue(
        response.status == Status.Ok,
        List(
          "/races",
          "/races/{raceId}",
          "/horses/{horseId}/form",
          "/sires/{horseId}/progeny-stats",
          "/health"
        )
          .forall(path => json.contains(s""""$path"""")),
        ui.status == Status.Ok,
        ui.header(Header.ContentType).exists(_.mediaType == MediaType.text.html),
      )
    },
  )

  // --- sample data -----------------------------------------------------------------------------

  private lazy val dataset = SampleData.generate(SampleData.DefaultSeed)

  /** A second database holding the generated dataset, loaded once for the suite below. */
  private val seededEnv: ZLayer[EmbeddedPostgres, Throwable, App.Db & Seeder.Report & Repositories] =
    TestDatabase.database("seeded") >+> ZLayer.fromZIO(
      Seeder
        .seed(dataset)
        .some
        .orElseFail(
          IllegalStateException("the seeded database was not empty")
        )
    ) >+> repositories

  private val sampleData = suite("sample data")(
    test("loads every row once, refuses to load twice, and is served by the API") {
      for
        report  <- ZIO.service[Seeder.Report]
        again   <- Seeder.seed(dataset)
        page    <- get("/races?limit=100").flatMap(as[RacePage])
        ranking <- get("/sires?minRuns=50&limit=5").flatMap(as[List[SireRanking]])
      yield assertTrue(
        report == Seeder.Report(
          dataset.courses.size,
          dataset.horses.size,
          dataset.races.size,
          dataset.runnerCount
        ),
        again.isEmpty,
        page.items.size == 100,
        page.items.forall(_.winner.isDefined),
        ranking.size == 5,
        ranking.map(_.stats.strikeRate) == ranking.map(_.stats.strikeRate).sorted.reverse,
      )
    },
    test("recovers each stallion's hidden distance preference from the results alone") {
      // The generator makes a stallion's foals run better over his preferred band on the Flat, then throws
      // that preference away: it is never stored. If the statistics are right, they must show it again.
      for
        horses <- ZIO.service[HorseRepository]
        sires  <- ZIO.service[SireRepository]
        rows   <- ZIO.foreach(dataset.aptitudes.toList) { (index, preferred) =>
          for
            id    <- horses.search(dataset.horses(index).name, 1).map(_.head.id)
            stats <- sires.progenyStats(id, Some(RaceType.Flat)).some
            inBand = stats.byDistance.find(_.band == preferred).get.stats
          yield (inBand.runs, inBand.wins, stats.overall.runs - inBand.runs, stats.overall.wins - inBand.wins)
        }
        rate          = (wins: Int, runs: Int) => wins.toDouble / runs
        pooledInBand  = rate(rows.map(_._2).sum, rows.map(_._1).sum)
        pooledOutside = rate(rows.map(_._4).sum, rows.map(_._3).sum)
        agreeing      = rows.count((inRuns, inWins, outRuns, outWins) =>
          rate(inWins, inRuns) > rate(outWins, outRuns)
        )
      yield assertTrue(
        rows.size == 26,
        // Across all stallions, progeny win far more often in the preferred band than outside it...
        pooledInBand > 1.5 * pooledOutside,
        // ...and nearly every stallion shows it on his own. A couple miss through sampling noise.
        agreeing >= 22,
      )
    },
    test("pages through the listing by index, without sorting or scanning the table") {
      import doobie.implicits.*
      import zio.interop.catz.*
      def plan(after: Option[RaceCursor]) =
        (fr"explain" ++ RaceRepository
          .selectPage(noFilter, 20, after)).query[String].to[List].map(_.mkString("\n"))
      for
        xa     <- ZIO.service[Database.Xa]
        _      <- sql"analyze".update.run.transact(xa)
        races  <- ZIO.serviceWithZIO[RaceRepository](_.list(noFilter, 500, None))
        first  <- plan(None).transact(xa)
        deeper <- plan(Some(RaceCursor.of(races.last))).transact(xa)
      yield assertTrue(
        races.size == 500,
        first.contains("Index Scan using races_listing_idx"),
        deeper.contains("Index Scan using races_listing_idx"),
        deeper.contains("Index Cond: (ROW(race_date, off_time, id) <"),
        // The only sort allowed is the one-row winner lookup; the races themselves arrive in index order.
        !first.contains("Sort Key: r.race_date") && !deeper.contains("Sort Key: r.race_date"),
        !first.contains("Seq Scan on races") && !deeper.contains("Seq Scan on races"),
      )
    },
  ).provideSomeShared[EmbeddedPostgres](seededEnv)

  def spec =
    suite("against PostgreSQL")(
      suite("fixture")(schema, raceRepository, horseRepository, sireRepository, httpApi)
        .provideSomeShared[EmbeddedPostgres](fixtureEnv),
      sampleData,
    ).provideShared(TestDatabase.server) @@ TestAspect.withLiveClock @@ TestAspect.timeout(3.minutes)
