package racing.support

import io.zonky.test.db.postgres.embedded.EmbeddedPostgres
import racing.App
import racing.db.Database
import zio.*

import javax.sql.DataSource

/** A real PostgreSQL server started inside the test JVM. No Docker, nothing to install. */
object TestDatabase:

  /** Started once and stopped when the layer is released. */
  val server: ZLayer[Any, Throwable, EmbeddedPostgres] =
    ZLayer.scoped(ZIO.fromAutoCloseable(ZIO.attemptBlocking(EmbeddedPostgres.builder().start())))

  /** A new database on that server, with the migrations applied. */
  def database(name: String): ZLayer[EmbeddedPostgres, Throwable, App.Db] =
    val dataSource: ZLayer[EmbeddedPostgres, Throwable, DataSource] =
      ZLayer.fromZIO {
        ZIO.serviceWithZIO[EmbeddedPostgres] { postgres =>
          ZIO.attemptBlocking {
            val connection = postgres.getPostgresDatabase.getConnection
            try connection.createStatement().execute(s"create database $name")
            finally connection.close()
            postgres.getDatabase("postgres", name)
          }
        }
      }
    dataSource >+> Database.transactor >+> ZLayer.fromZIO(Database.migrate.unit)
