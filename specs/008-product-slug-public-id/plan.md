# Plan 008 — Slug y public_id de producto

Diseño técnico de `specs/008-product-slug-public-id/spec.md` para `catalog-api`.
Respeta `AGENTS.md` y las skills que menciona: `/spring-boot-project-creator` en su
**opción Layered** (sin regenerar el proyecto con Spring Initializr),
`/spring-boot-layered-template` para ubicar clases nuevas y `/clean-code-guard` como
guardia de calidad. Cubre los RF-1 … RF-34 y los NFR-1 … NFR-8 de la spec. Agrega una
migración Flyway con backfill, nuevas columnas en `products`, generación y regeneración
de identidad pública, resolución del detalle público por `public_id` y los campos `slug`
y `publicId` en las lecturas públicas, sin cambiar `/catalog`, la configuración,
Actuator, el filtro `sellerAccountId` ni los endpoints de gestión.

## 1. Objetivo técnico

Agregar a cada producto un `public_id` inmutable, único global y de 12 caracteres base62,
y un `slug` decorativo derivado del nombre que se regenera al renombrar. Migrar todos los
productos existentes con backfill sin perder datos. Cambiar la resolución de
`GET /catalog/publication/{ref}` para aceptar `{publicId}` o `{slug}-{publicId}`,
resolviendo siempre por `public_id`, ignorando el slug recibido, devolviendo el slug
actual y respondiendo `404` a UUID o formatos inexistentes. Exponer `slug` y `publicId`
en el listado público y en el detalle, conservando `sellerAccountId` y el resto del
contrato. **(RF-1 … RF-34, NFR-1 … NFR-8)**

## 2. Alcance y principios

- **Layered Architecture**: se usan `controller/`, `service/`, `repository/`, `model/`,
  `model/dto/`, `mapper/`, `util/`, `exception/` y `config/` existentes. No se crean
  paquetes DDD ni capas nuevas.
- **Una sola base**: `public_id` y `slug` viven solo en `products` de la base `catalog`;
  no se consultan tablas de `orders`, `payments` ni `panel`. **(NFR-1)**
- **Controlador delgado**: `PublicationController` solo recibe el `ref` como texto y
  delega en `PublicationService`; la lógica de resolución y visibilidad vive en
  `service/` y el acceso a datos en `repository/`. **(AGENTS.md)**
- **Prefijo `/catalog` conservado**: `ApiPathConfig` sigue agregando `/catalog` a todo
  controlador bajo `controller/`; las rutas relativas no cambian. **(RF-33)**
- **Sin configuración ni dependencias nuevas**: la generación usa `SecureRandom`,
  `Normalizer` y `Pattern` del JDK; no se agregan librerías, variables de entorno ni
  secretos. **(RF-33, NFR-4)**
- **Contrato compatible**: solo se agregan `slug` y `publicId` a las respuestas públicas
  y se cambia la resolución del detalle; los endpoints de gestión y el filtro
  `sellerAccountId` quedan igual. **(RF-26 … RF-28)**
- **Migración nueva**: se crea `V7__add_product_public_id_and_slug.sql`; no se edita
  ninguna migración aplicada. Hibernate solo valida el esquema. **(AGENTS.md, NFR-5)**

## 3. Estado actual relevante (as-is)

- `controller/PublicationController` expone `GET /catalog/publication` y
  `GET /catalog/publication/{id}` con `@PathVariable UUID id`; también publicación,
  despublicación y `publish-catalog`, que conservan UUID internos.
- `service/PublicationService.detail(UUID id)` busca con
  `ProductRepository.findPublicById(id, PUBLISHED, 0)` y lanza
  `ProductNotFoundException` (`404`) si no aparece.
- `service/PublicationService.publishCatalog` crea productos sin dueño con
  `Product.openNew(null, details)` y luego llama `takeOwnership` y `publish`; estos
  productos también deben recibir `public_id` y `slug`.
- `service/ProductService.create` y `update` construyen/actualizan `Product` con
  `Product.openNew`/`Product.update`; las actualizaciones de nombre recién empiezan a
  derivar slug.
- `model/Product` es la entidad JPA de `products`; tiene `id` UUID interno, `name`,
  `stage`, `deletedAt`, `category`, `version` y timestamps, sin `public_id` ni `slug`.
- `model/dto/out/PublicationResponse` y `PublicationDetailResponse` no tienen `slug` ni
  `publicId`; el detalle ya expone `sellerAccountId` y `ProductResponse` de gestión
  conserva el contrato del panel.
- `mapper/ProductResponseMapper` arma `ProductResponse`, `PublicationResponse` y
  `PublicationDetailResponse` a partir de `Product` e imágenes.
- `repository/ProductRepository` tiene las consultas públicas `findPublished*` y
  `findPublicById`; las primeras ya usan el mismo criterio de visibilidad que el detalle.
- `model/Category`, `CategoryService` y el campo `category` en las respuestas ya existen.
- Migraciones aplicadas: `V1__create_products.sql` … `V6__create_categories.sql`. La
  tabla `products` no tiene `public_id` ni `slug`.
- Tests existentes: unitarios de entidades y servicios, web con `@WebMvcTest`, mapper y
  repositorio con Testcontainers PostgreSQL.

## 4. Decisiones técnicas (motivo y RF)

