package racing.sample

import racing.domain.*

import java.time.{LocalDate, LocalTime}
import scala.util.Random

enum CourseKind:
  case FlatTurf, AllWeather, Jumps

final case class SampleCourse(name: String, country: Country, kind: CourseKind)

/** `sire` and `dam` are positions in [[Dataset.horses]]; a parent always comes before its foals. */
final case class SampleHorse(name: String, foaled: Int, sex: Sex, sire: Option[Int], dam: Option[Int])

final case class SampleRunner(
    horse: Int,
    position: Option[Int],
    outcome: Outcome,
    startingPrice: BigDecimal,
    weightLbs: Int,
)

final case class SampleRace(
    course: Int,
    date: LocalDate,
    offTime: LocalTime,
    name: String,
    raceType: RaceType,
    surface: Surface,
    distance: Distance,
    going: Going,
    runners: Vector[SampleRunner],
)

/** @param aptitudes
  *   each stallion's preferred distance band, by position in `horses`. It shapes the results but is never
  *   stored, so tests can use it as ground truth for the statistics the API derives.
  */
final case class Dataset(
    courses: Vector[SampleCourse],
    horses: Vector[SampleHorse],
    races: Vector[SampleRace],
    aptitudes: Map[Int, DistanceBand],
):
  def runnerCount: Int = races.iterator.map(_.runners.size).sum

/** A synthetic two-season dataset: invented courses, horses and results.
  *
  * The same seed always produces the same data. Each stallion is given a hidden level of ability and a
  * preferred distance band, which its foals partly inherit, so the progeny statistics the API derives have
  * real structure to find: a sprint sire's runners do win more often over sprint trips.
  */
