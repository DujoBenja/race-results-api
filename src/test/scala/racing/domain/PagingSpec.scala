package racing.domain

import zio.test.*

import java.time.{LocalDate, LocalTime}

object PagingSpec extends ZIOSpecDefault:

  private val anyCursor =
    for
      day    <- Gen.int(0, 20000)
      minute <- Gen.int(0, 24 * 60 - 1)
      id     <- Gen.long(1, Long.MaxValue)
    yield RaceCursor(LocalDate.ofEpochDay(day), LocalTime.ofSecondOfDay(minute * 60L), RaceId(id))

  private def race(id: Long): RaceSummary =
    RaceSummary(
      id = RaceId(id),
      date = LocalDate.of(2025, 5, 10).minusDays(id),
      offTime = LocalTime.of(14, 0),
      course = CourseRef(CourseId(1), "Ashcombe Downs", Country.GB),
      name = s"Race $id",
      raceType = RaceType.Flat,
      surface = Surface.Turf,
      distance = Distance.ofFurlongs(6),
      going = Going.Good,
      runners = 8,
      winner = None,
    )

  def spec = suite("Paging")(
    suite("RaceCursor")(
      test("survives a round trip through its text form") {
        check(anyCursor)(cursor => assertTrue(RaceCursor.decode(RaceCursor.encode(cursor)) == Right(cursor)))
      },
      test("is safe to put in a URL") {
        check(anyCursor)(cursor => assertTrue(RaceCursor.encode(cursor).matches("[A-Za-z0-9_-]+")))
      },
      test("rejects text that is not a cursor") {
        assertTrue(
          RaceCursor.decode("").isLeft,
          RaceCursor.decode("not base64 at all!").isLeft,
          RaceCursor.decode("aGVsbG8").isLeft, // "hello"
        )
      },
    ),
    suite("RacePage")(
      test("drops the extra row and points at the last race it returns") {
        val page = RacePage.of(List(race(1), race(2), race(3)), limit = 2)
        assertTrue(
          page.items.map(_.id.value) == List(1L, 2L),
          page.next.map(RaceCursor.decode) == Some(Right(RaceCursor.of(race(2)))),
        )
      },
      test("has no next cursor when the rows fit on the page") {
        assertTrue(
          RacePage.of(List(race(1), race(2)), limit = 2).next.isEmpty,
          RacePage.of(Nil, limit = 2) == RacePage(Nil, None),
        )
      },
    ),
    suite("Rate")(
      test("rounds to four decimal places") {
        assertTrue(
          Rate.of(2, 7) == Some(BigDecimal("0.2857")),
          Rate.of(2, 3) == Some(BigDecimal("0.6667")),
          Rate.of(0, 5) == Some(BigDecimal("0.0000")),
        )
      },
      test("is absent when there is nothing to divide by") {
        assertTrue(Rate.of(0, 0).isEmpty, ProgenyStats.empty.strikeRate.isEmpty)
      },
    ),
  )