| # | Decisión | Motivo | RF |
|---|---|---|---|
| D1 | `Product` agrega `publicId` (`public_id VARCHAR(12) NOT NULL`) y `slug` (`slug VARCHAR(200) NOT NULL`); solo `public_id` tiene índice único global. | `public_id` identifica públicamente; `slug` es decorativo y puede repetirse. | RF-1, RF-2, RF-6, RF-7, RF-11, NFR-7 |
| D2 | `V7__add_product_public_id_and_slug.sql` agrega columnas nullable, hace backfill de todas las filas existentes, luego aplica `NOT NULL`, `CHECK` de formato y `CREATE UNIQUE INDEX` sobre `public_id`. | Migración segura para filas existentes en cualquier estado, con unicidad garantizada en base. | RF-1, RF-2, RF-14, RF-15, NFR-5, NFR-6, NFR-7 |
| D3 | `service/ProductPublicIdGenerator` genera 12 caracteres con `SecureRandom` sobre el alfabeto base62 `0123456789A-Za-z`; consulta `existsByPublicId` y reintenta hasta 10 veces antes de persistir. | Cumple formato, aleatoriedad y reintento ante colisión; el alfabeto y largo quedan en un solo lugar. | RF-1, RF-2, RF-3, RF-4, NFR-6 |
| D4 | El índice único de `public_id` es la garantía final ante carreras; si el alta detecta una violación de ese índice, se reintenta con un `public_id` nuevo mediante un componente de registro reintentable y no se reintentan otros errores. | Dos creaciones concurrentes no pueden duplicar `public_id`; los errores ajenos a la colisión no se ocultan. | RF-2, RF-4, NFR-6 |
| D5 | `service/ProductSlugGenerator` deriva el slug con `Normalizer` NFD, elimina marcas diacríticas, pasa a minúsculas con `Locale.ROOT`, reemplaza secuencias fuera de `[a-z0-9]` por un guion simple, recorta guiones exteriores, limita a 200 caracteres y usa `producto` si queda vacío. | Regla determinista, URL-safe y coherente con la longitud de `name`; el fallback evita slugs vacíos. | RF-6, RF-7, RF-8, NFR-8 |
| D6 | `Product.openNew(ownerAccountId, details, publicId, slug)` recibe la identidad ya generada; `Product.update(details, slug)` reasigna `slug` solo si el nombre cambió. `publicId` no tiene setter ni método de mutación. | `public_id` es inmutable y `slug` solo cambia al renombrar; publicación, despublicación, categoría, stock y borrado lógico no tocan la identidad. | RF-5, RF-6, RF-9, RF-10, RF-13 |
| D7 | `service/ProductIdentityFactory` arma el producto con `publicId` + `slug` generados y es usado por `ProductService.create` y por `PublicationService.publishCatalog`. | Unifica el alta normal y la de productos sin dueño de `publish-catalog`; ninguna ruta de alta puede omitir la identidad. | RF-3, RF-6, RF-12 |
| D8 | `ProductRepository` agrega `boolean existsByPublicId(String publicId)` y reemplaza `findPublicById` por `findPublicByPublicId(publicId, stage, minimumStock)` con la misma condición de visibilidad pública actual. | La búsqueda pública pasa a ser por `public_id`; no se deja consulta muerta por UUID. | RF-16, RF-21, RF-22, NFR-7 |
| D9 | `PublicationController.detail` recibe `@PathVariable String ref` en la misma ruta `/publication/{ref}`; el binding ya no convierte a UUID. | Un UUID o formato inválido debe caer en `404` de la publicación y no en `400` de tipo de parámetro. | RF-16 … RF-21, RF-28 |
| D10 | `service/PublicationReferenceParser` valida el `ref`: rechaza formato UUID, extrae el `public_id` final tras el último guion cuando hay `{slug}-{publicId}`, exige slug no vacío, exige `public_id` de 12 base62 y devuelve vacío/error si no cumple. | Centraliza el parseo del contrato público, ignora el slug para resolver y respeta el rechazo de UUID/formatos inválidos. | RF-16, RF-17, RF-19, RF-20, RF-29, RF-30 |
| D11 | `PublicationService.detail(String ref)` usa el parser, busca con `findPublicByPublicId` y lanza `ProductNotFoundException` (`404`) si el formato o la búsqueda no resuelven; mapea el slug actual del `Product`. | Resuelve enlaces viejos por `public_id`, devuelve el slug vigente y conserva el `404` existente. | RF-16 … RF-22, RF-24, RF-25, RF-29, RF-30 |
| D12 | `PublicationResponse` y `PublicationDetailResponse` suman `String slug` y `String publicId`; ambos conservan todos los campos existentes y el detalle mantiene `sellerAccountId`. `ProductResponse` de gestión no cambia. | Expone los datos públicos requeridos sin romper panel ni storefront. | RF-23 … RF-26, RF-28 |
| D13 | `ProductResponseMapper` mapea `slug` y `publicId` directamente desde `Product` en las dos respuestas públicas. | Un solo punto de mapeo para listado y detalle. | RF-23, RF-24, RF-26 |
| D14 | Las lecturas públicas siguen en `@Transactional(readOnly = true)` y no escriben `slug` ni `public_id`; las actualizaciones de slug solo ocurren en alta/edición. | Las consultas no mutan estado. | RF-31 |
| D15 | El backfill SQL usa una función/`DO` PL/pgSQL con el mismo alfabeto base62, comprobación de colisión por fila y normalización de slug equivalente a `ProductSlugGenerator` (sin requerir extensiones externas como `unaccent`). | Migración autocontenida y coherente con la generación en aplicación. | RF-1, RF-2, RF-7, RF-8, RF-14, RF-15, NFR-5, NFR-8 |
| D16 | No se toca `application.yaml`, Actuator, CORS, storage, RabbitMQ, `ApiPathConfig` ni se agregan redirecciones HTTP. | Conserva `/catalog`, salud, métricas y configuración. | RF-32, RF-33, RF-34, NFR-3, NFR-4 |

