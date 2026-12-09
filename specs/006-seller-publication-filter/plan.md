# Plan 006 — Filtro de publicaciones por vendedor

Diseño técnico de `specs/006-seller-publication-filter/spec.md` para `catalog-api`.
Respeta `AGENTS.md` y las skills que menciona: `/spring-boot-project-creator` en su
**opción Layered** (sin regenerar el proyecto con Spring Initializr),
`/spring-boot-layered-template` para ubicar clases nuevas y `/clean-code-guard` como
guardia de calidad. Cubre los RF-1 … RF-19 y los NFR-1 … NFR-5 de la spec. No agrega
migraciones ni dependencias, no agrega endpoints y no cambia el shape de la respuesta.

## 1. Objetivo técnico

Extender `GET /catalog/publication` para aceptar el parámetro opcional
`sellerAccountId` (UUID) y filtrar internamente por `Product.ownerAccountId`. La
consulta, los totales (`totalItems`) y las páginas (`totalPages`) deben calcularse solo
sobre las publicaciones de ese vendedor, combinables con `name`, conservando el orden y
la forma de la respuesta actuales. Un `sellerAccountId` vacío, inválido o inexistente
produce una página vacía con totales en cero, nunca un error. **(RF-1 … RF-19, NFR-1 …
NFR-5)**

## 2. Alcance y principios

- **Layered Architecture**: se usan los paquetes existentes `controller/`, `service/`,
  `repository/`, `model/` y `model/dto/`. No se crean paquetes DDD ni capas nuevas.
- **Una sola base**: el filtro se resuelve con `products.owner_account_id` en la base
  `catalog`; no se consulta `account-api` ni datos de tienda. **(NFR-2)**
- **Sin DDL**: `owner_account_id` ya existe en `products`; no hay migración Flyway en
  este corte.
- **Solo lectura**: no se modifica ninguna publicación; no se agregan writes. **(RF-19,
  NFR-5)**
- **Controlador delgado**: el `controller/` solo recibe y reenvía; la normalización, el
  parseo y la selección de consulta viven en `service/`; el acceso a datos en
  `repository/`. **(AGENTS.md, /spring-boot-layered-template)**
- **Contrato intacto**: mismo endpoint, mismos parámetros existentes y mismo JSON de
  `PublicationPageResponse` / `PublicationResponse`. **(RF-13, RF-14, RF-16)**

## 3. Estado actual relevante (as-is)

- `controller/PublicationController.list(String name, String page, String size)` atiende
  `GET /catalog/publication` (base `/catalog` + `@RequestMapping("/publication")`) y
  delega en `PublicationService`.
- `service/PublicationService.list(name, rawPage, rawSize)`:
  - Normaliza `page` (default 1, valores < 1 o no numéricos → default) y `size`
    (default 24, tope 100) con `parseOrDefault` / `normalizeSize`.
  - Normaliza `name` recortando espacios; vacío → `null` (sin filtro).
  - Elige `productRepository.findPublished(...)` o `findPublishedByName(...)`.
  - Si `totalElements > 0` y `page > totalPages`, recarga la última página.
  - Devuelve `PublicationPageResponse` con `items`, `page`, `size`, `totalItems`,
    `totalPages` vía `ProductResponseMapper`.
- `repository/ProductRepository`:
  - `findPublished(stage, minimumStock, pageable)` y
    `findPublishedByName(stage, minimumStock, name, pageable)`.
  - Condiciones de visibilidad: `stage = PUBLISHED`, `deletedAt is null`,
    `ownerAccountId is not null`, `stock is null or stock > minimumStock`.
  - El orden lo aporta el `Pageable`; `PublicationService.PAGE_SORT` =
    `createdAt desc, id asc`.
- `model/dto/out/PublicationPageResponse(items, page, size, totalItems, totalPages)` y
  `PublicationResponse(id, name, price, currency, stock, images)` no cambian.
