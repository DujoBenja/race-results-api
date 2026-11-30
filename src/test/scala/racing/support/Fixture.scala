package racing.support

import doobie.*
import doobie.implicits.*
import racing.db.Database
import racing.db.Mappings.given
import racing.domain.*
import zio.*
import zio.interop.catz.*

/** A small hand-written dataset whose statistics can be worked out on paper.
  *
  * Pedigrees
  *   - Northern Ember (by Old Admiral) sired Ember Dawn, Ember Flight and Embassy Row.
  *   - Copper Legend sired Copper Coin.
  *   - Ember Dawn and Embassy Row are out of Quiet Meadow, a daughter of Old Admiral.
  *
  * Races, oldest first
  *   - maiden: 6f Ember Dawn 1, Copper Coin 2, Ember Flight 3, Embassy Row 4
  *   - sameDay: 1m 100% Proof 1, 100 Percent 2 (same course and day as `maiden`)
  *   - mile: 1m Copper Coin 1, Ember Dawn 2, Ember Flight pulled up
  *   - staying: 1m6f Embassy Row 1, Ember Flight 2
  *   - sprint: 5f Copper Coin 1, 100% Proof 2, 100 Percent 3, Ember Flight 4
  *
  * So Northern Ember's progeny have 8 runs, 2 wins and 5 places from 3 runners, 2 of them winners.
  */
final case class Fixture(
    courses: Map[String, CourseId],
    horses: Map[String, HorseId],
    races: Map[String, RaceId]
):
  def course(name: String): CourseId = courses(name)
  def horse(name: String): HorseId   = horses(name)
  def race(key: String): RaceId      = races(key)

object Fixture:
  val layer: ZLayer[Database.Xa, Throwable, Fixture] =
    ZLayer.fromZIO(ZIO.serviceWithZIO[Database.Xa](xa => load.transact(xa)))

  // Codes are written out as plain strings so the fixture does not depend on the mappings under test.

  private def course(name: String, country: String): ConnectionIO[CourseId] =
    sql"insert into courses (name, country) values ($name, $country) returning id".query[CourseId].unique

  private def horse(
      name: String,
      foaled: Int,
      sex: String,
      sire: Option[HorseId] = None,
      dam: Option[HorseId] = None,
  ): ConnectionIO[HorseId] =
    sql"""insert into horses (name, foaled, sex, sire_id, dam_id)
          values ($name, $foaled, $sex, $sire, $dam) returning id""".query[HorseId].unique

  private def race(course: CourseId, date: String, time: String, name: String, furlongs: Int, going: String) =
    sql"""insert into races (course_id, race_date, off_time, name, race_type, surface, distance_yards, going)
          values ($course, $date::date, $time::time, $name, 'flat', 'turf', ${furlongs * 220}, $going)
          returning id""".query[RaceId].unique

  private def finished(race: RaceId, horse: HorseId, position: Int, price: BigDecimal): ConnectionIO[Int] =
    sql"""insert into runners (race_id, horse_id, finish_position, outcome, starting_price, weight_lbs)
          values ($race, $horse, $position, 'finished', $price, 126)""".update.run

  private def pulledUp(race: RaceId, horse: HorseId, price: BigDecimal): ConnectionIO[Int] =
    sql"""insert into runners (race_id, horse_id, finish_position, outcome, starting_price, weight_lbs)
          values ($race, $horse, null, 'pulled_up', $price, 126)""".update.run

  private val load: ConnectionIO[Fixture] =
    for
      ashcombe   <- course("Ashcombe Downs", "GB")
      kilbrennan <- course("Kilbrennan", "IRE")

      admiral <- horse("Old Admiral", 2000, "horse")
      ember   <- horse("Northern Ember", 2010, "horse", sire = Some(admiral))
      legend  <- horse("Copper Legend", 2011, "horse")
      meadow  <- horse("Quiet Meadow", 2012, "mare", sire = Some(admiral))
      isle    <- horse("Misty Isle", 2013, "mare")
      dawn    <- horse("Ember Dawn", 2020, "filly", Some(ember), Some(meadow))
      flight  <- horse("Ember Flight", 2020, "gelding", Some(ember), Some(isle))
      embassy <- horse("Embassy Row", 2021, "colt", Some(ember), Some(meadow))
      coin    <- horse("Copper Coin", 2020, "colt", Some(legend), Some(isle))
      proof   <- horse("100% Proof", 2019, "gelding")
      percent <- horse("100 Percent", 2019, "gelding")

      maiden <- race(ashcombe, "2025-05-10", "14:00", "Spring Maiden Stakes", 6, "good")
      _      <- finished(maiden, dawn, 1, BigDecimal("3.50"))
      _      <- finished(maiden, coin, 2, BigDecimal("2.75"))
      _      <- finished(maiden, flight, 3, BigDecimal("9.00"))
      _      <- finished(maiden, embassy, 4, BigDecimal("15.00"))

      sameDay <- race(ashcombe, "2025-05-10", "14:35", "Spring Handicap", 8, "good")
      _       <- finished(sameDay, proof, 1, BigDecimal("2.50"))
      _       <- finished(sameDay, percent, 2, BigDecimal("2.25"))

      mile <- race(kilbrennan, "2025-06-21", "15:10", "Midsummer Handicap", 8, "good_to_firm")
      _    <- finished(mile, coin, 1, BigDecimal("4.00"))
      _    <- finished(mile, dawn, 2, BigDecimal("3.00"))
      _    <- pulledUp(mile, flight, BigDecimal("21.00"))

      staying <- race(kilbrennan, "2025-07-19", "15:45", "Harvest Stakes", 14, "good_to_soft")
      _       <- finished(staying, embassy, 1, BigDecimal("5.50"))
      _       <- finished(staying, flight, 2, BigDecimal("7.00"))

      sprint <- race(ashcombe, "2025-08-02", "13:40", "Members' Handicap", 5, "firm")
      _      <- finished(sprint, coin, 1, BigDecimal("2.00"))
      _      <- finished(sprint, proof, 2, BigDecimal("6.00"))
      _      <- finished(sprint, percent, 3, BigDecimal("8.00"))
      _      <- finished(sprint, flight, 4, BigDecimal("12.00"))
    yield Fixture(
      courses = Map("Ashcombe Downs" -> ashcombe, "Kilbrennan" -> kilbrennan),
      horses = Map(
        "Old Admiral"    -> admiral,
        "Northern Ember" -> ember,
        "Copper Legend"  -> legend,
        "Quiet Meadow"   -> meadow,
        "Misty Isle"     -> isle,
        "Ember Dawn"     -> dawn,
        "Ember Flight"   -> flight,
        "Embassy Row"    -> embassy,
        "Copper Coin"    -> coin,
        "100% Proof"     -> proof,
        "100 Percent"    -> percent,
      ),
      races = Map(
        "maiden"  -> maiden,
        "sameDay" -> sameDay,
        "mile"    -> mile,
        "staying" -> staying,
        "sprint"  -> sprint
      ),
    )
