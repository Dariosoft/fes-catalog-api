# Plan 010 — Consulta interna de producto y ajuste de stock para pedidos por WhatsApp

Diseño técnico de `specs/010-order-product-stock-lookup/spec.md` para `catalog-api`.
Respeta `AGENTS.md` y las skills que menciona: `/spring-boot-project-creator` en su
**opción Layered** (sin regenerar el proyecto con Spring Initializr),
`/spring-boot-layered-template` para ubicar la mensajería, los DTOs y las clases nuevas,
y `/clean-code-guard` como guardia de calidad. Cubre los RF-1 … RF-36 y los NFR-1 … NFR-10
de la spec. Agrega una única migración Flyway (`V8`), no agrega dependencias
—el starter `spring-boot-starter-amqp` ya está en `pom.xml`— y no declara exchanges,
colas, bindings, TTL ni DLQ.

## 1. Objetivo técnico

Incorporar en `catalog-api` dos capacidades:

1. La consulta interna `GET /catalog/products/{productId}?ownerAccountId=` que filtra por
   vendedor y productos no eliminados, devuelve el producto con su `stage` aunque esté en
   borrador o no publicado y responde 404 si no existe, fue eliminado o pertenece a otro
   vendedor. **(RF-1 … RF-7)**
2. El ajuste de stock por edición de pedidos en forma de delta, con un `commandId` único
   por edición, idempotencia por `commandId`, aplicación parcial determinista cuando un
   aumento falla (las bajas y los aumentos que se pueden cubrir se aplican y solo se
   rechazan las altas que no se pueden cubrir), publicación de resultados
   `stock.reserved`/`stock.rejected` con
   `commandId`/`orderId` en `order.stock-results` a través del exchange `stock`, y
   reutilización de la topología RabbitMQ existente sin crear topología nueva.
   **(RF-8 … RF-29)**

Todo el contrato HTTP existente, la reserva inicial de `order.placed` y la liberación por
pago de las specs 004 y 005 quedan intactos. **(RF-30 … RF-36, NFR-1 … NFR-10)**

## 2. Alcance y principios

- Capacidad dueña: **catálogo** (`com.friendlyeshop.catalog`). Todo se resuelve con la
  base `catalog`; no se leen ni escriben tablas de otros dominios. **(NFR-1, RF-30)**
- **Layered Architecture**: se usan los paquetes existentes `controller/`, `service/`,
  `repository/`, `model/`, `model/dto/`, `config/` y `exception/` y la extensión
  `messaging/rabbit/` ya presente. No se crean paquetes DDD. **(NFR-6)**
- **Sin topología nueva**: `fes-infra` declara exchanges `orders`/`stock` y colas
  `stock.reserve`, `stock.release` y `order.stock-results`, además de los reintentos y DLQ
  existentes. El servicio solo consume `stock.release` (liberación por pago y ajustes de
  edición) y publica en `stock` con las routing keys existentes `stock.reserved` y
  `stock.rejected`. No crea beans `Queue`, `Exchange`, `Binding`, `Declarables`, TTL ni
  DLX. **(NFR-2, NFR-3, RF-8, RF-9)**
- **Idempotencia por `commandId` para ajustes**: una fila por comando en
  `stock_adjustments`. El `commandId` identifica una edición completa; una reentrega no
  vuelve a tocar stock y republica el resultado almacenado. La idempotencia inicial por
  `orderId` y la liberación por `orderId` no cambian. **(RF-12, RF-29, NFR-7)**
- **Ajuste parcial determinista, no todo o nada**: las bajas se aplican primero y luego
  los aumentos en orden ascendente de `productId`; los aumentos sin stock o con producto
  inexistente/no disponible se rechazan individualmente mientras el resto se aplica. Todo
  queda confirmado en una única transacción junto con el registro del ajuste. **(RF-15 …
  RF-17, RF-21, RF-22, RF-24, NFR-10)**
- **ACK manual**: la recepción se confirma solo después de persistir el resultado y
  publicarlo; una falla transitoria deja el mensaje sin confirmar para que `fes-infra`
  aplique retry o DLQ, y al quinto intento se publica en la DLQ existente y se hace ACK.
  **(RF-19, RF-27, RF-28)**
- **Contrato HTTP preservado**: no se agregan endpoints distintos de la consulta interna
  ni se modifican `/catalog`, publicación, imágenes, Actuator, health checks, métricas o
  variables de entorno. **(RF-31 … RF-34, NFR-4 … NFR-6, NFR-9)**
- **Sin Kafka ni nuevas dependencias**: se sigue usando `spring-boot-starter-amqp`.
  **(RF-35, NFR-2)**

## 3. Estado actual relevante (as-is)

- **Producto**: `model/Product` tiene `ownerAccountId`, `name`, `price`, `currency`,
  `stock` (`Integer`, admite `null`), `stage` (`DRAFT`/`PUBLISHED`), `deletedAt` y
  `version`. Ya expone `isReservable()`, `canCover(int)`, `reserve(int)` y `release(int)`:
  `isReservable` exige `PUBLISHED` y no eliminado; `canCover`/`reserve` tratan `stock ==
  null` como ilimitado; `release` ignora stock nulo y satura al máximo entero.
- **Consulta por dueño**: `ProductLookup.findOwned(ownerAccountId, id)` usa
  `ProductRepository.findByIdAndOwnerAccountIdAndDeletedAtIsNull` y lanza
  `ProductNotFoundException` (404 vía `GlobalExceptionHandler`). Ya cubre la pertenencia,
  la no eliminación y el producto inexistente. `ProductController` está mapeado a
  `/products` y `ApiPathConfig` le añade el prefijo `/catalog`; tiene `GET /products`
  (listado), `POST`, `PUT /{id}` y `DELETE /{id}`, pero no `GET /{id}`.
- **Validación HTTP**: `GlobalExceptionHandler` ya convierte parámetro faltante
  (`MissingServletRequestParameterException`) y tipo inválido
  (`MethodArgumentTypeMismatchException`) en 400, y `ProductNotFoundException` en 404.
- **Reserva inicial (spec 004)**: `OrderPlacedListener` consume `stock.reserve`
  (`@RabbitListener(queues = "stock.reserve")`), `StockReservationService` es idempotente
  por `orderId` con `stock_reservations` (PK `order_id`), bloquea productos con
  `ProductRepository.findByIdForUpdate` en orden ascendente y publica con
  `StockResultPublisher` en el exchange `stock` el resultado almacenado
  (`StockReservedMessage`/`StockRejectedMessage`).
- **Liberación por pago (spec 005)**: `StockReleaseListener` consume `stock.release` con
  ack manual; `StockReleaseMessageReader` lee `{commandId, orderId, occurredAt,
  items:[{productId, quantity}]}`; `StockReleaseService` ignora `commandId`, busca la
  reserva por `orderId` con bloqueo, solo actúa si está `RESERVED`, suma cantidades de
  productos y marca la reserva `RELEASED`. No publica evento de resultado.
- **Reintentos/DLQ**: `RetryAttempts.of(message, retryQueue)` cuenta `x-death` y
  `StockReleaseDeadLetterPublisher` publica en `stock.release.dlq`; el listener hace NACK
  sin reencolar mientras queden intentos y, al quinto, publica en la DLQ y hace ACK.