## 5. Estructura objetivo (Layered)

```text
src/main/java/com/friendlyeshop/catalog
├── controller/
│   └── PublicationController             # detalle con ref String; resto igual
│                                         # RF-16..RF-21, RF-27, RF-28
├── service/
│   ├── ProductPublicIdGenerator          # base62 12 chars + reintento existsByPublicId
│   │                                     # RF-1..RF-4, NFR-6
│   ├── ProductSlugGenerator              # derivación determinista del slug
│   │                                     # RF-6..RF-8, NFR-8
│   ├── ProductIdentityFactory            # alta con publicId + slug
│   │                                     # RF-3, RF-6, RF-12
│   ├── ProductService                    # usa identidad; regenera slug al renombrar
│   │                                     # RF-5, RF-9, RF-10, RF-12, RF-13
│   ├── PublicationReferenceParser        # parseo/validación de ref público
│   │                                     # RF-16, RF-17, RF-19, RF-20, RF-30
│   └── PublicationService                # detail por public_id; publish-catalog con identidad
│                                         # RF-12, RF-16..RF-22, RF-24..RF-31
├── repository/
│   └── ProductRepository                 # existsByPublicId + findPublicByPublicId
│                                         # RF-2, RF-16, RF-21, RF-22, NFR-7
├── model/
│   ├── Product                           # + publicId, slug; openNew/update ajustados
│   │                                     # RF-1, RF-5, RF-6, RF-9, RF-10, RF-13
│   └── dto/out/
│       ├── PublicationResponse           # + slug, publicId
│       │                                 # RF-23, RF-26
│       └── PublicationDetailResponse     # + slug, publicId; conserva sellerAccountId
│                                         # RF-24..RF-26
├── mapper/
│   └── ProductResponseMapper             # mapea slug/publicId en lecturas públicas
│                                         # RF-23, RF-24, RF-26
├── util/                                 # sin cambios
├── exception/                            # ProductNotFoundException se reutiliza (404)
│                                         # RF-19..RF-21
└── config/                               # sin cambios
                                          # RF-32, RF-33, NFR-3, NFR-4

src/main/resources/db/migration/
└── V7__add_product_public_id_and_slug.sql# columnas + backfill + checks + índice único
                                          # RF-1, RF-2, RF-14, RF-15, NFR-5..NFR-7

src/test/java/com/friendlyeshop/catalog
├── service/ProductPublicIdGeneratorTest
├── service/ProductSlugGeneratorTest
├── service/PublicationReferenceParserTest
├── service/ProductServiceTest            # ampliado
├── service/PublicationServiceTest        # ampliado
├── controller/PublicationControllerWebTest # ampliado
├── controller/ProductControllerWebTest   # regresión
├── controller/CategoryControllerWebTest  # regresión
├── mapper/ProductResponseMapperTest      # ampliado
├── model/ProductTest                     # ampliado
├── repository/ProductRepositoryIntegrationTest # ampliado
├── repository/MigrationV7BackfillTest    # backfill de productos existentes
└── config/ActuatorConfigurationTest      # regresión
```

No se crean paquetes `client/`, `http/`, `auth/`, `security/`, `messaging/`,
`event/`, `validation/`, `mapper/` nuevo ni `util/` nuevo: no hay integración externa,
transporte nuevo, evento ni validación reutilizable ajena al catálogo. Las reglas de
identidad y parseo son casos de uso de catálogo y viven en `service/`.

## 6. Esquema y migración — RF-1, RF-2, RF-14, RF-15, NFR-5, NFR-6, NFR-7

Crear `src/main/resources/db/migration/V7__add_product_public_id_and_slug.sql`:

1. Agregar columnas nullable:
   ```sql
   ALTER TABLE products
       ADD COLUMN public_id VARCHAR(12) NULL,
       ADD COLUMN slug VARCHAR(200) NULL;
   ```
2. Backfill de **todas** las filas de `products` (borradores, publicados, eliminados
   lógicamente y sin dueño) mediante un bloque `DO $$ ... $$` con PL/pgSQL:
   - `public_id`: armar 12 caracteres con alfabeto base62; repetir hasta que
     `NOT EXISTS (SELECT 1 FROM products WHERE public_id = candidate)`.
   - `slug`: normalizar `name` con `lower`, `translate` de vocales acentuadas y `ñ`/`ç`
     al equivalente ASCII, reemplazar cualquier secuencia fuera de `[a-z0-9]+` por un
     guion, recortar guiones exteriores, truncar a 200 y recortar guion final; si queda
     vacío usar `producto`. No se usa `unaccent` para no depender de extensiones.
3. Aplicar restricciones e índice:
   ```sql
   ALTER TABLE products
       ALTER COLUMN public_id SET NOT NULL,
       ALTER COLUMN slug SET NOT NULL,
       ADD CONSTRAINT products_public_id_format_check
           CHECK (public_id ~ '^[0-9A-Za-z]{12}$'),
       ADD CONSTRAINT products_slug_not_empty_check
           CHECK (slug <> '');

   CREATE UNIQUE INDEX products_public_id_unique_idx ON products (public_id);
   ```
