package racing.domain

// Distinct id types, so a race id cannot be passed where a horse id is expected.

opaque type CourseId = Long
object CourseId:
  def apply(value: Long): CourseId         = value
  extension (id: CourseId) def value: Long = id

opaque type HorseId = Long
object HorseId:
  def apply(value: Long): HorseId         = value
  extension (id: HorseId) def value: Long = id

opaque type RaceId = Long
object RaceId:
  def apply(value: Long): RaceId         = value
  extension (id: RaceId) def value: Long = id
