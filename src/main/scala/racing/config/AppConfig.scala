package racing.config

import zio.*
import zio.Config.Secret

final case class HttpConfig(port: Int)

final case class DbConfig(url: String, user: String, password: Secret, poolSize: Int)

final case class AppConfig(http: HttpConfig, db: DbConfig)

/** Settings come from environment variables; the defaults match `compose.yaml`. */
object AppConfig:
  private val httpConfig: Config[HttpConfig] =
    Config.int("HTTP_PORT").withDefault(8080).map(HttpConfig(_))

  private val dbConfig: Config[DbConfig] =
    (Config.string("DATABASE_URL").withDefault("jdbc:postgresql://localhost:5432/racing") zip
      Config.string("DATABASE_USER").withDefault("racing") zip
      Config.secret("DATABASE_PASSWORD").withDefault(Secret("racing")) zip
      Config.int("DATABASE_POOL_SIZE").withDefault(8)).map(DbConfig(_, _, _, _))

  val config: Config[AppConfig] = (httpConfig zip dbConfig).map(AppConfig(_, _))

  val layer: Layer[Config.Error, AppConfig] = ZLayer.fromZIO(ZIO.config(config))