- **Publicador de resultados**: `StockResultPublisher` publica con `RabbitTemplate` y
  publisher confirms (`CorrelationData`), espera la confirmación del broker y lanza
  `StockResultPublishException` si falla; hoy solo entiende `StockReservation`.
- **Migraciones**: existen `V1` … `V7`; la última es `V7__add_product_public_id_and_slug.sql`.
  No hay tabla de ajustes de edición.
- **Pruebas existentes**: cubren producto, controladores HTTP, reserva y liberación,
  readers/listeners/publishers y migraciones con Testcontainers; deben seguir verdes.
- **Topología de `fes-infra`**: bindings `orders/order.placed → stock.reserve`,
  `orders/stock.release → stock.release`, `stock/stock.reserved → order.stock-results` y
  `stock/stock.rejected → order.stock-results`. El único enlace de comando existente para
  ediciones sin crear topología es `orders/stock.release → stock.release`; por eso el
  ajuste de edición completa se recibe por la cola existente `stock.release`.

## 4. Decisiones técnicas (motivo y RF)

| # | Decisión | Motivo | RF |
|---|---|---|---|
| D1 | Agregar `GET /products/{id}?ownerAccountId=` en `ProductController`, atendido por `ProductService` con `ProductLookup.findOwned`. | Reutiliza el filtro por dueño y no eliminado ya existente y el manejo HTTP 400/404 existente. | RF-1 … RF-7 |
| D2 | Nueva respuesta `ProductLookupResponse(id, ownerAccountId, name, price, currency, stock, stage)` con `from(Product)`. | Expone solo el contrato pedido, incluido `stage` en borrador, sin arrastrar imágenes, categoría ni descripción. | RF-2, RF-3, RF-6, RF-7 |
| D3 | No tocar `ProductLookup`/`ProductRepository` para la consulta: `findByIdAndOwnerAccountIdAndDeletedAtIsNull` ya responde 404 en otro dueño, eliminado o inexistente. | Mantiene la consulta existente y evita duplicar reglas. | RF-5 |
| D4 | El ajuste de edición viaja como un único comando delta por `stock.release`, con `eventType: "stock.adjustment"`, `commandId`, `orderId`, `occurredAt` e ítems `{productId, delta}` (delta positivo reserva; negativo libera). | Reutiliza la cola/enlace existente y se distingue explícitamente del comando de liberación por pago (`items[].quantity` sin `eventType`). | RF-8, RF-9, RF-10, RF-11 |
| D5 | `StockReleaseListener` despacha al camino de ajuste cuando el cuerpo declara `eventType: "stock.adjustment"`; en caso contrario conserva intacto el camino de `StockReleaseService`. | Un solo consumidor sobre la cola existente evita consumidores competidores y mantiene la liberación por pago sin cambios. | RF-8, RF-9, RF-29 |
| D6 | Nueva migración `V8__create_stock_adjustments.sql` con cabecera `stock_adjustments` (PK `command_id`) e ítems `stock_adjustment_items` (PK `command_id, product_id`). | La PK `command_id` garantiza la idempotencia física; los ítems guardan el resultado determinista aplicado/rechazado para republicarlo. | RF-12, RF-23 … RF-25, NFR-7 |
| D7 | Enums nuevos `AdjustmentStatus {APPLIED, REJECTED}`; se reutiliza `RejectionReason` existente. | Vocabulario cerrado y coherente con los motivos `OUT_OF_STOCK`, `PRODUCT_NOT_FOUND`, `PRODUCT_NOT_AVAILABLE`, `INVALID_QUANTITY`, `INVALID_ORDER`. | RF-15 … RF-20, RF-24, RF-25 |
| D8 | `StockAdjustment` como entidad raíz `Persistable<UUID>` con `items` en carga `@EntityGraph`; `StockAdjustmentItem` con `productId`, `delta`, `outcome` y `reason`. | Permite reconstruir y republicar el resultado sin abrir transacciones tardías ni consultar ítems desde fuera del servicio. | RF-12, RF-23 … RF-25 |
| D9 | `StockAdjustmentService` agrupa deltas firmados por producto en `TreeMap<UUID, Long>`, con control de desbordamiento y validación de delta entero distinto de cero. | Suma repetidos antes de validar stock y hace determinista el orden de bloqueo y de resultado. | RF-18, RF-21, RF-22 |
| D10 | Dentro de una única transacción se bloquean todos los productos referenciados con `findByIdForUpdate` en orden ascendente de `productId`, se aplican primero los deltas negativos con `Product.release(-delta)` y luego los positivos con `canCover`/`reserve`. | Evita deadlocks, sobreventa y stock negativo; garantiza que las bajas se apliquen aunque un alta falle y que el resultado sea atómico. | RF-10, RF-11, RF-13 … RF-17, RF-22, NFR-10 |
| D11 | Un delta negativo sobre producto inexistente no se aplica y queda como rechazado `PRODUCT_NOT_FOUND`; sobre producto existente se libera aunque esté despublicado o eliminado. | Coincide con la liberación existente (el stock vuelve aunque el producto ya no se publique) y deja constancia determinista en el resultado. | RF-11, RF-22, RF-24 |
| D12 | Un delta positivo requiere producto existente y `isReservable()`; si no, se rechaza solo esa alta con `PRODUCT_NOT_FOUND`/`PRODUCT_NOT_AVAILABLE`; si no cubre, con `OUT_OF_STOCK`. El stock nulo cubre siempre sin cambiar. | Aplica la regla de no todo o nada y conserva el tratamiento de stock nulo ilimitado de las specs 004/005. | RF-15 … RF-17, RF-26, NFR-10 |
| D13 | Un delta inválido (nulo, cero, no entero o suma fuera de rango de cantidad) o ítems estructuralmente inválidos rechazan el ajuste completo con `INVALID_QUANTITY`/`INVALID_ORDER` sin tocar stock y publican `stock.rejected`. | Separa errores de contrato (todo el comando inválido) de fallos de negocio (parcial determinista). | RF-18, RF-20, RF-25 |
| D14 | Para un ajuste con rechazos, el motivo global se elige con precedencia fija `PRODUCT_NOT_FOUND`, `PRODUCT_NOT_AVAILABLE`, `OUT_OF_STOCK` y los ítems se ordenan por `productId`; cada ítem rechazado conserva su motivo. | Hace determinista el `reason` del evento cuando hay varios rechazos y permite a `fes-order-api` revertir solo lo rechazado. | RF-22, RF-24 |
| D15 | Resultados de ajuste con nuevos mensajes `StockAdjustmentReservedMessage`/`StockAdjustmentRejectedMessage` publicados en las mismas routing keys `stock.reserved`/`stock.rejected` del exchange `stock`, con `commandId`, `orderId`, `applied`, `rejected` y `reason`. | Reutiliza los bindings existentes hacia `order.stock-results` y conserva sin cambios los mensajes de la reserva inicial (`eventId`). | RF-23 … RF-25 |
| D16 | `StockResultPublisher` suma `publishAdjustment(StockAdjustment)` reutilizando la confirmación del broker; el listener hace ACK después de la confirmación. | Mantiene la garantía de no confirmar trabajo sin publicar y permite republicar el resultado almacenado. | RF-23 … RF-25, RF-27, RF-28 |
| D17 | Un comando de ajuste sin `commandId` u `orderId` utilizable no se persiste ni publica: NACK sin reencolar hasta 5 intentos y luego `stock.release.dlq` + ACK; un fallo transitorio sigue el mismo camino. | No hay comando al que asociar resultado; reutiliza retry/DLQ existentes de `stock.release`. | RF-19, RF-27 |
| D18 | Conflicto de PK por dos entregas concurrentes del mismo `commandId`: la transacción perdedora revierte y el listener relee el ajuste almacenado por `commandId` y republica su resultado. | Asegura un solo cambio de stock y ACK correcto ante duplicados concurrentes. | RF-12, RF-13, RF-28 |
| D19 | No se modifica `stock_reservations`, ni `ReservationStatus`, ni `StockReleaseService`/su contrato; los ajustes no marcan `RELEASED` la reserva del pedido. | Preserva la idempotencia y el comportamiento acordado en specs 004 y 005. | RF-29 |
| D20 | No se agregan controladores fuera de la consulta interna, ni dependencias, ni variables de entorno, ni beans de topología. | Mantiene `/catalog`, Actuator, health checks, métricas, envs y la limitación de `fes-infra`. | RF-31 … RF-35, NFR-2 … NFR-5 |

