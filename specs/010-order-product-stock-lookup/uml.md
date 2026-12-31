# UML 010 — Consulta interna de producto y ajuste de stock para pedidos por WhatsApp

Diagramas del desarrollo descrito en `spec.md`, `plan.md` y `tasks.md` de este
directorio, alineados con las convenciones de `catalog-api` (`AGENTS.md`: Java 25 /
Spring Boot 4.1, paquete `com.friendlyeshop.catalog`, arquitectura **Layered** con la
extensión `messaging/rabbit/`). La prosa está en español; los diagramas Mermaid conservan
los nombres reales de clases, rutas, colas, exchanges y payloads. No se declara topología
RabbitMQ: `fes-infra` es dueño de `orders`, `stock`, `stock.reserve`, `stock.release` y
`order.stock-results`; este servicio solo consume y publica por nombre.

## 1. Contexto

`catalog-api` es la fuente de verdad de productos y stock. En este corte agrega:

- `GET /catalog/products/{productId}?ownerAccountId=` para que `fes-order-api` consulte un
  producto de su vendedor, con `stock` nullable y `stage` aunque sea borrador; 404 si no
  existe, está eliminado o es de otra cuenta.
- El ajuste de stock por edición de pedido como un **delta** con `commandId` único por
  edición, recibido en la cola existente `stock.release` con
  `eventType: "stock.adjustment"`, idempotente por `commandId`.
- La aplicación **no todo o nada** de ediciones: primero las bajas y luego los aumentos en
  orden de `productId`; los aumentos sin stock o con producto inexistente/no disponible se
  rechazan individualmente mientras las bajas y los aumentos cubribles se aplican.
- La publicación de `stock.reserved` (aplicado completo) o `stock.rejected` (parcial o
  rechazo completo) en el exchange `stock` con `commandId`/`orderId` y detalle
  determinista, para que llegue a `order.stock-results`.

Reglas que permanecen intactas:

- `order.placed` en `stock.reserve`: reserva todo o nada, idempotente por `orderId`
  (spec 004).
- Liberación por pago en `stock.release` sin `eventType`: idempotente por `orderId`, marca
  `RELEASED`, no publica resultado (spec 005). Los ajustes de edición no tocan
  `stock_reservations`.
- Stock nulo = ilimitado; solo productos publicados y no eliminados aceptan aumentos.

## 2. Diagrama de estructura (componentes)

