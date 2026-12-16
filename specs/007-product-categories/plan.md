# Plan 007 — Categorías de productos

Diseño técnico de `specs/007-product-categories/spec.md` para `catalog-api`. Respeta
`AGENTS.md` y las skills que menciona: `/spring-boot-project-creator` en su **opción
Layered** (sin regenerar el proyecto con Spring Initializr),
`/spring-boot-layered-template` para ubicar clases nuevas y `/clean-code-guard` como
guardia de calidad. Cubre los RF-1 … RF-34 y los NFR-1 … NFR-6 de la spec. Agrega una
migración Flyway, nuevas entidades/DTOs y el campo `category` en las tres lecturas,
sin cambiar `/catalog`, la configuración, Actuator ni los endpoints existentes más
allá de la categoría.

## 1. Objetivo técnico

Agregar categorías propias de cada cuenta vendedora (`ownerAccountId`) con CRUD bajo
`/catalog/categories`, relación opcional `Product -> Category` en la base `catalog`, y
resolución de categoría al crear o actualizar productos por `categoryId` (prioritario)
o `categoryName` (creación inline/reutilización). Las lecturas del panel y de la tienda
pública exponen `category` como `{ id, name }` o `null`. Al eliminar una categoría los
productos conservan todos sus datos y quedan con `category: null`. **(RF-1 … RF-34,
NFR-1 … NFR-6)**

## 2. Alcance y principios

- **Layered Architecture**: se usan `controller/`, `service/`, `repository/`,
  `model/`, `model/dto/`, `mapper/`, `exception/` y `config/` existentes. No se crean
  paquetes DDD ni capas nuevas.
- **Una sola base**: categorías y relación viven solo en la base `catalog`; no se
  consultan tablas de `orders`, `payments` ni `panel`. **(NFR-1)**
- **Controlador delgado**: los controladores solo reciben parámetros, validan binding
  HTTP y delegan en servicios; la lógica de categorías vive en `service/` y el acceso a
  datos en `repository/`. **(AGENTS.md, `/spring-boot-layered-template`)**
- **Prefijo `/catalog` conservado**: `ApiPathConfig` ya agrega `/catalog` a todo
  controlador bajo `controller/`; `CategoryController` declara solo `/categories`.
  **(RF-30, RF-31)**
- **Sin configuración nueva**: no hay variables de entorno, secretos ni dependencias
  nuevas. **(RF-30, NFR-6)**
- **Contrato compatible**: se agrega únicamente el campo `category` a los productos y
  se crean las rutas de categorías; el resto de campos y comportamientos queda igual.
  **(RF-23 … RF-27)**
- **Migración nueva**: se crea `V6__create_categories.sql`; no se editan migraciones
  aplicadas. Hibernate solo valida el esquema. **(AGENTS.md)**

## 3. Estado actual relevante (as-is)

- `controller/ProductController` expone `GET/POST/PUT/DELETE /catalog/products` con
  `ownerAccountId` por query param; `POST` acepta `ownerAccountId` opcional y
  `ProductRequest` multipart. `POST` devuelve `201`, `DELETE` `204`.
- `controller/PublicationController` expone `GET /catalog/publication`,
  `GET /catalog/publication/{id}`, publicación/despublicación y `publish-catalog`.
- `service/ProductService` valida `ProductRequest`, crea/actualiza/lista/borra
  lógicamente productos y guarda imágenes; `Product` se arma con `ProductDetails`.
- `service/PublicationService` lista publicaciones con paginación y filtros, y expone
  el detalle público.
- `model/Product` es la entidad JPA de `products`; `Product.openNew` y `Product.update`
  reciben `ProductDetails` y no tienen categoría.
- `mapper/ProductResponseMapper` construye `ProductResponse`,
  `PublicationResponse`, `PublicationDetailResponse` y `PublicationPageResponse`.
- `model/dto/out`: `ProductResponse`, `PublicationResponse` y
  `PublicationDetailResponse` no tienen campo `category`.
- `exception/GlobalExceptionHandler` ya responde `400` a parámetros obligatorios
  ausentes e inválidos (`MissingServletRequestParameterException`,
  `MethodArgumentTypeMismatchException`, `BindException`,
  `HttpMessageNotReadableException`) y distingue `404` y `409`.
- `repository/ProductRepository` tiene consultas de panel y de catálogo público, y
  operaciones de bloqueo para reservas.
- Migraciones aplicadas: `V1__create_products.sql` …
  `V5__allow_released_status.sql`. La tabla `products` no tiene `category_id`.
- Tests existentes: unitarios de servicios y entidades, web con `@WebMvcTest` y de
  repositorio con Testcontainers PostgreSQL.

## 4. Decisiones técnicas (motivo y RF)