## 5. Estructura objetivo (Layered)

```text
src/main/java/com/friendlyeshop/catalog
├── controller/
│   └── ProductController                    # + GET /{id}?ownerAccountId=        RF-1,4,5
├── service/
│   ├── ProductService                       # + lookup(ownerAccountId, id)      RF-1..7
│   ├── StockReservationService              # sin cambios                       RF-29
│   ├── StockReleaseService                  # sin cambios (liberación por pago) RF-8,29
│   └── StockAdjustmentService               # NUEVO: ajuste delta y resultado   RF-9..28
├── repository/
│   ├── ProductRepository                    # sin cambios (usa findByIdForUpdate) RF-13
│   └── StockAdjustmentRepository            # NUEVO                             RF-12,23..25
├── model/
│   ├── Product                              # sin cambios (reusa reserve/release) RF-10,11,26
│   ├── StockAdjustment                      # NUEVO @Entity                     RF-12,23..25
│   ├── StockAdjustmentItem                  # NUEVO @Entity                     RF-22,24
│   └── enums/
│       ├── AdjustmentStatus                 # NUEVO APPLIED/REJECTED            RF-23..25
│       └── RejectionReason                  # existente, sin cambios            RF-15..20
├── model/dto/out/
│   └── ProductLookupResponse                # NUEVO respuesta de la consulta    RF-2,3,6,7
├── messaging/rabbit/
│   ├── listener/
│   │   ├── OrderPlacedListener              # sin cambios                       RF-8,29
│   │   └── StockReleaseListener             # + despacho de ajuste delta        RF-8,9,19,27
│   ├── reader/
│   │   ├── StockReleaseMessageReader        # sin cambios para liberación pago  RF-29
│   │   └── StockAdjustmentMessageReader     # NUEVO: detecta y lee el ajuste    RF-9,18..20
│   ├── model/dto/
│   │   ├── StockAdjustmentMessage           # NUEVO commandId/orderId/items     RF-9
│   │   ├── StockAdjustmentItemMessage       # NUEVO productId/delta             RF-9,10,11
│   │   ├── StockAdjustmentReservedMessage   # NUEVO resultado éxito             RF-23
│   │   ├── StockAdjustmentRejectedMessage   # NUEVO resultado parcial/rechazo   RF-24,25
│   │   ├── StockAdjustmentAppliedItem       # NUEVO delta aplicado              RF-23,24
│   │   ├── StockAdjustmentRejectedItem      # NUEVO delta rechazado + reason    RF-24
│   │   ├── StockReservedMessage             # sin cambios                       RF-29
│   │   └── StockRejectedMessage             # sin cambios                       RF-29
│   └── publisher/
│       ├── StockResultPublisher             # + publishAdjustment(...)          RF-23..25,28
│       ├── StockReserveDeadLetterPublisher  # sin cambios                       RF-29
│       └── StockReleaseDeadLetterPublisher  # reutilizado para DLQ del ajuste   RF-19,27
├── config/RabbitMessagingConfig             # sin cambios                       RF-8,33
├── exception/                               # sin cambios (404/400 ya existen)  RF-4,5
└── util/                                    # sin cambios                       RF-31
src/main/resources/
├── application.yaml                         # sin cambios                       RF-32,33
└── db/migration/
    ├── V1 ... V7                            # sin cambios                       RF-30
    └── V8__create_stock_adjustments.sql     # NUEVA                             RF-12,23..25
```

Decisiones de ubicación según `/spring-boot-layered-template`:

- La consulta interna vive en el `ProductController` existente y delega en
  `ProductService`; el controlador sigue delgado y no accede a repositorios.
  `ProductLookupResponse` es DTO de salida en `model/dto/out/` y tiene `from(Product)`.
- `StockAdjustmentService` coordina bloqueo, validación, aplicación y persistencia; el
  dueño del stock sigue siendo la entidad `Product`.
- `StockAdjustment` y `StockAdjustmentItem` son entidades JPA en `model/`; los enums en
  `model/enums/`; los payloads del broker en `messaging/rabbit/model/dto/` (nunca en
  `model/`).
- Los readers tolerantes viven en `messaging/rabbit/reader/`; los listeners en
  `messaging/rabbit/listener/`; los publishers en `messaging/rabbit/publisher/`.
  `StockReleaseListener` ya existe y se amplía en lugar de crear un segundo consumidor
  sobre la misma cola.
- No se crean paquetes `client/`, `http/`, `auth/`, `security/`, `mapper/`, `validation/`
  ni `util/` nuevos.

## 6. Migración Flyway — RF-12, RF-23 … RF-25

Archivo nuevo `src/main/resources/db/migration/V8__create_stock_adjustments.sql`:

```sql
CREATE TABLE stock_adjustments (
    command_id UUID PRIMARY KEY,
    order_id UUID NOT NULL,
    status VARCHAR(20) NOT NULL CHECK (status IN ('APPLIED', 'REJECTED')),
    reason VARCHAR(30) NULL CHECK (reason IN (
        'OUT_OF_STOCK',
        'PRODUCT_NOT_FOUND',
        'PRODUCT_NOT_AVAILABLE',
        'INVALID_QUANTITY',
        'INVALID_ORDER'
    )),
    processed_at TIMESTAMPTZ NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    CONSTRAINT stock_adjustments_result_check CHECK (
        (status = 'APPLIED' AND reason IS NULL)
        OR
        (status = 'REJECTED' AND reason IS NOT NULL)
    )
);

CREATE INDEX stock_adjustments_order_id_idx
    ON stock_adjustments (order_id);

CREATE TABLE stock_adjustment_items (
    command_id UUID NOT NULL REFERENCES stock_adjustments (command_id) ON DELETE CASCADE,
    product_id UUID NOT NULL,
    delta INTEGER NOT NULL,
    outcome VARCHAR(20) NOT NULL CHECK (outcome IN ('APPLIED', 'REJECTED')),
    reason VARCHAR(30) NULL CHECK (reason IN (
        'OUT_OF_STOCK',
        'PRODUCT_NOT_FOUND',
        'PRODUCT_NOT_AVAILABLE',
        'INVALID_QUANTITY',
        'INVALID_ORDER'
    )),
    PRIMARY KEY (command_id, product_id),
    CONSTRAINT stock_adjustment_items_outcome_check CHECK (
        (outcome = 'APPLIED' AND reason IS NULL)
        OR
        (outcome = 'REJECTED' AND reason IS NOT NULL)
    )
);
```