```mermaid
flowchart LR
  subgraph infra [fes-infra · topología RabbitMQ existente]
    OrdersEx[[exchange orders<br/>topic durable]]
    StockQ[cola stock.reserve]
    ReleaseQ[cola stock.release]
    ReleaseRetry[cola stock.release.retry]
    ReleaseDlq[cola stock.release.dlq]
    StockEx[[exchange stock<br/>topic durable]]
    ResultQ[cola order.stock-results]
    OrdersEx -->|order.placed| StockQ
    OrdersEx -->|stock.release| ReleaseQ
    ReleaseQ -.fallo.-> ReleaseRetry
    ReleaseQ -.descarte.-> ReleaseDlq
    StockEx -->|stock.reserved| ResultQ
    StockEx -->|stock.rejected| ResultQ
  end

  subgraph catalogApi [catalog-api · com.friendlyeshop.catalog]
    subgraph http [controller + service + dto]
      ProductController["ProductController<br/>GET /products/{id}?ownerAccountId="]
      ProductService["ProductService<br/>lookup(ownerAccountId, productId)"]
      ProductLookup["ProductLookup<br/>findOwned(...)"]
      LookupResponse["ProductLookupResponse<br/>id, ownerAccountId, name,<br/>price, currency, stock, stage"]
    end

    subgraph messaging [messaging/rabbit]
      ReleaseListener["StockReleaseListener<br/>@RabbitListener(queues = stock.release)"]
      LegacyReader["StockReleaseMessageReader<br/>sin cambios"]
      AdjustReader["StockAdjustmentMessageReader<br/>isAdjustment / read"]
      AdjustMsg["StockAdjustmentMessage /<br/>StockAdjustmentItemMessage"]
      ResultPublisher["StockResultPublisher<br/>publish + publishAdjustment"]
      ResultMsgs["StockAdjustmentReservedMessage /<br/>StockAdjustmentRejectedMessage"]
      DlqPublisher["StockReleaseDeadLetterPublisher"]
    end

    subgraph services [service]
      LegacyService["StockReleaseService<br/>sin cambios"]
      AdjustService["StockAdjustmentService<br/>adjust(message) / find(commandId)"]
      ReservationService["StockReservationService<br/>sin cambios"]
    end

    subgraph repos [repository]
      ProductRepo["ProductRepository<br/>findByIdForUpdate"]
      ReservationRepo["StockReservationRepository"]
      AdjustRepo["StockAdjustmentRepository<br/>findDetailedByCommandId"]
    end

    subgraph modelPkg [model]
      Product["Product<br/>reserve / release / canCover"]
      Reservation["StockReservation"]
      Adjustment["StockAdjustment<br/>@Entity"]
      AdjustmentItem["StockAdjustmentItem<br/>@Entity"]
      Status["AdjustmentStatus"]
      Reason["RejectionReason"]
    end

    Migration["Flyway V8<br/>stock_adjustments +<br/>stock_adjustment_items"]
  end

  subgraph data [Persistencia]
    DB[(PostgreSQL<br/>base catalog)]
  end

  ProductController --> ProductService
  ProductService --> ProductLookup
  ProductService --> LookupResponse
  ProductLookup --> ProductRepo

  ReleaseQ --> ReleaseListener
  ReleaseListener --> LegacyReader
  ReleaseListener --> AdjustReader
  AdjustReader --> AdjustMsg
  ReleaseListener --> LegacyService
  ReleaseListener --> AdjustService
  LegacyService --> ReservationRepo
  LegacyService --> ProductRepo
  ReservationService --> ReservationRepo
  ReservationService --> ProductRepo
  AdjustService --> AdjustRepo
  AdjustService --> ProductRepo
  AdjustService --> Product
  AdjustService --> Adjustment
  AdjustService --> AdjustmentItem
  Adjustment --> Status
  AdjustmentItem --> Reason
  ProductRepo --> DB
  ReservationRepo --> DB
  AdjustRepo --> DB
  Migration --> DB
  ReleaseListener --> ResultPublisher
  ResultPublisher --> ResultMsgs
  ResultPublisher -->|exchange stock<br/>stock.reserved / stock.rejected| StockEx
  ReleaseListener --> DlqPublisher
  DlqPublisher -->|stock.release.dlq| ReleaseDlq
```

Notas:

- El endpoint de consulta vive en `ProductController` con `@RequestMapping("/products")`;
  `ApiPathConfig` agrega el prefijo `/catalog`. No se agregan otros controladores.
- `StockReleaseListener` es un único consumidor de `stock.release`; despacha por
  `eventType` para no crear consumidores competidores ni topología nueva.
- `stock.reserve` y `StockReservationService` siguen el flujo de la spec 004 sin cambios.
- Se reutilizan `RABBITMQ_HOST`, `RABBITMQ_PORT`, `RABBITMQ_USERNAME`,
  `RABBITMQ_PASSWORD`, `RABBITMQ_VIRTUAL_HOST` y `DATABASE_*` desde `application.yaml`;
  no se agregan variables de entorno ni secretos.

## 3. Diagrama de clases (frontera HTTP, mensajería, servicio y persistencia)

Se muestran relaciones arquitectónicas y contratos de frontera; no se reproduce cada
import ni variable local.