| # | Decisión | Motivo | RF |
|---|---|---|---|
| D1 | Modelar `Category` como entidad JPA propia (`categories`) y `Product.category` como `@ManyToOne` opcional (`products.category_id`). | Una categoría tiene ciclo de vida propio y pertenece a una cuenta; la relación opcional refleja "como máximo una". | RF-1, RF-9, RF-13 |
| D2 | Unicidad por cuenta insensible a mayúsculas con índice único `(owner_account_id, lower(name))` y búsquedas `IgnoreCase` en el repositorio. | Garantiza RF-2 y evita duplicados incluso ante carreras; la unicidad no cruza cuentas. | RF-2, RF-6, RF-17 |
| D3 | `POST /catalog/categories` busca por nombre ignorando mayúsculas y devuelve la existente si aparece; si no, crea. | Cumple la reutilización sin duplicar en creación directa. | RF-5, RF-6 |
| D4 | `CategoryService` normaliza el nombre con `trim`; rechaza vacío/solo espacios y longitud > 30 con `InvalidCategoryException` (`400`). | Un solo lugar para la regla de nombre, compartido por CRUD e inline. | RF-33, RF-16 |
| D5 | Renombrar busca conflicto en la misma cuenta ignorando mayúsculas; si existe otra categoría con ese nombre lanza `CategoryConflictException` (`409`) sin tocar la categoría ni sus productos. Si es la misma categoría, devuelve sin cambios. | Cumple el rechazo del renombrado duplicado conservando nombre y productos. | RF-7, RF-32, RF-21 |
| D6 | Renombrar o eliminar busca por `id + ownerAccountId`; si no aparece lanza `CategoryNotFoundException` (`404`). | Trata como inexistente lo ajeno o inexistente sin filtrar existencia de otras cuentas. | RF-11 |
| D7 | Eliminar primero limpia `products.category_id` con un `UPDATE` masivo y luego borra la categoría; además la FK usa `ON DELETE SET NULL`. | Deja productos sin categoría conservando el resto de columnas y da defensa extra en base. | RF-8, RF-9, RF-10 |
| D8 | `CategoryRequest` viaja como JSON `{ "name": "..." }` en `POST` y `PUT`; la respuesta es `CategoryResponse { id, name }`. | Contrato mínimo y uniforme para alta/renombrado; sin campos extra. | RF-3, RF-5, RF-7 |
| D9 | `ownerAccountId` de categorías se declara `@RequestParam UUID` obligatorio; ausente o mal formado usa los handlers HTTP existentes que devuelven `400` sin persistir. | Reutiliza el contrato de cuenta de productos y satisface el rechazo de solicitudes inválidas. | RF-12, NFR-4 |
| D10 | `ProductRequest` recibe `categoryId` como `String` y `categoryName` como `String`; el servicio parsea `categoryId` defensivamente y trata formato inválido, inexistente o de otra cuenta como "sin categoría", sin error. | Cumple que un `categoryId` inválido o ajeno se ignore y guarde `category: null` sin informar. | RF-14, RF-19 |
| D11 | Si llegan `categoryId` (no vacío) y `categoryName`, prevalece `categoryId` y se ignora `categoryName`, incluso si el `categoryId` no resuelve. | Hace explícita y verificable la prioridad de `categoryId`. | RF-15 |
| D12 | `categoryName` se recorta; vacío o solo espacios equivale a ausencia de categoría. Si es no vacío, se busca por cuenta ignorando mayúsculas, se reutiliza o se crea usando la misma validación de nombre. | Cumple creación inline, reutilización y la equivalencia de `categoryName` vacío con sin categoría. | RF-16, RF-17, RF-33, RF-34 |
| D13 | Un producto sin `categoryId` ni `categoryName` (o con ambos vacíos) se guarda con `category = null`; en `PUT` se reemplaza la categoría por `null` si no llega categoría. | La categoría es opcional y el update refleja la ausencia. | RF-18, RF-22 |
| D14 | En alta/edición, si `ownerAccountId` es `null` y hay `categoryId` o `categoryName` no vacíos, `ProductService` lanza `InvalidProductException` antes de guardar. | Rechaza la operación sin persistir y reutiliza el contrato de error de producto. | RF-20 |
| D15 | `Product` agrega `assignCategory(Category)` y la usa `ProductService` al crear/actualizar; el mapper lee la relación dentro de la transacción del servicio. | Mantiene `Product.openNew`/`update` simples y garantiza que renombrados se reflejen en lecturas. | RF-13, RF-21, RF-23, RF-24, RF-25 |
| D16 | Agregar `CategoryResponse category` a `ProductResponse`, `PublicationResponse` y `PublicationDetailResponse`, mapeando `null` cuando no hay categoría. | Expone `{ id, name } | null` en panel y tienda pública sin alterar el resto de campos. | RF-22, RF-23, RF-24, RF-25, RF-26 |

## 5. Estructura objetivo (Layered)