- `Product` ya tiene `ownerAccountId` mapeado a `owner_account_id`; no hay cambios de
  entidad ni de esquema.
- Tests existentes: `PublicationServiceTest` (unitario), `PublicationControllerWebTest`
  (web), `ProductRepositoryIntegrationTest` (Testcontainers PostgreSQL).

## 4. Decisiones técnicas (motivo y RF)

| # | Decisión | Motivo | RF |
|---|---|---|---|
| D1 | Recibir `sellerAccountId` como `String` crudo y parsearlo a UUID en el servicio, no como `@RequestParam UUID`. | Un `UUID` inválido en Spring produce `400`; la spec exige tratarlo como vendedor sin publicaciones. | RF-1, RF-11 |
| D2 | Distinguir tres estados del parámetro: ausente/vacío → sin filtro; presente pero inválido → página vacía 0/0 sin consultar; presente y válido → filtrar por UUID. | Evita confundir "sin filtro" con "vendedor inválido", que devolverían resultados distintos. | RF-2, RF-11 |
| D3 | Un UUID válido pero inexistente no se valida contra ninguna tabla de cuentas: la consulta por `ownerAccountId` devuelve vacío y los totales salen 0. | No se accede a otros dominios y el resultado ya cumple la spec. | RF-9, NFR-2 |
| D4 | Agregar dos consultas al repositorio, `findPublishedBySeller` y `findPublishedBySellerAndName`, que repiten las condiciones de visibilidad existentes y suman `p.ownerAccountId = :sellerAccountId`. | Mantiene la misma regla de visibilidad y deja que `Page` calcule totales y `totalPages` ya filtrados. | RF-3, RF-4, RF-5, RF-6, RF-8 |
| D5 | Elegir entre las cuatro consultas según `name` y `sellerAccountId`; el resto del flujo no cambia. | Reutiliza el camino actual y conserva orden, tope de `size` y clamp de página. | RF-2, RF-3, RF-4, RF-15, RF-16 |
| D6 | Conservar el clamp: si `totalElements > 0` y `page > totalPages`, recargar la última página con la misma consulta filtrada. | Cumple la página fuera de rango sin alterar el conteo real. | RF-7, RF-12 |
| D7 | No tocar DTOs, mapper ni entidad `Product`. | La respuesta y los ítems deben quedar idénticos. | RF-13, RF-14, RF-16 |
| D8 | No tocar endpoints del panel, publicación/despublicación ni Actuator. | Esos contratos están fuera de este corte y deben seguir igual. | RF-17, RF-18, RF-19, NFR-4, NFR-5 |

## 5. Estructura objetivo (Layered)

```text
src/main/java/com/friendlyeshop/catalog
├── controller/
│   └── PublicationController            # + parámetro sellerAccountId            RF-1
├── service/
│   └── PublicationService               # + filtro, parseo UUID, totales         RF-2..RF-12, RF-15
├── repository/
│   └── ProductRepository                # + findPublishedBySeller                 RF-3,4,5,6,8
│                                        # + findPublishedBySellerAndName          RF-4,6
├── model/
│   ├── Product                          # sin cambios
│   └── dto/out/
│       ├── PublicationPageResponse      # sin cambios                            RF-13
│       └── PublicationResponse          # sin cambios                            RF-14
├── mapper/ProductResponseMapper         # sin cambios
├── config/                              # sin cambios
└── exception/                           # sin cambios

src/test/java/com/friendlyeshop/catalog
├── controller/PublicationControllerWebTest      # + sellerAccountId              RF-1,11
├── service/PublicationServiceTest               # + casos de filtro              RF-2..RF-12,15
└── repository/ProductRepositoryIntegrationTest  # + consultas por vendedor       RF-3..RF-8,15
```

No se crean paquetes `client/`, `http/`, `auth/`, `security/`, `messaging/`, `event/`,
`validation/` ni `util/`: no hay integración externa, transporte nuevo, evento ni
validación reutilizable. El filtro es un caso de uso de lectura del propio catálogo.