```mermaid
classDiagram
  direction TB

  class ProductController {
    -ProductService productService
    +list(...) ProductPageResponse
    +create(...) ProductResponse
    +update(...) ProductResponse
    +delete(...) void
    +get(id UUID, ownerAccountId UUID) ProductLookupResponse
  }

  class ProductService {
    -ProductLookup productLookup
    +lookup(ownerAccountId UUID, productId UUID) ProductLookupResponse
  }

  class ProductLookup {
    -ProductRepository productRepository
    +findOwned(ownerAccountId UUID, id UUID) Product
  }

  class ProductLookupResponse {
    <<record>>
    +UUID id
    +UUID ownerAccountId
    +String name
    +BigDecimal price
    +Currency currency
    +Integer stock
    +ProductStage stage
    +from(product Product)$ ProductLookupResponse
  }

  class StockReleaseListener {
    -StockReleaseMessageReader releaseReader
    -StockAdjustmentMessageReader adjustmentReader
    -StockReleaseService releaseService
    -StockAdjustmentService adjustmentService
    -StockResultPublisher resultPublisher
    -StockReleaseDeadLetterPublisher deadLetterPublisher
    +onStockRelease(message Message, channel Channel) void
  }

  class StockAdjustmentMessageReader {
    -JsonMapper jsonMapper
    +isAdjustment(body byte[]) boolean
    +read(body byte[]) Optional~StockAdjustmentMessage~
  }

  class StockAdjustmentMessage {
    <<record>>
    +UUID commandId
    +UUID orderId
    +Instant occurredAt
    +List~StockAdjustmentItemMessage~ items
  }

  class StockAdjustmentItemMessage {
    <<record>>
    +UUID productId
    +Integer delta
  }

  class StockReleaseMessageReader {
    -JsonMapper jsonMapper
    +read(body byte[]) Optional~StockReleaseMessage~
  }

  class StockReleaseService {
    -StockReservationRepository reservationRepository
    -ProductRepository productRepository
    +release(message StockReleaseMessage) StockReleaseOutcome
  }

  class StockAdjustmentService {
    -StockAdjustmentRepository adjustmentRepository
    -ProductRepository productRepository
    +adjust(message StockAdjustmentMessage) StockAdjustment
    +find(commandId UUID) Optional~StockAdjustment~
  }

  class StockResultPublisher {
    -RabbitTemplate rabbitTemplate
    +publish(reservation StockReservation) void
    +publishAdjustment(adjustment StockAdjustment) void
  }

  class StockAdjustmentReservedMessage {
    <<record>>
    +UUID commandId
    +UUID orderId
    +Instant reservedAt
    +List~StockAdjustmentAppliedItem~ applied
    +from(adjustment StockAdjustment)$ StockAdjustmentReservedMessage
  }

  class StockAdjustmentRejectedMessage {
    <<record>>
    +UUID commandId
    +UUID orderId
    +RejectionReason reason
    +Instant rejectedAt
    +List~StockAdjustmentAppliedItem~ applied
    +List~StockAdjustmentRejectedItem~ rejected
    +from(adjustment StockAdjustment)$ StockAdjustmentRejectedMessage
  }

  class StockAdjustmentAppliedItem {
    <<record>>
    +UUID productId
    +int delta
  }

  class StockAdjustmentRejectedItem {
    <<record>>
    +UUID productId
    +int delta
    +RejectionReason reason
  }

  class StockReleaseDeadLetterPublisher {
    -RabbitTemplate rabbitTemplate
    +publish(message Message) void
  }

  class StockAdjustmentRepository {
    <<interface>>
    +findDetailedByCommandId(commandId UUID) Optional~StockAdjustment~
  }

  class ProductRepository {
    <<interface>>
    +findByIdAndOwnerAccountIdAndDeletedAtIsNull(id UUID, ownerAccountId UUID) Optional~Product~
    +findByIdForUpdate(id UUID) Optional~Product~
  }

  class Product {
    <<entity>>
    +UUID id
    +UUID ownerAccountId
    +String name
    +BigDecimal price
    +Currency currency
    +Integer stock
    +ProductStage stage
    +Instant deletedAt
    +isReservable() boolean
    +canCover(quantity int) boolean
    +reserve(quantity int) void
    +release(quantity int) void
  }

  class StockAdjustment {
    <<entity>>
    +UUID commandId
    +UUID orderId
    +AdjustmentStatus status
    +RejectionReason reason
    +Instant processedAt
    +List~StockAdjustmentItem~ items
    +applied(commandId UUID, orderId UUID, items, now Instant)$ StockAdjustment
    +rejected(commandId UUID, orderId UUID, reason RejectionReason, items, now Instant)$ StockAdjustment
  }

  class StockAdjustmentItem {
    <<entity>>
    +UUID commandId
    +UUID productId
    +int delta
    +AdjustmentStatus outcome
    +RejectionReason reason
  }

  class AdjustmentStatus {
    <<enumeration>>
    APPLIED
    REJECTED
  }

  class RejectionReason {
    <<enumeration>>
    OUT_OF_STOCK
    PRODUCT_NOT_FOUND
    PRODUCT_NOT_AVAILABLE
    INVALID_QUANTITY
    INVALID_ORDER
  }

  ProductController --> ProductService
  ProductService --> ProductLookup
  ProductService ..> ProductLookupResponse
  ProductLookup --> ProductRepository
  ProductLookup ..> Product

  StockReleaseListener --> StockReleaseMessageReader
  StockReleaseListener --> StockAdjustmentMessageReader
  StockReleaseListener --> StockReleaseService
  StockReleaseListener --> StockAdjustmentService
  StockReleaseListener --> StockResultPublisher
  StockReleaseListener --> StockReleaseDeadLetterPublisher

  StockReleaseMessageReader ..> StockReleaseMessage
  StockAdjustmentMessageReader ..> StockAdjustmentMessage
  StockAdjustmentMessage *-- StockAdjustmentItemMessage

  StockReleaseService --> ProductRepository
  StockAdjustmentService --> StockAdjustmentRepository
  StockAdjustmentService --> ProductRepository
  StockAdjustmentService ..> Product
  StockAdjustmentService ..> StockAdjustment
  StockAdjustmentService ..> AdjustmentStatus

  StockAdjustment --> AdjustmentStatus
  StockAdjustment --> RejectionReason
  StockAdjustment *-- StockAdjustmentItem
  StockAdjustmentItem --> AdjustmentStatus
  StockAdjustmentItem --> RejectionReason

  StockResultPublisher ..> StockAdjustmentReservedMessage
  StockResultPublisher ..> StockAdjustmentRejectedMessage
  StockAdjustmentReservedMessage *-- StockAdjustmentAppliedItem
  StockAdjustmentRejectedMessage *-- StockAdjustmentAppliedItem
  StockAdjustmentRejectedMessage *-- StockAdjustmentRejectedItem
```

