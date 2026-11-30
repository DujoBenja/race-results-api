package racing

import racing.config.AppConfig
import racing.db.Database
import racing.sample.SampleData
import zio.*
import zio.http.Server

/** Entry point.
  *
  *   - no arguments, or `serve`: run the API
  *   - `seed [number]`: load the synthetic sample dataset into an empty database
  */
object Main extends ZIOAppDefault:

  override val bootstrap: ZLayer[ZIOAppArgs, Any, Any] = App.logging

  private val database: ZLayer[AppConfig, Throwable, App.Db] =
    ZLayer.service[AppConfig].project(_.db) >>> (Database.pooled >+> Database.transactor)

  private val server: ZLayer[AppConfig, Throwable, Server] =
    ZLayer.service[AppConfig].flatMap(config => Server.defaultWithPort(config.get.http.port))

  private val usage = "usage: race-results-api [serve | seed [number]]"

  def run: ZIO[ZIOAppArgs, Any, Any] =
    getArgs.map(_.toList).flatMap {
      case Nil | List("serve") =>
        App.serve.provide(AppConfig.layer, database, server)
      case List("seed") =>
        App.seed(SampleData.DefaultSeed).provide(AppConfig.layer, database)
      case List("seed", number) if number.toLongOption.isDefined =>
        App.seed(number.toLong).provide(AppConfig.layer, database)
      case _ =>
        Console.printLineError(usage) *> ZIO.fail(IllegalArgumentException("unrecognised arguments"))
    }