object SampleData:
  val DefaultSeed: Long = 2026L

  private val Seasons          = List(2024, 2025)
  private val FixturesPerYear  = 10
  private val RacesPerFixture  = 6
  private val MaxRunsPerSeason = 9

  private val Courses = Vector(
    SampleCourse("Ashcombe Downs", Country.GB, CourseKind.FlatTurf),
    SampleCourse("Marlowe Park", Country.GB, CourseKind.FlatTurf),
    SampleCourse("Wexcombe Sands", Country.GB, CourseKind.AllWeather),
    SampleCourse("Thornfield", Country.GB, CourseKind.Jumps),
    SampleCourse("Eldermoor", Country.GB, CourseKind.Jumps),
    SampleCourse("Brackenhurst", Country.GB, CourseKind.FlatTurf),
    SampleCourse("Kilbrennan", Country.IRE, CourseKind.FlatTurf),
    SampleCourse("Ballymorrow", Country.IRE, CourseKind.FlatTurf),
    SampleCourse("Drumcastle", Country.IRE, CourseKind.AllWeather),
    SampleCourse("Lough Ennel Park", Country.IRE, CourseKind.Jumps),
  )

  /** What the generator knows about a horse but the database does not. */
  final private case class Traits(ability: Double, band: DistanceBand, jumper: Boolean)

  def generate(seed: Long = DefaultSeed): Dataset =
    val rnd   = Random(seed)
    val names = Names.shuffled(rnd).iterator

    val horses = collection.mutable.ArrayBuffer.empty[SampleHorse]
    val traits = collection.mutable.ArrayBuffer.empty[Traits]

    def add(horse: SampleHorse, horseTraits: Traits): Int =
      horses += horse
      traits += horseTraits
      horses.size - 1

    val noTraits = Traits(0, DistanceBand.Mile, jumper = false)

    // Three generations: foundation sires, then stallions and broodmares, then the horses that race.
    val foundation = Vector.fill(12) {
      add(SampleHorse(names.next(), 1998 + rnd.nextInt(7), Sex.Horse, None, None), noTraits)
    }
    val stallions = Vector.fill(26) {
      val band = weighted(rnd, DistanceBand.ascending.zip(List(0.30, 0.35, 0.25, 0.10)))
      add(
        SampleHorse(names.next(), 2006 + rnd.nextInt(7), Sex.Horse, Some(pick(rnd, foundation)), None),
        Traits(rnd.nextGaussian() * 0.5, band, jumper = false),
      )
    }
    val mares = Vector.fill(200) {
      add(
        SampleHorse(names.next(), 2007 + rnd.nextInt(9), Sex.Mare, Some(pick(rnd, foundation)), None),
        noTraits
      )
    }

    // A few stallions cover far more mares than the rest.
    val popularity = stallions.zipWithIndex.map((stallion, rank) => stallion -> 1.0 / (rank + 2))

    val racers = Vector.fill(900) {
      val sire   = weighted(rnd, popularity)
      val foaled = 2019 + rnd.nextInt(4)
      val sex    = weighted(rnd, List(Sex.Colt -> 0.30, Sex.Filly -> 0.45, Sex.Gelding -> 0.25))
      val band   =
        if rnd.nextDouble() < 0.7 then traits(sire).band else pick(rnd, DistanceBand.ascending.toVector)
      val ability = 0.5 * traits(sire).ability + rnd.nextGaussian()
      val jumper  = foaled <= 2020 && rnd.nextDouble() < 0.35
      add(
        SampleHorse(names.next(), foaled, sex, Some(sire), Some(pick(rnd, mares))),
        Traits(ability, band, jumper),
      )
    }

    val allHorses = horses.toVector
    val races     = Meetings(rnd, allHorses, traits.toVector, racers).all
    val aptitudes = stallions.map(stallion => stallion -> traits(stallion).band).toMap

    Dataset(Courses, allHorses, races, aptitudes)

  /** Builds every race of both seasons, keeping track of which horses have already run. */
  final private class Meetings(
      rnd: Random,
      horses: Vector[SampleHorse],
      traits: Vector[Traits],
      racers: Vector[Int]
  ):
    private val runningOn      = collection.mutable.Map.empty[LocalDate, Set[Int]].withDefaultValue(Set.empty)
    private val runsInSeason   = collection.mutable.Map.empty[(Int, Int), Int].withDefaultValue(0)
    private val anySeasonWords =
      Vector("Riverside", "Heathland", "Parkland", "Founders'", "Members'", "Evening")

    def all: Vector[SampleRace] =
      for
        season      <- Seasons.toVector
        courseIndex <- Courses.indices.toVector
        date        <- fixtureDates(Courses(courseIndex).kind, season)
        number      <- (0 until RacesPerFixture).toVector
        race        <- runRace(season, courseIndex, date, number)
      yield race

    private def fixtureDates(kind: CourseKind, season: Int): Vector[LocalDate] =
      val months = kind match
        case CourseKind.FlatTurf   => 4 to 10
        case CourseKind.AllWeather => 1 to 12
        case CourseKind.Jumps      => (1 to 4) ++ (10 to 12)
      val days =
        for
          month <- months.toVector
          day   <- 1 to LocalDate.of(season, month, 1).lengthOfMonth
        yield LocalDate.of(season, month, day)
      rnd.shuffle(days).take(FixturesPerYear).sortBy(_.toEpochDay)

    private def runRace(season: Int, courseIndex: Int, date: LocalDate, number: Int): Option[SampleRace] =
      val course = Courses(courseIndex)
      val jumps  = course.kind == CourseKind.Jumps

      val raceType =
        if !jumps then RaceType.Flat else if rnd.nextDouble() < 0.6 then RaceType.Hurdle else RaceType.Chase
      val surface  = if course.kind == CourseKind.AllWeather then Surface.AllWeather else Surface.Turf
      val furlongs =
        if jumps then pick(rnd, Vector(16, 17, 20, 21, 24, 26))
        else pick(rnd, Vector(5, 5, 6, 6, 7, 7, 8, 8, 10, 10, 12, 14, 16))
      val distance = Distance.ofFurlongs(furlongs)
      val going    = goingFor(course.kind, date)
      val title    = s"${pick(rnd, seasonWord(date) +: anySeasonWords)} ${raceTitle(raceType)}"

      val busy     = runningOn(date)
      val eligible = racers.filter { horse =>
        val age = season - horses(horse).foaled
        traits(horse).jumper == jumps && age >= (if jumps then 4 else 2) &&
        !busy(horse) && runsInSeason((season, horse)) < MaxRunsPerSeason
      }
      val fieldSize = 5 + rnd.nextInt(10)

      Option.when(eligible.sizeIs >= fieldSize) {
        // Horses are entered more often over the trip that suits them.
        val suits = (horse: Int) => !jumps && traits(horse).band == distance.band
        val field = eligible
          .map(horse => horse -> math.pow(rnd.nextDouble(), 1.0 / (if suits(horse) then 3.0 else 1.0)))
          .sortBy((_, key) => -key)
          .take(fieldSize)
          .map((horse, _) => horse)

        runningOn(date) = busy ++ field
        field.foreach(horse => runsInSeason((season, horse)) += 1)

        SampleRace(
          course = courseIndex,
          date = date,
          offTime = LocalTime.of(13, 40).plusMinutes(35L * number),
          name = title,
          raceType = raceType,
          surface = surface,
          distance = distance,
          going = going,
          runners = result(field, jumps, suits),
        )
      }

    private def result(field: Vector[Int], jumps: Boolean, suits: Int => Boolean): Vector[SampleRunner] =
      final case class Entry(horse: Int, form: Double, score: Double, outcome: Outcome)

      val entries = field.map { horse =>
        val form    = traits(horse).ability + (if suits(horse) then 0.9 else 0.0)
        val mishap  = rnd.nextDouble() < (if jumps then 0.09 else 0.004)
        val outcome =
          if !mishap then Outcome.Finished
          else if !jumps then Outcome.PulledUp
          else
            weighted(rnd, List(Outcome.PulledUp -> 0.40, Outcome.Fell -> 0.35, Outcome.UnseatedRider -> 0.25))
        Entry(horse, form, form + rnd.nextGaussian() * 1.1, outcome)
      }

      // The market sees form with some noise; the shortest price goes to the horse it rates best.
      val marketOrder = entries.sortBy(entry => -(entry.form + rnd.nextGaussian() * 0.5)).map(_.horse)
      val price       = marketOrder.zipWithIndex.map { (horse, rank) =>
        horse -> snapOdds(1.8 + 2.2 * math.pow(rank.toDouble, 1.35) + rnd.nextDouble() * 1.5)
      }.toMap

      val (finishers, others) = entries.sortBy(-_.score).partition(_.outcome == Outcome.Finished)
      val weightBase          = if jumps then 140 else 112

      def runner(entry: Entry, position: Option[Int]) =
        SampleRunner(entry.horse, position, entry.outcome, price(entry.horse), weightBase + rnd.nextInt(29))

      finishers.zipWithIndex.map((entry, index) => runner(entry, Some(index + 1))) ++
        others.map(runner(_, None))

    private def seasonWord(date: LocalDate): String =
      date.getMonthValue match
        case 3 | 4 | 5   => "Spring"
        case 6 | 7 | 8   => "Midsummer"
        case 9 | 10 | 11 => "Autumn"
        case _           => "Winter"

    private def goingFor(kind: CourseKind, date: LocalDate): Going =
      val summer = (6 to 8).contains(date.getMonthValue)
      kind match
        case CourseKind.AllWeather =>
          weighted(rnd, List(Going.Standard -> 0.8, Going.StandardToSlow -> 0.2))
        case CourseKind.FlatTurf if summer =>
          weighted(
            rnd,
            List(Going.Firm -> 0.1, Going.GoodToFirm -> 0.4, Going.Good -> 0.35, Going.GoodToSoft -> 0.15)
          )
        case CourseKind.FlatTurf =>
          weighted(
            rnd,
            List(Going.Good -> 0.35, Going.GoodToSoft -> 0.3, Going.Soft -> 0.25, Going.Heavy -> 0.1)
          )
        case CourseKind.Jumps =>
          weighted(
            rnd,
            List(Going.Good -> 0.2, Going.GoodToSoft -> 0.3, Going.Soft -> 0.35, Going.Heavy -> 0.15)
          )

    private def raceTitle(raceType: RaceType): String =
      raceType match
        case RaceType.Flat =>
          pick(rnd, Vector("Maiden Stakes", "Handicap", "Novice Stakes", "Conditions Stakes"))
        case RaceType.Hurdle => pick(rnd, Vector("Novices' Hurdle", "Handicap Hurdle", "Maiden Hurdle"))
        case RaceType.Chase  => pick(rnd, Vector("Novices' Chase", "Handicap Chase"))

  private def pick[A](rnd: Random, items: Vector[A]): A = items(rnd.nextInt(items.size))

  /** One item chosen with probability proportional to its weight. */
  private def weighted[A](rnd: Random, items: Iterable[(A, Double)]): A =
    val target  = rnd.nextDouble() * items.iterator.map(_._2).sum
    val running = items.iterator.scanLeft(0.0)((sum, item) => sum + item._2).drop(1)
    items.iterator
      .map(_._1)
      .zip(running)
      .collectFirst { case (item, upTo) if target < upTo => item }
      .getOrElse(items.last._1)

  /** Decimal odds rounded the way prices are quoted: finer steps at short prices. */
  private def snapOdds(odds: Double): BigDecimal =
    val step    = if odds < 6 then 0.25 else if odds < 15 then 0.5 else 1.0
    val snapped = math.min(101.0, math.max(1.25, math.round(odds / step) * step))
    BigDecimal(snapped).setScale(2, BigDecimal.RoundingMode.HALF_UP)
