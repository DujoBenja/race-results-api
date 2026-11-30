package racing.domain

import scala.math.BigDecimal.RoundingMode

/** A race distance, held in yards as the official results give it. */
opaque type Distance = Int

object Distance:
  val YardsPerFurlong = 220
  val YardsPerMile    = 1760

  def fromYards(yards: Int): Either[String, Distance] =
    if yards > 0 then Right(yards) else Left(s"distance must be positive, got $yards yards")

  /** For literals and generated data. Throws on a non-positive value. */
  def ofYards(yards: Int): Distance =
    fromYards(yards).fold(msg => throw IllegalArgumentException(msg), identity)

  def ofFurlongs(furlongs: Int): Distance = ofYards(furlongs * YardsPerFurlong)

  extension (d: Distance)
    def yards: Int = d

    def furlongs: BigDecimal =
      (BigDecimal(d) / YardsPerFurlong).setScale(1, RoundingMode.HALF_UP)

    def band: DistanceBand = DistanceBand.of(d)

    /** The way racecards print it: "5f", "1m 2f", "2m 4f 110y". */
    def text: String =
      val miles    = d / YardsPerMile
      val furlongs = (d % YardsPerMile) / YardsPerFurlong
      val yards    = d  % YardsPerFurlong
      List(
        Option.when(miles > 0)(s"${miles}m"),
        Option.when(furlongs > 0)(s"${furlongs}f"),
        Option.when(yards > 0)(s"${yards}y"),
      ).flatten.mkString(" ")

/** The distance categories breeders use to describe what a sire's progeny are suited to.
  *
  * Each band starts halfway between two standard trips, so a race run over, say, 6f 20y still counts as a
  * sprint. `minYards` is the single source of truth: the SQL that groups runs by band is generated from these
  * values (see `SireRepository`).
  */
enum DistanceBand(val code: String, val label: String, val minYards: Int) extends HasCode:
  case Sprint  extends DistanceBand("sprint", "5f to 6f", 0)
  case Mile    extends DistanceBand("mile", "7f to 1m 1f", 1430)
  case Middle  extends DistanceBand("middle", "1m 2f to 1m 5f", 2090)
  case Staying extends DistanceBand("staying", "1m 6f and further", 2970)

object DistanceBand extends CodeLookup[DistanceBand](DistanceBand.values, "distance band"):
  /** Bands in ascending order of distance. */
  val ascending: List[DistanceBand] = DistanceBand.values.toList.sortBy(_.minYards)

  def of(yards: Int): DistanceBand =
    ascending.findLast(_.minYards <= yards).getOrElse(Sprint)
