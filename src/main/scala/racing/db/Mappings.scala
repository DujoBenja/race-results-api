package racing.db

import cats.Show
import doobie.{Meta, Read}
import org.tpolecat.typename.TypeName
import racing.domain.*

/** How domain types are read from and written to JDBC columns. */
object Mappings:
  given Meta[CourseId] = Meta[Long].imap(CourseId(_))(_.value)
  given Meta[HorseId]  = Meta[Long].imap(HorseId(_))(_.value)
  given Meta[RaceId]   = Meta[Long].imap(RaceId(_))(_.value)

  given Meta[Distance] = Meta[Int].tiemap(Distance.fromYards)(_.yards)

  // Enum columns hold the case's code. An unknown code fails the read with a clear message
  // instead of being silently mapped to something else.
  private given Show[String] = Show.fromToString

  private def coded[E <: HasCode: TypeName](lookup: CodeLookup[E]): Meta[E] =
    Meta[String].tiemap(lookup.fromCode)(_.code)

  given Meta[Country]      = coded(Country)
  given Meta[Sex]          = coded(Sex)
  given Meta[RaceType]     = coded(RaceType)
  given Meta[Surface]      = coded(Surface)
  given Meta[Going]        = coded(Going)
  given Meta[Outcome]      = coded(Outcome)
  given Meta[DistanceBand] = coded(DistanceBand)

  // The rates are derived, so these two are built from their counts rather than read column by column.
  given Read[ProgenyStats] =
    Read[(Int, Int, Int, Int, Int)].map(ProgenyStats.of.tupled)

  given Read[CareerSummary] =
    Read[(Int, Int, Int)].map(CareerSummary.of.tupled)