Relaciones clave:

- `ProductController` queda delgado; solo delega en `ProductService.lookup`, que usa
  `ProductLookup.findOwned` para el filtro por dueño y no eliminado.
- `StockReleaseListener` es el único punto de entrada de `stock.release`; el camino legacy
  y el camino de ajuste comparten listener, reintentos y DLQ sin cambiar los mensajes de
  la liberación por pago.
- `StockAdjustmentService` es dueño del algoritmo de agregación, bloqueo, aplicación
  parcial e idempotencia; `Product` sigue concentrando las reglas de stock y
  `StockAdjustment`/`StockAdjustmentItem` persisten el resultado determinista.
- `StockResultPublisher` arma los payloads de ajuste desde la entidad almacenada y reutiliza
  la confirmación del broker; los mensajes de la reserva inicial no cambian.

## 4. Secuencia — ajuste de ítems por edición y resultado

Flujo principal para un comando de ajuste en `stock.release` con `eventType:
"stock.adjustment"`. Los `alt` cubren idempotencia, ajuste parcial/rechazo, conflicto de
`commandId` y fallo con retry/DLQ. El camino legacy de liberación por pago no pasa por
`StockAdjustmentService`.

```mermaid
sequenceDiagram
  autonumber
  participant B as RabbitMQ (fes-infra)
  participant L as StockReleaseListener
  participant AR as StockAdjustmentMessageReader
  participant S as StockAdjustmentService
  participant SR as StockAdjustmentRepository
  participant PR as ProductRepository
  participant P as Product
  participant DB as PostgreSQL (catalog)
  participant PUB as StockResultPublisher

  B->>L: deliver comando desde stock.release
  L->>AR: isAdjustment(body)
  alt sin eventType stock.adjustment
    L->>L: camino legacy StockReleaseService (sin cambios)
  else eventType stock.adjustment
    AR-->>L: true
    L->>AR: read(body)
    alt commandId u orderId ausente/inválido o JSON inválido
      AR-->>L: Optional.empty()
      L->>B: basicNack(tag, requeue = false)
      Note over L,B: al 5.º intento: StockReleaseDeadLetterPublisher
      L->>B: basicAck(tag)
    else comando legible
      AR-->>L: StockAdjustmentMessage
      L->>S: adjust(message)
      S->>SR: findDetailedByCommandId(commandId)
      SR->>DB: select ... where command_id = ?
      DB-->>SR: ajuste o vacío
      alt commandId ya procesado
        SR-->>S: StockAdjustment existente
        S-->>L: resultado almacenado
      else comando nuevo
        S->>S: validar estructura, deltas y agregar por productId
        alt ítems o cantidades inválidos
          S->>SR: saveAndFlush(REJECTED INVALID_ORDER/INVALID_QUANTITY)
        else deltas válidos
          loop productId ascendente
            S->>PR: findByIdForUpdate(productId)
            PR->>DB: select ... for update
            DB-->>PR: Product o vacío
            PR-->>S: Optional~Product~
          end
          S->>S: aplicar deltas negativos (release) primero
          S->>P: release(-delta) [existente; stock nulo no cambia]
          S->>S: aplicar deltas positivos después
          alt producto inexistente / no disponible / sin stock
            S->>S: marcar ítem REJECTED con su motivo
          else cubrible
            S->>P: canCover + reserve(delta) [stock nulo no cambia]
            S->>S: marcar ítem APPLIED
          end
          alt hay algún ítem rechazado
            S->>SR: saveAndFlush(REJECTED con applied y rejected)
          else todos aplicados
            S->>SR: saveAndFlush(APPLIED con applied)
          end
        end
        SR->>DB: commit (products.stock + stock_adjustments + items)
        S-->>L: StockAdjustment almacenado
      end
      L->>PUB: publishAdjustment(adjustment)
      alt status APPLIED
        PUB->>B: exchange stock / stock.reserved<br/>{commandId, orderId, reservedAt, applied}
      else status REJECTED
        PUB->>B: exchange stock / stock.rejected<br/>{commandId, orderId, reason, rejectedAt, applied, rejected}
      end
      B-->>PUB: publisher confirm
      alt confirmación correcta
        PUB-->>L: confirmado
        L->>B: basicAck(tag)
      else falla de BD o publicación
        L->>B: basicNack(tag, requeue = false)
        Note over L,B: al 5.º intento: stock.release.dlq + basicAck
      end
    end
  end
```