```text
src/main/java/com/friendlyeshop/catalog
├── controller/
│   ├── CategoryController               # GET/POST/PUT/DELETE /categories        RF-3..RF-8, RF-11, RF-12
│   ├── ProductController                # sin cambios de rutas; request + campos RF-14..RF-20
│   └── PublicationController            # sin cambios de rutas                   RF-24..RF-26
├── service/
│   ├── CategoryService                  # CRUD, unicidad, resolución inline      RF-1..RF-11, RF-16, RF-17, RF-32..RF-34
│   ├── CategoryLookup                   # búsqueda por cuenta/id o 404            RF-11, RF-14, RF-19
│   ├── ProductService                   # resuelve categoría y la asigna         RF-13..RF-20, RF-22
│   └── PublicationService               # sin lógica nueva; mapea categoría       RF-23..RF-25
├── repository/
│   ├── CategoryRepository               # JPA categorías y búsquedas por cuenta   RF-1, RF-2, RF-6, RF-11
│   └── ProductRepository                # + limpieza masiva de categoría          RF-9, RF-10
├── model/
│   ├── Category                         # entidad JPA nueva                       RF-1, RF-2
│   ├── Product                          # + relación opcional a Category          RF-13
│   └── dto/
│       ├── request/
│       │   ├── CategoryRequest          # { name }                                RF-5, RF-7, RF-33
│       │   └── ProductRequest           # + categoryId, categoryName              RF-14..RF-20
│       ├── in/ProductDetails            # sin cambios (categoría se resuelve fuera)
│       └── out/
│           ├── CategoryResponse         # { id, name }                            RF-3, RF-5, RF-7
│           ├── ProductResponse          # + category                              RF-23
│           ├── PublicationResponse      # + category                              RF-24
│           └── PublicationDetailResponse# + category                              RF-25
├── mapper/ProductResponseMapper         # mapea CategoryResponse en lecturas      RF-23..RF-25
├── exception/
│   ├── CategoryNotFoundException        # 404                                      RF-11
│   ├── CategoryConflictException        # 409                                      RF-32
│   ├── InvalidCategoryException         # 400                                      RF-33
│   └── GlobalExceptionHandler           # + handlers de categoría                  RF-11, RF-32, RF-33
└── config/                              # sin cambios                              RF-29, RF-30

src/main/resources/db/migration/
└── V6__create_categories.sql            # categories + products.category_id        RF-1, RF-2, RF-9, RF-13

src/test/java/com/friendlyeshop/catalog
├── controller/CategoryControllerWebTest
├── service/CategoryServiceTest
├── repository/CategoryRepositoryIntegrationTest
├── controller/ProductControllerWebTest
├── service/ProductServiceTest
├── controller/PublicationControllerWebTest
├── service/PublicationServiceTest
├── mapper/ProductResponseMapperTest
├── model/ProductTest, ProductRequestValidationTest
└── repository/ProductRepositoryIntegrationTest
```

No se crean paquetes `client/`, `http/`, `auth/`, `security/`, `messaging/`,
`event/`, `validation/` ni `util/`: no hay integración externa, transporte nuevo,
evento ni validación reutilizable fuera de los servicios de catálogo.

## 6. Esquema y migración — RF-1, RF-2, RF-9, RF-13, NFR-1, NFR-5

Crear `src/main/resources/db/migration/V6__create_categories.sql`:

```sql
CREATE TABLE categories (
    id UUID PRIMARY KEY,
    owner_account_id UUID NOT NULL,
    name VARCHAR(30) NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE INDEX categories_owner_account_id_idx ON categories (owner_account_id);

CREATE UNIQUE INDEX categories_owner_account_id_lower_name_idx
    ON categories (owner_account_id, lower(name));

ALTER TABLE products
    ADD COLUMN category_id UUID NULL REFERENCES categories (id) ON DELETE SET NULL;

CREATE INDEX products_category_id_idx ON products (category_id);
```

- `owner_account_id NOT NULL` y el índice único por `lower(name)` garantizan categoría
  por cuenta y unicidad ignorando mayúsculas. **(RF-1, RF-2, NFR-1)**
- `category_id` nullable deja los productos existentes sin categoría. **(NFR-5)**
- `ON DELETE SET NULL` respalda el borrado de categoría sin perder productos.
  **(RF-9, RF-10)**
- Hibernate valida `Category` y la asociación de `Product` contra este esquema.

## 7. Cambios por capa

### 7.1 Entidades y modelo — RF-1, RF-2, RF-13, RF-21

`model/Category` (nueva entidad JPA, `@Table(name = "categories")`, `@Getter`):

- Campos: `UUID id`, `UUID ownerAccountId` (`owner_account_id`), `String name`
  (`length = 30`), `Instant createdAt`, `Instant updatedAt`.
- Factory `Category.create(UUID ownerAccountId, String name)` que genera `id` y asigna
  campos; `rename(String name)` actualiza el nombre; `@PrePersist`/`@PreUpdate` de
  timestamps, siguiendo el estilo de `Product`.
- Método `belongsTo(UUID accountId)` para comprobaciones de pertenencia.

`model/Product`:

- Agregar `@ManyToOne(fetch = FetchType.LAZY) @JoinColumn(name = "category_id")`
  `private Category category;`.
- Agregar `assignCategory(Category category)`; acepta `null` para limpiar. No cambia
  `openNew`, `update`, `publish`, `unpublish`, `deleteLogically` ni las reglas de stock.
- La lectura del nombre actualizado de la categoría se resuelve por la relación al
  mapear dentro de la transacción del servicio. **(RF-21)**

### 7.2 `model/dto`

