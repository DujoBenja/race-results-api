package racing.sample

import doobie.*
import doobie.implicits.*
import doobie.postgres.implicits.*
import racing.db.Database
import racing.db.Mappings.given
import racing.domain.*
import zio.*
import zio.interop.catz.*

import java.time.{LocalDate, LocalTime}

/** Loads a [[Dataset]] into an empty database. */
object Seeder:
  final case class Report(courses: Int, horses: Int, races: Int, runners: Int)

  /** Inserts the whole dataset in one transaction, so a failure leaves the database untouched. Returns `None`
    * without writing anything when the database already holds races.
    */
  def seed(dataset: Dataset): RIO[Database.Xa, Option[Report]] =
    ZIO.serviceWithZIO[Database.Xa] { xa =>
      val load =
        for
          courseIds <- insertCourses(dataset.courses)
          horseIds  <- insertHorses(dataset.horses)
          raceIds   <- insertRaces(dataset.races, courseIds)
          runners   <- insertRunners(dataset.races, raceIds, horseIds)
        yield Report(courseIds.size, horseIds.size, raceIds.size, runners)

      val hasRaces = sql"select exists (select 1 from races)".query[Boolean].unique

      hasRaces
        .flatMap {
          case true  => FC.pure(Option.empty[Report])
          case false => load.map(Some(_))
        }
        .transact(xa)
    }

  private def insertCourses(courses: Vector[SampleCourse]): ConnectionIO[Vector[CourseId]] =
    Update[(String, Country)]("insert into courses (name, country) values (?, ?)")
      .updateManyWithGeneratedKeys[CourseId]("id")(courses.map(c => (c.name, c.country)))
      .compile
      .toVector

  /** Foals reference their parents by database id, so horses go in one generation at a time: first those
    * without parents, then their foals, and so on.
    */
  private def insertHorses(horses: Vector[SampleHorse]): ConnectionIO[Vector[HorseId]] =
    type Row = (String, Int, Sex, Option[HorseId], Option[HorseId])
    val insert =
      Update[Row]("insert into horses (name, foaled, sex, sire_id, dam_id) values (?, ?, ?, ?, ?)")

    val generation = horses.indices.foldLeft(Vector.empty[Int]) { (known, index) =>
      val parents = horses(index).sire.toList ++ horses(index).dam.toList
      known :+ parents.map(known(_) + 1).maxOption.getOrElse(0)
    }
    val byGeneration =
      horses.indices.groupBy(generation).toVector.sortBy((gen, _) => gen).map((_, indices) => indices)

    byGeneration
      .foldLeft(FC.pure(Map.empty[Int, HorseId])) { (inserted, indices) =>
        inserted.flatMap { ids =>
          val rows = indices.toVector.map { index =>
            val horse = horses(index)
            (horse.name, horse.foaled, horse.sex, horse.sire.map(ids), horse.dam.map(ids))
          }
          insert
            .updateManyWithGeneratedKeys[HorseId]("id")(rows)
            .compile
            .toVector
            .map(newIds => ids ++ indices.zip(newIds))
        }
      }
      .map(ids => horses.indices.toVector.map(ids))

  private def insertRaces(
      races: Vector[SampleRace],
      courseIds: Vector[CourseId]
  ): ConnectionIO[Vector[RaceId]] =
    type Row = (CourseId, LocalDate, LocalTime, String, RaceType, Surface, Distance, Going)
    Update[Row](
      """insert into races (course_id, race_date, off_time, name, race_type, surface, distance_yards, going)
         values (?, ?, ?, ?, ?, ?, ?, ?)"""
    ).updateManyWithGeneratedKeys[RaceId]("id")(
      races.map(r =>
        (courseIds(r.course), r.date, r.offTime, r.name, r.raceType, r.surface, r.distance, r.going)
      )
    ).compile
      .toVector

  private def insertRunners(
      races: Vector[SampleRace],
      raceIds: Vector[RaceId],
      horseIds: Vector[HorseId],
  ): ConnectionIO[Int] =
    type Row = (RaceId, HorseId, Option[Int], Outcome, BigDecimal, Int)
    val rows: Vector[Row] =
      for
        (race, raceId) <- races.zip(raceIds)
        runner         <- race.runners
      yield (
        raceId,
        horseIds(runner.horse),
        runner.position,
        runner.outcome,
        runner.startingPrice,
        runner.weightLbs
      )

    Update[Row](
      """insert into runners (race_id, horse_id, finish_position, outcome, starting_price, weight_lbs)
         values (?, ?, ?, ?, ?, ?)"""
    ).updateMany(rows)