- No se edita `V1` … `V7` ni `stock_reservations`. **(AGENTS.md; RF-29, RF-30)**
- Hibernate valida el esquema con `ddl-auto: validate`: las entidades deben coincidir con
  ambas tablas.
- `stock_adjustments.command_id` es la garantía física de idempotencia por edición.
- Los ítems guardan solo el delta agregado por `productId` y su resultado (aplicado o
  rechazado con motivo), suficiente para republicar el resultado determinista sin volver
  a calcularlo. **(RF-22, RF-24, NFR-7)**
- No se guarda una reserva de pedido alternativa: los ajustes son independientes de
  `stock_reservations` y no marcan `RELEASED` la reserva inicial. **(RF-29)**

## 7. Diagnóstico HTTP — consulta interna (RF-1 … RF-7)

### 7.1 Endpoint

En `ProductController`, junto a los métodos actuales:

```java
@GetMapping("/{id}")
public ProductLookupResponse get(
        @PathVariable UUID id,
        @RequestParam UUID ownerAccountId) {
    return productService.lookup(ownerAccountId, id);
}
```

Con `ApiPathConfig` el endpoint queda en
`GET /catalog/products/{productId}?ownerAccountId=`. **(RF-1)**

### 7.2 Servicio y DTO

En `ProductService`:

```java
@Transactional(readOnly = true)
public ProductLookupResponse lookup(UUID ownerAccountId, UUID productId) {
    Product product = productLookup.findOwned(ownerAccountId, productId);
    return ProductLookupResponse.from(product);
}
```

`ProductLookupResponse` en `model/dto/out/`:

```java
public record ProductLookupResponse(
        UUID id,
        UUID ownerAccountId,
        String name,
        BigDecimal price,
        Currency currency,
        Integer stock,
        ProductStage stage) {

    public static ProductLookupResponse from(Product product) { ... }
}
```

- Campos exactos: `id`, `ownerAccountId`, `name`, `price`, `currency`, `stock`, `stage`.
  **(RF-2)**
- `stock` se serializa `null` cuando no está configurado. **(RF-3)**
- `stage` usa el `@JsonValue` existente de `ProductStage` (`draft`/`published`); un producto
  de la cuenta en borrador o no publicado también devuelve 200 con su `stage`. **(RF-6)**
- `productLookup.findOwned` responde 404 vía `ProductNotFoundException` si el producto no
  existe, está eliminado o es de otra cuenta; no expone datos. **(RF-5)**
- `ProductLookupResponse.from` solo lee valores vigentes, sin recalcular ni convertir.
  **(RF-7)**
- La consulta es de solo lectura y no modifica estado ni stock. **(RF-7, NFR-9)**
- Los parámetros inválidos o ausentes ya son 400 por `GlobalExceptionHandler`
  (`MissingServletRequestParameterException`, `MethodArgumentTypeMismatchException`).
  **(RF-4, RF-33, RF-34)**

## 8. Modelo y persistencia del ajuste

### 8.1 Enums

- `model/enums/AdjustmentStatus`: `APPLIED`, `REJECTED`. Se usa como estado de la cabecera
  y como resultado por ítem.
- `model/enums/RejectionReason`: se reutiliza el enum existente con `OUT_OF_STOCK`,
  `PRODUCT_NOT_FOUND`, `PRODUCT_NOT_AVAILABLE`, `INVALID_QUANTITY` e `INVALID_ORDER`.
  **(RF-15 … RF-20)**

### 8.2 Entidades

`model/StockAdjustment`:

```java
@Entity
@Table(name = "stock_adjustments")
@Getter
public class StockAdjustment implements Persistable<UUID> {

    @Id
    @Column(name = "command_id", nullable = false)
    private UUID commandId;

    @Transient
    private boolean fresh = true;

    @Column(name = "order_id", nullable = false)
    private UUID orderId;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 20)
    private AdjustmentStatus status;

    @Enumerated(EnumType.STRING)
    @Column(name = "reason", length = 30)
    private RejectionReason reason;

    @Column(name = "processed_at", nullable = false)
    private Instant processedAt;

    @OneToMany(cascade = CascadeType.ALL, orphanRemoval = true, fetch = FetchType.LAZY)
    @JoinColumn(name = "command_id", nullable = false)
    @OrderBy("productId ASC")
    private List<StockAdjustmentItem> items = new ArrayList<>();

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected StockAdjustment() { }
}
```

`model/StockAdjustmentItem`:

```java
@Entity
@Table(name = "stock_adjustment_items")
@Getter
@IdClass(StockAdjustmentItemId.class)
public class StockAdjustmentItem {

    @Id
    @Column(name = "command_id", nullable = false)
    private UUID commandId;

    @Id
    @Column(name = "product_id", nullable = false)
    private UUID productId;

    @Column(name = "delta", nullable = false)
    private int delta;

    @Enumerated(EnumType.STRING)
    @Column(name = "outcome", nullable = false, length = 20)
    private AdjustmentStatus outcome;

    @Enumerated(EnumType.STRING)
    @Column(name = "reason", length = 30)
    private RejectionReason reason;
}
```

- `StockAdjustmentItemId` es la clase de identidad compuesta `(commandId, productId)` en
  `model/` (no es entidad ni DTO de transporte).
- Fábricas de dominio: `StockAdjustment.applied(commandId, orderId, items, now)` y
  `StockAdjustment.rejected(commandId, orderId, reason, items, now)`; cada ítem se crea
  con `applied(commandId, productId, delta)` o `rejected(commandId, productId, delta,
  reason)`. Las fábricas validan coherencia entre estado, motivo y resultado de ítems.
- `isNew()`/`markPersisted()` siguen el patrón `Persistable` de `StockReservation` para
  evitar selects innecesarios con UUID asignado. **(RF-12, NFR-7)**

### 8.3 Repositorio

`repository/StockAdjustmentRepository`:

```java
public interface StockAdjustmentRepository extends JpaRepository<StockAdjustment, UUID> {

    @EntityGraph(attributePaths = "items")
    Optional<StockAdjustment> findDetailedByCommandId(UUID commandId);
}
```

- `findDetailedByCommandId` evita `LazyInitializationException` al publicar el resultado
  fuera de la transacción y conserva el orden de ítems por `productId`.
- No se agrega bloqueo pesimista sobre el ajuste: la PK `command_id` resuelve la
  idempotencia y los productos se bloquean en `ProductRepository.findByIdForUpdate`.

## 9. Mensajería RabbitMQ