Caso de conflicto de concurrencia por el mismo `commandId`: si dos entregas pasan a la vez
el paso de lectura, una inserta y la otra falla por la PK `command_id`; el listener captura
`DataIntegrityViolationException`, relee con `StockAdjustmentService.find(commandId)`,
republica el resultado almacenado y hace ACK sin volver a mover stock.

## 5. Secuencia — consulta interna de producto

```mermaid
sequenceDiagram
  autonumber
  participant O as fes-order-api
  participant C as ProductController
  participant S as ProductService
  participant L as ProductLookup
  participant R as ProductRepository
  participant DB as PostgreSQL (catalog)

  O->>C: GET /catalog/products/{productId}?ownerAccountId=...
  C->>S: lookup(ownerAccountId, productId)
  S->>L: findOwned(ownerAccountId, productId)
  L->>R: findByIdAndOwnerAccountIdAndDeletedAtIsNull(id, ownerAccountId)
  R->>DB: select from products where id = ? and owner_account_id = ? and deleted_at is null
  alt producto encontrado (published o draft)
    DB-->>R: Product
    R-->>L: Optional.of(Product)
    L-->>S: Product
    S-->>C: ProductLookupResponse.from(product)
    C-->>O: 200 {id, ownerAccountId, name, price, currency, stock, stage}
  else inexistente, eliminado o de otro vendedor
    DB-->>R: vacío
    R-->>L: Optional.empty()
    L-->>C: ProductNotFoundException
    C-->>O: 404 sin datos del producto
  end
```

