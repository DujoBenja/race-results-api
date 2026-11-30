package racing.api

import racing.api.JsonSchemas.Health
import racing.db.*
import racing.domain.*
import zio.*
import zio.http.*
import zio.http.endpoint.openapi.{OpenAPIGen, SwaggerUI}

/** Handlers for the endpoints declared in [[Endpoints]], plus the generated API documentation. */
object Api:
  type Env = RaceRepository & HorseRepository & SireRepository & Database.Xa

  val DefaultLimit = 20
  val MaxLimit     = 100

  private def boundedLimit(requested: Option[Int]): IO[ApiError.BadRequest, Int] =
    requested match
      case None                               => ZIO.succeed(DefaultLimit)
      case Some(n) if n >= 1 && n <= MaxLimit => ZIO.succeed(n)
      case Some(n)                            =>
        ZIO.fail(ApiError.BadRequest(s"limit must be between 1 and $MaxLimit, got $n"))

  private def badRequestWhen(condition: Boolean)(message: => String): IO[ApiError.BadRequest, Unit] =
    ZIO.fail(ApiError.BadRequest(message)).when(condition).unit

  // A failing repository call is a fault on our side, not the client's: let it become a 500.

  private val health =
    Endpoints.health.implement { _ =>
      Database.ping
        .timeoutFail(TimeoutException("database ping timed out"))(2.seconds)
        .tapErrorCause(cause => ZIO.logWarningCause("health check failed", cause))
        .mapBoth(_ => Health("degraded", "down"), _ => Health("ok", "up"))
    }

  private val listRaces =
    Endpoints.listRaces.implement { (from, to, course, limit, after) =>
      for
        limit <- boundedLimit(limit)
        _     <- badRequestWhen(from.zip(to).exists((first, last) => first.isAfter(last)))(
          "'from' must not be later than 'to'"
        )
        cursor <- ZIO.foreach(after) { text =>
          ZIO.fromEither(RaceCursor.decode(text)).mapError(reason => ApiError.BadRequest(s"after: $reason"))
        }
        filter = RaceFilter(from, to, course.map(CourseId(_)))
        // One row more than asked for tells us whether another page follows.
        rows <- ZIO.serviceWithZIO[RaceRepository](_.list(filter, limit + 1, cursor)).orDie
      yield RacePage.of(rows, limit)
    }

  private val getRace =
    Endpoints.getRace.implement { id =>
      ZIO
        .serviceWithZIO[RaceRepository](_.find(RaceId(id)))
        .orDie
        .someOrFail(ApiError.NotFound(s"no race with id $id"))
    }

  private val searchHorses =
    Endpoints.searchHorses.implement { (name, limit) =>
      val prefix = name.trim
      for
        _     <- badRequestWhen(prefix.length < 2)("name must have at least two characters")
        limit <- boundedLimit(limit)
        found <- ZIO.serviceWithZIO[HorseRepository](_.search(prefix, limit)).orDie
      yield found
    }

  private val getHorse =
    Endpoints.getHorse.implement { id =>
      ZIO
        .serviceWithZIO[HorseRepository](_.profile(HorseId(id)))
        .orDie
        .someOrFail(ApiError.NotFound(s"no horse with id $id"))
    }

  private val getForm =
    Endpoints.getForm.implement { (id, limit) =>
      for
        limit <- boundedLimit(limit)
        form  <- ZIO
          .serviceWithZIO[HorseRepository](_.form(HorseId(id), limit))
          .orDie
          .someOrFail(ApiError.NotFound(s"no horse with id $id"))
      yield form
    }

  private def parseRaceType(code: Option[String]): IO[ApiError.BadRequest, Option[RaceType]] =
    ZIO.foreach(code) { text =>
      ZIO
        .fromEither(RaceType.fromCode(text))
        .orElseFail(
          ApiError.BadRequest(s"raceType must be one of ${RaceType.codes.mkString(", ")}, got '$text'")
        )
    }

  private val sireStats =
    Endpoints.sireStats.implement { (id, raceType) =>
      for
        raceType <- parseRaceType(raceType)
        stats    <- ZIO
          .serviceWithZIO[SireRepository](_.progenyStats(HorseId(id), raceType))
          .orDie
          .someOrFail(ApiError.NotFound(s"no horse with id $id"))
      yield stats
    }

  private val sireLeaderboard =
    Endpoints.sireLeaderboard.implement { (minRuns, limit, raceType) =>
      val threshold = minRuns.getOrElse(20)
      for
        _        <- badRequestWhen(threshold < 1)(s"minRuns must be at least 1, got $threshold")
        limit    <- boundedLimit(limit)
        raceType <- parseRaceType(raceType)
        ranking  <- ZIO.serviceWithZIO[SireRepository](_.leaderboard(threshold, limit, raceType)).orDie
      yield ranking
    }

  val openApi = OpenAPIGen.fromEndpoints(title = "Race Results API", version = "0.1.0", Endpoints.all)

  // The specification at a stable address, next to the Swagger UI that renders it.
  private val openApiJson =
    Method.GET / "openapi.json" -> handler(Response.json(openApi.toJson))

  val routes: Routes[Env, Response] =
    Routes(health, listRaces, getRace, searchHorses, getHorse, getForm, sireStats, sireLeaderboard) ++
      Routes(openApiJson) ++
      SwaggerUI.routes("docs", openApi)

  final private class TimeoutException(message: String) extends RuntimeException(message)