- No se crea índice único ni `CHECK` de unicidad sobre `slug`; sí puede crearse un
  índice simple no obligatorio si las búsquedas lo requirieran, pero la resolución
  pública usa `public_id`. **(RF-11)**
- El backfill conserva todas las demás columnas y relaciones; solo completa las dos
  nuevas. **(RF-15, NFR-5)**
- Hibernate valida `Product.publicId` (`length = 12`, `nullable = false`) y
  `Product.slug` (`length = 200`, `nullable = false`) contra este esquema.

## 7. Cambios por capa

### 7.1 Entidad `Product` — RF-1, RF-5, RF-6, RF-9, RF-10, RF-13

`model/Product`:

- Agregar campos mapeados:
  - `@Column(name = "public_id", nullable = false, length = 12) private String publicId;`
  - `@Column(name = "slug", nullable = false, length = 200) private String slug;`
- Cambiar fábrica a
  `static Product openNew(UUID ownerAccountId, ProductDetails details, String publicId, String slug)`:
  asigna `publicId` y `slug` junto con el resto de los campos actuales.
- Cambiar `update(ProductDetails details, String slug)`:
  - guardar si el nombre cambió (`!Objects.equals(this.name, details.name())`);
  - actualizar los campos como hoy;
  - si cambió el nombre, asignar el nuevo `slug`; si no, conservar `this.slug`.
- `publicId` no tiene setter ni método de modificación. `publish`, `unpublish`,
  `takeOwnership`, `deleteLogically`, `assignCategory`, `reserve`, `release` y los
  `@PrePersist`/`@PreUpdate` no lo modifican. **(RF-5, RF-13)**

### 7.2 Generadores de identidad — RF-1 … RF-10, RF-12, NFR-6, NFR-8

`service/ProductPublicIdGenerator`:

- Constante del alfabeto base62 y largo 12; instancia `SecureRandom`.
- `String next()`:
  1. generar 12 caracteres aleatorios del alfabeto; **(RF-1, RF-3)**
  2. consultar `productRepository.existsByPublicId(candidate)`;
  3. si está libre, devolverlo; si existe, repetir hasta `MAX_ATTEMPTS = 10`;
  4. si se agotan los intentos, lanzar `IllegalStateException` técnica (no exponer
     mensaje de negocio ni devolver valor inválido). **(RF-2, RF-4)**
- La garantía definitiva de unicidad es el índice único; ver D4 para el reintento de
  inserción ante colisión concurrente.

`service/ProductSlugGenerator`:

- `String fromName(String name)`:
  1. si `name` es nulo o vacío, devolver `producto`; **(RF-8)**
  2. `Normalizer.normalize(name, Normalizer.Form.NFD)` y eliminar `\p{M}`;
  3. `toLowerCase(Locale.ROOT)`; **(RF-7)**
  4. reemplazar `[^a-z0-9]+` por `-`;
  5. recortar `-` al inicio y al final;
  6. truncar a 200 caracteres y recortar un guion final si quedó;
  7. si el resultado queda vacío, devolver `producto`. **(RF-7, RF-8, NFR-8)**

`service/ProductIdentityFactory`:

- Colabora con `ProductPublicIdGenerator` y `ProductSlugGenerator`.
- `Product openNew(UUID ownerAccountId, ProductDetails details, Category category)`:
  obtiene `publicId`, calcula `slug` desde `details.name()`, crea el producto con
  `Product.openNew` y asigna la categoría si corresponde.
- Centraliza la asignación de identidad para `ProductService` y
  `PublicationService.publishCatalog`. **(RF-12)**

### 7.3 `ProductService` — RF-3, RF-5, RF-6, RF-9, RF-10, RF-12, RF-13

- Inyectar `ProductIdentityFactory` y `ProductSlugGenerator`.
- En `create(UUID ownerAccountId, ProductRequest request)`:
  - mantener validaciones actuales y resolución de categoría;
  - crear el producto con `ProductIdentityFactory.openNew(...)`, que ya asigna
    `publicId` y `slug`; **(RF-3, RF-6, RF-12)**
  - persistir y luego guardar imágenes como hoy.
- En `update(UUID ownerAccountId, UUID id, ProductRequest request)`:
  - buscar el producto propio como hoy;
  - calcular `newSlug = slugGenerator.fromName(request.name())`;
  - llamar `product.update(details, newSlug)`, que solo reemplaza el slug si el nombre
    cambió; **(RF-9, RF-10)**
  - el `publicId` no se toca. **(RF-5, RF-13)**
- `list`, `deleteLogically`, `publish`/`unpublish` y categorías no cambian su lógica de
  negocio. **(RF-13, RF-28)**

### 7.4 `PublicationService` y parser de referencia — RF-12, RF-16 … RF-22, RF-31

`service/PublicationReferenceParser`:

- `Optional<String> extractPublicId(String ref)` (o equivalente que lance/retorne vacío
  según estilo del servicio):
  1. si `ref` es nulo o está en blanco, vacío;
  2. si `ref` matchea formato UUID `8-4-4-4-12` hexadecimal, vacío; **(RF-19)**
  3. si contiene `-`: tomar la parte posterior al último `-` como `publicId` y exigir
     que la parte anterior (slug) no esté vacía; **(RF-17, RF-29)**
  4. si no contiene `-`: el `ref` completo es `publicId`; **(RF-16)**
  5. validar `^[0-9A-Za-z]{12}$`; si no cumple, vacío. **(RF-20)**

`service/PublicationService`:

