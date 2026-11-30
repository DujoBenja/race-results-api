package racing.domain

import java.time.{LocalDate, LocalTime}
import scala.math.BigDecimal.RoundingMode

// Read models: what the repositories return and the API serialises.

final case class CourseRef(id: CourseId, name: String, country: Country)

final case class HorseRef(id: HorseId, name: String)

final case class RaceSummary(
    id: RaceId,
    date: LocalDate,
    offTime: LocalTime,
    course: CourseRef,
    name: String,
    raceType: RaceType,
    surface: Surface,
    distance: Distance,
    going: Going,
    runners: Int,
    winner: Option[HorseRef],
)

final case class RunnerResult(
    position: Option[Int],
    outcome: Outcome,
    horse: HorseRef,
    age: Int,
    weightLbs: Int,
    startingPrice: BigDecimal,
)

final case class RaceDetail(race: RaceSummary, result: List[RunnerResult])

final case class RaceFilter(from: Option[LocalDate], to: Option[LocalDate], course: Option[CourseId])

/** One page of the race listing. `next` is the cursor for the following page, absent on the last. */
final case class RacePage(items: List[RaceSummary], next: Option[String])

object RacePage:
  /** Builds a page from up to `limit + 1` rows. The extra row is never returned; its presence only shows that
    * another page exists.
    */
  def of(rows: List[RaceSummary], limit: Int): RacePage =
    val items = rows.take(limit)
    val next  = Option.when(rows.sizeIs > limit)(items.lastOption).flatten
    RacePage(items, next.map(race => RaceCursor.encode(RaceCursor.of(race))))

final case class HorseSummary(id: HorseId, name: String, foaled: Int, sex: Sex)

final case class CareerSummary(runs: Int, wins: Int, placed: Int, strikeRate: Option[BigDecimal])

object CareerSummary:
  def of(runs: Int, wins: Int, placed: Int): CareerSummary =
    CareerSummary(runs, wins, placed, Rate.of(wins, runs))

final case class HorseProfile(
    id: HorseId,
    name: String,
    foaled: Int,
    sex: Sex,
    sire: Option[HorseRef],
    dam: Option[HorseRef],
    damsire: Option[HorseRef],
    career: CareerSummary,
)

/** One past run of a horse, most recent first in a form listing. */
final case class FormLine(
    raceId: RaceId,
    date: LocalDate,
    course: String,
    raceType: RaceType,
    distance: Distance,
    going: Going,
    position: Option[Int],
    outcome: Outcome,
    runners: Int,
    startingPrice: BigDecimal,
)

/** How a sire's progeny have run.
  *
  * `runners` and `winners` count distinct horses; `runs`, `wins` and `placed` count races. `placed` means
  * finished in the first three, a simplification of the each-way place terms.
  */
final case class ProgenyStats(
    runners: Int,
    winners: Int,
    runs: Int,
    wins: Int,
    placed: Int,
    strikeRate: Option[BigDecimal],
    winnersToRunners: Option[BigDecimal],
)

object ProgenyStats:
  val empty: ProgenyStats = of(0, 0, 0, 0, 0)

  def of(runners: Int, winners: Int, runs: Int, wins: Int, placed: Int): ProgenyStats =
    ProgenyStats(runners, winners, runs, wins, placed, Rate.of(wins, runs), Rate.of(winners, runners))

final case class BandStats(band: DistanceBand, stats: ProgenyStats)

final case class SireStats(sire: HorseRef, overall: ProgenyStats, byDistance: List[BandStats])

final case class SireRanking(sire: HorseRef, stats: ProgenyStats)

object Rate:
  /** A ratio rounded to four decimal places, or `None` when there is nothing to divide by. */
  def of(numerator: Int, denominator: Int): Option[BigDecimal] =
    Option.when(denominator > 0)((BigDecimal(numerator) / denominator).setScale(4, RoundingMode.HALF_UP))
