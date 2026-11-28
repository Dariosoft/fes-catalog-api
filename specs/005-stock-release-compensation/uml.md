# UML 005 — catalog-api

## Secuencia

```mermaid
sequenceDiagram
  participant Q as RabbitMQ stock.release
  participant L as StockReleaseListener
  participant S as StockReleaseService
  participant R as StockReservationRepository
  participant P as ProductRepository
  Q->>L: comando stock.release
  L->>L: lee orderId e items
  L->>S: release(message)
  S->>R: findByIdForUpdate(orderId)
  alt reserva RESERVED
    S->>P: findByIdForUpdate(productId)
    S->>P: release(quantity)
    S->>R: mark RELEASED + released_at
  else ya RELEASED/REJECTED/desconocida
    S-->>S: no toca stock
  end
  S-->>L: outcome
  L-->>Q: ack / nack / dlq
```

## Estructura

```mermaid
classDiagram
  class StockReleaseListener
  class StockReleaseMessageReader
  class StockReleaseService
  class StockReservationRepository
  class ProductRepository
  class StockReservation {
    +release(now)
  }
  class Product {
    +release(quantity)
  }
  StockReleaseListener --> StockReleaseMessageReader
  StockReleaseListener --> StockReleaseService
  StockReleaseService --> StockReservationRepository
  StockReleaseService --> ProductRepository
  StockReservationRepository --> StockReservation
  ProductRepository --> Product
```