- `detail(String ref)`:
  1. extraer `publicId` con el parser; si no hay, lanzar
     `ProductNotFoundException("La publicación no existe")`; **(RF-19, RF-20)**
  2. buscar con
     `productRepository.findPublicByPublicId(publicId, ProductStage.PUBLISHED, MINIMUM_STOCK)`;
     si no aparece, mismo `404`; **(RF-16, RF-21, RF-22)**
  3. mapear con `responseMapper.toPublicationDetail(product, images)` usando el slug
     actual del producto y su `publicId`; **(RF-18, RF-24, RF-25, RF-29)**
  4. conservar `@Transactional(readOnly = true)` y no mutar estado. **(RF-31)**
- `publishCatalog`: en `publishOwnerlessProducts`, crear cada producto con
  `ProductIdentityFactory.openNew(null, details, null)` antes de `takeOwnership` y
  `publish`, para que también tenga `publicId` y `slug`. **(RF-12)**
- `list(...)`: conservar paginación, orden, filtro `sellerAccountId`, búsqueda por
  nombre y `hasCategories`; solo cambia el mapeo de cada `PublicationResponse`.
  **(RF-23, RF-26, RF-27)**
- `publish`, `unpublish` y resto de métodos no cambian de comportamiento y conservan
  UUID internos. **(RF-28)**

### 7.5 Repositorio — RF-2, RF-16, RF-21, RF-22, NFR-7

`repository/ProductRepository`:

- Agregar `boolean existsByPublicId(String publicId);` para el reintento de generación.
- Reemplazar `findPublicById(UUID id, ...)` por:

```java
@Query("""
        select p from Product p
        where p.publicId = :publicId
          and p.stage = :stage
          and p.deletedAt is null
          and p.ownerAccountId is not null
          and (p.stock is null or p.stock > :minimumStock)
        """)
Optional<Product> findPublicByPublicId(
        @Param("publicId") String publicId,
        @Param("stage") ProductStage stage,
        @Param("minimumStock") int minimumStock);
```

- La consulta replica exactamente las reglas de visibilidad de `findPublished` y del
  antiguo `findPublicById`; se apoya en `products_public_id_unique_idx`. **(RF-22,
  NFR-7)**
- Las consultas del panel, del listado público y de reservas no cambian. **(RF-26 …
  RF-28)**

### 7.6 DTOs y mapper — RF-23 … RF-26

- `model/dto/out/PublicationResponse`: agregar `String slug` y `String publicId` al
  record y a `from(...)`, conservando `id`, nombre, precio, moneda, stock, imágenes y
  categoría. **(RF-23, RF-26)**
- `model/dto/out/PublicationDetailResponse`: agregar `String slug` y `String publicId`
  al record y a `from(...)`, conservando `id`, `name`, `price`, `currency`, `stock`,
  `description`, `sellerAccountId`, `images` y `category`. **(RF-24, RF-25, RF-26)**
- `mapper/ProductResponseMapper`: pasar `product.getSlug()` y `product.getPublicId()` en
  `toPublication` y `toPublicationDetail`; `toResponse` de gestión no cambia.
  **(RF-23, RF-24, RF-26)**

### 7.7 Controlador — RF-16 … RF-21, RF-27, RF-28

`controller/PublicationController`:

```java
@GetMapping("/{ref}")
public PublicationDetailResponse detail(@PathVariable String ref) {
    return publicationService.detail(ref);
}
```

- La ruta sigue siendo `/publication/{ref}` bajo `/catalog`; el controlador no valida
  reglas ni accede a repositorios. **(RF-28, RF-33)**
- Un UUID ya no genera error de binding `400`: llega como texto al servicio y termina en
  `404`. **(RF-19)**
- `publish/{id}`, `unpublish/{id}`, `publish-catalog`, `GET /catalog/publication` y
  `GET /catalog/products` conservan sus firmas, parámetros y códigos; los UUID internos
  siguen siendo `UUID`. **(RF-27, RF-28)**

### 7.8 Excepciones — RF-19 … RF-21

- Se reutiliza `ProductNotFoundException` y su handler actual (`404`,
  `producto_no_encontrado`, mensaje en español).
- No se agregan excepciones nuevas de negocio para referencias inválidas: UUID,
  formato inválido y publicación invisible se comportan como publicación inexistente.

## 8. Contrato HTTP

### 8.1 Detalle público

| Método y ruta | Parámetro | Respuesta |
|---|---|---|
| `GET /catalog/publication/{ref}` | `ref` texto: `{publicId}` o `{slug}-{publicId}` | `200` detalle con `slug`, `publicId`, `sellerAccountId` y el resto de campos; `404` si UUID, formato inválido, inexistente o no visible |

- `ref = "7dK2mQ9xPz1A"` (12 base62) -> busca por `public_id`.
- `ref = "zapatillas-running-2026-7dK2mQ9xPz1A"` -> ignora
  `zapatillas-running-2026` y busca por `7dK2mQ9xPz1A`; la respuesta trae el `slug`
  actual. **(RF-17, RF-18, RF-29)**
- `ref = "550e8400-e29b-41d4-a716-446655440000"` -> `404`. **(RF-19)**
- Cualquier `ref` sin 12 base62 válidos al final o inexistente -> `404`. **(RF-20,
  RF-21)**
- No se requiere slug de tienda ni prefijo `/shop/...`; el backend solo recibe el
  `ref`. **(RF-30)**

### 8.2 Listado público

- `GET /catalog/publication` conserva `name`, `page`, `size` y `sellerAccountId` con el
  mismo comportamiento. **(RF-27)**
