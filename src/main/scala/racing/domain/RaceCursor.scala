package racing.domain

import java.nio.charset.StandardCharsets.UTF_8
import java.time.{LocalDate, LocalTime}
import java.util.Base64
import scala.util.Try

/** Position in the race listing, for keyset pagination.
  *
  * Races are listed newest first by (date, off time, id). The cursor is the key of the last race on a page,
  * so the next page is "everything strictly before this key". Unlike an offset, it stays correct while new
  * results are being imported and costs the same for page 500 as for page 1.
  */
final case class RaceCursor(date: LocalDate, offTime: LocalTime, id: RaceId)

object RaceCursor:
  def of(race: RaceSummary): RaceCursor = RaceCursor(race.date, race.offTime, race.id)

  /** Opaque to clients: URL-safe Base64 of "date|time|id". */
  def encode(cursor: RaceCursor): String =
    val raw = s"${cursor.date}|${cursor.offTime}|${cursor.id.value}"
    Base64.getUrlEncoder.withoutPadding.encodeToString(raw.getBytes(UTF_8))

  def decode(text: String): Either[String, RaceCursor] =
    val parsed =
      for
        raw    <- Try(String(Base64.getUrlDecoder.decode(text), UTF_8)).toOption
        fields <- Some(raw.split('|')).filter(_.length == 3)
        date   <- Try(LocalDate.parse(fields(0))).toOption
        time   <- Try(LocalTime.parse(fields(1))).toOption
        id     <- fields(2).toLongOption
      yield RaceCursor(date, time, RaceId(id))
    parsed.toRight("not a valid cursor")
