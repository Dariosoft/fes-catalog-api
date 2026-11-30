# Plan 005 — Liberación de stock por rechazo de pago

## Enfoque
Arquitectura Layered existente. Se reutiliza el patrón de `OrderPlacedListener` (ack manual, 5
intentos, DLQ) para un nuevo consumidor `stock.release`.

## Persistencia (RF-3–RF-6, RF-11)
- `V4__add_stock_release.sql`: agrega `released_at` y reemplaza el check de
  `stock_reservations.status` para admitir `RELEASED` (reason nulo, `reserved_at` y `released_at`
  no nulos).
- `model/enums/ReservationStatus` suma `RELEASED`.
- `model/StockReservation` suma `releasedAt` y `release(Instant)`.
- `repository/StockReservationRepository` suma `findByIdForUpdate`.

## Producto (RF-3, RF-7, RF-11)
- `model/Product.release(int quantity)`: si el stock es nulo no hace nada; si no, suma la cantidad
  sin permitir desbordes.

## Consumidor del comando (RF-1, RF-2, RF-8–RF-10, RF-12)
- `messaging/rabbit/model/StockReleaseMessage`/`StockReleaseItem` y
  `reader/StockReleaseMessageReader` (JSON tolerante).
- `service/StockReleaseService` (`@Transactional`): bloquea la reserva; solo actúa sobre
  `RESERVED`; agrega cantidades por producto, bloquea productos, incrementa stock de los que tienen
  stock informado y existen, y marca `RELEASED`.
- `messaging/rabbit/listener/StockReleaseListener` sobre `stock.release` con ack manual.
- `messaging/rabbit/RetryAttempts` se generaliza para reconocer `stock.release.retry`.
- `messaging/rabbit/publisher/StockReleaseDeadLetterPublisher` (`stock.release.dlq`).

## Compatibilidad (RF-13, RF-14)
- No se toca `/catalog`, publicación, imágenes, Actuator ni envs. No se agrega Kafka.

## Pruebas
- `StockReleaseServiceTest` (reservada, ya liberada, rechazada, desconocida, stock nulo, producto
  ausente, ítems repetidos), `StockReleaseListenerTest`, `StockReleaseMessageReaderTest`,
  `ProductTest` ampliado. Cubrir el nuevo código para sostener el mínimo del 90 %.
- `./mvnw verify`.