### 9.1 Contrato de entrada del ajuste — RF-9 … RF-18

El ajuste completo viaja como un único mensaje por la cola existente `stock.release`
(enlazada a `orders/stock.release`), distinguible del comando de liberación por pago:

```json
{
  "eventType": "stock.adjustment",
  "commandId": "8f3c2b1a-0000-4000-8000-000000000000",
  "orderId": "1a2b3c4d-0000-4000-8000-000000000000",
  "occurredAt": "2026-12-31T12:00:00Z",
  "items": [
    { "productId": "uuid-producto-a", "delta": 2 },
    { "productId": "uuid-producto-b", "delta": -1 }
  ]
}
```

- `eventType` distingue el ajuste; el comando de liberación por pago existente no lo trae
  y conserva su contrato `{commandId, orderId, occurredAt, items:[{productId,
  quantity}]}`. **(RF-8, RF-9, RF-29)**
- `delta` positivo reserva altas o diferencias positivas; `delta` negativo libera bajas o
  diferencias negativas. **(RF-10, RF-11)**
- `commandId` es único por edición y clave de idempotencia. **(RF-9, RF-12)**

### 9.2 Reader y despacho — RF-9, RF-18 … RF-20

`messaging/rabbit/reader/StockAdjustmentMessageReader` (JSON tolerante):

- `boolean isAdjustment(byte[] body)`: parsea el JSON y devuelve `true` solo si
  `eventType` es textual `"stock.adjustment"`. Un JSON inválido devuelve `false` y cae al
  camino existente de liberación (que lo rechaza/reintenta como hoy).
- `Optional<StockAdjustmentMessage> read(byte[] body)`:
  - `commandId` y `orderId` deben ser UUID textuales válidos; si falta o es inválido
    devuelve `Optional.empty()` (el listener reintenta y descarta sin resultado).
  - `occurredAt` se lee como `Instant` o queda `null` si falta/es inválido.
  - `items` se lee como lista tolerante; un ítem no objeto produce
    `StockAdjustmentItemMessage(null, null)`; `productId` inválido queda `null`; `delta`
    no entero, fuera de rango `int` o ausente queda `null`.
- `StockAdjustmentMessage` y `StockAdjustmentItemMessage` viven en
  `messaging/rabbit/model/dto/`.

`StockReleaseListener.onStockRelease(Message, Channel)`:

1. Si `StockAdjustmentMessageReader.isAdjustment(body)` es `true`, sigue el camino de
   ajuste; si no, ejecuta exactamente el camino actual de `StockReleaseMessageReader` +
   `StockReleaseService.release` sin cambios. **(RF-8, RF-29)**
2. Camino de ajuste:
   - Lee con `StockAdjustmentMessageReader.read(body)`. Si está vacío, `rejectOrDeadLetter`
     (NACK sin reencolar hasta 5 intentos; al quinto `StockReleaseDeadLetterPublisher` →
   `stock.release.dlq` + ACK) sin publicar resultado. **(RF-19, RF-27)**
   - Llama `stockAdjustmentService.adjust(message)`.
   - Publica el resultado almacenado con `stockResultPublisher.publishAdjustment(adjustment)`.
   - Hace `channel.basicAck(tag, false)`.
   - Ante `DataIntegrityViolationException` por conflicto de `commandId` concurrente,
     relee con `stockAdjustmentService.find(commandId)`: si existe, republica su resultado
     y hace ACK; si no, `rejectOrDeadLetter`. **(RF-12, RF-13)**
   - Ante cualquier otro `RuntimeException` (BD o publicación), `rejectOrDeadLetter`.
     **(RF-27, RF-28)**

### 9.3 Resultados del ajuste — RF-23 … RF-25, RF-28

`messaging/rabbit/model/dto/`:

```java
public record StockAdjustmentReservedMessage(
        UUID commandId,
        UUID orderId,
        Instant reservedAt,
        List<StockAdjustmentAppliedItem> applied) { }

public record StockAdjustmentRejectedMessage(
        UUID commandId,
        UUID orderId,
        RejectionReason reason,
        Instant rejectedAt,
        List<StockAdjustmentAppliedItem> applied,
        List<StockAdjustmentRejectedItem> rejected) { }

public record StockAdjustmentAppliedItem(UUID productId, int delta) { }

public record StockAdjustmentRejectedItem(UUID productId, int delta, RejectionReason reason) { }
```

`StockResultPublisher` agrega:

```java
public void publishAdjustment(StockAdjustment adjustment) {
    if (adjustment.getStatus() == AdjustmentStatus.APPLIED) {
        publishConfirmed(RESERVED_ROUTING_KEY, StockAdjustmentReservedMessage.from(adjustment));
    } else {
        publishConfirmed(REJECTED_ROUTING_KEY, StockAdjustmentRejectedMessage.from(adjustment));
    }
}
```

- `APPLIED` → exchange `stock`, routing key `stock.reserved`, payload
  `{commandId, orderId, reservedAt, applied:[{productId, delta}]}`. Llega a
  `order.stock-results` por el binding existente. **(RF-23)**
- `REJECTED` (parcial o completo) → exchange `stock`, routing key `stock.rejected`, payload
  `{commandId, orderId, reason, rejectedAt, applied:[...], rejected:[{productId, delta,
  reason}]}`. `applied` incluye las bajas y los aumentos aprobados; `rejected` incluye
  cada aumento rechazado y cada baja no aplicable, ordenados por `productId`. **(RF-24,
  RF-25)**
- `reservedAt`/`rejectedAt` se derivan de `processedAt` almacenado, por lo que la
  reentrega republica exactamente el mismo resultado. **(RF-12, RF-28)**
- `StockResultPublisher.publish(StockReservation)` y los mensajes
  `StockReservedMessage`/`StockRejectedMessage` de la reserva inicial no cambian.
  **(RF-29)**
- Se reutiliza la espera de publisher confirms (`CorrelationData`) ya existente: si el
  broker no confirma, se lanza `StockResultPublishException` y el listener no hace ACK.
  **(RF-27, RF-28)**

### 9.4 Reintentos y DLQ — RF-19, RF-27

- El camino de ajuste usa `RetryAttempts.of(message, "stock.release.retry")` y el
  `StockReleaseDeadLetterPublisher` existente (`stock.release.dlq`). No se agregan colas,
  routing keys ni DLQ. **(RF-8, NFR-3)**
- Mientras el intento sea menor a 5: `channel.basicNack(tag, false, false)`. Al quinto:
  publicar el mensaje original en `stock.release.dlq` y `channel.basicAck(tag, false)`.
  **(RF-19, RF-27)**
- El camino de liberación por pago conserva su lógica actual de reintentos y DLQ.
  **(RF-29)**

## 10. `StockAdjustmentService` — algoritmo (RF-9 … RF-29)

### 10.1 API

```java
@Service
public class StockAdjustmentService {

    @Transactional
    public StockAdjustment adjust(StockAdjustmentMessage message) { ... }

    @Transactional(readOnly = true)
    public Optional<StockAdjustment> find(UUID commandId) { ... }
}
```

Dependencias: `StockAdjustmentRepository`, `ProductRepository`. Usa `Instant.now()` para
`processedAt`. No depende de `StockReservationRepository` ni de `StockReleaseService`.
**(RF-29)**

