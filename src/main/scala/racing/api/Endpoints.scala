package racing.api

import racing.api.JsonSchemas.{Health, given}
import racing.domain.*
import zio.http.*
import zio.http.codec.*
import zio.http.codec.PathCodec.long
import zio.http.endpoint.*

import java.time.LocalDate

/** The API contract: paths, parameters, responses and their documentation.
  *
  * Nothing here does any work. The handlers in [[Api]] must match these types to compile, and the OpenAPI
  * document served at `/docs` is generated from the same definitions.
  */
object Endpoints:
  private def doc(text: String): Doc = Doc.p(text)

  private val limit =
    HttpCodec.query[Int]("limit").optional ?? doc("Maximum number of items to return, 1 to 100.")

  private val raceType =
    HttpCodec.query[String]("raceType").optional ??
      doc("Only count runs in races of this type: flat, hurdle or chase.")

  private val badRequest = HttpCodec.error[ApiError.BadRequest](Status.BadRequest)
  private val notFound   = HttpCodec.error[ApiError.NotFound](Status.NotFound)

  /** A parameter that is missing or of the wrong type is rejected before any handler runs. This gives that
    * rejection the same JSON body as every other 400, without the decoder's internals in the text.
    */
  private val invalidRequest: HttpCodec[HttpCodecType.ResponseType, HttpCodecError] =
    badRequest.transform[HttpCodecError](bad => HttpCodecError.CustomError("BadRequest", bad.message)) {
      case HttpCodecError.MalformedQueryParam(name, _) =>
        ApiError.BadRequest(s"query parameter '$name' is not valid")
      case HttpCodecError.MissingQueryParam(name) =>
        ApiError.BadRequest(s"query parameter '$name' is required")
      case HttpCodecError.MissingQueryParams(names) =>
        names.toList match
          case List(name) => ApiError.BadRequest(s"query parameter '$name' is required")
          case several    =>
            ApiError.BadRequest(s"query parameters ${several.map(n => s"'$n'").mkString(", ")} are required")
      case _ => ApiError.BadRequest("the request is not valid")
    }

  val health =
    Endpoint((Method.GET / "health") ?? doc("Reports whether the service can reach its database."))
      .out[Health]
      .outError[Health](Status.ServiceUnavailable)

  val listRaces =
    Endpoint((Method.GET / "races") ?? doc("Lists races, newest first, one page at a time."))
      .query(
        HttpCodec.query[LocalDate]("from").optional ?? doc("Earliest race date to include (YYYY-MM-DD).")
      )
      .query(HttpCodec.query[LocalDate]("to").optional ?? doc("Latest race date to include (YYYY-MM-DD)."))
      .query(HttpCodec.query[Long]("course").optional ?? doc("Only races at the course with this id."))
      .query(limit)
      .query(
        HttpCodec.query[String]("after").optional ?? doc(
          "The `next` value of the previous page, to continue from it."
        )
      )
      .out[RacePage]
      .outError[ApiError.BadRequest](Status.BadRequest)
      .outCodecError(invalidRequest)

  val getRace =
    Endpoint((Method.GET / "races" / long("raceId")) ?? doc("Returns one race with its full result."))
      .out[RaceDetail]
      .outError[ApiError.NotFound](Status.NotFound)
      .outCodecError(invalidRequest)

  val searchHorses =
    Endpoint((Method.GET / "horses") ?? doc("Finds horses by the start of their name, ignoring case."))
      .query(HttpCodec.query[String]("name") ?? doc("Start of the name, at least two characters."))
      .query(limit)
      .out[List[HorseSummary]]
      .outError[ApiError.BadRequest](Status.BadRequest)
      .outCodecError(invalidRequest)

  val getHorse =
    Endpoint(
      (Method.GET / "horses" / long("horseId")) ?? doc("Returns a horse with its pedigree and career record.")
    )
      .out[HorseProfile]
      .outError[ApiError.NotFound](Status.NotFound)
      .outCodecError(invalidRequest)

  val getForm =
    Endpoint(
      (Method.GET / "horses" / long("horseId") / "form") ?? doc("Lists a horse's runs, most recent first.")
    )
      .query(limit)
      .out[List[FormLine]]
      .outErrors[ApiError](badRequest, notFound)
      .outCodecError(invalidRequest)

  val sireStats =
    Endpoint(
      (Method.GET / "sires" / long("horseId") / "progeny-stats") ??
        doc("Shows how a sire's progeny have run, overall and by distance band.")
    )
      .query(raceType)
      .out[SireStats]
      .outErrors[ApiError](badRequest, notFound)
      .outCodecError(invalidRequest)

  val sireLeaderboard =
    Endpoint((Method.GET / "sires") ?? doc("Ranks sires by the strike rate of their progeny."))
      .query(
        HttpCodec.query[Int]("minRuns").optional ??
          doc("Leave out sires with fewer progeny runs than this. Default 20.")
      )
      .query(limit)
      .query(raceType)
      .out[List[SireRanking]]
      .outError[ApiError.BadRequest](Status.BadRequest)
      .outCodecError(invalidRequest)

  val all = List(health, listRaces, getRace, searchHorses, getHorse, getForm, sireStats, sireLeaderboard)