- `model/dto/request/CategoryRequest(String name)` para `POST`/`PUT` de categorías.
  La normalización y validación viven en `CategoryService`. **(RF-5, RF-7, RF-33)**
- `model/dto/request/ProductRequest`: agregar `String categoryId` y
  `String categoryName` como campos multipart opcionales; conservar las validaciones
  actuales de nombre, precio, moneda y stock. **(RF-14 … RF-20)**
- `model/dto/out/CategoryResponse(UUID id, String name)` con
  `static CategoryResponse from(Category category)`. **(RF-3, RF-5, RF-7)**
- `ProductResponse`, `PublicationResponse` y `PublicationDetailResponse`: agregar
  `CategoryResponse category` (objeto `{ id, name }` o `null`) manteniendo todos los
  campos existentes y su orden lógico. **(RF-22 … RF-26)**

### 7.3 Repositories — RF-2, RF-6, RF-9, RF-11

`repository/CategoryRepository extends JpaRepository<Category, UUID>`:

```java
List<Category> findByOwnerAccountIdOrderByNameAsc(UUID ownerAccountId);

Optional<Category> findByIdAndOwnerAccountId(UUID id, UUID ownerAccountId);

Optional<Category> findByOwnerAccountIdAndNameIgnoreCase(UUID ownerAccountId, String name);
```

- Las consultas siempre filtran por `ownerAccountId`; la unicidad efectiva la refuerza
  el índice único. **(RF-2, RF-6, RF-11)**

`repository/ProductRepository`:

- Agregar limpieza masiva de la categoría:

```java
@Modifying(clearAutomatically = true, flushAutomatically = true)
@Query("update Product p set p.category = null where p.category.id = :categoryId")
int clearCategory(@Param("categoryId") UUID categoryId);
```

- Conserva todas las consultas actuales de panel, catálogo público y reservas.
  **(RF-26, RF-27, RF-28)**

### 7.4 `service/CategoryLookup` — RF-11, RF-14, RF-19

Componente de búsqueda reutilizable (análogo a `ProductLookup`):

- `Category findOwned(UUID ownerAccountId, UUID id)`: usa
  `findByIdAndOwnerAccountId` y lanza `CategoryNotFoundException` si no existe o es de
  otra cuenta. **(RF-11)**
- `Category findOwnedOrNull(UUID ownerAccountId, String rawCategoryId)`: parsea
  `rawCategoryId`; si está vacío, tiene formato inválido, no existe o es de otra
  cuenta devuelve `null`; si es válido y de la cuenta devuelve la categoría.
  **(RF-14, RF-19)**

### 7.5 `service/CategoryService` — RF-1 … RF-11, RF-16, RF-17, RF-32 … RF-34

Métodos transaccionales:

- `List<CategoryResponse> list(UUID ownerAccountId)`: devuelve las categorías de la
  cuenta como `{ id, name }`; lista vacía si no hay. **(RF-3, RF-4)**
- `CategoryResponse create(UUID ownerAccountId, CategoryRequest request)`:
  normaliza/valida nombre; busca por cuenta y nombre ignorando mayúsculas; si existe
  devuelve la existente sin crear otra; si no, guarda y devuelve `{ id, name }`.
  **(RF-5, RF-6, RF-33)**
- `CategoryResponse rename(UUID ownerAccountId, UUID id, CategoryRequest request)`:
  normaliza/valida nombre; busca la categoría propia (404 si no); comprueba si otra
  categoría de la cuenta ya usa el nombre ignorando mayúsculas (409 sin cambios);
  si no, renombra y devuelve `{ id, name }`. **(RF-7, RF-11, RF-21, RF-32, RF-33)**
- `void delete(UUID ownerAccountId, UUID id)`: busca la categoría propia (404 si no);
  `productRepository.clearCategory(id)` deja los productos sin categoría; elimina la
  categoría. **(RF-8, RF-9, RF-10, RF-11)**
- `Category resolveForProduct(UUID ownerAccountId, String rawCategoryId, String rawCategoryName)`:
  1. Si `rawCategoryId` no está vacío: usa `CategoryLookup.findOwnedOrNull` y devuelve
     el resultado (`Category` o `null`), ignorando `rawCategoryName`. **(RF-14, RF-15,
     RF-19)**
  2. Si no hay `categoryId`, recorta `rawCategoryName`; si queda vacío devuelve `null`.
     **(RF-18, RF-34)**
  3. Si hay nombre, busca por cuenta ignorando mayúsculas; si existe la devuelve
     **(RF-17)**; si no, valida nombre (≤ 30, no vacío) y crea la categoría para la
     cuenta **(RF-16, RF-33)**.
- `normalizeAndValidateName(String rawName)`: `trim`; rechaza vacío/solo espacios y
  longitud > 30 con `InvalidCategoryException`. **(RF-33)**

### 7.6 `service/ProductService` — RF-13 … RF-22