### 10.2 Flujo de `adjust`

1. **Idempotencia**: `stockAdjustmentRepository.findDetailedByCommandId(commandId)`. Si
   existe, devolverlo sin tocar stock ni bloquear productos. **(RF-12)**
2. **Estructura**: si `items` es nulo o vacío o algún ítem es nulo o tiene `productId`
   nulo, persistir `StockAdjustment.rejected(commandId, orderId, INVALID_ORDER, List.of(),
   now)` y devolverlo sin tocar stock. **(RF-20, RF-25)**
3. **Cantidad**: si algún `delta` es nulo o cero, persistir `REJECTED` con
   `INVALID_QUANTITY` y devolverlo sin tocar stock. **(RF-18, RF-25)**
4. **Agregación**: sumar deltas firmados por `productId` en un `TreeMap<UUID, Long>`; si
   la magnitud del total por producto supera `Integer.MAX_VALUE` (positiva o negativa),
   persistir `REJECTED` con `INVALID_QUANTITY` y devolverlo sin tocar stock. El árbol deja
   el orden ascendente de `productId`. **(RF-18, RF-21)**
5. **Bloqueo**: para cada `productId` ordenado, obtener el producto con
   `productRepository.findByIdForUpdate(productId)` y guardar `productId → Product` en un
   `LinkedHashMap`. **(RF-13)**
6. **Bajas primero**: recorrer el mapa ordenado y procesar los deltas negativos:
   - Producto inexistente: ítem `REJECTED` con `PRODUCT_NOT_FOUND`; no se modifica stock.
   - Producto existente: `product.release(-delta)`; ítem `APPLIED`. `stock == null` no
     cambia el valor y se considera aplicado. **(RF-11, RF-22, RF-26, NFR-10)**
7. **Aumentos después**: recorrer el mapa ordenado y procesar los deltas positivos:
   - Producto inexistente: ítem `REJECTED` con `PRODUCT_NOT_FOUND`.
   - Producto no `isReservable()` (borrador, despublicado o eliminado): ítem `REJECTED`
     con `PRODUCT_NOT_AVAILABLE`.
   - Producto que no cumple `canCover(delta)`: ítem `REJECTED` con `OUT_OF_STOCK`.
   - En cualquier otro caso: `product.reserve(delta)`; ítem `APPLIED`. Stock nulo se
     confirma sin reducir. **(RF-10, RF-15 … RF-17, RF-22, RF-26, NFR-10)**
8. **Neto cero**: los productos cuyo delta agregado es cero se registran como ítems
   `APPLIED` con `delta = 0` sin invocar `reserve`/`release`. **(RF-21)**
9. **Estado global**: si algún ítem quedó `REJECTED`, el ajuste es `REJECTED` con motivo
   global elegido por precedencia fija `PRODUCT_NOT_FOUND`, `PRODUCT_NOT_AVAILABLE`,
   `OUT_OF_STOCK` (y luego por `productId` ascendente) y se guardan todos los ítems
   aplicados y rechazados; si no hay rechazos, el ajuste es `APPLIED` con `reason = null`.
   **(RF-14, RF-22, RF-24)**
10. **Persistencia atómica**: guardar el `StockAdjustment` con sus ítems con
    `saveAndFlush` dentro de la misma transacción que modifica los productos. Un error de
    BD revierte stock y registro juntos. **(RF-28, NFR-7, NFR-10)**

### 10.3 Concurrencia e idempotencia

- Los productos se bloquean con `PESSIMISTIC_WRITE` en orden ascendente de `productId`
  antes de leer o modificar stock; dos ajustes sobre el mismo producto se serializan y el
  segundo ve el stock resultante del primero, evitando sobreventa y negativos.
  **(RF-13, RF-14)**
- Un rechazo parcial no revierte las bajas ni los aumentos aprobados: el resultado
  determinista se confirma en una sola transacción, sin compensación posterior y sin
  reintentar las altas rechazadas. **(RF-15 … RF-17, RF-22, NFR-10)**
- Dos entregas concurrentes del mismo `commandId`: ambas pueden pasar el paso 1; una
  inserta y la otra falla por PK. La transacción perdedora revierte sus cambios de stock;
  el listener relee el ajuste almacenado (`find`) y republica su resultado.
  **(RF-12, RF-13, RF-28)**
- Un `commandId` identifica una única edición y no se reutiliza entre ediciones distintas.
  Un `commandId` distinto para el mismo `orderId` se procesa como un ajuste nuevo sin
  consultar ni modificar `stock_reservations`. **(RF-29)**

## 11. Contratos JSON

### 11.1 Consulta interna — RF-2, RF-3, RF-6

```http
GET /catalog/products/{productId}?ownerAccountId={sellerAccountId}
```

200:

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

- `stock` puede ser `null`; `stage` puede ser `draft` o `published`. **(RF-3, RF-6)**
- 400 si `productId` o `ownerAccountId` faltan o son inválidos; 404 si no existe, está
  eliminado o es de otro vendedor. **(RF-4, RF-5)**

### 11.2 Entrada de ajuste por `stock.release` — RF-9, RF-10, RF-11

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

El comando de liberación por pago existente (`items[].quantity`, sin `eventType`) sigue
funcionando igual en la misma cola. **(RF-8, RF-29)**

### 11.3 Resultado de ajuste en `stock` → `order.stock-results`

`stock.reserved` (ajuste completo aplicado) — RF-23:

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

`stock.rejected` (ajuste parcial o rechazado completo) — RF-24, RF-25:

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

- En un rechazo completo por `INVALID_ORDER`/`INVALID_QUANTITY`, `applied` y `rejected`
  quedan vacíos y `reason` lleva el motivo de validación. **(RF-18, RF-20, RF-25)**
- Los eventos de la reserva inicial siguen siendo `StockReservedMessage` (`eventId`,
  `orderId`, `reservedAt`) y `StockRejectedMessage` (`eventId`, `orderId`, `reason`,
  `rejectedAt`), sin cambios. **(RF-29)**

## 12. Conservación de contratos existentes — RF-29 … RF-36, NFR-4 … NFR-9

- No se agregan controladores ni rutas distintas del `GET /products/{id}` de la consulta
  interna; `/catalog`, publicación, categorías, imágenes y filtro por vendedor no cambian.
  **(RF-31, RF-34, NFR-4)**
- Actuator, health checks y métricas no se tocan; se conservan los logs operativos de
  ajustes aplicados, parciales, rechazados y mensajes descartados. **(RF-32, NFR-8)**
- Se conservan `DATABASE_*`, `RABBITMQ_*`, `S3_*`, `PUBLIC_API_BASE_URL`,
  `BROWSER_ORIGINS` y `SERVER_PORT`; no se agregan secretos ni configuración.
  **(RF-33, NFR-5)**
- No se agregan dependencias ni Kafka; se mantiene `spring-boot-starter-amqp`.
  **(RF-35, NFR-2)**
- No se declaran beans `Queue`/`Exchange`/`Binding`/`Declarables` ni TTL/DLX; solo se usan
  nombres de exchanges, colas y routing keys existentes. **(NFR-3)**
