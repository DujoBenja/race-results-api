package racing.api

/** What a client gets back when a request cannot be served; the HTTP status says which kind. */
sealed trait ApiError:
  def message: String

object ApiError:
  final case class BadRequest(message: String) extends ApiError
  final case class NotFound(message: String)   extends ApiError