## 6. Cambios por capa

### 6.1 `controller/PublicationController` — RF-1

Agregar un parámetro opcional y reenviarlo, sin lógica:

```java
@GetMapping
public PublicationPageResponse list(
        @RequestParam(required = false) String name,
        @RequestParam(required = false) String page,
        @RequestParam(required = false) String size,
        @RequestParam(required = false) String sellerAccountId) {
    return publicationService.list(name, page, size, sellerAccountId);
}
```

- Se mantiene `String` (D1) para no provocar `400` con UUID inválido.
- El controlador sigue delgado: no parsea ni valida UUID.

### 6.2 `service/PublicationService` — RF-2 … RF-12, RF-15, RF-16

Extender la firma y encapsular la normalización del vendedor:

```java
@Transactional(readOnly = true)
public PublicationPageResponse list(String name, String rawPage, String rawSize,
        String rawSellerAccountId) {
    int size = normalizeSize(rawSize);
    int page = normalizePage(rawPage);
    String filter = normalizeName(name);
    String rawSeller = normalizeName(rawSellerAccountId);
    UUID sellerId = null;
    if (rawSeller != null) {
        try {
            sellerId = UUID.fromString(rawSeller);
        } catch (IllegalArgumentException invalidSeller) {
            return responseMapper.toPublicationPage(List.of(), Map.of(), page, size, 0, 0);
        }
    }
    Page<Product> result = findPage(filter, sellerId, page, size);
    if (result.getTotalElements() > 0 && page > result.getTotalPages()) {
        page = result.getTotalPages();
        result = findPage(filter, sellerId, page, size);
    }
    if (result.isEmpty()) {
        return responseMapper.toPublicationPage(List.of(), Map.of(), page, size, 0, 0);
    }
    return responseMapper.toPublicationPage(result.getContent(),
            imagesByProductId(result.getContent()), page, size,
            result.getTotalElements(), result.getTotalPages());
}
```

Selección de consulta:

```java
private Page<Product> findPage(String name, UUID sellerAccountId, int page, int size) {
    Pageable pageable = PageRequest.of(page - 1, size, PAGE_SORT);
    if (sellerAccountId == null) {
        return name == null
                ? productRepository.findPublished(ProductStage.PUBLISHED, MINIMUM_STOCK, pageable)
                : productRepository.findPublishedByName(
                        ProductStage.PUBLISHED, MINIMUM_STOCK, name, pageable);
    }
    return name == null
            ? productRepository.findPublishedBySeller(
                    ProductStage.PUBLISHED, MINIMUM_STOCK, sellerAccountId, pageable)
            : productRepository.findPublishedBySellerAndName(
                    ProductStage.PUBLISHED, MINIMUM_STOCK, sellerAccountId, name, pageable);
}
```

- `normalizeName` se reutiliza para `sellerAccountId`: recorta y devuelve `null` si está
  vacío, por lo que un valor en blanco equivale a "sin filtro". **(RF-2, RF-11)**
- Un UUID inválido retorna antes de consultar; no toca repositorios ni imágenes.
  **(RF-11)**
- Los totales y el clamp usan el `Page` filtrado, sin lógica extra. **(RF-6, RF-7,
  RF-12)**

### 6.3 `repository/ProductRepository` — RF-3, RF-4, RF-5, RF-6, RF-8

Dos consultas nuevas, con la misma visibilidad y orden por `Pageable`:

