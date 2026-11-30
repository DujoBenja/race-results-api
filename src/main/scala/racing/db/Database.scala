package racing.db

import com.zaxxer.hikari.{HikariConfig, HikariDataSource}
import doobie.Transactor
import doobie.implicits.*
import org.flywaydb.core.Flyway
import racing.config.DbConfig
import zio.*
import zio.interop.catz.*

import javax.sql.DataSource

object Database:
  type Xa = Transactor[Task]

  /** A connection pool that is closed when the layer's scope ends. */
  val pooled: ZLayer[DbConfig, Throwable, DataSource] =
    ZLayer.scoped {
      for
        cfg  <- ZIO.service[DbConfig]
        pool <- ZIO.fromAutoCloseable(ZIO.attemptBlocking(newPool(cfg)))
      yield pool
    }

  /** JDBC calls run on ZIO's blocking pool, so they never occupy the main executor. */
  val transactor: URLayer[DataSource, Xa] =
    ZLayer {
      for
        dataSource <- ZIO.service[DataSource]
        blocking   <- ZIO.blockingExecutor
      yield Transactor.fromDataSource[Task](dataSource, blocking.asExecutionContext)
    }

  /** Succeeds when a trivial query round-trips; used by the health check. */
  val ping: RIO[Xa, Unit] =
    ZIO.serviceWithZIO[Xa](xa => sql"select 1".query[Int].unique.transact(xa).unit)

  /** Applies pending Flyway migrations and returns how many ran. */
  val migrate: RIO[DataSource, Int] =
    ZIO.serviceWithZIO[DataSource] { dataSource =>
      ZIO.attemptBlocking {
        Flyway.configure().dataSource(dataSource).load().migrate().migrationsExecuted
      }
    }

  private def newPool(cfg: DbConfig): HikariDataSource =
    val hikari = HikariConfig()
    hikari.setJdbcUrl(cfg.url)
    hikari.setUsername(cfg.user)
    hikari.setPassword(cfg.password.stringValue)
    hikari.setMaximumPoolSize(cfg.poolSize)
    hikari.setPoolName("race-results")
    HikariDataSource(hikari)