- Cada elemento de `items` suma `"slug": "<slug-actual>"` y `"publicId": "<public-id>"`;
  el resto de campos (incluido `id` interno, imágenes, categoría, `hasCategories`, etc.)
  se conserva. **(RF-23, RF-26)**

### 8.3 Gestión

- `POST/PUT/DELETE /catalog/products`, categorías, `publish`, `unpublish` y
  `publish-catalog` mantienen rutas, parámetros UUID internos, códigos y respuestas.
  **(RF-28)**

## 9. Algoritmos clave

### 9.1 Alta de producto (gestión o `publish-catalog`)

1. Validar request y resolver categoría como hoy. **(RF-28)**
2. `ProductPublicIdGenerator.next()`: generar candidato base62 de 12; repetir si
   `existsByPublicId`; hasta 10 intentos. **(RF-1 … RF-4)**
3. `ProductSlugGenerator.fromName(name)`: normalizar a slug URL-safe; fallback si vacío.
   **(RF-6 … RF-8)**
4. `Product.openNew(owner, details, publicId, slug)` y `assignCategory` si corresponde.
   **(RF-12)**
5. Persistir; ante violación del índice único de `public_id` por carrera, reintentar con
   nuevo candidato; otros errores se propagan. **(RF-2, RF-4, NFR-6)**
6. Guardar imágenes y responder. **(RF-28)**

### 9.2 Edición y renombrado

1. Validar request, resolver categoría y buscar producto propio como hoy.
2. Calcular `slug = fromName(request.name())`.
3. `product.update(details, slug)` actualiza el nombre y los demás campos; si el nombre
   cambió asigna el nuevo slug; si es igual conserva el actual. **(RF-9, RF-10)**
4. El `publicId` no se recalcula ni se asigna. **(RF-5, RF-13)**

### 9.3 Resolución del detalle público

1. Si `ref` es UUID -> `404`. **(RF-19)**
2. Separar `publicId`: si hay `-`, tomar el segmento posterior al último `-` y exigir
   slug no vacío antes; si no hay `-`, usar todo el `ref`. **(RF-16, RF-17, RF-30)**
3. Validar `publicId` contra `^[0-9A-Za-z]{12}$`; si falla -> `404`. **(RF-20)**
4. Buscar `findPublicByPublicId(publicId, PUBLISHED, 0)`; si vacío -> `404`. **(RF-21,
   RF-22)**
5. Responder con el `slug` actual del producto y su `publicId`, conservando
   `sellerAccountId` y el resto de campos. **(RF-18, RF-24, RF-25, RF-29)**

### 9.4 Backfill de productos existentes

1. Agregar columnas nullable. **(RF-14)**
2. Recorrer todas las filas de `products`; para cada una generar `public_id` base62 de
   12 comprobando colisiones y derivar `slug` de `name`. **(RF-1, RF-2, RF-7, RF-8, RF-14)**
3. Aplicar `NOT NULL`, checks e índice único; las demás columnas y relaciones no se
   modifican. **(RF-15, NFR-5, NFR-6, NFR-7)**

## 10. Conservación de contratos existentes — RF-26 … RF-34

- `GET /catalog/publication` y el detalle conservan `id`, nombres, precios, monedas,
  stock, imágenes, categoría, paginación y filtros; solo se agregan campos y cambia la
  resolución del detalle. **(RF-23 … RF-27)**
- `GET /catalog/publication/{ref}` deja de aceptar UUID por diseño; los endpoints de
  gestión siguen usando UUID. **(RF-19, RF-28)**
- Las lecturas siguen en transacciones de solo lectura y no modifican estado. **(RF-31)**
- Actuator, health checks y métricas no se tocan. **(RF-32, NFR-3)**
- `/catalog`, `application.yaml`, CORS, storage, RabbitMQ y `ApiPathConfig` no cambian;
  no hay secretos, variables de entorno ni dependencias nuevas. **(RF-33, NFR-4)**
- No se agregan rutas de panel, interfaz, proxy autenticado ni redirecciones HTTP.
  **(RF-34)**

## 11. Pruebas