- `stock` puede ser `null` y `stage` usa la serialización existente `draft`/`published`;
  `order-api` decide si acepta el `stage`.
- Parámetros ausentes o mal formados los rechaza `GlobalExceptionHandler` con 400 sin
  consultar el producto.

## 6. Contratos JSON

Consulta interna (200):

```json
{
  "id": "1a2b3c4d-0000-4000-8000-000000000000",
  "ownerAccountId": "9f8e7d6c-0000-4000-8000-000000000000",
  "name": "Café molido",
  "price": 1200.00,
  "currency": "ARS",
  "stock": 15,
  "stage": "published"
}
```

Entrada de ajuste por `stock.release` (exchange `orders`, routing key `stock.release`):

```json
{
  "eventType": "stock.adjustment",
  "commandId": "8f3c2b1a-0000-4000-8000-000000000000",
  "orderId": "1a2b3c4d-0000-4000-8000-000000000000",
  "occurredAt": "2026-12-31T12:00:00Z",
  "items": [
    { "productId": "uuid-a", "delta": 2 },
    { "productId": "uuid-b", "delta": -1 }
  ]
}
```

Salida `stock.reserved` (exchange `stock`, routing key `stock.reserved` → cola
`order.stock-results`):

```json
{
  "commandId": "8f3c2b1a-0000-4000-8000-000000000000",
  "orderId": "1a2b3c4d-0000-4000-8000-000000000000",
  "reservedAt": "2026-12-31T12:00:01Z",
  "applied": [
    { "productId": "uuid-a", "delta": 2 },
    { "productId": "uuid-b", "delta": -1 }
  ]
}
```

Salida `stock.rejected` parcial (exchange `stock`, routing key `stock.rejected` → cola
`order.stock-results`):

```json
{
  "commandId": "8f3c2b1a-0000-4000-8000-000000000000",
  "orderId": "1a2b3c4d-0000-4000-8000-000000000000",
  "reason": "OUT_OF_STOCK",
  "rejectedAt": "2026-12-31T12:00:01Z",
  "applied": [
    { "productId": "uuid-b", "delta": -1 }
  ],
  "rejected": [
    { "productId": "uuid-a", "delta": 2, "reason": "OUT_OF_STOCK" }
  ]
}
```

- `reason` pertenece a `OUT_OF_STOCK`, `PRODUCT_NOT_FOUND`, `PRODUCT_NOT_AVAILABLE`,
  `INVALID_QUANTITY` o `INVALID_ORDER`; en un rechazo completo por validación `applied` y
  `rejected` van vacíos.
- El comando de liberación por pago existente (`items[].quantity`, sin `eventType`) y los
  mensajes de la reserva inicial (`eventId`, `orderId`, `reservedAt`/`reason`,
  `rejectedAt`) se conservan sin cambios.
