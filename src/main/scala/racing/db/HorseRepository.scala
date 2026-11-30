package racing.db

import doobie.*
import doobie.implicits.*
import doobie.postgres.implicits.*
import racing.db.Mappings.given
import racing.domain.*
import zio.*
import zio.interop.catz.*

trait HorseRepository:
  /** Horses whose name starts with `prefix`, ignoring case. */
  def search(prefix: String, limit: Int): Task[List[HorseSummary]]

  def profile(id: HorseId): Task[Option[HorseProfile]]

  /** The horse's most recent runs, or `None` when there is no such horse. */
  def form(id: HorseId, limit: Int): Task[Option[List[FormLine]]]

object HorseRepository:
  val live: URLayer[Database.Xa, HorseRepository] = ZLayer.fromFunction(Live(_))

  /** A LIKE pattern matching names that start with `prefix`, with `%` and `_` taken literally. */
  private[db] def prefixPattern(prefix: String): String =
    prefix.toLowerCase.flatMap {
      case c @ ('!' | '%' | '_') => s"!$c"
      case c                     => c.toString
    } + "%"

  final private class Live(xa: Database.Xa) extends HorseRepository:

    def search(prefix: String, limit: Int): Task[List[HorseSummary]] =
      sql"""select h.id, h.name, h.foaled, h.sex
            from horses h
            where lower(h.name) like ${prefixPattern(prefix)} escape '!'
            order by lower(h.name), h.foaled
            limit $limit"""
        .query[HorseSummary]
        .to[List]
        .transact(xa)

    def profile(id: HorseId): Task[Option[HorseProfile]] =
      sql"""select h.id, h.name, h.foaled, h.sex,
                   s.id, s.name,
                   d.id, d.name,
                   ds.id, ds.name,
                   count(ru.horse_id)::int,
                   (count(*) filter (where ru.finish_position = 1))::int,
                   (count(*) filter (where ru.finish_position <= 3))::int
            from horses h
            left join horses s on s.id = h.sire_id
            left join horses d on d.id = h.dam_id
            left join horses ds on ds.id = d.sire_id
            left join runners ru on ru.horse_id = h.id
            where h.id = $id
            group by h.id, s.id, d.id, ds.id"""
        .query[HorseProfile]
        .option
        .transact(xa)

    def form(id: HorseId, limit: Int): Task[Option[List[FormLine]]] =
      val exists = sql"select exists (select 1 from horses where id = $id)".query[Boolean].unique
      val runs   =
        sql"""select r.id, r.race_date, c.name, r.race_type, r.distance_yards, r.going,
                     ru.finish_position, ru.outcome,
                     (select count(*)::int from runners x where x.race_id = r.id),
                     ru.starting_price
              from runners ru
              join races r on r.id = ru.race_id
              join courses c on c.id = r.course_id
              where ru.horse_id = $id
              order by r.race_date desc, r.off_time desc
              limit $limit""".query[FormLine].to[List]

      exists
        .flatMap {
          case false => FC.pure(Option.empty[List[FormLine]])
          case true  => runs.map(Some(_))
        }
        .transact(xa)
