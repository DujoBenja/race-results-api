package racing

import racing.api.Api
import racing.db.*
import racing.sample.{SampleData, Seeder}
import zio.*
import zio.http.Server
import zio.logging.LogFilter
import zio.logging.slf4j.bridge.Slf4jBridge

import javax.sql.DataSource

/** What the service does, independent of where its database and HTTP server come from. */
object App:
  type Db = DataSource & Database.Xa

  /** Flyway, the connection pool and the embedded test database log through SLF4J. This routes their output
    * into ZIO's logger and keeps it to warnings, so the service's own log lines stay readable.
    */
  val logging: ZLayer[Any, Nothing, Unit] =
    Slf4jBridge.init(
      LogFilter.logLevelByName[Any](
        LogLevel.Info,
        "org.flywaydb"      -> LogLevel.Warning,
        "com.zaxxer.hikari" -> LogLevel.Warning,
        "io.zonky"          -> LogLevel.Warning,
      )
    )

  /** Brings the schema up to date, then serves the API until interrupted. */
  val serve: ZIO[Db & Server, Throwable, Nothing] =
    val start =
      for
        applied <- Database.migrate
        _       <- ZIO.logInfo(s"database schema is up to date ($applied migration(s) applied)")
        port    <- Server.install(Api.routes)
        _       <- ZIO.logInfo(s"serving on port $port, API documentation at /docs")
        never   <- ZIO.never
      yield never
    start.provideSome[Db & Server](RaceRepository.live, HorseRepository.live, SireRepository.live)

  /** Loads the synthetic dataset into an empty database. */
  def seed(seed: Long): ZIO[Db, Throwable, Unit] =
    for
      _      <- Database.migrate
      report <- Seeder.seed(SampleData.generate(seed))
      _      <- report match
        case Some(r) =>
          ZIO.logInfo(
            s"loaded ${r.races} races with ${r.runners} runners, " +
              s"${r.horses} horses and ${r.courses} courses (seed $seed)"
          )
        case None =>
          ZIO.logWarning("the database already holds races, so no sample data was loaded")
    yield ()
