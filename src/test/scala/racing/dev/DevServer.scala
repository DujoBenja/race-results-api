package racing.dev

import io.zonky.test.db.postgres.embedded.EmbeddedPostgres
import racing.App
import racing.db.Database
import racing.sample.SampleData
import zio.*
import zio.http.Server

import javax.sql.DataSource

/** `sbt dev`: the whole service on a laptop with nothing else installed.
  *
  * Starts a throwaway PostgreSQL inside this JVM, applies the migrations, loads the sample dataset and serves
  * the API on port 8080 (or `HTTP_PORT`). Everything disappears when the process stops.
  */
object DevServer extends ZIOAppDefault:

  override val bootstrap: ZLayer[ZIOAppArgs, Any, Any] = App.logging

  private val port = sys.env.get("HTTP_PORT").flatMap(_.toIntOption).getOrElse(8080)

  private val database: ZLayer[Any, Throwable, App.Db] =
    ZLayer.scoped {
      ZIO
        .fromAutoCloseable(ZIO.attemptBlocking(EmbeddedPostgres.builder().start()))
        .map(postgres => postgres.getPostgresDatabase: DataSource)
    } >+> Database.transactor

  def run: ZIO[Any, Throwable, Nothing] =
    (App.seed(SampleData.DefaultSeed) *> App.serve).provide(database, Server.defaultWithPort(port))