```java
@Query("""
        select p from Product p
        where p.stage = :stage
          and p.deletedAt is null
          and p.ownerAccountId = :sellerAccountId
          and (p.stock is null or p.stock > :minimumStock)
        """)
Page<Product> findPublishedBySeller(
        @Param("stage") ProductStage stage,
        @Param("minimumStock") int minimumStock,
        @Param("sellerAccountId") UUID sellerAccountId,
        Pageable pageable);

@Query("""
        select p from Product p
        where p.stage = :stage
          and p.deletedAt is null
          and p.ownerAccountId = :sellerAccountId
          and (p.stock is null or p.stock > :minimumStock)
          and lower(p.name) like lower(concat('%', :name, '%'))
        """)
Page<Product> findPublishedBySellerAndName(
        @Param("stage") ProductStage stage,
        @Param("minimumStock") int minimumStock,
        @Param("sellerAccountId") UUID sellerAccountId,
        @Param("name") String name,
        Pageable pageable);
```

- La igualdad por `ownerAccountId` implica dueño no nulo, así que no hace falta repetir
  `p.ownerAccountId is not null`. **(RF-5, NFR-2)**
- `lower(...) like lower(...)` conserva la insensibilidad a mayúsculas y la sensibilidad
  a acentos del filtro `name` actual. **(RF-4)**
- Spring Data genera la consulta de conteo sobre el mismo filtro, por lo que
  `totalItems` y `totalPages` son solo del vendedor. **(RF-6, RF-7, RF-8)**
- No se modifica ninguna consulta existente. **(RF-16)**

### 6.4 DTO y mapper — RF-13, RF-14

Sin cambios. `PublicationPageResponse` y `PublicationResponse` mantienen sus campos y
`ProductResponseMapper.toPublicationPage` sigue armando la respuesta con las mismas
firmas.

## 7. Algoritmo de `list` (paso a paso)

1. Normalizar `size` (default 24, tope 100) y `page` (default 1). **(RF-7, RF-16)**
2. Normalizar `name` a `null` si está vacío. **(RF-16)**
3. Normalizar `sellerAccountId`: ausente/vacío → sin filtro; no vacío → intentar UUID.
   **(RF-1, RF-2)**
4. Si el UUID no parsea, devolver página vacía 0/0 con `page` y `size` normalizados, sin
   consultar. **(RF-11)**
5. Elegir la consulta: `findPublished`, `findPublishedByName`, `findPublishedBySeller` o
   `findPublishedBySellerAndName`. **(RF-2, RF-3, RF-4)**
6. Si hay resultados y `page > totalPages`, recargar la última página. **(RF-12)**
7. Si la página está vacía, devolver `items` vacío con `totalItems` 0 y `totalPages` 0.
   **(RF-9, RF-10)**
8. Cargar imágenes por producto y mapear la respuesta con los totales del `Page`.
   **(RF-6, RF-7, RF-8, RF-13, RF-14)**

## 8. Totales y paginación con filtro

- `Page<Product>` se construye con `PageRequest.of(page - 1, size, PAGE_SORT)`, por lo
  que el tamaño y el orden son los actuales. **(RF-7, RF-15)**
- `result.getTotalElements()` sale del `count` generado con el mismo `where`, incluido
  `ownerAccountId = :sellerAccountId`. **(RF-6)**
- `result.getTotalPages()` es `ceil(totalItems / size)` con el `size` efectivo.
  **(RF-7)**
- El clamp solo actúa si `totalElements > 0`; un vendedor sin resultados conserva la
  página solicitada pero con totales en cero. **(RF-9, RF-10, RF-12)**

## 9. Contrato HTTP

`GET /catalog/publication?sellerAccountId=<uuid>&name=<texto>&page=<n>&size=<n>`

| Parámetro | Tipo | Obligatorio | Comportamiento |
|---|---|---|---|
| `sellerAccountId` | UUID | No | Filtra por vendedor; vacío/inválido → página vacía 0/0 sin error. **(RF-1, RF-11)** |
| `name` | Texto | No | Filtro por nombre actual; vacío → sin filtro. **(RF-4, RF-16)** |
| `page` | Entero | No | Página 1-based; default 1; fuera de rango → última página. **(RF-12, RF-16)** |
| `size` | Entero | No | Default 24; tope 100. **(RF-7, RF-16)** |

Respuesta sin cambios de forma:

