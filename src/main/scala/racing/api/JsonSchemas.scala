package racing.api

import racing.domain.*
import zio.schema.{DeriveSchema, Schema}

/** JSON shape of everything the API returns.
  *
  * zio-http derives both the JSON codecs and the OpenAPI document from these schemas, so the documentation
  * cannot fall out of step with the responses.
  */
object JsonSchemas:
  given Schema[CourseId] = Schema[Long].transform(CourseId(_), _.value)
  given Schema[HorseId]  = Schema[Long].transform(HorseId(_), _.value)
  given Schema[RaceId]   = Schema[Long].transform(RaceId(_), _.value)

  // Enums travel as their code, the same string the database stores.
  private def coded[E <: HasCode](lookup: CodeLookup[E]): Schema[E] =
    Schema[String].transformOrFail(lookup.fromCode, value => Right(value.code))

  given Schema[Country]  = coded(Country)
  given Schema[Sex]      = coded(Sex)
  given Schema[RaceType] = coded(RaceType)
  given Schema[Surface]  = coded(Surface)
  given Schema[Going]    = coded(Going)
  given Schema[Outcome]  = coded(Outcome)

  /** A distance is given three ways, so clients need no racing arithmetic of their own. */
  final case class DistanceJson(yards: Int, furlongs: BigDecimal, text: String)

  given Schema[Distance] =
    DeriveSchema
      .gen[DistanceJson]
      .transformOrFail(
        json => Distance.fromYards(json.yards),
        distance => Right(DistanceJson(distance.yards, distance.furlongs, distance.text)),
      )

  /** A band carries its code and a readable label, with the counts alongside. */
  final case class BandStatsJson(band: String, label: String, stats: ProgenyStats)

  given Schema[CourseRef]     = DeriveSchema.gen
  given Schema[HorseRef]      = DeriveSchema.gen
  given Schema[RaceSummary]   = DeriveSchema.gen
  given Schema[RunnerResult]  = DeriveSchema.gen
  given Schema[RaceDetail]    = DeriveSchema.gen
  given Schema[RacePage]      = DeriveSchema.gen
  given Schema[HorseSummary]  = DeriveSchema.gen
  given Schema[CareerSummary] = DeriveSchema.gen
  given Schema[HorseProfile]  = DeriveSchema.gen
  given Schema[FormLine]      = DeriveSchema.gen
  given Schema[ProgenyStats]  = DeriveSchema.gen

  given Schema[BandStats] =
    DeriveSchema
      .gen[BandStatsJson]
      .transformOrFail(
        json => DistanceBand.fromCode(json.band).map(BandStats(_, json.stats)),
        stats => Right(BandStatsJson(stats.band.code, stats.band.label, stats.stats)),
      )

  given Schema[SireStats]   = DeriveSchema.gen
  given Schema[SireRanking] = DeriveSchema.gen

  given Schema[ApiError.BadRequest] = DeriveSchema.gen
  given Schema[ApiError.NotFound]   = DeriveSchema.gen

  final case class Health(status: String, database: String)
  given Schema[Health] = DeriveSchema.gen
