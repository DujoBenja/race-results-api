package racing.domain

/** An enum case with a stable code. The same code is stored in the database and returned in JSON. */
trait HasCode:
  def code: String

/** Companion helper: look an enum case up by its code. */
abstract class CodeLookup[E <: HasCode](all: => Array[E], label: String):
  private lazy val byCode: Map[String, E] = all.iterator.map(e => e.code -> e).toMap

  def fromCode(code: String): Either[String, E] =
    byCode.get(code).toRight(s"unknown $label '$code'")

  def codes: List[String] = all.iterator.map(_.code).toList

enum Country(val code: String) extends HasCode:
  case GB  extends Country("GB")
  case IRE extends Country("IRE")
object Country extends CodeLookup[Country](Country.values, "country")

enum Sex(val code: String) extends HasCode:
  case Colt    extends Sex("colt")
  case Filly   extends Sex("filly")
  case Gelding extends Sex("gelding")
  case Horse   extends Sex("horse")
  case Mare    extends Sex("mare")
object Sex extends CodeLookup[Sex](Sex.values, "sex")

enum RaceType(val code: String) extends HasCode:
  case Flat   extends RaceType("flat")
  case Hurdle extends RaceType("hurdle")
  case Chase  extends RaceType("chase")
object RaceType extends CodeLookup[RaceType](RaceType.values, "race type")

enum Surface(val code: String) extends HasCode:
  case Turf       extends Surface("turf")
  case AllWeather extends Surface("all_weather")
object Surface extends CodeLookup[Surface](Surface.values, "surface")

/** Official going descriptions, firmest first. The last two apply to all-weather tracks. */
enum Going(val code: String) extends HasCode:
  case Firm           extends Going("firm")
  case GoodToFirm     extends Going("good_to_firm")
  case Good           extends Going("good")
  case GoodToSoft     extends Going("good_to_soft")
  case Soft           extends Going("soft")
  case Heavy          extends Going("heavy")
  case Standard       extends Going("standard")
  case StandardToSlow extends Going("standard_to_slow")
object Going extends CodeLookup[Going](Going.values, "going")

/** How a runner's race ended. Only `Finished` runners have a finishing position. */
enum Outcome(val code: String) extends HasCode:
  case Finished      extends Outcome("finished")
  case PulledUp      extends Outcome("pulled_up")
  case Fell          extends Outcome("fell")
  case UnseatedRider extends Outcome("unseated_rider")
object Outcome extends CodeLookup[Outcome](Outcome.values, "outcome")