```json
{
  "items": [
    {
      "id": "uuid",
      "name": "Café molido",
      "price": 1234.50,
      "currency": "ARS",
      "stock": 7,
      "images": [{ "id": "uuid", "url": "https://.../catalog/images/uuid" }]
    }
  ],
  "page": 1,
  "size": 24,
  "totalItems": 0,
  "totalPages": 0
}
```

- No se agregan ni se quitan campos. **(RF-13, RF-14)**

## 10. Conservación de contratos existentes — RF-16, RF-17, RF-18, RF-19

- Sin `sellerAccountId`, la selección de consulta es idéntica a la actual. **(RF-16)**
- El panel (`GET /catalog/products?ownerAccountId=…`), el alta/edición/borrado y los
  endpoints `POST /catalog/publication/publish/{id}`,
  `POST /catalog/publication/unpublish/{id}` y
  `POST /catalog/publication/publish-catalog` no se tocan. **(RF-17)**
- Actuator, health checks y métricas quedan fuera de `/catalog` y no se modifican.
  **(RF-18, NFR-4)**
- La consulta es `@Transactional(readOnly = true)` y no escribe. **(RF-19, NFR-5)**
- No se agregan variables de entorno, dependencias ni migraciones. **(NFR-2)**

## 11. Pruebas

| Área | Qué verifica | RF |
|---|---|---|
| `ProductRepositoryIntegrationTest` (ampliado) | `findPublishedBySeller` devuelve solo publicaciones visibles del vendedor y cuenta solo a ese vendedor; `findPublishedBySellerAndName` combina filtros e ignora mayúsculas manteniendo acentos significativos; vendedor desconocido devuelve vacío; los demás vendedores no aparecen | RF-3, RF-4, RF-5, RF-6, RF-8, RF-15 |
| `PublicationServiceTest` (ampliado) | Sin seller usa las consultas actuales; seller solo y seller+name eligen la consulta correcta; `totalItems`/`totalPages` del vendedor; orden y clamp de página; tope de `size`; seller vacío equivale a sin filtro; UUID inválido devuelve 0/0 sin tocar repositorios ni imágenes; UUID desconocido devuelve 0/0 desde el `Page` | RF-2 … RF-12, RF-15, RF-16 |
| `PublicationControllerWebTest` (ampliado) | Reenvía `sellerAccountId` al servicio; un UUID inválido no produce `400`; `items`, `page`, `size`, `totalItems` y `totalPages` mantienen su forma | RF-1, RF-11, RF-13, RF-14 |
| `ProductControllerWebTest`, `ActuatorConfigurationTest` (existentes) | Panel y Actuator siguen verdes | RF-17, RF-18, NFR-4 |
| Verificación global | `./mvnw verify` con Checkstyle y cobertura mínima de 90 % de líneas | NFR-1 … NFR-5 |

- Unitarios con Mockito para el servicio; web con `@WebMvcTest`; repositorio con
  `@DataJpaTest` y PostgreSQL vía Testcontainers, sin migración nueva.
- Al cambiar la firma de `PublicationService.list`, se actualizan todas las llamadas
  existentes en los tests a la versión de cuatro parámetros (el cuarto `null`).

## 12. Riesgos y mitigaciones

| Riesgo | Impacto | Mitigación |
|---|---|---|
| Declarar el parámetro como `UUID` en el controlador | `400` con UUID inválido, violando RF-11 | Recibirlo como `String` y parsear en el servicio (D1) |
| Confundir seller inválido con seller ausente | Se devolvería todo el catálogo en vez de página vacía | Tercer estado explícito en el servicio (D2) |
| Calcular totales con una consulta sin filtro | `totalItems`/`totalPages` globales en vez de del vendedor | Usar el `Page` de la consulta filtrada y su `count` (D4) |
| Romper la paginación actual | Regresión en lectura sin filtro | Reutilizar `PAGE_SORT`, tope de `size` y clamp existentes (D5, D6) |
| Cambiar el shape de la respuesta | Rompe al Storefront y al panel | No tocar DTOs ni mapper (D7) |
| Baja de cobertura | Falla el Quality Gate de 90 % | Tests de repositorio, servicio y web del camino filtrado |