- La reserva inicial (`OrderPlacedListener`, `StockReservationService`) y la liberación
  por pago (`StockReleaseService`, `StockReleaseMessageReader`) no cambian de contrato ni
  de idempotencia. **(RF-8, RF-29)**
- No se incorporan estados, timeline, totales, permisos, direcciones ni notificaciones de
  pedidos; el servicio solo escribe `products.stock`, `stock_reservations` y
  `stock_adjustments`/`stock_adjustment_items` en la base `catalog`. **(RF-30, RF-36,
  NFR-1)**
- Nombres, tablas, eventos y documentación técnica en inglés; mensajes visibles al
  usuario en español. **(NFR-6)**

## 13. Pruebas

| Área | Qué verifica | RF |
|---|---|---|
| `ProductControllerWebTest` (ampliado) | `GET /catalog/products/{id}?ownerAccountId=` devuelve 200 con los siete campos, `stock` nulo, `stage` draft y published; 400 por `ownerAccountId` ausente/inválido o `productId` inválido; 404 por producto inexistente/eliminado/otro dueño sin datos del producto. | RF-1 … RF-7 |
| `ProductServiceTest` / `ProductLookupTest` (ampliados) | `lookup` delega en `findOwned`, no modifica el producto y mapea vigentes; no recalcula precio/moneda/stock. | RF-2, RF-3, RF-6, RF-7 |
| `StockAdjustmentTest` / `StockAdjustmentItemTest` (unitarios) | Fábricas `applied`/`rejected` mantienen estado, motivo y coherencia de ítems; orden de ítems. | RF-12, RF-22 … RF-25 |
| `StockAdjustmentMessageReaderTest` (unitario) | Detecta `eventType: stock.adjustment`; lee contrato mínimo e ignora extras; `commandId`/`orderId` ausentes o inválidos devuelven vacío; `delta` no entero/ausente queda nulo; ítems inválidos no rompen el parseo. | RF-9, RF-18 … RF-20 |
| `StockAdjustmentServiceTest` (unitario) | Éxito con altas y bajas; bajas primero; parcial con baja aplicada y alta rechazada por `OUT_OF_STOCK`; `PRODUCT_NOT_FOUND` en alta y baja; `PRODUCT_NOT_AVAILABLE`; `INVALID_QUANTITY` (cero, nulo, desborde); `INVALID_ORDER`; stock nulo ilimitado; deltas repetidos y neto cero; idempotencia por `commandId` sin tocar stock; motivo global determinista y orden de ítems; no consulta `stock_reservations`. | RF-9 … RF-26, RF-29 |
| `StockAdjustmentServiceIntegrationTest` (Testcontainers PostgreSQL) | `V8` crea ambas tablas; un ajuste persiste cabecera e ítems; dos ajustes concurrentes sobre el mismo producto no sobreevenden ni dejan stock negativo; dos entregas concurrentes del mismo `commandId` dejan una fila y un solo cambio de stock. | RF-12, RF-13, RF-14, RF-28, NFR-7 |
| `StockResultPublisherTest` (ampliado) | `publishAdjustment` publica `stock.reserved`/`stock.rejected` con payload exacto y `commandId`/`orderId`; rechazo parcial incluye `applied` y `rejected`; confirmación fallida lanza excepción; `publish(StockReservation)` sin cambios. | RF-23 … RF-25, RF-28, RF-29 |
| `StockReleaseListenerTest` (ampliado) | Camino legacy intacto; ajuste aplica, publica y hace ACK; sin `commandId`/`orderId` NACK sin reencolar hasta 5 y luego `stock.release.dlq` + ACK sin publicar; falla de BD/publicación NACK/retry; conflicto de `commandId` republica resultado almacenado; reentrega republica sin reaplicar. | RF-8, RF-9, RF-12, RF-19, RF-20, RF-23 … RF-25, RF-27, RF-29 |
| `RetryAttemptsReleaseTest`, `StockReleaseDeadLetterPublisherTest` (existentes) | Se reutilizan sin cambios de contrato para `stock.release.retry`/`stock.release.dlq`. | RF-19, RF-27 |
| Regresión: `StockReservationServiceTest`, `StockReservationServiceIntegrationTest`, `StockReleaseServiceTest`, `OrderPlacedListenerTest`, `ProductControllerWebTest`, `PublicationControllerWebTest`, `ActuatorConfigurationTest` | Reserva inicial, liberación por pago, `/catalog`, publicación, imágenes, Actuator y health siguen verdes. | RF-8, RF-29, RF-31 … RF-35, NFR-4 |

- Unitarios con Mockito para servicios, listener, readers y publisher; readers con Jackson
  real.
- Integración con `@DataJpaTest`/Testcontainers PostgreSQL aplicando `V1` … `V8`.
- La prueba de concurrencia usa dos transacciones/threads con `CountDownLatch` y verifica
  stock final y filas en `stock_adjustments`.
- `./mvnw verify` (Checkstyle + tests, cobertura mínima 90 % de líneas) al cerrar.
- Demo manual con la topología de `fes-infra` para consulta interna, ajuste completo,
  ajuste negativo, reentrega, parcial y mensaje sin identificadores a DLQ.

## 14. Riesgos y mitigaciones

| Riesgo | Impacto | Mitigación |
|---|---|---|
| Confundir el ajuste delta con el comando de liberación por pago en `stock.release` | Liberar stock o marcar `RELEASED` por error | Discriminador explícito `eventType: "stock.adjustment"`; el camino legacy no cambia y las pruebas cubren ambos |
| Aplicar dos veces un ajuste reentregado | Stock descuadrado | PK `stock_adjustments.command_id`; replay del resultado almacenado y conflicto de PK concurrente manejado en el listener |
| Ajuste parcial dejando estado inconsistente | Stock y resultado desalineados | Una transacción bloquea productos y persiste cabecera e ítems con `saveAndFlush`; resultado determinista con `applied`/`rejected` |
| Altas y bajas simultáneas sobre productos en distinto orden | Deadlock o resultado no determinista | Agregación en `TreeMap`, bloqueo y procesamiento en orden ascendente de `productId`, bajas antes que aumentos |
| Devolver 404 a un producto en borrador o no publicado | `fes-order-api` no puede decidir etapa | `findOwned` no filtra etapa; solo filtra dueño y no eliminado; se devuelve `stage` |
| Exponer datos de otro vendedor | Fuga entre cuentas | `findOwned` filtra por `ownerAccountId` y no eliminado y responde 404 sin cuerpo del producto |
| Publicar el resultado y fallar antes del ACK | Resultado duplicado | Reentrega lee el ajuste almacenado y republica el mismo resultado; `fes-order-api` correlaciona por `commandId` |
| Declarar topología o agregar DLQ | Choca con `fes-infra` | No se crean beans de topología; se reutilizan `stock`/`orders`, `stock.release`, `order.stock-results`, `stock.release.retry` y `stock.release.dlq` |
| Deltas `Integer.MIN_VALUE` o sumas que desbordan | Cálculo de liberación incorrecto | Agregación en `long` con validación de magnitud ≤ `Integer.MAX_VALUE`; desborde ⇒ `INVALID_QUANTITY` |
| Cambiar el contrato de la reserva inicial o de la liberación | Romper specs 004/005 y `fes-order-api` | Mensajes y servicios existentes intactos; nuevos DTOs de resultado para ajustes con `commandId` |