- Inyectar `CategoryService`.
- En `create(UUID ownerAccountId, ProductRequest request)`:
  - Validar el producto como hoy.
  - Determinar si hay categoría solicitada: `categoryId` no vacío o `categoryName` con
    texto no vacío tras `trim`.
  - Si `ownerAccountId == null` y hay categoría solicitada, lanzar
    `InvalidProductException` antes de guardar. **(RF-20)**
  - Resolver la categoría con
    `CategoryService.resolveForProduct(ownerAccountId, request.categoryId(), request.categoryName())`.
  - Crear el producto con `Product.openNew`, llamar `assignCategory(category)` y
    guardar. Si no hay categoría resuelta queda `null`. **(RF-13, RF-14, RF-15, RF-16,
    RF-17, RF-18, RF-19, RF-22)**
- En `update(UUID ownerAccountId, UUID id, ProductRequest request)`:
  - Validar y buscar el producto propio como hoy.
  - Aplicar la misma guarda de `ownerAccountId` nulo y la misma resolución de
    categoría.
  - `product.update(details)` y `product.assignCategory(resolvedCategory)`, de modo que
    la ausencia de categoría en el `PUT` limpia la categoría. **(RF-14 … RF-20)**
- `list`, `deleteLogically` y el resto del flujo no cambian salvo mapear `category`.
  **(RF-23, RF-27, RF-28)**

### 7.7 `service/PublicationService` — RF-21, RF-24 … RF-28

- No requiere lógica nueva: las consultas ya devuelven `Product` con su categoría y el
  mapper la incluye en `PublicationResponse` y `PublicationDetailResponse`.
- `list`, `detail`, `publish`, `unpublish` y `publishCatalog` conservan su
  comportamiento; las lecturas siguen siendo `@Transactional(readOnly = true)` y no
  mutan estado. **(RF-26, RF-27, RF-28)**

### 7.8 `mapper/ProductResponseMapper` — RF-22 … RF-26

- Construir `CategoryResponse` desde `product.getCategory()` con `null` cuando no hay
  categoría.
- Pasarlo a `ProductResponse`, `PublicationResponse` y `PublicationDetailResponse`.
- Conservar URLs de imágenes, orden de campos existentes y la firma de
  `toPublicationPage`; las respuestas con y sin categoría comparten el mismo camino.
  **(RF-26)**

### 7.9 `controller/CategoryController` — RF-3 … RF-8, RF-11, RF-12

`@RestController @RequestMapping("/categories")` (el prefijo `/catalog` lo agrega
`ApiPathConfig`):

```java
@GetMapping
public List<CategoryResponse> list(@RequestParam UUID ownerAccountId)

@PostMapping
@ResponseStatus(HttpStatus.CREATED)
public CategoryResponse create(@RequestParam UUID ownerAccountId,
        @RequestBody CategoryRequest request)

@PutMapping("/{id}")
public CategoryResponse rename(@PathVariable UUID id,
        @RequestParam UUID ownerAccountId,
        @RequestBody CategoryRequest request)

@DeleteMapping("/{id}")
@ResponseStatus(HttpStatus.NO_CONTENT)
public void delete(@PathVariable UUID id, @RequestParam UUID ownerAccountId)
```

- El controlador no accede a repositorios ni contiene reglas; solo delega en
  `CategoryService`. **(AGENTS.md)**
- `ownerAccountId` ausente o con formato inválido es rechazado por Spring y
  `GlobalExceptionHandler` con `400`, sin ejecutar el servicio ni persistir. **(RF-12)**
- `POST` devuelve `201` con la categoría creada o reutilizada; `PUT` `200`; `DELETE`
  `204`.

### 7.10 `controller/ProductController` y `ProductRequest`

- Mantener rutas y parámetros actuales; `ProductRequest` multipart suma `categoryId` y
  `categoryName` como campos opcionales, por lo que no hay endpoints nuevos de producto
  ni cambios de estado HTTP. **(RF-27)**
- `ownerAccountId` sigue opcional en `POST` (productos sin dueño) y obligatorio en
  `PUT`; la guarda RF-20 vive en `ProductService`. **(RF-20)**

### 7.11 Excepciones y handler — RF-11, RF-12, RF-32, RF-33

- `CategoryNotFoundException` -> `404` con código `categoria_no_encontrada` y mensaje
  en español. **(RF-11)**
- `CategoryConflictException` -> `409` con código `conflicto_de_categoria` y mensaje en
  español. **(RF-32)**
- `InvalidCategoryException` -> `400` con código `datos_invalidos` y mensaje en
  español. **(RF-33)**
- Se conservan los handlers existentes para parámetros ausentes/inválidos y para
  `InvalidProductException`, sin cambiar su comportamiento ni mensajes de producto.
  **(RF-12, RF-26, RF-27)**

## 8. Contrato HTTP

### 8.1 Categorías

| Método y ruta | Parámetros | Cuerpo | Respuesta |
|---|---|---|---|
| `GET /catalog/categories` | `ownerAccountId` UUID obligatorio | — | `200` `[{ "id": "uuid", "name": "..." }]` o `[]` |
| `POST /catalog/categories` | `ownerAccountId` UUID obligatorio | `{"name":"..."}` | `201` `{ "id": "uuid", "name": "..." }` (creada o existente) |
| `PUT /catalog/categories/{id}` | `id` UUID, `ownerAccountId` UUID | `{"name":"..."}` | `200` `{ "id": "uuid", "name": "..." }` |
| `DELETE /catalog/categories/{id}` | `id` UUID, `ownerAccountId` UUID | — | `204` sin cuerpo |

