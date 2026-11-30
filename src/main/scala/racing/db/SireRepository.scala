package racing.db

import doobie.*
import doobie.implicits.*
import racing.db.Mappings.given
import racing.domain.*
import zio.*
import zio.interop.catz.*

trait SireRepository:
  /** Progeny statistics overall and per distance band, or `None` when there is no such horse. With a
    * `raceType`, only runs in races of that type are counted: Flat and jumps form are rarely mixed.
    */
  def progenyStats(id: HorseId, raceType: Option[RaceType]): Task[Option[SireStats]]

  /** Sires with at least `minRuns` progeny runs, best strike rate first. */
  def leaderboard(minRuns: Int, limit: Int, raceType: Option[RaceType]): Task[List[SireRanking]]

object SireRepository:
  val live: URLayer[Database.Xa, SireRepository] = ZLayer.fromFunction(Live(_))

  /** `case when d >= 2970 then 'staying' ... else 'sprint' end`, generated from [[DistanceBand]] so the SQL
    * and the Scala code cannot drift apart.
    */
  private[racing] def bandOf(distanceYards: Fragment): Fragment =
    val shortest :: longerBands = DistanceBand.ascending: @unchecked
    val whens                   = longerBands.reverse
      .map(band => fr"when" ++ distanceYards ++ fr">= ${band.minYards} then ${band.code}")
      .reduce(_ ++ _)
    fr"case" ++ whens ++ fr"else ${shortest.code} end"

  private val counts: Fragment =
    fr"""count(distinct horse_id)::int,
         (count(distinct horse_id) filter (where finish_position = 1))::int,
         count(*)::int,
         (count(*) filter (where finish_position = 1))::int,
         (count(*) filter (where finish_position <= 3))::int"""

  // GROUPING SETS returns one row per band plus one overall row (band is null) from a single scan.
  // The overall row is needed separately because distinct runners do not add up across bands.
  private def selectStats(
      id: HorseId,
      raceType: Option[RaceType]
  ): Query0[(Option[DistanceBand], ProgenyStats)] =
    (fr"""with progeny_runs as (
            select ru.horse_id, ru.finish_position,""" ++ bandOf(fr"r.distance_yards") ++ fr"""as band
            from horses p
            join runners ru on ru.horse_id = p.id
            join races r on r.id = ru.race_id""" ++
      Fragments.whereAndOpt(Some(fr"p.sire_id = $id"), raceType.map(t => fr"r.race_type = $t")) ++ fr"""
          )
          select band,""" ++ counts ++ fr"""
          from progeny_runs
          group by grouping sets ((band), ())""").query[(Option[DistanceBand], ProgenyStats)]

  private def selectLeaderboard(minRuns: Int, limit: Int, raceType: Option[RaceType]): Query0[SireRanking] =
    (fr"""select s.id, s.name,""" ++ counts ++ fr"""
          from horses s
          join horses p on p.sire_id = s.id
          join runners ru on ru.horse_id = p.id
          join races r on r.id = ru.race_id""" ++
      Fragments.whereAndOpt(raceType.map(t => fr"r.race_type = $t")) ++ fr"""
          group by s.id, s.name
          having count(*) >= $minRuns
          order by (count(*) filter (where ru.finish_position = 1))::numeric / count(*) desc,
                   count(*) desc,
                   s.name
          limit $limit""").query[SireRanking]

  final private class Live(xa: Database.Xa) extends SireRepository:

    def progenyStats(id: HorseId, raceType: Option[RaceType]): Task[Option[SireStats]] =
      val sire  = sql"select id, name from horses where id = $id".query[HorseRef].option
      val query = sire.flatMap {
        case None       => FC.pure(Option.empty[SireStats])
        case Some(sire) =>
          selectStats(id, raceType).to[List].map { rows =>
            val overall = rows.collectFirst { case (None, stats) => stats }.getOrElse(ProgenyStats.empty)
            val byBand  = rows.collect { case (Some(band), stats) => band -> stats }.toMap
            // Every band is listed, so the response has the same shape for every sire.
            val bands = DistanceBand.ascending.map(b => BandStats(b, byBand.getOrElse(b, ProgenyStats.empty)))
            Some(SireStats(sire, overall, bands))
          }
      }
      query.transact(xa)

    def leaderboard(minRuns: Int, limit: Int, raceType: Option[RaceType]): Task[List[SireRanking]] =
      selectLeaderboard(minRuns, limit, raceType).to[List].transact(xa)
