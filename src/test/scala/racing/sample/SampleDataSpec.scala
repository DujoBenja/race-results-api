package racing.sample

import racing.domain.Outcome
import zio.test.*

object SampleDataSpec extends ZIOSpecDefault:

  private lazy val data = SampleData.generate(SampleData.DefaultSeed)

  def spec = suite("SampleData")(
    test("the same seed always gives the same dataset") {
      assertTrue(
        SampleData.generate(7) == SampleData.generate(7),
        SampleData.generate(7) != SampleData.generate(8),
      )
    },
    test("has enough names for every horse") {
      assertTrue(data.horses.size <= Names.total, data.horses.map(_.name).distinct.size == data.horses.size)
    },
    test("lists every parent before its foals") {
      val ordered = data.horses.zipWithIndex.forall { (horse, index) =>
        (horse.sire.toList ++ horse.dam.toList).forall(_ < index)
      }
      assertTrue(ordered)
    },
    test("produces two full seasons of racing") {
      assertTrue(
        data.races.size > 1000,
        data.races.map(_.date.getYear).distinct.sorted == Vector(2024, 2025),
        data.races.forall(_.runners.size >= 5),
      )
    },
    test("never schedules two races at one course at the same time") {
      val slots = data.races.map(race => (race.course, race.date, race.offTime))
      assertTrue(slots.distinct.size == slots.size)
    },
    test("never runs a horse twice on the same day") {
      val runsPerDay = data.races.flatMap(race => race.runners.map(runner => (runner.horse, race.date)))
      assertTrue(runsPerDay.distinct.size == runsPerDay.size)
    },
    test("gives finishers the positions 1 to n and other runners none") {
      val consistent = data.races.forall { race =>
        val (finishers, others) = race.runners.partition(_.outcome == Outcome.Finished)
        finishers.flatMap(_.position).sorted == (1 to finishers.size).toVector &&
        others.forall(_.position.isEmpty)
      }
      assertTrue(consistent, data.races.exists(_.runners.exists(_.outcome != Outcome.Finished)))
    },
    test("keeps prices and weights within what the schema accepts") {
      val runners = data.races.flatMap(_.runners)
      assertTrue(
        runners.forall(_.startingPrice > 1),
        runners.forall(runner => runner.weightLbs >= 90 && runner.weightLbs <= 200),
      )
    },
  )