- `ownerAccountId` ausente/inválido -> `400` `datos_invalidos` sin persistir.
  **(RF-12)**
- Categoría inexistente o de otra cuenta en `PUT`/`DELETE` -> `404`
  `categoria_no_encontrada`. **(RF-11)**
- Nombre vacío/solo espacios o > 30 tras `trim` -> `400` `datos_invalidos`.
  **(RF-33)**
- Renombrar a nombre ya usado en la cuenta ignorando mayúsculas -> `409`
  `conflicto_de_categoria`, conservando nombre y productos. **(RF-32)**

### 8.2 Productos y lecturas

- `POST /catalog/products` y `PUT /catalog/products/{id}` (multipart) aceptan además
  `categoryId` y `categoryName`. **(RF-14, RF-15)**
- `GET /catalog/products?ownerAccountId=...` devuelve cada producto con
  `category: { id, name } | null`. **(RF-23)**
- `GET /catalog/publication` devuelve cada ítem de `items` con
  `category: { id, name } | null`. **(RF-24)**
- `GET /catalog/publication/{id}` devuelve `category: { id, name } | null`.
  **(RF-25)**
- El resto de campos y rutas existentes no cambian. **(RF-26, RF-27)**

## 9. Algoritmos clave

### 9.1 Alta de categoría (`POST /catalog/categories`)

1. Validar `ownerAccountId` por binding (`UUID` obligatorio). **(RF-12)**
2. Recortar `request.name()` y validar no vacío y ≤ 30. **(RF-33)**
3. Buscar en la cuenta una categoría con ese nombre ignorando mayúsculas. **(RF-2)**
4. Si existe, devolver `{ id, name }` sin crear. **(RF-6)**
5. Si no, crear y guardar; devolver `{ id, name }`. **(RF-5)**

### 9.2 Renombrado (`PUT /catalog/categories/{id}`)

1. Validar `ownerAccountId` y normalizar nombre. **(RF-12, RF-33)**
2. Buscar la categoría por `id + ownerAccountId`; si falta, `404`. **(RF-11)**
3. Buscar conflicto por cuenta + nombre ignorando mayúsculas; si existe una categoría
   con distinto `id`, `409` sin cambios. **(RF-32)**
4. Renombrar y devolver `{ id, name }`. **(RF-7)**
5. Las lecturas de productos toman el nombre actualizado por la relación.
   **(RF-21)**

### 9.3 Eliminación (`DELETE /catalog/categories/{id}`)

1. Buscar la categoría por `id + ownerAccountId`; si falta, `404`. **(RF-11)**
2. `productRepository.clearCategory(id)` deja todos los productos asociados con
   `category_id = NULL`, conservando el resto de columnas. **(RF-9, RF-10)**
3. Eliminar la categoría. **(RF-8)**

### 9.4 Resolución de categoría en producto (crear/editar)

1. Validar el producto como hoy. **(RF-27)**
2. Normalizar `categoryId` (no vacío) y `categoryName` (recortado, no vacío).
   **(RF-34)**
3. Si `ownerAccountId == null` y alguno está presente, rechazar antes de guardar.
   **(RF-20)**
4. Si `categoryId` está presente: parsear; si es inválido, inexistente o de otra
   cuenta, resultado `null`; si es propio, esa categoría; no mirar `categoryName`.
   **(RF-14, RF-15, RF-19)**
5. Si no hay `categoryId` y `categoryName` está vacío: resultado `null`.
   **(RF-18, RF-34)**
6. Si hay `categoryName`: buscar por cuenta ignorando mayúsculas; si existe,
   reutilizarla; si no, validar ≤ 30 y crearla. **(RF-16, RF-17, RF-33)**
7. Asignar la categoría resuelta (`null` incluido) al producto y persistir.
   **(RF-13, RF-22)**

## 10. Conservación de contratos existentes — RF-26 … RF-31

- Las rutas `/catalog/products`, `/catalog/publication` y publicación/despublicación
  mantienen sus paths, parámetros y códigos; solo se añade `category` en las lecturas.
  **(RF-26, RF-27)**
- Las lecturas siguen en transacciones de solo lectura y no modifican estado.
  **(RF-28)**
- Actuator, health checks y métricas no se tocan; `ApiPathConfig` sigue aplicando
  `/catalog` solo a controladores. **(RF-29, NFR-3)**
- No se agregan variables de entorno, secretos, dependencias ni rutas de panel,
  interfaz o proxy autenticado. **(RF-30, RF-31, NFR-6)**
- No se toca `application.yaml` ni la configuración de CORS, storage, RabbitMQ o
  multipart. **(RF-30)**

## 11. Pruebas