| Área | Qué verifica | RF |
|---|---|---|
| `ProductPublicIdGeneratorTest` (nuevo) | Largo 12 y solo base62; devuelve candidato libre; consulta existencia y reintenta cuando el primero está ocupado; falla de forma explícita al agotar intentos; nunca devuelve carácter fuera de base62 | RF-1 … RF-4, NFR-6 |
| `ProductSlugGeneratorTest` (nuevo) | Minúsculas, sin acentos, guiones simples, sin guiones extremos, colapso de símbolos/espacios, determinismo, truncado a 200, fallback con nombre vacío o solo símbolos | RF-6 … RF-8, NFR-8 |
| `PublicationReferenceParserTest` (nuevo) | `{publicId}` válido; `{slug}-{publicId}` con slug simple y con guiones; ignora slug; rechaza UUID, vacío, largo incorrecto, caracteres inválidos, slug vacío antes del guion y `publicId` ausente | RF-16, RF-17, RF-19, RF-20, RF-30 |
| `MigrationV7BackfillTest` (nuevo) | Levanta esquema hasta V6, inserta productos en distintos estados (borrador, publicado, eliminado, sin dueño) y aplica V7: todos tienen `public_id` de 12 base62 único y slug derivado; conservan el resto de columnas y relaciones; checks e índice único rechazan valores inválidos o duplicados | RF-1, RF-2, RF-7, RF-8, RF-14, RF-15, NFR-5 … NFR-7 |
| `ProductServiceTest` (ampliado) | Alta asigna `public_id` y slug; alta reintenta colisión; edición sin cambio de nombre conserva slug; renombrado regenera slug; `public_id` permanece igual al publicar, despublicar, editar, categorizar y borrar lógicamente; `publish-catalog` asigna identidad a productos sin dueño; mocks de generadores y categoría actualizados | RF-3, RF-5, RF-6, RF-9, RF-10, RF-12, RF-13 |
| `PublicationServiceTest` (ampliado) | Detalle por `{publicId}`; por `{slug}-{publicId}` con slug viejo devuelve slug actual; UUID, formato inválido e inexistente lanzan `ProductNotFoundException`; reglas de visibilidad intactas; listado incluye slug/publicId y mantiene filtro por vendedor; lecturas no mutan estado; `publish-catalog` crea con identidad | RF-12, RF-16 … RF-25, RF-27, RF-29, RF-31 |
| `PublicationControllerWebTest` (ampliado) | `GET /catalog/publication/{publicId}` y `GET /catalog/publication/{slug}-{publicId}` responden `200` con `slug`/`publicId`/`sellerAccountId`; UUID y formatos inválidos responden `404` (no `400`); listado conserva campos y filtro `sellerAccountId` | RF-16 … RF-27 |
| `ProductControllerWebTest` y `CategoryControllerWebTest` (regresión) | Endpoints de gestión conservan rutas, UUID internos, códigos y respuestas; alta/edición siguen funcionando | RF-28 |
| `ProductResponseMapperTest` (ampliado) | `PublicationResponse` y `PublicationDetailResponse` incluyen `slug` y `publicId`; detalle conserva `sellerAccountId`; `ProductResponse` de gestión no cambia | RF-23 … RF-26 |
| `ProductTest` (ampliado) | `openNew` asigna identidad; `update` cambia slug solo si cambia nombre; `publicId` no cambia en el resto de métodos; resto de comportamiento intacto | RF-5, RF-6, RF-9, RF-10, RF-13 |
| `ProductRepositoryIntegrationTest` (ampliado) | `existsByPublicId`; `findPublicByPublicId` devuelve visibles y oculta borradores, despublicados, eliminados, sin dueño, stock cero e inexistentes; consultas de panel/listado siguen igual; fixtures con identidad | RF-2, RF-16, RF-21, RF-22, NFR-7 |
| `ActuatorConfigurationTest` y tests de configuración (existentes) | Actuator, CORS, multipart y storage siguen verdes sin configuración nueva | RF-32, RF-33, NFR-3, NFR-4 |
| Verificación global | `./mvnw verify` con Checkstyle y cobertura mínima de 90 % de líneas | NFR-1 … NFR-8 |

- Unitarios con Mockito para servicios, generadores y parser; web con `@WebMvcTest`; JPA
  con `@DataJpaTest`/Testcontainers PostgreSQL usando V7; pruebas de migración con
  Flyway. No se agregan librerías.
- Al cambiar la firma de `Product.openNew`, actualizar todos los fixtures de test
  existentes para proveer `publicId` y `slug` válidos.

## 12. Riesgos y mitigaciones

| Riesgo | Impacto | Mitigación |
|---|---|---|
| Colisión de `public_id` o carrera concurrente | Duplicados o error 500 | Pre-chequeo con reintento + índice único + reintento ante violación de unicidad (D3, D4) |
| Backfill deja filas nulas o duplicadas | Migración fallida o datos inconsistentes | `NOT NULL` y único aplicados después del backfill con comprobación de colisión por fila (D2, D15) |
| Slug inconsistente entre SQL y Java | Enlaces/visualización dispares | Misma regla documentada y tests de ambos lados; fallback `producto` (D5, D15) |
| UUID interpretado como `{slug}-{publicId}` por sus guiones | Enlace viejo resolvería de forma inesperada | Detectar formato UUID antes de separar por guiones y responder `404` (D9, D10) |
| Renombrar rompe enlaces o cambia `public_id` | Enlaces compartidos dejan de resolver | `public_id` sin mutadores; búsqueda siempre por `public_id`; slug se regenera y se devuelve actual (D6, D11) |
| Cambio accidental de contrato de gestión | Rompe panel | `ProductResponse` y controladores de gestión intactos; tests de regresión (D12, D16) |
| Lecturas escriben estado | Efectos laterales inesperados | Lecturas `@Transactional(readOnly = true)` sin regenerar slug (D14) |
| Cobertura baja | Falla Quality Gate del 90 % | Tests nuevos de generadores, parser, migración y ampliación de servicios/web/mapper/repositorio |

## 13. Trazabilidad RF → entregable