## 13. Trazabilidad RF → entregable

| RF | Entregable principal |
|---|---|
| RF-1 | `PublicationController.list(..., String sellerAccountId)` |
| RF-2 | Ramas sin seller de `findPage` sin cambios |
| RF-3 | `ProductRepository.findPublishedBySeller` |
| RF-4 | `ProductRepository.findPublishedBySellerAndName` |
| RF-5 | `where` de las consultas nuevas con la visibilidad actual |
| RF-6 | `Page.getTotalElements()` de la consulta filtrada |
| RF-7 | `Page.getTotalPages()` con el `size` efectivo |
| RF-8 | `Pageable` aplicado solo a la consulta del vendedor |
| RF-9 | UUID válido sin filas → `Page` vacío → 0/0 sin error |
| RF-10 | Seller con filas no visibles o sin coincidencia de `name` → 0/0 |
| RF-11 | Parseo defensivo de UUID en el servicio → 0/0 sin error |
| RF-12 | Clamp de página reutilizado sobre la consulta filtrada |
| RF-13 | `PublicationPageResponse` sin cambios |
| RF-14 | `PublicationResponse` sin cambios |
| RF-15 | `PAGE_SORT` reutilizado en las consultas nuevas |
| RF-16 | Ramas sin seller y normalización actuales intactas |
| RF-17 | Sin cambios en controladores/servicios del panel |
| RF-18 | Sin cambios en Actuator |
| RF-19 | `@Transactional(readOnly = true)` y sin writes |

## 14. Trazabilidad NFR → entregable

| NFR | Entregable |
|---|---|
| NFR-1 | Endpoint público sin autenticación, sin credenciales de almacenamiento |
| NFR-2 | Solo `products.owner_account_id` en la base `catalog`; sin `account-api` |
| NFR-3 | Código, contrato y nombres en inglés; documentación en español |
| NFR-4 | Actuator, health checks y métricas sin cambios |
| NFR-5 | Consulta de solo lectura; sin efecto en lectura sin filtro ni panel |

## 15. Orden de implementación

1. `ProductRepository.findPublishedBySeller`. **(RF-3, RF-5, RF-8)**
2. `ProductRepository.findPublishedBySellerAndName`. **(RF-4, RF-6, RF-15)**
3. Parámetro `sellerAccountId` en `PublicationController`. **(RF-1)**
4. Firma de cuatro parámetros y normalización ausente/vacío en `PublicationService`.
   **(RF-2, RF-16)**
5. Parseo de UUID, selección de consulta, totales y clamp. **(RF-3, RF-4, RF-6, RF-7,
   RF-8, RF-12, RF-15)**
6. Manejo de UUID inválido/desconocido. **(RF-9, RF-10, RF-11)**
7. Regresión de shape, panel y Actuator. **(RF-13, RF-14, RF-17, RF-18, RF-19)**
8. `./mvnw verify` con cobertura ≥ 90 %. **(NFR-1 … NFR-5)**

## 16. Fuera de alcance (no implementado aquí)

- Página, título, checkbox, control y navegación del filtro en `fes-client-web`.
- Datos de tienda, `account-api` y su contrato de lectura.
- Filtros por precio, categoría, facetas, agrupación o recuentos por vendedor.
- Ordenación elegida por el visitante.
- Contrato del panel, alta, edición, publicación, despublicación y borrado.
- Vista de detalle de una publicación.
- Autenticación, login y validación de sesión.
- Eventos de catálogo por RabbitMQ, caché, CDN o agregados.
- Migraciones, cambios de esquema, dependencias nuevas y variables de entorno.
- Cambios en `/catalog`, Actuator, health checks y métricas.