| Área | Qué verifica | RF |
|---|---|---|
| `CategoryServiceTest` (nuevo) | Lista vacía y con datos; crear nueva y reutilizar existente ignorando mayúsculas y espacios; renombrar y conflicto; no encontrada/ajena; eliminar limpiando productos; nombres vacíos, solo espacios, > 30 y recorte; resolución de categoría para producto con prioridad `categoryId`, `categoryName` nuevo/existente/vacío/inválido/ajeno | RF-1 … RF-11, RF-16, RF-17, RF-32 … RF-34 |
| `CategoryRepositoryIntegrationTest` (nuevo) | Persistencia de categorías, unicidad por `(owner, lower(name))`, misma categoría permitida en otra cuenta, búsqueda por cuenta ignorando mayúsculas, misma cuenta separa ids; limpieza masiva de productos deja el resto de campos | RF-1, RF-2, RF-6, RF-9, RF-10, RF-11 |
| `CategoryControllerWebTest` (nuevo) | Rutas `/catalog/categories` con GET/POST/PUT/DELETE, forma `{ id, name }`, `201`/`200`/`204`, `400` por `ownerAccountId` ausente/inválido o nombre inválido, `404` y `409` | RF-3 … RF-8, RF-11, RF-12, RF-32, RF-33 |
| `ProductServiceTest` (ampliado) | Crear/actualizar con `categoryId` propio; `categoryId` inválido/inexistente/ajeno deja `null` sin error; prioridad de `categoryId` sobre `categoryName`; `categoryName` nuevo crea categoría y existente reutiliza; sin campos o `categoryName` vacío deja `null`; actualización sin categoría limpia la anterior; producto sin `ownerAccountId` con categoría se rechaza sin guardar | RF-13 … RF-22, RF-33, RF-34 |
| `ProductControllerWebTest` (ampliado) | Multipart recibe `categoryId`/`categoryName`; `GET /catalog/products` incluye `category` objeto o `null` con el resto de campos intactos; alta/edición/borrado existentes siguen igual | RF-23, RF-26, RF-27 |
| `PublicationControllerWebTest` y `PublicationServiceTest` (ampliados) | `items` de `GET /catalog/publication` y detalle `GET /catalog/publication/{id}` incluyen `category` objeto o `null`; renombrar se refleja; lecturas no alteran estado; paginación y filtros intactos | RF-21, RF-24, RF-25, RF-26, RF-28 |
| `ProductResponseMapperTest` (ampliado) | Mapeo de `category` con objeto y `null` en los tres DTOs; imágenes y campos existentes sin cambios | RF-22 … RF-26 |
| `ProductTest`, `ProductRequestValidationTest`, `ProductRepositoryIntegrationTest` (ampliados) | `assignCategory`/`assignCategory(null)`; binding de nuevos campos; consultas públicas/panel devuelven categoría; productos existentes sin categoría | RF-13, RF-18, RF-22, RF-26, NFR-5 |
| `ActuatorConfigurationTest` y tests de configuración (existentes) | Actuator, CORS, multipart y storage siguen verdes sin configuración nueva | RF-29, RF-30, NFR-3, NFR-6 |
| Verificación global | `./mvnw verify` con Checkstyle y cobertura mínima de 90 % de líneas | NFR-1 … NFR-6 |

- Unitarios con Mockito para servicios; web con `@WebMvcTest`; JPA con `@DataJpaTest`
  y PostgreSQL vía Testcontainers usando la migración `V6`. No se agregan librerías.

## 12. Riesgos y mitigaciones

| Riesgo | Impacto | Mitigación |
|---|---|---|
| Duplicados por mayúsculas o carreras | Categorías repetidas en la cuenta | Búsqueda `IgnoreCase` + índice único `(owner_account_id, lower(name))` (D2) |
| Renombrar a nombre duplicado | Duplicado o cambio de productos | Conflicto en servicio antes de modificar; `409` sin cambios (D5) |
| Borrar categoría rompe productos o FK | Pérdida de productos o error 500 | Limpieza masiva en transacción + `ON DELETE SET NULL` (D7) |
| `categoryId` inválido o ajeno con error | El producto no se guarda o se informa un error no pedido | Parseo y búsqueda por cuenta que devuelven `null`, sin excepción (D10) |
| `categoryName` vacío tratado como error | Producto rechazado cuando debe quedar sin categoría | Normalización a ausencia antes de validar (D12, D13) |
| Producto sin dueño con categoría | Categoría sin cuenta o producto huérfano | Guarda en `ProductService` antes de guardar (D14) |
| Respuestas de producto cambian de más | Rompe panel o tienda | Solo se agrega `category`; no se alteran otros campos ni rutas (D16) |
| Categoría lazy fuera de transacción | `LazyInitializationException` | El mapper lee la categoría dentro de servicios transaccionales (D15) |
| Baja cobertura | Falla Quality Gate del 90 % | Tests nuevos de servicio, repositorio, web y mapper |

## 13. Trazabilidad RF → entregable