| RF | Entregable principal |
|---|---|
| RF-1 | Columna `products.public_id`, `Product.publicId`, `ProductPublicIdGenerator` |
| RF-2 | Índice único `products_public_id_unique_idx` + `existsByPublicId` |
| RF-3 | Generación en `ProductIdentityFactory`/`ProductService.create` |
| RF-4 | Reintento en `ProductPublicIdGenerator` y en el registro ante violación de unicidad |
| RF-5 | `Product.publicId` sin setter ni mutación en el ciclo de vida |
| RF-6 | `ProductSlugGenerator` usado en alta |
| RF-7 | Normalización URL-safe en `ProductSlugGenerator` |
| RF-8 | Fallback `producto` en `ProductSlugGenerator` |
| RF-9 | `ProductService.update` + `Product.update(details, slug)` al cambiar nombre |
| RF-10 | `Product.update` conserva slug si el nombre no cambia |
| RF-11 | Sin índice único ni validación de unicidad sobre `slug` |
| RF-12 | `ProductIdentityFactory` usado por `ProductService` y `publishCatalog` |
| RF-13 | `Product.publicId` inmutable en publicar/despublicar/editar/borrar |
| RF-14 | Backfill de `public_id` y `slug` en `V7__add_product_public_id_and_slug.sql` |
| RF-15 | `UPDATE` de migración solo completa columnas nuevas; resto conservado |
| RF-16 | `PublicationReferenceParser` acepta `{publicId}` + `findPublicByPublicId` |
| RF-17 | Parser toma el segmento posterior al último guion e ignora el slug |
| RF-18 | `ProductResponseMapper`/DTO devuelven `product.getSlug()` actual |
| RF-19 | Parser detecta formato UUID y devuelve vacío -> `ProductNotFoundException` |
| RF-20 | Validación `^[0-9A-Za-z]{12}$` y slug no vacío en el parser |
| RF-21 | `findPublicByPublicId` vacío -> `404` |
| RF-22 | Consulta `findPublicByPublicId` con las mismas condiciones de visibilidad |
| RF-23 | `PublicationResponse` + `PublicationResponseMapper` |
| RF-24 | `PublicationDetailResponse` + `PublicationResponseMapper` |
| RF-25 | `PublicationDetailResponse` conserva `sellerAccountId` |
| RF-26 | DTOs/consultas/controladores conservan el resto de campos y comportamiento |
| RF-27 | `PublicationService.list` y `PublicationController.list` conservan `sellerAccountId` |
| RF-28 | `ProductController`, `CategoryController`, `publish`/`unpublish`/`publish-catalog` intactos |
| RF-29 | Resolución por `public_id` ignora slug viejo y responde slug actual |
| RF-30 | `PublicationController`/servicio resuelven sin slug de tienda |
| RF-31 | `@Transactional(readOnly = true)` en `list` y `detail` |
| RF-32 | Sin cambios en Actuator, health checks ni métricas |
| RF-33 | Sin cambios en `/catalog`, configuración, secretos ni variables |
| RF-34 | Sin rutas de panel, interfaz, proxy ni redirecciones HTTP |

## 14. Trazabilidad NFR → entregable

| NFR | Entregable |
|---|---|
| NFR-1 | Columnas en `products` de la base `catalog`; sin acceso a otras tablas |
| NFR-2 | Código/contrato en inglés; mensajes visibles y documentación en español |
| NFR-3 | Actuator, health checks y métricas sin cambios |
| NFR-4 | Solo `SecureRandom`, `Normalizer` y `Pattern` del JDK; sin dependencias ni env vars |
| NFR-5 | Migración V7 con backfill y conservación de columnas/relaciones |
| NFR-6 | Reintento + índice único `products_public_id_unique_idx` |
| NFR-7 | Índice único sobre `public_id` usado por `findPublicByPublicId` |
| NFR-8 | `ProductSlugGenerator` determinista y fallback fijo; misma regla en SQL |

## 15. Orden de implementación

1. Migración `V7__add_product_public_id_and_slug.sql` con backfill, checks e índice.
   **(RF-1, RF-2, RF-14, RF-15, NFR-5 … NFR-7)**
2. Campos y métodos de identidad en `Product`. **(RF-1, RF-5, RF-6, RF-9, RF-10,
   RF-13)**
3. `ProductPublicIdGenerator`, `ProductSlugGenerator` y `ProductIdentityFactory`.
   **(RF-1 … RF-8, RF-12, NFR-6, NFR-8)**
4. `ProductRepository` con `existsByPublicId` y `findPublicByPublicId`.
   **(RF-2, RF-16, RF-21, RF-22, NFR-7)**
5. `ProductService` integrando identidad y regeneración de slug. **(RF-3, RF-5, RF-6,
   RF-9, RF-10, RF-12, RF-13)**
6. `PublicationReferenceParser` y `PublicationService.detail(String)`/`publishCatalog`.
   **(RF-12, RF-16 … RF-22, RF-29 … RF-31)**
7. DTOs públicos, mapper y `PublicationController`. **(RF-16 … RF-27)**
8. Actualización de fixtures y tests; regresión de gestión, `/catalog` y Actuator.
   **(RF-26 … RF-34, NFR-1 … NFR-8)**
9. `./mvnw verify` con Checkstyle y cobertura. **(NFR-1 … NFR-8)**

## 16. Fuera de alcance (no implementado aquí)

- Slug de tienda, su generación o almacenamiento (`fes-account-api`).
- Armado de URLs canónicas con `/shop/{shopSlug}/publication/{slug}-{publicId}` o sin
  tienda (`fes-client-web`, `fes-panel-web`).
- Redirecciones HTTP al slug actual en este servicio; las hace el frontend.
- Formularios del panel y pantallas del storefront (`fes-panel-web`, `fes-client-web`).
- Aceptar UUID como identificador público o mantener enlaces basados en UUID.
- Cambiar endpoints de gestión, sus rutas o sus UUID internos.
- Unicidad de `slug`, historial de slugs o edición manual del slug.
- Cambiar el formato de `public_id` o generarlo para entidades distintas de producto.
- Rutas de panel, interfaz, proxy autenticado o redirecciones HTTP.
- Eventos RabbitMQ, caché, CDN o agregados.
- Variables de entorno, secretos, dependencias nuevas o cambios de configuración.
- Editar migraciones ya aplicadas (`V1` … `V6`).
