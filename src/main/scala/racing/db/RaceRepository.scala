package racing.db

import doobie.*
import doobie.implicits.*
import doobie.postgres.implicits.*
import racing.db.Mappings.given
import racing.domain.*
import zio.*
import zio.interop.catz.*

trait RaceRepository:
  /** Races newest first, starting strictly after `after` when it is given. */
  def list(filter: RaceFilter, limit: Int, after: Option[RaceCursor]): Task[List[RaceSummary]]

  def find(id: RaceId): Task[Option[RaceDetail]]

object RaceRepository:
  val live: URLayer[Database.Xa, RaceRepository] = ZLayer.fromFunction(Live(_))

  // The winner comes from a lateral join so a dead heat still yields one row per race.
  private val selectSummary: Fragment =
    fr"""select r.id, r.race_date, r.off_time,
                c.id, c.name, c.country,
                r.name, r.race_type, r.surface, r.distance_yards, r.going,
                (select count(*)::int from runners x where x.race_id = r.id),
                w.id, w.name
         from races r
         join courses c on c.id = r.course_id
         left join lateral (
           select h.id, h.name
           from runners ru
           join horses h on h.id = ru.horse_id
           where ru.race_id = r.id and ru.finish_position = 1
           order by h.name
           limit 1
         ) w on true"""

  private def selectRunners(id: RaceId): Query0[RunnerResult] =
    sql"""select ru.finish_position, ru.outcome, h.id, h.name,
                 extract(year from r.race_date)::int - h.foaled,
                 ru.weight_lbs, ru.starting_price
          from runners ru
          join races r on r.id = ru.race_id
          join horses h on h.id = ru.horse_id
          where ru.race_id = $id
          order by ru.finish_position nulls last, h.name""".query[RunnerResult]

  /** One page of the listing. The order and the cursor condition both follow `races_listing_idx`, so a page
    * is read straight from the index and stops after `limit` rows, however deep into the listing it is.
    */
  private[racing] def selectPage(filter: RaceFilter, limit: Int, after: Option[RaceCursor]): Fragment =
    val where = Fragments.whereAndOpt(
      filter.from.map(date => fr"r.race_date >= $date"),
      filter.to.map(date => fr"r.race_date <= $date"),
      filter.course.map(course => fr"r.course_id = $course"),
      after.map(c => fr"(r.race_date, r.off_time, r.id) < (${c.date}, ${c.offTime}, ${c.id})"),
    )
    selectSummary ++ where ++ fr"order by r.race_date desc, r.off_time desc, r.id desc limit $limit"

  final private class Live(xa: Database.Xa) extends RaceRepository:

    def list(filter: RaceFilter, limit: Int, after: Option[RaceCursor]): Task[List[RaceSummary]] =
      selectPage(filter, limit, after).query[RaceSummary].to[List].transact(xa)

    def find(id: RaceId): Task[Option[RaceDetail]] =
      val query =
        (selectSummary ++ fr"where r.id = $id").query[RaceSummary].option.flatMap {
          case None       => FC.pure(Option.empty[RaceDetail])
          case Some(race) => selectRunners(id).to[List].map(result => Some(RaceDetail(race, result)))
        }
      query.transact(xa)
