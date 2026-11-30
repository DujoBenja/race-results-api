package racing.domain

import zio.test.*

object DistanceSpec extends ZIOSpecDefault:

  private val anyYards = Gen.int(1, 8000)

  def spec = suite("Distance")(
    test("is printed the way racecards print it") {
      assertTrue(
        Distance.ofFurlongs(5).text == "5f",
        Distance.ofFurlongs(8).text == "1m",
        Distance.ofFurlongs(10).text == "1m 2f",
        Distance.ofYards(1210).text == "5f 110y",
        Distance.ofYards(4510).text == "2m 4f 110y",
        Distance.ofYards(150).text == "150y",
      )
    },
    test("converts yards to furlongs, to one decimal place") {
      assertTrue(
        Distance.ofYards(1320).furlongs == BigDecimal("6.0"),
        Distance.ofYards(1430).furlongs == BigDecimal("6.5"),
        Distance.ofYards(2420).furlongs == BigDecimal("11.0"),
      )
    },
    test("rejects distances that are not positive") {
      assertTrue(
        Distance.fromYards(0).isLeft,
        Distance.fromYards(-220).isLeft,
        Distance.fromYards(1).isRight,
      )
    },
    test("puts the standard trips in the bands breeders expect") {
      def band(furlongs: Int) = Distance.ofFurlongs(furlongs).band
      assertTrue(
        List(5, 6).map(band).distinct == List(DistanceBand.Sprint),
        List(7, 8, 9).map(band).distinct == List(DistanceBand.Mile),
        List(10, 11, 12, 13).map(band).distinct == List(DistanceBand.Middle),
        List(14, 16, 20, 26).map(band).distinct == List(DistanceBand.Staying),
      )
    },
    test("changes band exactly at each band's first yard") {
      assertTrue(
        DistanceBand.of(1429) == DistanceBand.Sprint,
        DistanceBand.of(1430) == DistanceBand.Mile,
        DistanceBand.of(2089) == DistanceBand.Mile,
        DistanceBand.of(2090) == DistanceBand.Middle,
        DistanceBand.of(2969) == DistanceBand.Middle,
        DistanceBand.of(2970) == DistanceBand.Staying,
      )
    },
    test("never moves to a shorter band as the distance grows") {
      check(anyYards, anyYards) { (a, b) =>
        val (shorter, longer) = (a min b, a max b)
        assertTrue(DistanceBand.of(shorter).minYards <= DistanceBand.of(longer).minYards)
      }
    },
    test("text accounts for every yard") {
      check(anyYards) { yards =>
        val parts = Distance.ofYards(yards).text.split(' ').toList
        val total = parts.map { part =>
          val amount = part.dropRight(1).toInt
          part.last match
            case 'm' => amount * Distance.YardsPerMile
            case 'f' => amount * Distance.YardsPerFurlong
            case _   => amount
        }.sum
        assertTrue(total == yards)
      }
    },
    test("every enum code maps back to its case") {
      assertTrue(
        Going.values.forall(going => Going.fromCode(going.code) == Right(going)),
        Outcome.values.forall(outcome => Outcome.fromCode(outcome.code) == Right(outcome)),
        DistanceBand.fromCode("marathon") == Left("unknown distance band 'marathon'"),
      )
    },
  )
