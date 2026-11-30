package racing.sample

import scala.util.Random

/** Invented horse names: every pairing of the two word lists, in a seeded random order. */
object Names:
  // format: off
  private val first = Vector(
    "Silver", "Quiet", "Northern", "Golden", "Midnight", "Royal", "Wild", "Gentle", "Crimson", "Lucky",
    "Distant", "Hidden", "Brave", "Misty", "Amber", "Winter", "Summer", "Velvet", "Iron", "Copper",
    "Emerald", "Swift", "Noble", "Rapid", "Silent", "Proud", "Dancing", "Flying", "Rolling", "Shining",
    "Wandering", "Burning", "Frozen", "Scarlet", "Ivory", "Sapphire", "Thundering", "Whispering", "Restless",
    "Western"
  )

  private val second = Vector(
    "Harbour", "Thunder", "Meadow", "Compass", "Lantern", "Orchard", "Falcon", "Echo", "Canyon", "Promise",
    "Fable", "Glacier", "Horizon", "Legend", "Monarch", "Nomad", "Outlaw", "Pioneer", "Quartz", "Ranger",
    "Sonnet", "Tempest", "Voyager", "Whisper", "Zephyr", "Anthem", "Beacon", "Cascade", "Drifter", "Ember",
    "Fjord", "Garnet", "Heron", "Isle", "Jester", "Kestrel", "Lagoon", "Mirage", "Nectar", "Opal"
  )
  // format: on

  val total: Int = first.size * second.size

  def shuffled(rnd: Random): Vector[String] =
    rnd.shuffle(for a <- first; b <- second yield s"$a $b")