| RF | Entregable principal |
|---|---|
| RF-1 | `Category`, tabla `categories`, `CategoryService` |
| RF-2 | Índice único `(owner_account_id, lower(name))` + `CategoryRepository` `IgnoreCase` |
| RF-3 | `GET /catalog/categories` y `CategoryResponse` |
| RF-4 | `CategoryService.list` devolviendo lista vacía |
| RF-5 | `POST /catalog/categories` creando nueva |
| RF-6 | `CategoryService.create` reutilizando existente ignorando mayúsculas |
| RF-7 | `PUT /catalog/categories/{id}` |
| RF-8 | `DELETE /catalog/categories/{id}` |
| RF-9 | `ProductRepository.clearCategory` + FK `ON DELETE SET NULL` |
| RF-10 | `UPDATE` masivo solo de `category_id`; resto de columnas intacto |
| RF-11 | `CategoryLookup.findOwned`/`findOwnedOrNull` y `CategoryNotFoundException` |
| RF-12 | `@RequestParam UUID` + handlers HTTP existentes (`400`) |
| RF-13 | `Product.category` `@ManyToOne` opcional + `assignCategory` |
| RF-14 | Resolución de `categoryId` propio en `CategoryService`/`ProductService` |
| RF-15 | Prioridad de `categoryId` e ignorar `categoryName` |
| RF-16 | Creación inline por `categoryName` en `CategoryService.resolveForProduct` |
| RF-17 | Reutilización por `categoryName` ignorando mayúsculas |
| RF-18 | `resolveForProduct` devolviendo `null` sin datos de categoría |
| RF-19 | `findOwnedOrNull` devolviendo `null` sin error |
| RF-20 | Guarda de `ownerAccountId == null` con categoría en `ProductService` |
| RF-21 | Relación `Product.category` leída en cada mapeo |
| RF-22 | `ProductResponseMapper` mapeando `null` a `category: null` |
| RF-23 | `ProductResponse.category` |
| RF-24 | `PublicationResponse.category` |
| RF-25 | `PublicationDetailResponse.category` |
| RF-26 | Resto de DTOs, campos, rutas y consultas sin cambios |
| RF-27 | `ProductController` y operaciones de producto conservadas |
| RF-28 | Lecturas `@Transactional(readOnly = true)` sin escrituras |
| RF-29 | Sin cambios en Actuator ni configuración de salud/métricas |
| RF-30 | Sin cambios en `/catalog`, `application.yaml`, secretos ni env vars |
| RF-31 | Solo `CategoryController` bajo `/catalog`; sin rutas de panel/UI/proxy |
| RF-32 | `CategoryConflictException` en renombrado duplicado |
| RF-33 | `normalizeAndValidateName` con `trim`, no vacío y máximo 30 |
| RF-34 | `categoryName` recortado y vacío -> ausencia de categoría |

## 14. Trazabilidad NFR → entregable

| NFR | Entregable |
|---|---|
| NFR-1 | Solo tablas `categories` y `products` en la base `catalog` |
| NFR-2 | Código, contrato y nombres en inglés; mensajes visibles y documentación en español |
| NFR-3 | Actuator, health checks y métricas sin cambios |
| NFR-4 | `ownerAccountId` como en productos, sin autenticación propia |
| NFR-5 | `category_id` nullable; productos existentes quedan sin categoría |
| NFR-6 | Sin configuración, dependencias ni credenciales nuevas |

## 15. Orden de implementación

1. Migración `V6__create_categories.sql` y entidad `Category`. **(RF-1, RF-2, NFR-1,
   NFR-5)**
2. Relación `Product.category` y `assignCategory`. **(RF-13)**
3. `CategoryRepository` y `CategoryLookup`. **(RF-2, RF-6, RF-11)**
4. `CategoryRequest`, `CategoryResponse` y DTOs de lectura con `category`. **(RF-3,
   RF-5, RF-7, RF-22 … RF-25)**
5. `CategoryService` CRUD, validación y resolución inline. **(RF-1 … RF-11, RF-16,
   RF-17, RF-32 … RF-34)**
6. `CategoryController`, excepciones y handlers. **(RF-3 … RF-8, RF-11, RF-12)**
7. `ProductRequest`, `ProductService` y resolución/guarda de categoría. **(RF-13 …
   RF-20)**
8. `ProductRepository.clearCategory` y limpieza al eliminar. **(RF-9, RF-10)**
9. `ProductResponseMapper` y lecturas de productos/publicaciones. **(RF-21 … RF-26)**
10. Tests, regresión de `/catalog`/Actuator y `./mvnw verify`. **(RF-26 … RF-31,
    NFR-1 … NFR-6)**

## 16. Fuera de alcance (no implementado aquí)

- Rutas del panel, proxy autenticado y validación de sesión (`fes-panel-api`,
  `account-api`).
- Interfaz de gestión de categorías y selector en el formulario de producto
  (`fes-panel-web`).
- Agrupación pública, pill visual y filtros por categoría en `fes-client-web`.
- Filtrado de `GET /catalog/publication` por categoría.
- Categoría en reservas de stock o mensajes de RabbitMQ.
- Subcategorías, orden personalizado, categorías por defecto, globales, imágenes o
  descripciones de categoría.
- Fusión de categorías o traslado masivo de productos.
- Lectura/escritura de tablas `orders`, `payments` o `panel`.
- Purga física de productos o categorías.
- Autenticación, login, eventos RabbitMQ, caché, CDN o agregados.
- Variables de entorno, secretos, dependencias nuevas o cambios de configuración.