## 15. Trazabilidad RF → entregable

| RF | Entregable principal |
|---|---|
| RF-1 | `ProductController.get` con `@GetMapping("/{id}")` y `ownerAccountId` |
| RF-2 | `ProductLookupResponse.from` y `ProductService.lookup` |
| RF-3 | `ProductLookupResponse.stock` nullable |
| RF-4 | Manejo existente 400 de `GlobalExceptionHandler` |
| RF-5 | `ProductLookup.findOwned` con `findByIdAndOwnerAccountIdAndDeletedAtIsNull` |
| RF-6 | `ProductLookupResponse` incluye `stage` sin filtrar borrador/no publicado |
| RF-7 | DTO mapea valores vigentes; `lookup` es `@Transactional(readOnly = true)` |
| RF-8 | `StockReleaseListener` y `StockResultPublisher` solo por nombres existentes; sin beans de topología |
| RF-9 | `StockAdjustmentMessage`/reader con `commandId` y `eventType: stock.adjustment` por `stock.release` |
| RF-10 | Deltas positivos → `Product.canCover`/`reserve` |
| RF-11 | Deltas negativos → `Product.release` |
| RF-12 | PK `stock_adjustments.command_id` + `findDetailedByCommandId` + replay en listener |
| RF-13 | `findByIdForUpdate` en orden ascendente + serialización por fila |
| RF-14 | `canCover`/`reserve` con lock + `CHECK (stock >= 0)` existente |
| RF-15 | Rechazo por ítem `OUT_OF_STOCK` con aplicación del resto y resultado parcial |
| RF-16 | Rechazo por ítem `PRODUCT_NOT_FOUND` con aplicación del resto |
| RF-17 | Rechazo por ítem `PRODUCT_NOT_AVAILABLE` con aplicación del resto |
| RF-18 | Validación de delta entero distinto de cero y magnitud agregada; `INVALID_QUANTITY` |
| RF-19 | Reader devuelve vacío sin `commandId`/`orderId`; NACK/DLQ de `stock.release` |
| RF-20 | Validación estructural de ítems; `INVALID_ORDER` + `stock.rejected` |
| RF-21 | Agregación en `TreeMap<UUID, Long>` y neto cero sin mutación |
| RF-22 | Bajas primero, aumentos después, orden por `productId` y resultado con detalle |
| RF-23 | `publishAdjustment` publica `StockAdjustmentReservedMessage` en `stock.reserved` |
| RF-24 | `StockAdjustmentRejectedMessage` con `applied`/`rejected` en `stock.rejected` |
| RF-25 | `StockAdjustment.rejected` por validación y publicación `stock.rejected` |
| RF-26 | `Product.canCover`/`reserve`/`release` con `stock == null` |
| RF-27 | `basicNack(false)` y `RetryAttempts.of(message, "stock.release.retry")` + DLQ |
| RF-28 | `saveAndFlush` transaccional antes de publicar; ACK tras publisher confirm |
| RF-29 | `StockReservationService`, `StockReleaseService`, `OrderPlacedListener` y mensajes existentes intactos |
| RF-30 | Solo tablas `products`, `stock_reservations`, `stock_adjustments`, `stock_adjustment_items` |
| RF-31 | Sin cambios en el resto de `ProductController`, `PublicationController`, servicios y categorías |
| RF-32 | `application.yaml` de Actuator sin cambios |
| RF-33 | Variables de entorno existentes; sin secretos nuevos |
| RF-34 | Único endpoint nuevo: `GET /catalog/products/{productId}` |
| RF-35 | `spring-boot-starter-amqp` ya presente; sin Kafka |
| RF-36 | Sin estados, timeline, totales, permisos, direcciones ni notificaciones de pedidos |

## 16. Trazabilidad NFR → entregable

| NFR | Entregable |
|---|---|
| NFR-1 | `V8`, entidades y servicios en la base `catalog`; sin tablas ajenas |
| NFR-2 | Solo RabbitMQ existente; sin nuevas dependencias |
| NFR-3 | Sin beans de topología; solo nombres de exchanges/colas/routing keys existentes |
| NFR-4 | Sin cambios en `/catalog` salvo la consulta interna y el ajuste de stock |
| NFR-5 | Se reutilizan variables `DATABASE_*`, `RABBITMQ_*`, etc.; sin secretos nuevos |
| NFR-6 | Clases, tablas, eventos y docs técnicas en inglés; mensajes al usuario en español |
| NFR-7 | Transacción única stock + `stock_adjustments`, PK `command_id` y replay |
| NFR-8 | Logs de ajustes aplicados/parciales/rechazados y mensajes descartados |
| NFR-9 | Endpoint interno sin sesión y con filtro por `ownerAccountId`; 404 sin datos |
| NFR-10 | Bajas y aumentos aplicables confirmados atómicamente con su resultado; rechazados en el mismo registro |

## 17. Orden de implementación

1. Migración `V8__create_stock_adjustments.sql`. **(RF-12, RF-23 … RF-25)**
2. Enums `AdjustmentStatus`, entidades `StockAdjustment`/`StockAdjustmentItem` y
   `StockAdjustmentRepository`. **(RF-12, RF-22 … RF-25)**
3. `ProductLookupResponse`, `ProductService.lookup` y `ProductController.get`.
   **(RF-1 … RF-7)**
4. Payloads y reader tolerante del comando de ajuste. **(RF-9, RF-18 … RF-20)**
5. `StockAdjustmentService` con validación, agregación, bloqueo, parcial determinista e
   idempotencia. **(RF-9 … RF-17, RF-21 … RF-26, RF-28, RF-29)**
6. Mensajes de resultado y `StockResultPublisher.publishAdjustment`.
   **(RF-23 … RF-25, RF-28)**
7. Despacho de ajuste en `StockReleaseListener` con ACK/NACK, replay y DLQ.
   **(RF-8, RF-12, RF-19, RF-20, RF-27, RF-29)**
8. Pruebas unitarias, de integración, de web y de regresión. **(RF-1 … RF-36, NFR-1 …
   NFR-10)**
9. `./mvnw verify` y demo manual con la topología de `fes-infra`. **(RF-1 … RF-36)**

## 18. Fuera de alcance (no implementado aquí)

- La creación, persistencia, actualización, estados, timeline, totales, permisos y
  dirección de pedidos (`fes-order-api`).
- El cálculo de deltas, la aceptación de `stage`, la confirmación o reversión de la
  edición en `fes-order-api`.
- Pagos, intentos de pago, notificaciones, analítica y WhatsApp.
- La topología RabbitMQ, TTL, retry y DLQ (`fes-infra`).
- Kafka, `orders.events`, `seller.notify` y workflows diferidos.
- Nuevos endpoints HTTP fuera de la consulta interna, storefront, panel o proxy.
- Cambios en `/catalog`, publicación, categorías, imágenes, Actuator, health checks,
  métricas o variables de entorno.
- Tablas de `orders`, `payments` o `panel`.
